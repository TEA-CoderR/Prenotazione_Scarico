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
import { productByEan } from "@/lib/products";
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
 * The DDT ends a transfer (2026-12-18: the stores never tapped «Ricevi», transfers stayed «in viaggio» for
 * days although the ERP moves the stock to the receiving store the day the DDT is made). The receiving store
 * no longer has to receive: for REPORT_DAYS after the DDT it can still report what is missing or broken
 * («Segnala differenza» = the same receive event), then the transfer is closed — the program's by leaving the
 * snapshot, the scanner-made ones here when the program publishes.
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
export const MERGE_MAX = 12;
/** Days after the DDT the receiving store can still report a difference (the program's transfer_flow.REPORT_DAYS). */
export const REPORT_DAYS = 7;
/** Is the DDT of `t` older than REPORT_DAYS (no more reports)? */
export function reportOver(t: { ddt: string | null; ddtOn: string | null }, now = new Date()) {
  if (!t.ddt || !t.ddtOn) return false;
  const on = Date.parse(`${t.ddtOn}T00:00:00Z`);
  return Number.isFinite(on) && now.getTime() - on > (REPORT_DAYS + 1) * 86_400_000;
}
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
  /**
   * The DDT the program found in the ERP for transfers made on a scanner (2026-12-15: they are not in `transfers`,
   * the platform owns them; without this the store's web page kept showing «fare il DDT» after the DDT was made).
   */
  scannerDdts: z
    .array(z.object({ extId: z.string().min(1).max(80), ddt: z.string().trim().min(1).max(40), ddtOn: ymd.nullable().default(null) }))
    .max(MAX_TRANSFERS)
    .default([]),
  /** Transfers made on a scanner that the office cancelled in the program (2026-12-24): cancelled here too. */
  scannerCancelled: z.array(z.string().min(1).max(80)).max(MAX_TRANSFERS).default([]),
});

/**
 * The open transfers, as a whole. New ones are written; for known ones the program's DDT, due date, note and
 * state are taken; the lines only while nothing was picked yet (the store is working on them).
 * A transfer with store events after `seen` is never closed or cancelled in this round: the program has not
 * read them yet. Open transfers missing from the snapshot are closed (received) or cancelled (not received).
 * Transfers made on a scanner come back only once the program has their DDT: only the DDT (and state) is taken.
 */
export async function publishTransfers(db: Db, raw: unknown, now = new Date()) {
  const parsed = snapshotSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", z.prettifyError(parsed.error));
  const { seen, transfers, allowEmpty, scannerDdts, scannerCancelled } = parsed.data;
  const officeCancelled = new Set(scannerCancelled);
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
      // made on a scanner: the program only sends it back with its DDT (2026-12-15); the store's name and date stay
      const scanner = old.origin === "scanner";
      const next = {
        due: scanner ? old.due : t.due,
        note: scanner ? old.note : t.note,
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
    // the DDT of the scanner's transfers: only the DDT, the rest stays as the store registered it
    let ddts = 0;
    const byExt = new Map(open.filter((o) => o.origin === "scanner").map((o) => [o.extId, o]));
    for (const d of scannerDdts) {
      const o = byExt.get(d.extId);
      if (!o || (o.ddt === d.ddt && o.ddtOn === d.ddtOn)) continue;
      await tx
        .update(storeTransfer)
        .set({ ddt: d.ddt, ddtOn: d.ddtOn, status: statusOf({ ...o, ddt: d.ddt }), updatedAt: now })
        .where(eq(storeTransfer.id, o.id));
      ddts++;
    }
    let closed = 0;
    for (const o of open) {
      if (fresh.has(o.id)) continue;
      if (o.origin === "scanner") {
        // made on a scanner: not the program's; done once the DDT is older than REPORT_DAYS (nothing reported)
        const ddt = scannerDdts.find((d) => d.extId === o.extId);
        const cur = ddt ? { ddt: ddt.ddt, ddtOn: ddt.ddtOn } : o;
        if (officeCancelled.has(o.extId) && !cur.ddt && !o.received) {
          await tx.update(storeTransfer).set({ state: "cancelled", status: "cancelled", changedAt: now, updatedAt: now }).where(eq(storeTransfer.id, o.id));
          closed++;
          continue;
        }
        if (!reportOver(cur, now)) continue;
        await tx.update(storeTransfer).set({ state: "closed", status: "closed", updatedAt: now }).where(eq(storeTransfer.id, o.id));
        closed++;
        continue;
      }
      if (ids.has(o.extId)) continue;
      // left the snapshot: with a DDT (or received) it is done, else the office cancelled it
      const state: TransferState = o.received || o.ddt ? "closed" : "cancelled";
      await tx.update(storeTransfer).set({ state, status: state, updatedAt: now }).where(eq(storeTransfer.id, o.id));
      closed++;
    }
    return { written, closed, ddts };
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
  /** the store changed it on the scanner after the list for ITO was downloaded: download it again */
  listedAt: t.listedAt?.toISOString() ?? null,
  changedAt: t.changedAt?.toISOString() ?? null,
  stale: !!(t.listedAt && t.changedAt && t.changedAt > t.listedAt && t.state === "open"),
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
    // coming, DDT not made yet (with the DDT it has arrived: nothing to do, 2026-12-18)
    toReceive: rows.filter((r) => r.to === code && r.status === "picked" && (r.picked ?? []).some((l) => l.qty > 0)).length,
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
  if (t.state !== "open") {
    throw new BookingError(
      "CONFLICT",
      t.state === "closed" && t.ddt
        ? `Sono passati più di ${REPORT_DAYS} giorni dal DDT: segnala la differenza all'ufficio acquisti`
        : "Questo trasferimento è stato annullato o chiuso dall'ufficio",
    );
  }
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
  const editing = new Map(
    (await db.select({ edits: storeTransferDraft.edits, owner: storeTransferDraft.owner }).from(storeTransferDraft)
      .where(and(eq(storeTransferDraft.entityCode, store), sql`${storeTransferDraft.edits} is not null`, sql`${storeTransferDraft.deletedAt} is null`)))
      .map((d) => [d.edits!, d.owner]),
  );
  const card = (t: Row) => ({
    ...view(t),
    fromName: names.get(t.fromCode) ?? `Negozio ${t.fromCode}`,
    toName: names.get(t.toCode) ?? `Negozio ${t.toCode}`,
    ddtRows: ddtRows(t).length,
    /** someone is changing it on the scanner («Modifica»): valid as it is until «Aggiorna» */
    editingBy: t.origin === "scanner" && t.state === "open" ? (editing.get(groupOf(t.extId)) ?? null) : null,
    /** the transfers registered together on the scanner have the same group */
    group: t.origin === "scanner" ? groupOf(t.extId) : null,
    /** «Annulla» on the web: made on a scanner of this store, no DDT yet (the program's own: the office cancels them) */
    canCancel: t.fromCode === store && cancellable(t),
  });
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

const cancellable = (t: Row) => t.origin === "scanner" && t.state === "open" && !t.ddt && !t.received;
const cancelSchema = z.object({ ids: z.array(z.number().int().positive()).min(1).max(MERGE_MAX) });

/**
 * «Annulla» on the web (2026-12-24): transfers registered by mistake on a scanner of this store, before the DDT.
 * All or none. The program hears it as one more «picked» event with the transfer now cancelled (like «Modifica»
 * taking a store out). Already cancelled ones are skipped (double click). Refused while someone is changing the
 * registration on a scanner: their «Aggiorna» would bring it back.
 */
export async function cancelTransfers(db: Db, store: number, raw: unknown, by: string, now = new Date()) {
  const parsed = cancelSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", "Scegli i trasferimenti da annullare");
  const ids = [...new Set(parsed.data.ids)];
  return db.transaction(async (tx) => {
    const rows = await tx.select().from(storeTransfer).where(inArray(storeTransfer.id, ids)).orderBy(asc(storeTransfer.id)).for("update");
    if (rows.length !== ids.length || rows.some((t) => t.fromCode !== store)) throw new BookingError("NOT_FOUND", "Trasferimento non trovato");
    const todo = rows.filter((t) => t.state !== "cancelled");
    for (const t of todo) {
      if (t.origin !== "scanner") throw new BookingError("CONFLICT", "Questo trasferimento è dell'ufficio acquisti: lo annulla l'ufficio");
      if (!cancellable(t)) throw new BookingError("CONFLICT", `${placeName(t.toCode)} ha già il DDT o la merce: non si può più annullare`);
    }
    for (const g of new Set(todo.map((t) => groupOf(t.extId)))) {
      await tx.execute(sql`select pg_advisory_xact_lock(hashtext(${"edit:" + g}))`);
      const [busy] = await tx.select({ owner: storeTransferDraft.owner }).from(storeTransferDraft)
        .where(and(eq(storeTransferDraft.edits, g), sql`${storeTransferDraft.deletedAt} is null`));
      if (busy) throw new BookingError("CONFLICT", `${busy.owner || "Qualcuno"} lo sta modificando sullo scanner: prima tocca «Aggiorna» o «Lascia perdere la modifica»`);
    }
    for (const t of todo) {
      await tx.update(storeTransfer).set({ state: "cancelled", status: "cancelled", changedAt: now, updatedAt: now }).where(eq(storeTransfer.id, t.id));
      await tx.insert(storeTransferEvent).values({
        transferId: t.id, kind: "picked", entityCode: store, lines: t.picked ?? [], byName: by.slice(0, 60), device: "web", idemKey: `web-cancel-${t.id}-${now.getTime()}`, createdAt: now,
      });
    }
    return { cancelled: todo.map((t) => t.id) };
  });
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
 * The barcode written in the DDT list is the product's main barcode in the ERP (the one the product table is
 * published with): ITO imports a line only by its main barcode, a product's other barcodes are skipped and the
 * pieces have to be typed by hand (2026-12-18 user). mainOf = product code → the barcodes the product table has for
 * it; the line's own barcode is kept when it is one of them, or when the code is not in the table.
 */
export function withMainEans<T extends Pick<Row, "lines">>(t: T, mainOf: Map<string, string[]>): T {
  return {
    ...t,
    lines: t.lines.map((l) => {
      const mains = (l.code && mainOf.get(l.code)) || [];
      return mains.length && !mains.some((m) => normEan(m) === normEan(l.ean)) ? { ...l, ean: mains[0] } : l;
    }),
  };
}

/**
 * Lines without the supplier (a scanner transfer registered before the product table carried it): taken now from
 * the published product table, so the ERP import is complete; every barcode becomes the main one (withMainEans).
 * The stored transfer is not changed.
 */
async function withErpDetails<T extends Pick<Row, "lines" | "picked">>(db: Db, t: T): Promise<T> {
  const eans = t.lines.filter((l) => !(l.sup ?? "").trim() && l.ean).map((l) => normEan(l.ean));
  const info = new Map(
    (eans.length ? await db.select().from(productInfo).where(inArray(productInfo.ean, eans)) : []).map((p) => [p.ean, p]),
  );
  const filled = {
    ...t,
    lines: t.lines.map((l) => {
      const p = (l.sup ?? "").trim() ? null : info.get(normEan(l.ean));
      return p ? { ...l, sup: p.supId ?? "", supCode: l.supCode || p.supCode || "", code: l.code || p.code || "" } : l;
    }),
  };
  const codes = [...new Set(filled.lines.map((l) => l.code).filter((c) => c))];
  const mainOf = new Map<string, string[]>();
  for (let k = 0; k < codes.length; k += 1000) {
    const rows = await db
      .select({ ean: productInfo.ean, code: productInfo.code })
      .from(productInfo)
      .where(inArray(productInfo.code, codes.slice(k, k + 1000)));
    for (const p of rows) if (p.code) mainOf.set(p.code, [...(mainOf.get(p.code) ?? []), p.ean]);
  }
  return withMainEans(filled, mainOf);
}

/**
 * The DDT list of one transfer, as the Excel file the ERP imports. Only the sending store (or the office)
 * downloads it, and only once the scanner said what was picked: before that the pieces are not known.
 */
export async function transferDdtFile(db: Db, store: number, id: number, now = new Date()) {
  const t = await load(db, id);
  if (t.fromCode !== store) throw new BookingError("FORBIDDEN", "Questo trasferimento parte da un altro negozio");
  if (!t.picked) throw new BookingError("CONFLICT", "Prima va preparato con lo scanner: poi si sanno i pezzi del DDT");
  const names = new Map((await db.select({ code: entity.code, name: entity.name }).from(entity)).map((e) => [e.code, e.name]));
  const from = names.get(t.fromCode) ?? String(t.fromCode);
  const to = names.get(t.toCode) ?? String(t.toCode);
  const rows = ddtRows(await withErpDetails(db, t));
  if (!rows.length) throw new BookingError("CONFLICT", "Non è stato preparato nessun pezzo: niente da mettere nel DDT");
  const file = xlsx(`TR-${from}-${to}`, [DDT_HEAD, ...rows], { widths: [10, 16, 44, 10, 12, 8, 8], textCols: [0, 1, 4] });
  // remembered: a change on the scanner after this («Aggiorna») shows «download it again»
  await db.update(storeTransfer).set({ listedAt: now }).where(eq(storeTransfer.id, t.id));
  const safe = (s: string) => s.replace(/[^A-Za-z0-9.]+/g, "_");
  return { file, name: `DDT_${safe(from)}-${safe(to)}_${t.extId.replace(/[^A-Za-z0-9-]+/g, "")}.xlsx` };
}

/**
 * At most this many lists in one merged file (2026-12-17): the purchasing program recognises a DDT made from several
 * transfers of the same route by trying their combinations, up to 12 (transfer_flow.GROUP_MAX).
 */

/**
 * Several DDT lists as one (2026-12-17 user: «choose some or all of a store's lists and merge them into one, to import
 * into ITO together»). The same product (code, else barcode) in several lists becomes one row with the pieces added up;
 * the rows stay in the order they first appear; the other columns are taken from the first list that has them.
 */
export function mergeDdtRows(lists: (string | number)[][][]): (string | number)[][] {
  const out: (string | number)[][] = [];
  const at = new Map<string, number>();
  for (const rows of lists) {
    for (const r of rows) {
      const key = String(r[0] || "").trim() ? `c:${String(r[0]).trim()}` : `e:${normEan(String(r[1] ?? ""))}`;
      const k = at.get(key);
      if (k === undefined) {
        at.set(key, out.length);
        out.push([...r]);
        continue;
      }
      const o = out[k];
      o[5] = Number(o[5]) + Number(r[5]);
      for (const c of [3, 4, 6]) if (o[c] === "" && r[c] !== "") o[c] = r[c];
    }
  }
  return out;
}

/**
 * The DDT lists of some transfers of the same store, merged into one Excel for the ERP (one DDT). They must all leave
 * from this store towards one store (a DDT goes to one place) and be prepared on the scanner. All are marked as
 * downloaded, so a later change on the scanner shows «download it again» on each.
 */
export async function transfersDdtFile(db: Db, store: number, ids: number[], now = new Date()) {
  const uniq = [...new Set(ids)];
  if (!uniq.length) throw new BookingError("VALIDATION", "Scegli almeno una lista");
  if (uniq.length > MERGE_MAX) throw new BookingError("VALIDATION", `Al massimo ${MERGE_MAX} liste insieme`);
  const ts = await db.select().from(storeTransfer).where(inArray(storeTransfer.id, uniq));
  if (ts.length !== uniq.length) throw new BookingError("NOT_FOUND", "Trasferimento non trovato");
  if (ts.some((t) => t.fromCode !== store)) throw new BookingError("FORBIDDEN", "Questo trasferimento parte da un altro negozio");
  if (new Set(ts.map((t) => t.toCode)).size > 1)
    throw new BookingError("CONFLICT", "Un DDT va a un solo negozio: scegli liste per lo stesso negozio");
  if (ts.some((t) => !t.picked)) throw new BookingError("CONFLICT", "Prima va preparato con lo scanner: poi si sanno i pezzi del DDT");
  ts.sort((a, b) => uniq.indexOf(a.id) - uniq.indexOf(b.id));
  const rows = mergeDdtRows(await Promise.all(ts.map(async (t) => ddtRows(await withErpDetails(db, t)))));
  if (!rows.length) throw new BookingError("CONFLICT", "Non è stato preparato nessun pezzo: niente da mettere nel DDT");
  const names = new Map((await db.select({ code: entity.code, name: entity.name }).from(entity)).map((e) => [e.code, e.name]));
  const from = names.get(store) ?? String(store);
  const to = names.get(ts[0].toCode) ?? String(ts[0].toCode);
  const file = xlsx(`TR-${from}-${to}`, [DDT_HEAD, ...rows], { widths: [10, 16, 44, 10, 12, 8, 8], textCols: [0, 1, 4] });
  await db.update(storeTransfer).set({ listedAt: now }).where(inArray(storeTransfer.id, uniq));
  const safe = (s: string) => s.replace(/[^A-Za-z0-9.]+/g, "_");
  const tail = ts.length === 1 ? ts[0].extId.replace(/[^A-Za-z0-9-]+/g, "") : `${ts.length}liste_${now.toISOString().slice(0, 10).replace(/-/g, "")}`;
  return { file, name: `DDT_${safe(from)}-${safe(to)}_${tail}.xlsx`, lists: ts.length, rows: rows.length };
}

// ------------------------------------------------------------------ «Nuovo trasferimento» (made on the store's scanner)

/** The BMS warehouse. */
const BMS = 0;
/**
 * Where a store can send to (never itself): the five shops and, last, the BMS warehouse to keep the goods there
 * (2026-12-27, the office: «sometimes it is not for another store but goes to BMS to be stored»).
 */
export const TARGETS = [1, 2, 3, 4, 5, BMS];
const placeName = (code: number) => (code === BMS ? "Il BMS" : `Il negozio ${code}`);
export const MAX_DRAFT_LINES = 400;
/** Thrown-away drafts can be restored for so many days. */
export const DRAFT_KEEP_DAYS = 7;
/** «I miei trasferimenti»: the registrations of the last so many days. */
export const MADE_DAYS = 30;

/** A scanner (its id: whose draft it is). Without id (tests, old callers) it is never the owner of a draft. */
type ScannerDevice = Device & { id?: number };
type DraftRow = typeof storeTransferDraft.$inferSelect;

const allocSchema = z.record(z.string().regex(/^[0-5]$/), z.number().int().min(0).max(MAX_LINE_QTY));
const draftId = z.coerce.number().int().positive();
const draftLineSchema = z
  .object({
    draft: draftId.optional(),
    ean: z.string().trim().max(20).default(""),
    code: z.string().trim().max(40).default(""),
    name: z.string().trim().max(200).default(""),
    dept: z.string().trim().max(80).default(""),
    alloc: allocSchema,
    by: who,
    /** when the scanner made the change (ms): a change sent again later (no Wi-Fi) never overwrites a newer one */
    at: z.number().int().positive().optional(),
  })
  .refine((l) => l.ean || l.code, { message: "every line needs an EAN or a code" });

const lineKey = (l: { ean: string; code: string }) => (l.ean ? "e" + normEan(l.ean) : "c" + l.code);
const groupOf = (extId: string) => extId.slice(0, -1); // APP-<store>-<key>-<receiving store, one digit>
const storeOf = (device: Device) => {
  if (device.entityCode == null) throw new BookingError("FORBIDDEN", "Questo scanner non è collegato a un negozio");
  return device.entityCode;
};
const owns = (d: DraftRow, device: ScannerDevice) => device.id != null && d.deviceId === device.id;
const canUse = (d: DraftRow, device: ScannerDevice) => owns(d, device) || (device.id != null && d.members.includes(device.id));

/**
 * The draft a call works on: `id` given → that one (this store's, not thrown away; another scanner's only after
 * «Lavora insieme»). No id (scanners before 2026-12-13): this scanner's newest draft, else the store's draft of
 * before (no owner yet). null = none yet.
 */
async function draftFor(db: Db | Tx, device: ScannerDevice, id?: number, lock = false): Promise<DraftRow | null> {
  const code = storeOf(device);
  const base = db.select().from(storeTransferDraft);
  if (id != null) {
    const q = base.where(and(eq(storeTransferDraft.id, id), eq(storeTransferDraft.entityCode, code), sql`${storeTransferDraft.deletedAt} is null`));
    const [d] = lock ? await q.for("update") : await q;
    if (!d) throw new BookingError("NOT_FOUND", "Questo trasferimento non c'è più (registrato o buttato via)");
    if (d.deviceId != null && !canUse(d, device)) {
      throw new BookingError("FORBIDDEN", `È il trasferimento di ${d.owner || "un altro scanner"}: tocca «Lavora insieme» per aggiungere articoli`);
    }
    return d;
  }
  const mine = device.id != null
    ? await db.select().from(storeTransferDraft)
        .where(and(eq(storeTransferDraft.entityCode, code), eq(storeTransferDraft.deviceId, device.id), sql`${storeTransferDraft.deletedAt} is null`))
        .orderBy(desc(storeTransferDraft.updatedAt)).limit(1)
    : [];
  if (mine[0]) return lock ? (await draftFor(db, device, mine[0].id, true)) : mine[0];
  const [legacy] = await db.select().from(storeTransferDraft)
    .where(and(eq(storeTransferDraft.entityCode, code), sql`${storeTransferDraft.deviceId} is null`, sql`${storeTransferDraft.deletedAt} is null`))
    .orderBy(desc(storeTransferDraft.updatedAt)).limit(1);
  if (!legacy) return null;
  return lock ? (await draftFor(db, device, legacy.id, true)) : legacy;
}

/** The registration (its transfers) a draft changes, or that «Modifica» opens. */
async function groupRows(db: Db | Tx, code: number, prefix: string) {
  return db.select().from(storeTransfer)
    .where(and(eq(storeTransfer.fromCode, code), eq(storeTransfer.origin, "scanner"), sql`${storeTransfer.extId} like ${prefix + "_"}`))
    .orderBy(asc(storeTransfer.toCode));
}

/** Why a registration can no longer be changed (a store got the goods, the DDT is known), or null. */
function lockedWhy(group: Row[]): string | null {
  const live = group.filter((t) => t.state !== "cancelled");
  if (!live.length) return "Questo trasferimento è annullato";
  const done = live.find((t) => t.received || t.state === "closed" || t.status === "received" || t.status === "shipped" || t.ddt);
  if (done) return `${placeName(done.toCode)} ha già il DDT o la merce: fai un trasferimento nuovo`;
  return null;
}

/** Where a registration is, store by store («I miei trasferimenti»). */
function stepOf(t: Row): "ddt" | "shipped" | "received" | "cancelled" {
  if (t.state === "cancelled") return "cancelled";
  if (t.received || t.state === "closed" || t.status === "received" || t.status === "closed") return "received";
  if (t.status === "shipped" || t.ddt) return "shipped";
  return "ddt";
}

const draftSummary = (d: DraftRow, device: ScannerDevice) => ({
  id: d.id,
  name: d.name,
  owner: d.owner,
  mine: owns(d, device),
  joined: !owns(d, device) && canUse(d, device),
  /** made before 2026-12-13: nobody's yet, the first scanner opening it takes it */
  free: d.deviceId == null,
  edits: d.edits,
  articles: d.lines.length,
  pieces: d.lines.reduce((n, l) => n + Object.values(l.alloc).reduce((a, b) => a + b, 0), 0),
  stores: TARGETS.filter((s) => d.lines.some((l) => (l.alloc[String(s)] ?? 0) > 0)),
  updatedBy: d.updatedBy,
  updatedAt: d.updatedAt.toISOString(),
  deletedAt: d.deletedAt?.toISOString() ?? null,
});

/**
 * «I miei trasferimenti» of the store: drafts being made (every scanner's, mine first), the registrations of the
 * last MADE_DAYS days with where each store's transfer is, and my drafts thrown away in the last DRAFT_KEEP_DAYS.
 */
export async function madeTransfers(db: Db, device: ScannerDevice, now = new Date()) {
  const code = storeOf(device);
  const drafts = await db.select().from(storeTransferDraft).where(eq(storeTransferDraft.entityCode, code)).orderBy(desc(storeTransferDraft.updatedAt));
  const live = drafts.filter((d) => !d.deletedAt);
  const keep = new Date(now.getTime() - DRAFT_KEEP_DAYS * 86_400_000);
  const since = new Date(now.getTime() - MADE_DAYS * 86_400_000);
  const rows = await db.select().from(storeTransfer)
    .where(and(eq(storeTransfer.fromCode, code), eq(storeTransfer.origin, "scanner"), or(eq(storeTransfer.state, "open"), gte(storeTransfer.createdAt, since))))
    .orderBy(desc(storeTransfer.createdAt), asc(storeTransfer.toCode));
  const groups = new Map<string, Row[]>();
  for (const t of rows) {
    const g = groupOf(t.extId);
    groups.set(g, [...(groups.get(g) ?? []), t]);
  }
  return {
    store: code,
    drafts: live.sort((a, b) => Number(owns(b, device)) - Number(owns(a, device))).map((d) => draftSummary(d, device)),
    made: [...groups.entries()].map(([g, ts]) => {
      const editing = live.find((d) => d.edits === g);
      const live2 = ts.filter((t) => t.state !== "cancelled");
      return {
        key: g,
        name: ts.find((t) => t.note)?.note ?? "",
        by: ts[0].pickedBy,
        at: ts.reduce((a, t) => (t.createdAt < a ? t.createdAt : a), ts[0].createdAt).toISOString(),
        changedAt: ts.reduce<Date | null>((a, t) => (t.changedAt && (!a || t.changedAt > a) ? t.changedAt : a), null)?.toISOString() ?? null,
        pieces: live2.reduce((n, t) => n + pickedPieces(t), 0),
        stores: ts.map((t) => ({
          id: t.id,
          to: t.toCode,
          step: stepOf(t),
          // a store taken out by «Modifica» gets nothing any more
          articles: t.state === "cancelled" ? 0 : (t.picked ?? []).filter((p) => p.qty > 0).length,
          pieces: t.state === "cancelled" ? 0 : pickedPieces(t),
          ddt: t.ddt,
          /** the list for ITO was downloaded before the last change: download it again */
          stale: !!(t.listedAt && t.changedAt && t.changedAt > t.listedAt && t.state === "open"),
          listedAt: t.listedAt?.toISOString() ?? null,
        })),
        /** can be changed («Modifica»): nothing received, no DDT; null = it can */
        locked: lockedWhy(ts),
        editing: editing ? { draft: editing.id, owner: editing.owner, mine: owns(editing, device) } : null,
      };
    }),
    deleted: drafts.filter((d) => d.deletedAt && d.deletedAt > keep && (owns(d, device) || d.deviceId == null)).map((d) => draftSummary(d, device)),
  };
}

const newDraftSchema = z.object({ by: who, name: z.string().trim().max(60).default("") });

/** «Nuovo trasferimento»: a new draft of this scanner (the name is optional: the list shows date and time). */
export async function newDraft(db: Db, device: ScannerDevice, raw: unknown, now = new Date()) {
  const code = storeOf(device);
  const parsed = newDraftSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", "Scrivi chi fa il trasferimento");
  const [d] = await db.insert(storeTransferDraft).values({
    entityCode: code, lines: [], owner: parsed.data.by, deviceId: device.id ?? null, name: parsed.data.name,
    updatedBy: parsed.data.by, updatedAt: now, createdAt: now,
  }).returning({ id: storeTransferDraft.id });
  return { id: d.id };
}

const nameSchema = z.object({ draft: draftId, name: z.string().trim().max(60) });

/** Renames a draft (its owner or who works on it). */
export async function renameDraft(db: Db, device: ScannerDevice, raw: unknown) {
  const parsed = nameSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", "Nome non valido");
  const d = await draftFor(db, device, parsed.data.draft);
  await db.update(storeTransferDraft).set({ name: parsed.data.name }).where(eq(storeTransferDraft.id, d!.id));
  return { ok: true };
}

const joinSchema = z.object({ draft: draftId });

/** «Lavora insieme»: this scanner may add to another scanner's draft (a draft of before 0021: it becomes this scanner's). */
export async function joinDraft(db: Db, device: ScannerDevice, raw: unknown) {
  const code = storeOf(device);
  const parsed = joinSchema.safeParse(raw);
  if (!parsed.success || device.id == null) throw new BookingError("VALIDATION", "Trasferimento non valido");
  return db.transaction(async (tx) => {
    const [d] = await tx.select().from(storeTransferDraft)
      .where(and(eq(storeTransferDraft.id, parsed.data.draft), eq(storeTransferDraft.entityCode, code), sql`${storeTransferDraft.deletedAt} is null`)).for("update");
    if (!d) throw new BookingError("NOT_FOUND", "Questo trasferimento non c'è più (registrato o buttato via)");
    if (d.deviceId == null) await tx.update(storeTransferDraft).set({ deviceId: device.id }).where(eq(storeTransferDraft.id, d.id));
    else if (!canUse(d, device!)) await tx.update(storeTransferDraft).set({ members: [...d.members, device.id!] }).where(eq(storeTransferDraft.id, d.id));
    return { ok: true };
  });
}

/** The draft with this store's stock of each product (published product table; null = not published). */
export async function transferDraft(db: Db, device: ScannerDevice, id?: number) {
  const code = storeOf(device);
  const d = await draftFor(db, device, id);
  const lines = d?.lines ?? [];
  const eans = lines.map((l) => normEan(l.ean)).filter((e) => e);
  const stockOf = new Map<string, number>();
  if (eans.length) {
    for (const p of await db.select({ ean: productInfo.ean, stock: productInfo.stock }).from(productInfo).where(inArray(productInfo.ean, eans))) {
      const q = p.stock[String(code)];
      if (typeof q === "number") stockOf.set(p.ean, q);
    }
  }
  let editing = null;
  if (d?.edits) {
    const g = await groupRows(db, code, d.edits);
    if (g.length) editing = {
      at: g.reduce((a, t) => (t.createdAt < a ? t.createdAt : a), g[0].createdAt).toISOString(),
      by: g[0].pickedBy,
      stores: g.filter((t) => t.state !== "cancelled").map((t) => t.toCode),
      pieces: g.reduce((n, t) => n + (t.state === "cancelled" ? 0 : pickedPieces(t)), 0),
      locked: lockedWhy(g),
      listed: g.some((t) => t.listedAt && t.state === "open"),
    };
  }
  return {
    store: code,
    id: d?.id ?? null,
    name: d?.name ?? "",
    owner: d?.owner ?? null,
    mine: d ? owns(d, device) : true,
    lines: lines.map((l) => ({ ...l, stock: stockOf.get(normEan(l.ean)) ?? null })),
    updatedBy: d?.updatedBy ?? null,
    updatedAt: d?.updatedAt?.toISOString() ?? null,
    /** the registration this draft changes («Modifica»): «Aggiorna» rewrites those same transfers */
    editing,
    /** this store can send to the BMS warehouse too: the scanner shows its stepper only when the platform says so */
    bms: code !== BMS,
    /** scanners before 2026-12-13 read this to offer «Continua»: nothing (they use «I miei trasferimenti» now) */
    last: null,
  };
}

/**
 * One product of the draft: its pieces for each store (replaces the product's line; all zero = removed).
 * Line by line, so two scanners working on different products never overwrite each other; a change made earlier
 * than the one saved (`at`, sent again after the Wi-Fi came back) is ignored.
 */
export async function setDraftLine(db: Db, device: ScannerDevice, raw: unknown, now = new Date()) {
  const code = storeOf(device);
  const parsed = draftLineSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", "Articolo o quantità non validi");
  let l = parsed.data;
  if ((l.alloc[String(code)] ?? 0) > 0) throw new BookingError("VALIDATION", "Non si può trasferire allo stesso negozio");
  // read from the pack with one of the product's other barcodes (2026-12-21): the line keeps the main one, so the
  // stock, the DDT list and a second scan of either code all land on the same line
  if (l.ean) {
    const p = await productByEan(db, l.ean);
    if (p && p.ean !== normEan(l.ean)) l = { ...l, ean: p.ean, code: l.code || p.code };
  }
  const alloc = Object.fromEntries(Object.entries(l.alloc).filter(([s, n]) => n > 0 && s !== String(code)));
  return db.transaction(async (tx) => {
    let d = await draftFor(tx, device, l.draft, true);
    if (!d) {
      // a scanner before 2026-12-13 with no draft yet: its own one
      const [n] = await tx.insert(storeTransferDraft).values({
        entityCode: code, lines: [], owner: l.by, deviceId: device.id ?? null, updatedBy: l.by, updatedAt: now, createdAt: now,
      }).returning();
      d = n;
    }
    if (d.deviceId == null && device.id != null) await tx.update(storeTransferDraft).set({ deviceId: device.id }).where(eq(storeTransferDraft.id, d.id));
    const k = lineKey(l);
    const at = d.lines.findIndex((x) => lineKey(x) === k);
    if (at >= 0 && l.at && (d.lines[at].at ?? 0) > l.at) return { lines: d.lines.length, draft: d.id, older: true };
    const line: TransferDraftLine = { ean: l.ean, code: l.code, name: l.name, dept: l.dept, alloc, by: l.by, at: l.at ?? now.getTime() };
    const empty = !Object.keys(alloc).length;
    // a scanner that does not know BMS yet (2026-12-27) changes a product of a shared draft: what goes to BMS stays
    const toBms = at >= 0 ? (d.lines[at].alloc[String(BMS)] ?? 0) : 0;
    if (!empty && toBms > 0 && !(String(BMS) in l.alloc)) line.alloc = { ...alloc, [String(BMS)]: toBms };
    // a correction keeps the product's place in the list
    const lines = at < 0 ? (empty ? d.lines : [...d.lines, line]) : empty ? d.lines.filter((_, i) => i !== at) : d.lines.map((x, i) => (i === at ? line : x));
    if (lines.length > MAX_DRAFT_LINES) throw new BookingError("VALIDATION", `Al massimo ${MAX_DRAFT_LINES} articoli in un trasferimento`);
    await tx.update(storeTransferDraft).set({ lines, updatedBy: l.by, updatedAt: now }).where(eq(storeTransferDraft.id, d.id));
    return { lines: lines.length, draft: d.id, older: false };
  });
}

/**
 * Throws a draft away: kept DRAFT_KEEP_DAYS days («Ripristina»). Only its owner; a scanner that joined only leaves it.
 * A «Modifica» draft thrown away: the registration stays as it was (it was never touched).
 */
export async function clearDraft(db: Db, device: ScannerDevice, id?: number, now = new Date()) {
  return db.transaction(async (tx) => {
    const d = await draftFor(tx, device, id, true);
    if (!d) return { ok: true };
    if (d.deviceId != null && !owns(d, device)) {
      await tx.update(storeTransferDraft).set({ members: d.members.filter((m) => m !== device.id) }).where(eq(storeTransferDraft.id, d.id));
      return { ok: true, left: true };
    }
    await tx.update(storeTransferDraft).set({ deletedAt: now }).where(eq(storeTransferDraft.id, d.id));
    return { ok: true, left: false };
  });
}

/** «Ripristina» a draft thrown away in the last DRAFT_KEEP_DAYS days. */
export async function restoreDraft(db: Db, device: ScannerDevice, raw: unknown, now = new Date()) {
  const code = storeOf(device);
  const parsed = joinSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", "Trasferimento non valido");
  const [d] = await db.select().from(storeTransferDraft).where(and(eq(storeTransferDraft.id, parsed.data.draft), eq(storeTransferDraft.entityCode, code)));
  if (!d?.deletedAt || d.deletedAt.getTime() < now.getTime() - DRAFT_KEEP_DAYS * 86_400_000) throw new BookingError("NOT_FOUND", "Non si può più ripristinare");
  if (d.deviceId != null && !owns(d, device)) throw new BookingError("FORBIDDEN", "Solo chi l'ha fatto può ripristinarlo");
  if (d.edits && (await db.select({ id: storeTransferDraft.id }).from(storeTransferDraft).where(and(eq(storeTransferDraft.edits, d.edits), sql`${storeTransferDraft.deletedAt} is null`))).length) {
    throw new BookingError("CONFLICT", "Qualcuno sta già modificando questo trasferimento");
  }
  await db.update(storeTransferDraft).set({ deletedAt: null, updatedAt: now }).where(eq(storeTransferDraft.id, d.id));
  return { id: d.id };
}

const editSchema = z.object({ key: z.string().min(6).max(80).optional(), by: who });

/**
 * «Modifica» a registration (`key` = its ext_id prefix, from «I miei trasferimenti»; none = the store's last, as the
 * scanners of before 2026-12-13 ask): a new draft of this scanner with the registration's pieces. The transfers are
 * not touched: they stay valid (lists, DDT) until «Aggiorna». One change at a time per registration.
 */
export async function editRegistration(db: Db, device: ScannerDevice, raw: unknown, now = new Date()) {
  const code = storeOf(device);
  const parsed = editSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", "Scrivi chi modifica il trasferimento");
  let key = parsed.data.key;
  if (!key) {
    const [t] = await db.select({ extId: storeTransfer.extId }).from(storeTransfer)
      .where(and(eq(storeTransfer.fromCode, code), eq(storeTransfer.origin, "scanner"))).orderBy(desc(storeTransfer.createdAt), desc(storeTransfer.id)).limit(1);
    if (!t) throw new BookingError("CONFLICT", "Nessun trasferimento da modificare");
    key = groupOf(t.extId);
  }
  return db.transaction(async (tx) => {
    const group = await groupRows(tx, code, key!);
    if (!group.length) throw new BookingError("NOT_FOUND", "Trasferimento non trovato");
    const why = lockedWhy(group);
    if (why) throw new BookingError("CONFLICT", why);
    await tx.execute(sql`select pg_advisory_xact_lock(hashtext(${"edit:" + key}))`);
    const [busy] = await tx.select().from(storeTransferDraft).where(and(eq(storeTransferDraft.edits, key!), sql`${storeTransferDraft.deletedAt} is null`));
    if (busy) {
      if (canUse(busy, device) || busy.deviceId == null) return { id: busy.id, again: true };
      throw new BookingError("CONFLICT", `Lo sta già modificando ${busy.owner || "un altro scanner"}: tocca il suo trasferimento e «Lavora insieme»`);
    }
    const lines: TransferDraftLine[] = [];
    for (const t of group) {
      if (t.state === "cancelled") continue;
      t.lines.forEach((l, i) => {
        const q = t.picked?.find((p) => p.i === i)?.qty ?? l.qty;
        if (q <= 0) return;
        const k = lineKey(l);
        let x = lines.find((y) => lineKey(y) === k);
        if (!x) {
          x = { ean: l.ean, code: l.code, name: l.name, dept: l.dept, alloc: {}, by: t.pickedBy ?? undefined, at: now.getTime() };
          lines.push(x);
        }
        x.alloc[String(t.toCode)] = (x.alloc[String(t.toCode)] ?? 0) + q;
      });
    }
    const [d] = await tx.insert(storeTransferDraft).values({
      entityCode: code, lines, owner: parsed.data.by, deviceId: device.id ?? null, edits: key, name: group.find((t) => t.note)?.note ?? "",
      updatedBy: parsed.data.by, updatedAt: now, createdAt: now,
    }).returning({ id: storeTransferDraft.id });
    return { id: d.id, again: false };
  });
}

/** Scanners before 2026-12-13: «Continua» = «Modifica» of the last registration. */
export const reopenLast = (db: Db, device: ScannerDevice, raw: unknown, now = new Date()) =>
  editRegistration(db, device, { by: (raw as { by?: unknown } | null)?.by }, now).then((r) => ({ ...r, transfers: 0, lines: 0 }));

const submitSchema = z.object({ key, by: who, draft: draftId.optional(), asNew: z.boolean().default(false) });

/**
 * «Registra»: one transfer per receiving store, already picked by `by` (the store scanned and set the goods
 * aside), with the products' ERP details for the DDT list; the draft goes away in the same transaction.
 * A «Modifica» draft: «Aggiorna» rewrites the same transfers in one go (a store that gets nothing more: cancelled;
 * a new store joins the registration), refused once a store got the goods or the DDT (then `asNew`: a new one).
 * Retried with the same key (bad Wi-Fi): the transfers written the first time.
 */
export async function submitDraft(db: Db, device: ScannerDevice, raw: unknown, now = new Date()) {
  const code = storeOf(device);
  const parsed = submitSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", "Scrivi chi ha preparato la merce");
  const v = parsed.data;
  const k = v.key.replace(/[^A-Za-z0-9]+/g, "").slice(0, 40);
  const fresh = `APP-${code}-${k}-`;
  const again = await db.select({ id: storeTransfer.id, to: storeTransfer.toCode }).from(storeTransfer).where(sql`${storeTransfer.extId} like ${fresh + "%"}`);
  if (again.length) return { transfers: again.map((t) => ({ id: t.id, to: t.to })), repeated: true };
  const rewritten = await db
    .selectDistinct({ id: storeTransfer.id, to: storeTransfer.toCode })
    .from(storeTransferEvent)
    .innerJoin(storeTransfer, eq(storeTransfer.id, storeTransferEvent.transferId))
    .where(sql`${storeTransferEvent.idemKey} like ${"scanner-%-" + k}`);
  if (rewritten.length) return { transfers: rewritten.map((t) => ({ id: t.id, to: t.to })), repeated: true };
  return db.transaction(async (tx) => {
    const d = await draftFor(tx, device, v.draft, true);
    const lines = d?.lines ?? [];
    if (!d || !lines.length) throw new BookingError("VALIDATION", "Il trasferimento è vuoto: scansiona almeno un articolo");
    let prefix = fresh;
    let group: Row[] = [];
    if (d.edits && !v.asNew) {
      await tx.execute(sql`select pg_advisory_xact_lock(hashtext(${"edit:" + d.edits}))`);
      group = await groupRows(tx, code, d.edits);
      await tx.select({ id: storeTransfer.id }).from(storeTransfer).where(inArray(storeTransfer.id, group.map((t) => t.id).concat(0))).for("update");
      group = await groupRows(tx, code, d.edits);
      const why = lockedWhy(group);
      if (why) throw new BookingError("CONFLICT", why + " (oppure registralo come trasferimento nuovo)");
      prefix = d.edits;
    }
    const sameGroup = new Map(group.map((t) => [t.toCode, t]));
    const eans = lines.map((l) => normEan(l.ean)).filter((e) => e);
    const info = new Map(
      (eans.length ? await tx.select().from(productInfo).where(inArray(productInfo.ean, eans)) : []).map((p) => [p.ean, p]),
    );
    const out: { id: number; to: number }[] = [];
    for (const to of TARGETS) {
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
      const was = sameGroup.get(to);
      if (!rows.length) {
        // «Aggiorna»: this store gets nothing any more
        if (was && was.state === "open") {
          await tx.update(storeTransfer).set({ state: "cancelled", status: "cancelled", changedAt: now, updatedAt: now }).where(eq(storeTransfer.id, was.id));
          await tx.insert(storeTransferEvent).values({
            transferId: was.id, kind: "picked", entityCode: code, lines: was.picked ?? [], byName: v.by, device: device.name, idemKey: `scanner-${was.id}-${k}`, createdAt: now,
          });
        }
        continue;
      }
      if (rows.length > MAX_LINES) throw new BookingError("VALIDATION", `Troppi articoli per un negozio (max ${MAX_LINES})`);
      const picked: TransferPickLine[] = rows.map((r, i) => ({ i, qty: r.qty, reason: null }));
      if (was) {
        await tx
          .update(storeTransfer)
          .set({ lines: rows, state: "open", status: "picked", picked, pickedBy: v.by, pickedAt: now, note: d.name || was.note, colli: null, pallets: null, changedAt: now, publishedAt: now, updatedAt: now })
          .where(eq(storeTransfer.id, was.id));
        await tx.insert(storeTransferEvent).values({
          transferId: was.id, kind: "picked", entityCode: code, lines: picked, byName: v.by, device: device.name, idemKey: `scanner-${was.id}-${k}`, createdAt: now,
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
          note: d.name || null,
          origin: "scanner",
          createdBy: `${v.by} · ${device.name}`.slice(0, 80),
          changedAt: group.length ? now : null,
          publishedAt: now,
          createdAt: group.length ? group[0].createdAt : now,
          updatedAt: now,
        })
        .returning({ id: storeTransfer.id });
      if (group.length) {
        await tx.insert(storeTransferEvent).values({
          transferId: t.id, kind: "picked", entityCode: code, lines: picked, byName: v.by, device: device.name, idemKey: `scanner-${t.id}-${k}`, createdAt: now,
        });
      }
      out.push({ id: t.id, to });
    }
    if (!out.length) throw new BookingError("VALIDATION", "Nessun pezzo da trasferire");
    await tx.delete(storeTransferDraft).where(eq(storeTransferDraft.id, d.id));
    return { transfers: out, repeated: false, updated: group.length > 0 };
  });
}
