import { and, asc, desc, eq, gt, gte, inArray, or } from "drizzle-orm";
import { z } from "zod";
import type { Db } from "@/db/client";
import { bmsSplit, bmsSplitEvent, entity, type BmsEventKind, type BmsLine, type BmsSplitState } from "@/db/schema";
import { BookingError, PG_UNIQUE_VIOLATION, pgErrorCode } from "@/lib/booking/errors";

/**
 * «Distribuzione BMS» — splitting a BMS order among the stores, done on the BMS warehouse scanner.
 *
 * Who owns what:
 *  - the purchasing program owns the split. The office checks it in the program (how many pieces of each arrived
 *    product go to each store, how many stay in BMS) and only then sends it here. It publishes every open split as
 *    one snapshot (publishBmsSplits), keyed by its own id (extId), reads the warehouse's events by cursor
 *    (bmsSplitEventsAfter), makes the stores' lists for the ERP DDT, says here for which stores the DDT is done,
 *    and closes the split by leaving it out of the snapshot.
 *  - the warehouse owns the events: it puts each product in the stores' places and ticks them (placed / unplaced),
 *    changes quantities when the goods are not what the office expected (qty: they count at once, user 2026-12-11
 *    «在扫码枪上要可以直接改，不然一件事要做两次»), says a store is complete (ready) and asks the office (note).
 *    Every event carries the scanner's idempotency key, so a retried request never books twice.
 *
 * Only a scanner of the BMS warehouse (entity 0) sees the splits.
 *
 * Quantity sanity (project rule «数量 / 金额一定要有合理性检查»): a line has at most MAX_LINE_QTY pieces; the
 * stores + BMS always add up to the pieces the warehouse has (arrived, or counted); a count may not go over
 * overLimit(arrived); the pieces of one store may not exceed STORE_X times the office's split unless they were 0.
 */

export const BMS = 0;
export const STORES = ["1", "2", "3", "4", "5"] as const;
export const MAX_LINE_QTY = 5000;
export const MAX_LINES = 2000;
export const MAX_SPLITS = 300;
export const RECENT_DAYS = 7;
/** The most pieces the warehouse may count on a line that arrived `arrived`. */
export const overLimit = (arrived: number) => Math.max(arrived * 2, arrived + 10);

type Row = typeof bmsSplit.$inferSelect;

/** The pieces the warehouse really has of a line: what it counted, else what arrived. */
export const have = (l: Pick<BmsLine, "arrived" | "counted">) => (l.counted ?? null) == null ? l.arrived : (l.counted as number);

// ------------------------------------------------------------------ purchasing program → platform

const ymd = z.string().regex(/^\d{4}-\d{2}-\d{2}$/);
const store = z.enum(STORES);
const allocSchema = z.partialRecord(store, z.number().int().min(0).max(MAX_LINE_QTY));
const lineSchema = z
  .object({
    key: z.string().trim().min(1).max(120),
    ean: z.string().trim().max(20).default(""),
    code: z.string().trim().max(40).default(""),
    name: z.string().trim().max(200).default(""),
    dept: z.string().trim().max(80).default(""),
    pack: z.number().int().min(0).max(10000).default(0),
    arrived: z.number().int().min(0).max(MAX_LINE_QTY),
    counted: z.number().int().min(0).max(MAX_LINE_QTY).nullable().default(null),
    alloc: allocSchema,
    bms: z.number().int().min(0).max(MAX_LINE_QTY),
    sup: z.string().trim().max(20).default(""),
    supCode: z.string().trim().max(60).default(""),
    by: z.string().trim().max(40).default(""),
  })
  .refine((l) => sumOf(l.alloc) + l.bms === have(l), { message: "stores + BMS must equal the pieces arrived (or counted)" });
const splitSchema = z.object({
  extId: z.string().trim().min(1).max(80),
  supplier: z.string().trim().max(120).default(""),
  orderDate: ymd.nullable().default(null),
  arrivedOn: ymd.nullable().default(null),
  note: z.string().trim().max(500).nullable().default(null),
  stores: z.array(store).min(1).max(STORES.length),
  ddt: z.partialRecord(store, ymd).default({}),
  sentBy: z.string().trim().max(40).nullable().default(null),
  lines: z.array(lineSchema).min(1).max(MAX_LINES),
});
const snapshotSchema = z.object({
  /** The last bms_split_event.id the program has already read. */
  seen: z.number().int().min(0),
  splits: z.array(splitSchema).max(MAX_SPLITS),
  /** An empty snapshot closes every open split: the program must say so on purpose. */
  allowEmpty: z.boolean().default(false),
});

const sumOf = (a: Record<string, number>) => Object.values(a).reduce((s, n) => s + n, 0);
const sameAlloc = (a: Record<string, number>, b: Record<string, number>, s: string) => (a[s] ?? 0) === (b[s] ?? 0);

/**
 * The open splits, as a whole. New ones are written; for known ones the program's note, DDT days and stores are taken;
 * the lines too unless the warehouse has events the program has not read yet (then the platform's lines are newer).
 * When the office changes the pieces of a store, that store's ticks and its «ready» go away: it must be put again.
 * A split with events after `seen` is never closed in this round. Open splits missing from the snapshot are closed
 * (every store ready) or cancelled.
 */
export async function publishBmsSplits(db: Db, raw: unknown, now = new Date()) {
  const parsed = snapshotSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", z.prettifyError(parsed.error));
  const { seen, splits, allowEmpty } = parsed.data;
  const ids = new Set<string>();
  for (const t of splits) {
    if (ids.has(t.extId)) throw new BookingError("VALIDATION", `Split ${t.extId} is twice in the snapshot`);
    ids.add(t.extId);
    const keys = new Set<string>();
    for (const l of t.lines) {
      if (keys.has(l.key)) throw new BookingError("VALIDATION", `Split ${t.extId}: line ${l.key} is twice`);
      keys.add(l.key);
      for (const [s, q] of Object.entries(l.alloc)) {
        if ((q ?? 0) > 0 && !t.stores.includes(s as (typeof STORES)[number])) {
          throw new BookingError("VALIDATION", `Split ${t.extId}: line ${l.key} gives pieces to store ${s}, not in this split`);
        }
      }
    }
  }
  return db.transaction(async (tx) => {
    const open = await tx.select().from(bmsSplit).where(eq(bmsSplit.state, "open"));
    if (!splits.length && open.length && !allowEmpty) {
      throw new BookingError("VALIDATION", "Empty snapshot: would close every open split (send allowEmpty to confirm)");
    }
    const fresh = new Set(
      (await tx.select({ id: bmsSplitEvent.splitId }).from(bmsSplitEvent).where(gt(bmsSplitEvent.id, seen))).map((r) => r.id),
    );
    const known = new Map(
      (ids.size ? await tx.select().from(bmsSplit).where(inArray(bmsSplit.extId, [...ids])) : []).map((r) => [r.extId, r]),
    );
    let written = 0;
    for (const t of splits) {
      const lines: BmsLine[] = t.lines.map((l) => ({
        key: l.key,
        ean: l.ean,
        code: l.code,
        name: l.name,
        dept: l.dept,
        pack: l.pack,
        arrived: l.arrived,
        counted: l.counted,
        alloc: Object.fromEntries(Object.entries(l.alloc).filter(([, n]) => n > 0)),
        bms: l.bms,
        sup: l.sup,
        supCode: l.supCode,
        by: l.by,
      }));
      const head = { supplier: t.supplier, orderDate: t.orderDate, arrivedOn: t.arrivedOn, note: t.note, stores: [...t.stores], ddt: t.ddt, sentBy: t.sentBy };
      const old = known.get(t.extId);
      if (!old) {
        await tx.insert(bmsSplit).values({ extId: t.extId, ...head, lines, state: "open", publishedAt: now, createdAt: now, updatedAt: now });
        written++;
        continue;
      }
      const keepLines = fresh.has(old.id) && old.state === "open";
      const next = keepLines ? old.lines : lines;
      // what the office changed for a store: its ticks and «ready» go (the warehouse must put it again)
      const oldBy = new Map(old.lines.map((l) => [l.key, l]));
      const changed = new Set<string>(); // stores: their «ready» goes
      const lineChanged = new Map<string, Set<string>>(); // line → stores whose tick goes
      for (const l of next) {
        const o = oldBy.get(l.key);
        const ch = new Set(STORES.filter((s) => (!o ? (l.alloc[s] ?? 0) > 0 : !sameAlloc(o.alloc, l.alloc, s))));
        lineChanged.set(l.key, ch);
        for (const s of ch) changed.add(s);
      }
      for (const o of old.lines) if (!next.some((l) => l.key === o.key)) for (const s of Object.keys(o.alloc)) changed.add(s);
      const placed: Record<string, string[]> = {};
      for (const [k, ss] of Object.entries(old.placed)) {
        const ch = lineChanged.get(k);
        if (!ch) continue;
        const left = ss.filter((s) => !ch.has(s) && t.stores.includes(s as (typeof STORES)[number]));
        if (left.length) placed[k] = left;
      }
      const ready = Object.fromEntries(Object.entries(old.ready).filter(([s]) => !changed.has(s) && t.stores.includes(s as (typeof STORES)[number])));
      await tx
        .update(bmsSplit)
        .set({ ...head, lines: next, placed, ready, state: "open", publishedAt: now, updatedAt: now })
        .where(eq(bmsSplit.id, old.id));
      written++;
    }
    let closed = 0;
    for (const o of open) {
      if (ids.has(o.extId) || fresh.has(o.id)) continue;
      const state: BmsSplitState = o.stores.every((s) => o.ready[s]) ? "closed" : "cancelled";
      await tx.update(bmsSplit).set({ state, updatedAt: now }).where(eq(bmsSplit.id, o.id));
      closed++;
    }
    return { written, closed };
  });
}

/** Warehouse events after the cursor, oldest first, for the program. */
export async function bmsSplitEventsAfter(db: Db, after: number, limit = 200) {
  const rows = await db
    .select({
      id: bmsSplitEvent.id,
      extId: bmsSplit.extId,
      kind: bmsSplitEvent.kind,
      lineKey: bmsSplitEvent.lineKey,
      stores: bmsSplitEvent.stores,
      alloc: bmsSplitEvent.alloc,
      bms: bmsSplitEvent.bms,
      counted: bmsSplitEvent.counted,
      text: bmsSplitEvent.text,
      byName: bmsSplitEvent.byName,
      device: bmsSplitEvent.device,
      at: bmsSplitEvent.createdAt,
    })
    .from(bmsSplitEvent)
    .innerJoin(bmsSplit, eq(bmsSplit.id, bmsSplitEvent.splitId))
    .where(gt(bmsSplitEvent.id, Math.max(0, after)))
    .orderBy(asc(bmsSplitEvent.id))
    .limit(Math.min(500, Math.max(1, limit)));
  return { events: rows, next: rows.length ? rows[rows.length - 1].id : Math.max(0, after) };
}

/** For the office (and tests): one split by the program's id. */
export async function bmsSplitByExt(db: Db, extId: string) {
  const [t] = await db.select().from(bmsSplit).where(eq(bmsSplit.extId, extId)).orderBy(desc(bmsSplit.id));
  return t ? view(t) : null;
}

// ------------------------------------------------------------------ the BMS scanner

type Device = { name: string; entityCode: number | null };

function onlyBms(device: Device) {
  if (device.entityCode !== BMS) throw new BookingError("FORBIDDEN", "La distribuzione BMS si fa solo con gli scanner del magazzino BMS");
}

/** Per store: pieces, products, products still to put, ready / DDT made. */
function storesOf(t: Row) {
  return t.stores.map((s) => {
    const mine = t.lines.filter((l) => (l.alloc[s] ?? 0) > 0);
    const todo = mine.filter((l) => !(t.placed[l.key] ?? []).includes(s)).length;
    return { store: s, pieces: mine.reduce((n, l) => n + (l.alloc[s] ?? 0), 0), products: mine.length, todo, ready: t.ready[s] ?? null, ddt: t.ddt[s] ?? null };
  });
}

function view(t: Row) {
  const stores = storesOf(t);
  const todo = t.lines.filter((l) => Object.entries(l.alloc).some(([s, n]) => n > 0 && !(t.placed[l.key] ?? []).includes(s))).length;
  return {
    id: t.id,
    extId: t.extId,
    supplier: t.supplier,
    orderDate: t.orderDate,
    arrivedOn: t.arrivedOn,
    note: t.note,
    state: t.state,
    lines: t.lines,
    placed: t.placed,
    stores,
    pieces: t.lines.reduce((n, l) => n + have(l), 0),
    todo,
    sentBy: t.sentBy,
    updatedAt: t.updatedAt.toISOString(),
  };
}
export type BmsSplitView = ReturnType<typeof view>;

/** The BMS scanner's splits: the open ones, and the ones closed in the last RECENT_DAYS days. Store names too. */
export async function scannerBmsSplits(db: Db, device: Device, now = new Date()) {
  onlyBms(device);
  const since = new Date(now.getTime() - RECENT_DAYS * 86_400_000);
  const rows = await db
    .select()
    .from(bmsSplit)
    .where(or(eq(bmsSplit.state, "open"), and(eq(bmsSplit.state, "closed"), gte(bmsSplit.updatedAt, since))))
    .orderBy(asc(bmsSplit.arrivedOn), asc(bmsSplit.id));
  const names = Object.fromEntries((await db.select({ code: entity.code, name: entity.name }).from(entity)).map((e) => [String(e.code), e.name]));
  return {
    names,
    open: rows.filter((t) => t.state === "open").map(view),
    done: rows
      .filter((t) => t.state !== "open")
      .sort((a, b) => b.updatedAt.getTime() - a.updatedAt.getTime())
      .map(view),
  };
}

/** For a card on the BMS scanner's home: open splits, products still to put. */
export async function bmsSplitsCount(db: Db) {
  const rows = await db.select().from(bmsSplit).where(eq(bmsSplit.state, "open"));
  return { open: rows.length, todo: rows.reduce((n, t) => n + view(t).todo, 0) };
}

const who = z.string().trim().min(2).max(40);
const key = z.string().trim().min(8).max(80);
const eventSchema = z.discriminatedUnion("kind", [
  z.object({ kind: z.literal("placed"), key, by: who, line: z.string().min(1).max(120), stores: z.array(store).min(1).max(STORES.length) }),
  z.object({ kind: z.literal("unplaced"), key, by: who, line: z.string().min(1).max(120), stores: z.array(store).min(1).max(STORES.length) }),
  z.object({
    kind: z.literal("qty"),
    key,
    by: who,
    line: z.string().min(1).max(120),
    alloc: allocSchema,
    bms: z.number().int().min(0).max(MAX_LINE_QTY),
  }),
  z.object({ kind: z.literal("ready"), key, by: who, stores: z.array(store).length(1) }),
  z.object({ kind: z.literal("unready"), key, by: who, stores: z.array(store).length(1) }),
  z.object({ kind: z.literal("note"), key, by: who, line: z.string().min(1).max(120).nullable().default(null), text: z.string().trim().min(1).max(500) }),
]);

async function repeated(db: Db, idemKey: string, splitId: number) {
  const [done] = await db.select().from(bmsSplitEvent).where(eq(bmsSplitEvent.idemKey, idemKey));
  if (!done) return null;
  if (done.splitId !== splitId) throw new BookingError("CONFLICT", "Questa chiave appartiene a un'altra distribuzione");
  return { id: done.id, repeated: true };
}

const nameOf = (l: BmsLine) => l.name || l.ean || l.code;
const storeName = (names: Record<string, string>, s: string) => names[s] ?? `Negozio ${s}`;

/**
 * One event of the warehouse on split `id` → {id, repeated, split (the new view)}.
 *  - placed / unplaced: the pieces of this product for these stores are (not) in their place.
 *  - qty: new pieces per store + BMS for one product; they count at once. Stores whose pieces changed must be put again.
 *  - ready / unready: a store is complete (every product put) → the office can make its DDT.
 *  - note: a question to the office.
 * Nothing changes for a store whose DDT the office already made.
 */
export async function postBmsSplitEvent(db: Db, device: Device, id: number, raw: unknown, now = new Date()) {
  onlyBms(device);
  const parsed = eventSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", "Dati non validi: chi sei e cosa hai fatto");
  const v = parsed.data;
  const again = await repeated(db, v.key, id);
  if (again) return { ...again, split: await splitView(db, id) };
  const names = Object.fromEntries((await db.select({ code: entity.code, name: entity.name }).from(entity)).map((e) => [String(e.code), e.name]));
  try {
    return await db.transaction(async (tx) => {
      // Lock the split: two scanners at once, one after the other.
      const [t] = await tx.select().from(bmsSplit).where(eq(bmsSplit.id, id)).for("update");
      if (!t) throw new BookingError("NOT_FOUND", "Distribuzione non trovata");
      if (t.state !== "open") throw new BookingError("CONFLICT", "Questa distribuzione è stata chiusa dall'ufficio");
      const ddtDone = (s: string) => {
        if (t.ddt[s]) throw new BookingError("CONFLICT", `${storeName(names, s)}: il DDT è già stato fatto, chiedi all'ufficio`);
      };
      const line = "line" in v && v.line ? t.lines.find((l) => l.key === v.line) : undefined;
      if ("line" in v && v.line && !line) throw new BookingError("NOT_FOUND", "Articolo non trovato in questa distribuzione");
      const set: Partial<typeof bmsSplit.$inferInsert> = {};
      const ev: Partial<typeof bmsSplitEvent.$inferInsert> = { lineKey: line?.key ?? null, stores: "stores" in v ? v.stores : [] };
      if (v.kind === "placed" || v.kind === "unplaced") {
        const l = line!;
        const mine = new Set(t.placed[l.key] ?? []);
        for (const s of v.stores) {
          if ((l.alloc[s] ?? 0) <= 0) throw new BookingError("VALIDATION", `${storeName(names, s)} non riceve ${nameOf(l)}`);
          ddtDone(s);
          if (v.kind === "placed") mine.add(s);
          else mine.delete(s);
        }
        const placed = { ...t.placed };
        if (mine.size) placed[l.key] = STORES.filter((s) => mine.has(s));
        else delete placed[l.key];
        set.placed = placed;
        if (v.kind === "unplaced") set.ready = Object.fromEntries(Object.entries(t.ready).filter(([s]) => !v.stores.includes(s as (typeof STORES)[number])));
      } else if (v.kind === "qty") {
        const l = line!;
        const alloc = Object.fromEntries(Object.entries(v.alloc).filter(([, n]) => n > 0));
        for (const s of Object.keys(alloc)) {
          if (!t.stores.includes(s)) throw new BookingError("VALIDATION", `${storeName(names, s)} non è in questa distribuzione`);
        }
        const counted = sumOf(alloc) + v.bms;
        if (counted > overLimit(l.arrived)) throw new BookingError("VALIDATION", `${nameOf(l)}: ${counted} pezzi, ne sono arrivati ${l.arrived}. Controlla il numero`);
        const changed = STORES.filter((s) => !sameAlloc(l.alloc, alloc, s));
        for (const s of changed) ddtDone(s);
        if (!changed.length && v.bms === l.bms) return { id: 0, repeated: true, split: view(t) };
        const nl: BmsLine = { ...l, alloc, bms: v.bms, counted: counted === l.arrived ? null : counted, by: v.by };
        set.lines = t.lines.map((x) => (x.key === l.key ? nl : x));
        const left = (t.placed[l.key] ?? []).filter((s) => !changed.includes(s as (typeof STORES)[number]));
        const placed = { ...t.placed };
        if (left.length) placed[l.key] = left;
        else delete placed[l.key];
        set.placed = placed;
        set.ready = Object.fromEntries(Object.entries(t.ready).filter(([s]) => !changed.includes(s as (typeof STORES)[number])));
        Object.assign(ev, { alloc, bms: v.bms, counted, stores: changed });
      } else if (v.kind === "ready" || v.kind === "unready") {
        const s = v.stores[0];
        if (!t.stores.includes(s)) throw new BookingError("VALIDATION", `${storeName(names, s)} non è in questa distribuzione`);
        ddtDone(s);
        if (v.kind === "ready") {
          const todo = t.lines.filter((l) => (l.alloc[s] ?? 0) > 0 && !(t.placed[l.key] ?? []).includes(s));
          if (todo.length) throw new BookingError("VALIDATION", `${storeName(names, s)}: mancano ${todo.length} articoli da mettere`);
          set.ready = { ...t.ready, [s]: { by: v.by, at: now.toISOString() } };
        } else {
          const ready = { ...t.ready };
          delete ready[s];
          set.ready = ready;
        }
      } else {
        ev.text = v.text;
      }
      const [e] = await tx
        .insert(bmsSplitEvent)
        .values({ splitId: t.id, kind: v.kind as BmsEventKind, byName: v.by, device: device.name, idemKey: v.key, createdAt: now, stores: [], ...ev })
        .returning({ id: bmsSplitEvent.id });
      const [u] = await tx
        .update(bmsSplit)
        .set({ ...set, updatedAt: now })
        .where(eq(bmsSplit.id, t.id))
        .returning();
      return { id: e.id, repeated: false, split: view(u) };
    });
  } catch (err) {
    if (pgErrorCode(err) === PG_UNIQUE_VIOLATION) {
      const r = await repeated(db, v.key, id);
      if (r) return { ...r, split: await splitView(db, id) };
    }
    throw err;
  }
}

async function splitView(db: Db, id: number) {
  const [t] = await db.select().from(bmsSplit).where(eq(bmsSplit.id, id));
  return t ? view(t) : null;
}
