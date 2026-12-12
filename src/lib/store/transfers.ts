import { randomUUID } from "node:crypto";
import { and, asc, desc, eq, gt, gte, inArray, or, sql } from "drizzle-orm";
import { z } from "zod";
import type { Db } from "@/db/client";
import {
  entity,
  productInfo,
  storeTransfer,
  storeTransferDraft,
  storeTransferEvent,
  type TransferDraftLine,
  type TransferGotLine,
  type TransferLine,
  type TransferPickLine,
  type TransferState,
  type TransferStatus,
} from "@/db/schema";
import { BookingError, PG_UNIQUE_VIOLATION, pgErrorCode } from "@/lib/booking/errors";
import { normEan } from "@/lib/store-lists";
import { xlsx } from "@/lib/xlsx";

/**
 * «Trasferimenti» — transfers between stores, executed on the scanners.
 *
 * Who owns what:
 *  - the purchasing program owns the transfer. It approves it (from → to, lines in pieces), later writes the
 *    ERP DDT it matched in the database, and closes or cancels it. It publishes every open transfer as one
 *    snapshot (publishTransfers), keyed by its own id (extId), and reads the stores' events by cursor
 *    (transferEventsAfter).
 *  - the stores own the events: the sending store says what it picked (pick: fewer pieces than asked need a
 *    reason, never more than asked) and how many boxes; the receiving store says what it got (receive).
 *    One pick and one receipt per transfer; corrections are done by the office. Every event carries the
 *    scanner's idempotency key, so a retried request (bad Wi-Fi) never books twice.
 *
 * The status the scanners see is derived: cancelled / closed (program) → received (store) → shipped (the
 * program matched the DDT) → picked (store) → approved.
 *
 * Quantity sanity (project rule «数量 / 金额一定要有合理性检查»): a line asks at most MAX_LINE_QTY pieces;
 * a store cannot pick more than asked, and cannot count more than overLimit(picked) received.
 */

export const MAX_LINE_QTY = 5000;
export const MAX_LINES = 1000;
export const MAX_TRANSFERS = 1000;
export const MAX_COLLI = 200;
export const MAX_PALLETS = 50;
export const RECENT_DAYS = 7;
export const SHORT_REASONS = ["not_found", "damaged"] as const;
/** The most pieces a receiving store may count on a line that was picked `picked`. */
export const overLimit = (picked: number) => Math.max(picked * 2, picked + 10);

type Row = typeof storeTransfer.$inferSelect;
type Tx = Parameters<Parameters<Db["transaction"]>[0]>[0];

export function statusOf(t: { state: TransferState; received: unknown; ddt: string | null; picked: unknown }): TransferStatus {
  if (t.state === "cancelled") return "cancelled";
  if (t.state === "closed") return "closed";
  if (t.received) return "received";
  if (t.ddt) return "shipped";
  if (t.picked) return "picked";
  return "approved";
}

// ------------------------------------------------------------------ purchasing program → platform

const ymd = z.string().regex(/^\d{4}-\d{2}-\d{2}$/);
const lineSchema = z
  .object({
    ean: z.string().trim().max(20).default(""),
    code: z.string().trim().max(40).default(""),
    name: z.string().trim().max(200).default(""),
    dept: z.string().trim().max(80).default(""),
    qty: z.number().int().positive().max(MAX_LINE_QTY),
    sup: z.string().trim().max(20).default(""),
    supCode: z.string().trim().max(60).default(""),
    stock: z.number().int().min(-99999).max(999999).nullable().default(null),
  })
  .refine((l) => l.ean || l.code, { message: "every line needs an EAN or a code" });
const transferSchema = z
  .object({
    extId: z.string().trim().min(1).max(80),
    from: z.number().int().min(0).max(9999),
    to: z.number().int().min(0).max(9999),
    due: ymd.nullable().default(null),
    note: z.string().trim().max(500).nullable().default(null),
    ddt: z.string().trim().max(60).nullable().default(null),
    ddtOn: ymd.nullable().default(null),
    state: z.enum(["open", "closed", "cancelled"]).default("open"),
    lines: z.array(lineSchema).min(1).max(MAX_LINES),
  })
  .refine((t) => t.from !== t.to, { message: "from and to are the same store" });
const snapshotSchema = z.object({
  /** The last store_transfer_event.id the program has already read. */
  seen: z.number().int().min(0),
  transfers: z.array(transferSchema).max(MAX_TRANSFERS),
  /** An empty snapshot closes every open transfer: the program must say so on purpose. */
  allowEmpty: z.boolean().default(false),
});

/**
 * The open transfers, as a whole. New ones are written; for known ones the program's DDT, due date, note and
 * state are taken; the lines only while nothing was picked yet (the store is working on them).
 * A transfer with store events after `seen` is never closed or cancelled in this round: the program has not
 * read them yet. Open transfers missing from the snapshot are closed (received) or cancelled (not received).
 */
export async function publishTransfers(db: Db, raw: unknown, now = new Date()) {
  const parsed = snapshotSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", z.prettifyError(parsed.error));
  const { seen, transfers, allowEmpty } = parsed.data;
  const ids = new Set<string>();
  for (const t of transfers) {
    if (ids.has(t.extId)) throw new BookingError("VALIDATION", `Transfer ${t.extId} is twice in the snapshot`);
    ids.add(t.extId);
  }
  return db.transaction(async (tx) => {
    const open = await tx.select().from(storeTransfer).where(eq(storeTransfer.state, "open"));
    if (!transfers.length && open.length && !allowEmpty) {
      throw new BookingError("VALIDATION", "Empty snapshot: would close every open transfer (send allowEmpty to confirm)");
    }
    const fresh = new Set(
      (await tx.select({ id: storeTransferEvent.transferId }).from(storeTransferEvent).where(gt(storeTransferEvent.id, seen))).map((r) => r.id),
    );
    const known = new Map(
      (ids.size ? await tx.select().from(storeTransfer).where(inArray(storeTransfer.extId, [...ids])) : []).map((r) => [r.extId, r]),
    );
    let written = 0;
    for (const t of transfers) {
      const lines: TransferLine[] = t.lines.map((l) => ({
        ean: l.ean,
        code: l.code,
        name: l.name,
        dept: l.dept,
        qty: l.qty,
        sup: l.sup,
        supCode: l.supCode,
        stock: l.stock,
      }));
      const old = known.get(t.extId);
      if (!old) {
        const v = { extId: t.extId, fromCode: t.from, toCode: t.to, due: t.due, note: t.note, lines, ddt: t.ddt, ddtOn: t.ddtOn, state: t.state };
        await tx.insert(storeTransfer).values({ ...v, status: statusOf({ ...v, picked: null, received: null }), publishedAt: now, createdAt: now, updatedAt: now });
        written++;
        continue;
      }
      if (old.fromCode !== t.from || old.toCode !== t.to) throw new BookingError("VALIDATION", `Transfer ${t.extId}: stores cannot change`);
      const keepState = fresh.has(old.id) && old.state === "open";
      const next = {
        due: t.due,
        note: t.note,
        ddt: t.ddt,
        ddtOn: t.ddtOn,
        state: keepState ? old.state : t.state,
        // picked: the rows stay as the store saw them; only the DDT details (names, supplier, stock) may be filled in
        lines: old.picked ? keepRows(old.lines, lines) : lines,
      };
      await tx
        .update(storeTransfer)
        .set({ ...next, status: statusOf({ ...next, picked: old.picked, received: old.received }), publishedAt: now, updatedAt: now })
        .where(eq(storeTransfer.id, old.id));
      written++;
    }
    let closed = 0;
    for (const o of open) {
      if (ids.has(o.extId) || fresh.has(o.id) || o.origin === "scanner") continue; // made on a scanner: not the program's
      const state: TransferState = o.received ? "closed" : "cancelled";
      await tx.update(storeTransfer).set({ state, status: state, updatedAt: now }).where(eq(storeTransfer.id, o.id));
      closed++;
    }
    return { written, closed };
  });
}

/** After picking the line indexes are fixed: a new snapshot may only add DDT details to the same rows. */
function keepRows(old: TransferLine[], next: TransferLine[]): TransferLine[] {
  return old.map((o, i) => {
    const n = next[i];
    if (!n || n.ean !== o.ean || n.code !== o.code) return o;
    return { ...o, name: n.name || o.name, dept: n.dept || o.dept, sup: n.sup, supCode: n.supCode, stock: n.stock };
  });
}

/**
 * Store events after the cursor, oldest first, for the program. A transfer made on a store's scanner («Nuovo
 * trasferimento», origin scanner) is unknown to the program: its «picked» event carries the transfer itself
 * (`transfer`: from, to, lines, who made it) so the program adds it to its transfers (DDT export, goods on the way).
 * Scanner transfers without that event yet (registered before 2026-12-12 evening) get it here, once.
 * The store may change a scanner transfer later («Continua»: cancelled while back in the draft, then rewritten): each
 * change is one more «picked» event and `transfer` is always the transfer as it is NOW (lines, state), so the program
 * makes its copy the same.
 */
export async function transferEventsAfter(db: Db, after: number, limit = 200) {
  await db.execute(sql`
    insert into store_transfer_event (transfer_id, kind, entity_code, lines, colli, pallets, by_name, device, idem_key, created_at)
    select t.id, 'picked', t.from_code, t.picked, t.colli, t.pallets, coalesce(t.picked_by, ''), t.created_by, 'scanner-' || t.id, coalesce(t.picked_at, t.created_at)
    from store_transfer t
    where t.origin = 'scanner' and t.picked is not null
      and not exists (select 1 from store_transfer_event e where e.transfer_id = t.id and e.kind = 'picked')
    on conflict (idem_key) do nothing`);
  const rows = await db
    .select({
      id: storeTransferEvent.id,
      extId: storeTransfer.extId,
      kind: storeTransferEvent.kind,
      entityCode: storeTransferEvent.entityCode,
      lines: storeTransferEvent.lines,
      colli: storeTransferEvent.colli,
      pallets: storeTransferEvent.pallets,
      byName: storeTransferEvent.byName,
      device: storeTransferEvent.device,
      at: storeTransferEvent.createdAt,
      origin: storeTransfer.origin,
      from: storeTransfer.fromCode,
      to: storeTransfer.toCode,
      tLines: storeTransfer.lines,
      createdBy: storeTransfer.createdBy,
      createdAt: storeTransfer.createdAt,
      state: storeTransfer.state,
    })
    .from(storeTransferEvent)
    .innerJoin(storeTransfer, eq(storeTransfer.id, storeTransferEvent.transferId))
    .where(gt(storeTransferEvent.id, Math.max(0, after)))
    .orderBy(asc(storeTransferEvent.id))
    .limit(Math.min(500, Math.max(1, limit)));
  const events = rows.map(({ origin, from, to, tLines, createdBy, createdAt, state, ...e }) =>
    origin === "scanner"
      ? { ...e, origin, transfer: { from, to, lines: tLines, createdBy, createdAt: createdAt.toISOString(), state } }
      : { ...e, origin },
  );
  return { events, next: rows.length ? rows[rows.length - 1].id : Math.max(0, after) };
}

// ------------------------------------------------------------------ the scanners

type Device = { name: string; entityCode: number | null };

const view = (t: Row) => ({
  id: t.id,
  origin: t.origin,
  from: t.fromCode,
  to: t.toCode,
  status: t.status,
  due: t.due,
  note: t.note,
  ddt: t.ddt,
  lines: t.lines,
  picked: t.picked,
  colli: t.colli,
  pallets: t.pallets,
  pickedBy: t.pickedBy,
  pickedAt: t.pickedAt?.toISOString() ?? null,
  received: t.received,
  receivedBy: t.receivedBy,
  receivedAt: t.receivedAt?.toISOString() ?? null,
});
export type TransferView = ReturnType<typeof view>;

const pickedPieces = (t: Row) => (t.picked ?? []).reduce((s, l) => s + l.qty, 0);

/**
 * The scanner's transfers: `out` = what this store sends (to pick, or picked and waiting for the DDT),
 * `in` = what comes to this store (picked or shipped, not received yet), `done` = the last RECENT_DAYS days.
 */
export async function scannerTransfers(db: Db, device: Device, now = new Date()) {
  const code = device.entityCode;
  if (code == null) throw new BookingError("FORBIDDEN", "Questo scanner non è collegato a un negozio");
  const since = new Date(now.getTime() - RECENT_DAYS * 86_400_000);
  const rows = await db
    .select()
    .from(storeTransfer)
    .where(
      and(
        or(eq(storeTransfer.fromCode, code), eq(storeTransfer.toCode, code)),
        or(eq(storeTransfer.state, "open"), gte(storeTransfer.updatedAt, since)),
      ),
    )
    .orderBy(asc(storeTransfer.due), asc(storeTransfer.id));
  const out = rows.filter((t) => t.fromCode === code && (t.status === "approved" || t.status === "picked"));
  const inc = rows.filter((t) => t.toCode === code && (t.status === "picked" || t.status === "shipped") && pickedPieces(t) > 0);
  const done = rows
    .filter((t) => !out.includes(t) && !inc.includes(t) && (t.status !== "approved" || t.state !== "open"))
    .filter((t) => (t.receivedAt ?? t.pickedAt ?? t.updatedAt) >= since)
    .sort((a, b) => b.updatedAt.getTime() - a.updatedAt.getTime());
  // This store's stock next to each line's barcode (2026-12-10, the store while picking): from the product table the
  // purchasing program publishes every day (null = product not published).
  const eans = [...new Set([...out, ...inc].flatMap((t) => t.lines.map((l) => normEan(l.ean))).filter((e) => e))];
  const stockOf = new Map<string, number>();
  for (let k = 0; k < eans.length; k += 1000) {
    const got = await db
      .select({ ean: productInfo.ean, stock: productInfo.stock })
      .from(productInfo)
      .where(inArray(productInfo.ean, eans.slice(k, k + 1000)));
    for (const p of got) {
      const q = p.stock[String(code)];
      if (typeof q === "number") stockOf.set(p.ean, q);
    }
  }
  const withStock = (t: Row) => {
    const v = view(t);
    return { ...v, lines: v.lines.map((l) => ({ ...l, stock: stockOf.get(normEan(l.ean)) ?? null })) };
  };
  return { store: code, out: out.map(withStock), in: inc.map(withStock), done: done.map(view) };
}

/** For a card on the scanner's home: how many to pick, how many to receive. */
export async function transfersCount(db: Db, code: number) {
  const rows = await db
    .select({ from: storeTransfer.fromCode, to: storeTransfer.toCode, status: storeTransfer.status, picked: storeTransfer.picked })
    .from(storeTransfer)
    .where(and(eq(storeTransfer.state, "open"), or(eq(storeTransfer.fromCode, code), eq(storeTransfer.toCode, code))));
  return {
    toPick: rows.filter((r) => r.from === code && r.status === "approved").length,
    toReceive: rows.filter((r) => r.to === code && (r.status === "picked" || r.status === "shipped") && (r.picked ?? []).some((l) => l.qty > 0)).length,
  };
}

const who = z.string().trim().min(2).max(40);
const key = z.string().trim().min(8).max(80);
const pickSchema = z.object({
  key,
  by: who,
  colli: z.number().int().min(0).max(MAX_COLLI),
  pallets: z.number().int().min(0).max(MAX_PALLETS).default(0),
  lines: z
    .array(z.object({ i: z.number().int().min(0), qty: z.number().int().min(0).max(MAX_LINE_QTY), reason: z.enum(SHORT_REASONS).nullable().optional() }))
    .max(MAX_LINES),
});
const receiveSchema = z.object({
  key,
  by: who,
  /** Lines not sent = got as picked, none damaged. */
  lines: z
    .array(z.object({ i: z.number().int().min(0), got: z.number().int().min(0).max(MAX_LINE_QTY), damaged: z.number().int().min(0).max(MAX_LINE_QTY).default(0) }))
    .max(MAX_LINES)
    .default([]),
});

async function repeated(db: Db, idemKey: string, transferId: number) {
  const [done] = await db.select().from(storeTransferEvent).where(eq(storeTransferEvent.idemKey, idemKey));
  if (!done) return null;
  if (done.transferId !== transferId) throw new BookingError("CONFLICT", "Questa chiave appartiene a un altro trasferimento");
  return { id: done.id, repeated: true };
}

async function load(db: Db, id: number) {
  const [t] = await db.select().from(storeTransfer).where(eq(storeTransfer.id, id));
  if (!t) throw new BookingError("NOT_FOUND", "Trasferimento non trovato");
  return t;
}

async function addEvent(
  db: Db,
  t: Row,
  ev: {
    kind: "picked" | "received";
    code: number;
    lines: TransferPickLine[] | TransferGotLine[];
    colli: number | null;
    pallets?: number | null;
    by: string;
    device: string;
    key: string;
  },
  set: Partial<typeof storeTransfer.$inferInsert>,
  now: Date,
) {
  try {
    return await db.transaction(async (tx) => {
      // Lock the transfer: two scanners confirming at once, only the first one wins.
      const [cur] = await tx.select().from(storeTransfer).where(eq(storeTransfer.id, t.id)).for("update");
      if (ev.kind === "picked" && cur.picked) throw new BookingError("CONFLICT", `Già preparato da ${cur.pickedBy ?? "un altro scanner"}`);
      if (ev.kind === "received" && cur.received) throw new BookingError("CONFLICT", `Già ricevuto da ${cur.receivedBy ?? "un altro scanner"}`);
      const [e] = await tx
        .insert(storeTransferEvent)
        .values({
          transferId: t.id,
          kind: ev.kind,
          entityCode: ev.code,
          lines: ev.lines,
          colli: ev.colli,
          pallets: ev.pallets ?? null,
          byName: ev.by,
          device: ev.device,
          idemKey: ev.key,
          createdAt: now,
        })
        .returning({ id: storeTransferEvent.id });
      const merged = { ...cur, ...set };
      await tx
        .update(storeTransfer)
        .set({ ...set, status: statusOf(merged), updatedAt: now })
        .where(eq(storeTransfer.id, t.id));
      return { id: e.id, repeated: false };
    });
  } catch (err) {
    if (pgErrorCode(err) === PG_UNIQUE_VIOLATION) {
      const r = await repeated(db, ev.key, t.id);
      if (r) return r;
    }
    throw err;
  }
}

/**
 * The sending store confirms what it picked: every line, never more than asked; fewer needs a reason
 * (not on the shelf / broken). Boxes or pallets are required when anything was picked.
 */
export async function pickTransfer(db: Db, device: Device, id: number, raw: unknown, now = new Date()) {
  const code = device.entityCode;
  if (code == null) throw new BookingError("FORBIDDEN", "Questo scanner non è collegato a un negozio");
  const parsed = pickSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", "Scrivi chi ha preparato e quanti colli");
  const v = parsed.data;
  const again = await repeated(db, v.key, id);
  if (again) return again;
  const t = await load(db, id);
  if (t.fromCode !== code) throw new BookingError("FORBIDDEN", "Questo trasferimento parte da un altro negozio");
  if (t.state !== "open") throw new BookingError("CONFLICT", "Questo trasferimento è stato annullato o chiuso dall'ufficio");
  if (t.picked) throw new BookingError("CONFLICT", `Già preparato da ${t.pickedBy ?? "un altro scanner"}`);
  const got = new Map<number, { qty: number; reason: TransferPickLine["reason"] }>();
  for (const l of v.lines) {
    if (l.i >= t.lines.length) throw new BookingError("VALIDATION", "Riga non trovata");
    if (got.has(l.i)) throw new BookingError("VALIDATION", "Riga ripetuta");
    const ask = t.lines[l.i];
    if (l.qty > ask.qty) throw new BookingError("VALIDATION", `${ask.name || ask.ean}: ${l.qty} pezzi, ne servono solo ${ask.qty}. Rimetti a posto quelli in più`);
    if (l.qty < ask.qty && !l.reason) throw new BookingError("VALIDATION", `${ask.name || ask.ean}: ${l.qty} su ${ask.qty}, scegli il motivo`);
    got.set(l.i, { qty: l.qty, reason: l.qty < ask.qty ? (l.reason ?? null) : null });
  }
  if (got.size !== t.lines.length) throw new BookingError("VALIDATION", `Mancano ${t.lines.length - got.size} articoli da controllare`);
  const lines: TransferPickLine[] = t.lines.map((_, i) => ({ i, ...got.get(i)! }));
  const any = lines.some((l) => l.qty > 0);
  if (any && v.colli < 1 && v.pallets < 1) throw new BookingError("VALIDATION", "Quanti colli o bancali hai preparato?");
  const colli = any ? v.colli : 0;
  const pallets = any ? v.pallets : 0;
  return addEvent(
    db,
    t,
    { kind: "picked", code, lines, colli, pallets, by: v.by, device: device.name, key: v.key },
    { picked: lines, colli, pallets, pickedBy: v.by, pickedAt: now },
    now,
  );
}

/** The receiving store confirms what arrived. Lines not sent arrived as picked. */
export async function receiveTransfer(db: Db, device: Device, id: number, raw: unknown, now = new Date()) {
  const code = device.entityCode;
  if (code == null) throw new BookingError("FORBIDDEN", "Questo scanner non è collegato a un negozio");
  const parsed = receiveSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", "Scrivi chi ha ricevuto la merce");
  const v = parsed.data;
  const again = await repeated(db, v.key, id);
  if (again) return again;
  const t = await load(db, id);
  if (t.toCode !== code) throw new BookingError("FORBIDDEN", "Questo trasferimento va a un altro negozio");
  if (t.state !== "open") throw new BookingError("CONFLICT", "Questo trasferimento è stato annullato o chiuso dall'ufficio");
  if (!t.picked) throw new BookingError("CONFLICT", "Il negozio che lo manda non l'ha ancora preparato");
  if (t.received) throw new BookingError("CONFLICT", `Già ricevuto da ${t.receivedBy ?? "un altro scanner"}`);
  const counted = new Map<number, { got: number; damaged: number }>();
  for (const l of v.lines) {
    const p = t.picked[l.i];
    if (!p) throw new BookingError("VALIDATION", "Riga non trovata");
    const name = t.lines[l.i].name || t.lines[l.i].ean;
    if (l.got > overLimit(p.qty)) throw new BookingError("VALIDATION", `${name}: ${l.got} pezzi su ${p.qty} spediti, controlla il numero`);
    if (l.damaged > l.got) throw new BookingError("VALIDATION", `${name}: i rotti non possono essere più di quelli arrivati`);
    counted.set(l.i, { got: l.got, damaged: l.damaged });
  }
  const lines: TransferGotLine[] = t.picked.filter((p) => p.qty > 0 || counted.has(p.i)).map((p) => ({ i: p.i, ...(counted.get(p.i) ?? { got: p.qty, damaged: 0 }) }));
  return addEvent(
    db,
    t,
    { kind: "received", code, lines, colli: null, by: v.by, device: device.name, key: v.key },
    // made on a scanner: nobody else closes it, received = done
    { received: lines, receivedBy: v.by, receivedAt: now, ...(t.origin === "scanner" ? { state: "closed" as const } : {}) },
    now,
  );
}

/** For the office (and tests): one transfer by the program's id. */
export async function transferByExt(db: Db, extId: string) {
  const [t] = await db.select().from(storeTransfer).where(eq(storeTransfer.extId, extId)).orderBy(desc(storeTransfer.id));
  return t ? view(t) : null;
}

// ------------------------------------------------------------------ the store web app («Trasferimenti»)

/**
 * The store's transfers on the web: what it sends (to prepare on the scanner, or prepared and waiting for the DDT),
 * what comes to it, and the last RECENT_DAYS days. The DDT itself is made in the ERP from the downloaded list.
 */
export async function storeTransfers(db: Db, store: number, now = new Date()) {
  const since = new Date(now.getTime() - RECENT_DAYS * 86_400_000);
  const rows = await db
    .select()
    .from(storeTransfer)
    .where(
      and(
        or(eq(storeTransfer.fromCode, store), eq(storeTransfer.toCode, store)),
        or(eq(storeTransfer.state, "open"), gte(storeTransfer.updatedAt, since)),
      ),
    )
    .orderBy(asc(storeTransfer.due), asc(storeTransfer.id));
  const names = new Map((await db.select({ code: entity.code, name: entity.name }).from(entity)).map((e) => [e.code, e.name]));
  const open = (t: Row) => t.state === "open" && t.status !== "received";
  const card = (t: Row) => ({ ...view(t), fromName: names.get(t.fromCode) ?? `Negozio ${t.fromCode}`, toName: names.get(t.toCode) ?? `Negozio ${t.toCode}`, ddtRows: ddtRows(t).length });
  return {
    store,
    out: rows.filter((t) => t.fromCode === store && open(t)).map(card),
    in: rows.filter((t) => t.toCode === store && open(t)).map(card),
    done: rows
      .filter((t) => !open(t))
      .sort((a, b) => b.updatedAt.getTime() - a.updatedAt.getTime())
      .map(card),
  };
}

/** The columns of the ERP import (the same file the purchasing program exports: «导出 DDT»). */
export const DDT_HEAD = ["商品编号", "商品条码", "商品名称", "商家编号", "商家编码", "数量", "库存"];

/** The rows of the DDT: what was picked (not picked yet: what was asked), lines with 0 pieces left out. */
export function ddtRows(t: Pick<Row, "lines" | "picked">): (string | number)[][] {
  const out: (string | number)[][] = [];
  t.lines.forEach((l, i) => {
    const p = t.picked?.find((x) => x.i === i);
    const q = p ? p.qty : l.qty;
    if (q <= 0) return;
    const sup = (l.sup ?? "").trim();
    out.push([l.code, l.ean, " " + l.name.trim(), /^\d+$/.test(sup) ? Number(sup) : sup, l.supCode ?? "", q, l.stock ?? ""]);
  });
  return out;
}

/**
 * Lines without the supplier (a scanner transfer registered before the product table carried it): taken now from
 * the published product table, so the ERP import is complete. The stored transfer is not changed.
 */
async function withErpDetails<T extends Pick<Row, "lines" | "picked">>(db: Db, t: T): Promise<T> {
  const eans = t.lines.filter((l) => !(l.sup ?? "").trim() && l.ean).map((l) => normEan(l.ean));
  if (!eans.length) return t;
  const info = new Map((await db.select().from(productInfo).where(inArray(productInfo.ean, eans))).map((p) => [p.ean, p]));
  return {
    ...t,
    lines: t.lines.map((l) => {
      const p = (l.sup ?? "").trim() ? null : info.get(normEan(l.ean));
      return p ? { ...l, sup: p.supId ?? "", supCode: l.supCode || p.supCode || "", code: l.code || p.code || "" } : l;
    }),
  };
}

/**
 * The DDT list of one transfer, as the Excel file the ERP imports. Only the sending store (or the office)
 * downloads it, and only once the scanner said what was picked: before that the pieces are not known.
 */
export async function transferDdtFile(db: Db, store: number, id: number) {
  const t = await load(db, id);
  if (t.fromCode !== store) throw new BookingError("FORBIDDEN", "Questo trasferimento parte da un altro negozio");
  if (!t.picked) throw new BookingError("CONFLICT", "Prima va preparato con lo scanner: poi si sanno i pezzi del DDT");
  const names = new Map((await db.select({ code: entity.code, name: entity.name }).from(entity)).map((e) => [e.code, e.name]));
  const from = names.get(t.fromCode) ?? String(t.fromCode);
  const to = names.get(t.toCode) ?? String(t.toCode);
  const rows = ddtRows(await withErpDetails(db, t));
  if (!rows.length) throw new BookingError("CONFLICT", "Non è stato preparato nessun pezzo: niente da mettere nel DDT");
  const file = xlsx(`TR-${from}-${to}`, [DDT_HEAD, ...rows], { widths: [10, 16, 44, 10, 12, 8, 8], textCols: [0, 1, 4] });
  const safe = (s: string) => s.replace(/[^A-Za-z0-9.]+/g, "_");
  return { file, name: `DDT_${safe(from)}-${safe(to)}_${t.extId.replace(/[^A-Za-z0-9-]+/g, "")}.xlsx` };
}

// ------------------------------------------------------------------ «Nuovo trasferimento» (made on the store's scanner)

/** The stores a store can send to (the five shops; never itself, never the warehouse). */
export const SHOPS = [1, 2, 3, 4, 5];
export const MAX_DRAFT_LINES = 400;

const allocSchema = z.record(z.string().regex(/^[1-5]$/), z.number().int().min(0).max(MAX_LINE_QTY));
const draftLineSchema = z
  .object({
    ean: z.string().trim().max(20).default(""),
    code: z.string().trim().max(40).default(""),
    name: z.string().trim().max(200).default(""),
    dept: z.string().trim().max(80).default(""),
    alloc: allocSchema,
    by: who,
  })
  .refine((l) => l.ean || l.code, { message: "every line needs an EAN or a code" });

const lineKey = (l: { ean: string; code: string }) => (l.ean ? "e" + normEan(l.ean) : "c" + l.code);

/** The draft with this store's stock of each product (published product table; null = not published). */
export async function transferDraft(db: Db, device: Device) {
  const code = device.entityCode;
  if (code == null) throw new BookingError("FORBIDDEN", "Questo scanner non è collegato a un negozio");
  const [d] = await db.select().from(storeTransferDraft).where(eq(storeTransferDraft.entityCode, code));
  const lines = d?.lines ?? [];
  const eans = lines.map((l) => normEan(l.ean)).filter((e) => e);
  const stockOf = new Map<string, number>();
  if (eans.length) {
    for (const p of await db.select({ ean: productInfo.ean, stock: productInfo.stock }).from(productInfo).where(inArray(productInfo.ean, eans))) {
      const q = p.stock[String(code)];
      if (typeof q === "number") stockOf.set(p.ean, q);
    }
  }
  const editing = await reopenedOf(db, code);
  const last = editing.length ? [] : await lastRegistered(db, code);
  const sum = (ts: Row[]) => ({
    at: ts.reduce((a, t) => (t.createdAt > a ? t.createdAt : a), ts[0].createdAt).toISOString(),
    by: ts[0].pickedBy,
    stores: ts.map((t) => t.toCode).sort(),
    pieces: ts.reduce((n, t) => n + pickedPieces(t), 0),
  });
  return {
    store: code,
    lines: lines.map((l) => ({ ...l, stock: stockOf.get(normEan(l.ean)) ?? null })),
    updatedBy: d?.updatedBy ?? null,
    updatedAt: d?.updatedAt?.toISOString() ?? null,
    /** the registration put back in the draft by «Continua» (registering again updates those same transfers) */
    editing: editing.length ? sum(editing) : null,
    /** the last registration that can still be continued (not received, no DDT): «Continua» */
    last: last.length ? sum(last) : null,
  };
}

/** Put back in the draft by «Continua»: cancelled for the time being, note REOPENED. */
const REOPENED = "riaperto sullo scanner";
const groupOf = (extId: string) => extId.slice(0, -1); // APP-<store>-<key>-<receiving store, one digit>

async function reopenedOf(db: Db | Tx, code: number) {
  return db
    .select()
    .from(storeTransfer)
    .where(and(eq(storeTransfer.fromCode, code), eq(storeTransfer.origin, "scanner"), eq(storeTransfer.state, "cancelled"), eq(storeTransfer.note, REOPENED)));
}

/**
 * The store's last «Registra» that can still be changed: its transfers still waiting for the DDT (picked, not shipped
 * or received, no DDT known). Only the last one: an older list may already be in the ERP.
 */
async function lastRegistered(db: Db | Tx, code: number) {
  const all = await db
    .select()
    .from(storeTransfer)
    .where(and(eq(storeTransfer.fromCode, code), eq(storeTransfer.origin, "scanner")))
    .orderBy(desc(storeTransfer.createdAt), desc(storeTransfer.id))
    .limit(50);
  if (!all.length) return [];
  const g = groupOf(all[0].extId);
  const group = all.filter((t) => groupOf(t.extId) === g);
  // a store already got its goods (or the DDT is known): the list is in the ERP, nothing of it can change
  if (group.some((t) => t.state === "closed" || t.received || t.ddt || (t.state === "open" && t.status !== "picked"))) return [];
  return group.filter((t) => t.state === "open");
}

/**
 * One product of the draft: its pieces for each store (replaces the product's line; all zero = removed).
 * Line by line, so two scanners of the same store working on different products never overwrite each other.
 */
export async function setDraftLine(db: Db, device: Device, raw: unknown, now = new Date()) {
  const code = device.entityCode;
  if (code == null) throw new BookingError("FORBIDDEN", "Questo scanner non è collegato a un negozio");
  const parsed = draftLineSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", "Articolo o quantità non validi");
  const l = parsed.data;
  if ((l.alloc[String(code)] ?? 0) > 0) throw new BookingError("VALIDATION", "Non si può trasferire allo stesso negozio");
  const alloc = Object.fromEntries(Object.entries(l.alloc).filter(([s, n]) => n > 0 && s !== String(code)));
  return db.transaction(async (tx) => {
    await tx.insert(storeTransferDraft).values({ entityCode: code, lines: [], updatedAt: now }).onConflictDoNothing();
    const [d] = await tx.select().from(storeTransferDraft).where(eq(storeTransferDraft.entityCode, code)).for("update");
    const k = lineKey(l);
    const line: TransferDraftLine = { ean: l.ean, code: l.code, name: l.name, dept: l.dept, alloc, by: l.by };
    const at = d.lines.findIndex((x) => lineKey(x) === k);
    const empty = !Object.keys(alloc).length;
    // a correction keeps the product's place in the list
    const lines = at < 0 ? (empty ? d.lines : [...d.lines, line]) : empty ? d.lines.filter((_, i) => i !== at) : d.lines.map((x, i) => (i === at ? line : x));
    if (lines.length > MAX_DRAFT_LINES) throw new BookingError("VALIDATION", `Al massimo ${MAX_DRAFT_LINES} articoli in un trasferimento`);
    await tx.update(storeTransferDraft).set({ lines, updatedBy: l.by, updatedAt: now }).where(eq(storeTransferDraft.entityCode, code));
    return { lines: lines.length };
  });
}

/** Throws the draft away. A draft from «Continua»: its transfers go back as they were registered. */
export async function clearDraft(db: Db, device: Device, now = new Date()) {
  const code = device.entityCode;
  if (code == null) throw new BookingError("FORBIDDEN", "Questo scanner non è collegato a un negozio");
  return db.transaction(async (tx) => {
    await tx.delete(storeTransferDraft).where(eq(storeTransferDraft.entityCode, code));
    const back = await reopenedOf(tx, code);
    for (const t of back) {
      await tx.update(storeTransfer).set({ state: "open", status: "picked", note: null, updatedAt: now }).where(eq(storeTransfer.id, t.id));
      await tx.insert(storeTransferEvent).values({
        transferId: t.id, kind: "picked", entityCode: code, lines: t.picked ?? [], colli: t.colli, pallets: t.pallets,
        byName: t.pickedBy ?? "", device: device.name, idemKey: `back-${t.id}-${randomUUID()}`, createdAt: now,
      });
    }
    return { ok: true, restored: back.length };
  });
}

const reopenSchema = z.object({ by: who });

/**
 * «Continua»: the store's last registration goes back into the draft (added to what the draft already has), so the
 * store goes on scanning and changing pieces; «Registra» then rewrites the same transfers (same numbers). Meanwhile
 * they are cancelled (note REOPENED), off the lists to ship, and the program is told (one more event).
 */
export async function reopenLast(db: Db, device: Device, raw: unknown, now = new Date()) {
  const code = device.entityCode;
  if (code == null) throw new BookingError("FORBIDDEN", "Questo scanner non è collegato a un negozio");
  const parsed = reopenSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", "Scrivi chi continua il trasferimento");
  return db.transaction(async (tx) => {
    await tx.insert(storeTransferDraft).values({ entityCode: code, lines: [], updatedAt: now }).onConflictDoNothing();
    const [d] = await tx.select().from(storeTransferDraft).where(eq(storeTransferDraft.entityCode, code)).for("update");
    if ((await reopenedOf(tx, code)).length) throw new BookingError("CONFLICT", "Un trasferimento è già nella bozza: registralo prima");
    const group = await lastRegistered(tx, code);
    if (!group.length) throw new BookingError("CONFLICT", "Nessun trasferimento da continuare (già spedito, ricevuto o con il DDT)");
    const lines = d.lines.map((l) => ({ ...l, alloc: { ...l.alloc } }));
    for (const t of group) {
      t.lines.forEach((l, i) => {
        const q = t.picked?.find((p) => p.i === i)?.qty ?? l.qty;
        if (q <= 0) return;
        const k = lineKey(l);
        let x = lines.find((y) => lineKey(y) === k);
        if (!x) {
          x = { ean: l.ean, code: l.code, name: l.name, dept: l.dept, alloc: {}, by: t.pickedBy ?? undefined };
          lines.push(x);
        }
        x.alloc[String(t.toCode)] = (x.alloc[String(t.toCode)] ?? 0) + q;
      });
      await tx.update(storeTransfer).set({ state: "cancelled", status: "cancelled", note: REOPENED, updatedAt: now }).where(eq(storeTransfer.id, t.id));
      await tx.insert(storeTransferEvent).values({
        // no event kind of its own: the program reads the transfer as it is now (cancelled while in the draft)
        transferId: t.id, kind: "picked", entityCode: code, lines: t.picked ?? [], colli: t.colli, pallets: t.pallets, byName: parsed.data.by, device: device.name,
        idemKey: `reopen-${t.id}-${randomUUID()}`, createdAt: now,
      });
    }
    if (lines.length > MAX_DRAFT_LINES) throw new BookingError("VALIDATION", `Al massimo ${MAX_DRAFT_LINES} articoli in un trasferimento`);
    await tx.update(storeTransferDraft).set({ lines, updatedBy: parsed.data.by, updatedAt: now }).where(eq(storeTransferDraft.entityCode, code));
    return { transfers: group.length, lines: lines.length };
  });
}

const submitSchema = z.object({ key, by: who });

/**
 * «Registra»: one transfer per receiving store, already picked by `by` (the store scanned and set the goods
 * aside), with the products' ERP details for the DDT list; the draft is emptied in the same transaction.
 * Retried with the same key (bad Wi-Fi): the transfers written the first time.
 */
export async function submitDraft(db: Db, device: Device, raw: unknown, now = new Date()) {
  const code = device.entityCode;
  if (code == null) throw new BookingError("FORBIDDEN", "Questo scanner non è collegato a un negozio");
  const parsed = submitSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", "Scrivi chi ha preparato la merce");
  const v = parsed.data;
  const k = v.key.replace(/[^A-Za-z0-9]+/g, "").slice(0, 40);
  let prefix = `APP-${code}-${k}-`;
  const again = await db.select({ id: storeTransfer.id, to: storeTransfer.toCode }).from(storeTransfer).where(sql`${storeTransfer.extId} like ${prefix + "%"}`);
  if (again.length) return { transfers: again.map((t) => ({ id: t.id, to: t.to })), repeated: true };
  const rewritten = await db
    .select({ id: storeTransfer.id, to: storeTransfer.toCode })
    .from(storeTransferEvent)
    .innerJoin(storeTransfer, eq(storeTransfer.id, storeTransferEvent.transferId))
    .where(sql`${storeTransferEvent.idemKey} like ${"scanner-%-" + k}`);
  if (rewritten.length) return { transfers: rewritten.map((t) => ({ id: t.id, to: t.to })), repeated: true };
  return db.transaction(async (tx) => {
    const [d] = await tx.select().from(storeTransferDraft).where(eq(storeTransferDraft.entityCode, code)).for("update");
    // after «Continua»: the same transfers are rewritten (same numbers), a new receiving store joins the same group
    const reopened = await reopenedOf(tx, code);
    if (reopened.length) prefix = groupOf(reopened[0].extId);
    const sameGroup = new Map(
      (reopened.length
        ? await tx.select().from(storeTransfer).where(sql`${storeTransfer.extId} like ${prefix + "%"}`)
        : []
      ).map((t) => [t.toCode, t]),
    );
    const lines = d?.lines ?? [];
    if (!lines.length) throw new BookingError("VALIDATION", "Il trasferimento è vuoto: scansiona almeno un articolo");
    const eans = lines.map((l) => normEan(l.ean)).filter((e) => e);
    const info = new Map(
      (eans.length ? await tx.select().from(productInfo).where(inArray(productInfo.ean, eans)) : []).map((p) => [p.ean, p]),
    );
    const out: { id: number; to: number }[] = [];
    for (const to of SHOPS) {
      if (to === code) continue;
      const rows: TransferLine[] = [];
      for (const l of lines) {
        const q = l.alloc[String(to)] ?? 0;
        if (q <= 0) continue;
        const p = info.get(normEan(l.ean));
        const st = p?.stock[String(code)];
        rows.push({
          ean: l.ean,
          code: l.code || p?.code || "",
          name: l.name || p?.name || "",
          dept: l.dept || p?.dept || "",
          qty: q,
          sup: p?.supId ?? "",
          supCode: p?.supCode ?? "",
          stock: typeof st === "number" ? Math.round(st) : null,
        });
      }
      if (!rows.length) continue;
      if (rows.length > MAX_LINES) throw new BookingError("VALIDATION", `Troppi articoli per un negozio (max ${MAX_LINES})`);
      const picked: TransferPickLine[] = rows.map((r, i) => ({ i, qty: r.qty, reason: null }));
      const was = sameGroup.get(to);
      if (was) {
        if (was.state === "open") throw new BookingError("CONFLICT", `Il trasferimento per il negozio ${to} è già partito: registra un trasferimento nuovo`);
        await tx
          .update(storeTransfer)
          .set({ lines: rows, state: "open", status: "picked", picked, pickedBy: v.by, pickedAt: now, note: null, colli: null, pallets: null, publishedAt: now, updatedAt: now })
          .where(eq(storeTransfer.id, was.id));
        await tx.insert(storeTransferEvent).values({
          transferId: was.id, kind: "picked", entityCode: code, lines: picked, byName: v.by, device: device.name,
          idemKey: `scanner-${was.id}-${k}`, createdAt: now,
        });
        out.push({ id: was.id, to });
        continue;
      }
      const [t] = await tx
        .insert(storeTransfer)
        .values({
          extId: prefix + to,
          fromCode: code,
          toCode: to,
          lines: rows,
          state: "open",
          status: "picked",
          picked,
          pickedBy: v.by,
          pickedAt: now,
          origin: "scanner",
          createdBy: `${v.by} · ${device.name}`.slice(0, 80),
          publishedAt: now,
          createdAt: now,
          updatedAt: now,
        })
        .returning({ id: storeTransfer.id });
      out.push({ id: t.id, to });
    }
    if (!out.length) throw new BookingError("VALIDATION", "Nessun pezzo da trasferire");
    // a store that gets nothing any more: its transfer stays cancelled
    for (const t of reopened) if (!out.some((o) => o.id === t.id)) await tx.update(storeTransfer).set({ note: null, updatedAt: now }).where(eq(storeTransfer.id, t.id));
    await tx.delete(storeTransferDraft).where(eq(storeTransferDraft.entityCode, code));
    return { transfers: out, repeated: false };
  });
}
