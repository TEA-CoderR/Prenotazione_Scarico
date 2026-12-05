import { and, asc, desc, eq, gt, gte, inArray, or } from "drizzle-orm";
import { z } from "zod";
import type { Db } from "@/db/client";
import {
  storeTransfer,
  storeTransferEvent,
  type TransferGotLine,
  type TransferLine,
  type TransferPickLine,
  type TransferState,
  type TransferStatus,
} from "@/db/schema";
import { BookingError, PG_UNIQUE_VIOLATION, pgErrorCode } from "@/lib/booking/errors";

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
export const RECENT_DAYS = 7;
export const SHORT_REASONS = ["not_found", "damaged"] as const;
/** The most pieces a receiving store may count on a line that was picked `picked`. */
export const overLimit = (picked: number) => Math.max(picked * 2, picked + 10);

type Row = typeof storeTransfer.$inferSelect;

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
      const lines: TransferLine[] = t.lines.map((l) => ({ ean: l.ean, code: l.code, name: l.name, dept: l.dept, qty: l.qty }));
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
        lines: old.picked ? old.lines : lines,
      };
      await tx
        .update(storeTransfer)
        .set({ ...next, status: statusOf({ ...next, picked: old.picked, received: old.received }), publishedAt: now, updatedAt: now })
        .where(eq(storeTransfer.id, old.id));
      written++;
    }
    let closed = 0;
    for (const o of open) {
      if (ids.has(o.extId) || fresh.has(o.id)) continue;
      const state: TransferState = o.received ? "closed" : "cancelled";
      await tx.update(storeTransfer).set({ state, status: state, updatedAt: now }).where(eq(storeTransfer.id, o.id));
      closed++;
    }
    return { written, closed };
  });
}

/** Store events after the cursor, oldest first, for the program. */
export async function transferEventsAfter(db: Db, after: number, limit = 200) {
  const rows = await db
    .select({
      id: storeTransferEvent.id,
      extId: storeTransfer.extId,
      kind: storeTransferEvent.kind,
      entityCode: storeTransferEvent.entityCode,
      lines: storeTransferEvent.lines,
      colli: storeTransferEvent.colli,
      byName: storeTransferEvent.byName,
      device: storeTransferEvent.device,
      at: storeTransferEvent.createdAt,
    })
    .from(storeTransferEvent)
    .innerJoin(storeTransfer, eq(storeTransfer.id, storeTransferEvent.transferId))
    .where(gt(storeTransferEvent.id, Math.max(0, after)))
    .orderBy(asc(storeTransferEvent.id))
    .limit(Math.min(500, Math.max(1, limit)));
  return { events: rows, next: rows.length ? rows[rows.length - 1].id : Math.max(0, after) };
}

// ------------------------------------------------------------------ the scanners

type Device = { name: string; entityCode: number | null };

const view = (t: Row) => ({
  id: t.id,
  from: t.fromCode,
  to: t.toCode,
  status: t.status,
  due: t.due,
  note: t.note,
  ddt: t.ddt,
  lines: t.lines,
  picked: t.picked,
  colli: t.colli,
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
  return { store: code, out: out.map(view), in: inc.map(view), done: done.map(view) };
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
  ev: { kind: "picked" | "received"; code: number; lines: TransferPickLine[] | TransferGotLine[]; colli: number | null; by: string; device: string; key: string },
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
        .values({ transferId: t.id, kind: ev.kind, entityCode: ev.code, lines: ev.lines, colli: ev.colli, byName: ev.by, device: ev.device, idemKey: ev.key, createdAt: now })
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
 * (not on the shelf / broken). Boxes are required when anything was picked.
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
  if (any && v.colli < 1) throw new BookingError("VALIDATION", "Quanti colli hai preparato?");
  return addEvent(
    db,
    t,
    { kind: "picked", code, lines, colli: any ? v.colli : 0, by: v.by, device: device.name, key: v.key },
    { picked: lines, colli: any ? v.colli : 0, pickedBy: v.by, pickedAt: now },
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
    { received: lines, receivedBy: v.by, receivedAt: now },
    now,
  );
}

/** For the office (and tests): one transfer by the program's id. */
export async function transferByExt(db: Db, extId: string) {
  const [t] = await db.select().from(storeTransfer).where(eq(storeTransfer.extId, extId)).orderBy(desc(storeTransfer.id));
  return t ? view(t) : null;
}
