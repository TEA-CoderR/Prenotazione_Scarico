import { and, asc, desc, eq, gt, gte, inArray, or } from "drizzle-orm";
import { z } from "zod";
import type { Db } from "@/db/client";
import {
  appUser,
  auditLog,
  storeOrder,
  storeReceipt,
  type ReceiptResult,
  type StoreOrderLine,
  type StoreOrderStatus,
  type StoreReceiptLine,
} from "@/db/schema";
import type { SessionUser } from "@/lib/auth/site-access";
import { BookingError, PG_UNIQUE_VIOLATION, pgErrorCode } from "@/lib/booking/errors";
import { localDate } from "@/lib/time";
import { assertCanAccessStore, isStoreRole } from "./access";

/**
 * «Arrivi» — deliveries to the stores (store web app, phase 1).
 *
 * Who owns what:
 *  - the purchasing program owns the orders. It publishes the open orders of every store as one snapshot
 *    (publishOrders), keyed by its own order id (extId), and reads the stores' receipts back by cursor
 *    (receiptsAfter) into its order tracking.
 *  - the stores own the receipts: what arrived, what was missing, what they refused and why (addReceipt).
 *    A receipt is never changed; a correction is a new receipt. Each carries the client's idempotency key,
 *    so a retried request (bad Wi-Fi) never books the same delivery twice.
 *
 * Quantity sanity (project rule «数量 / 金额一定要有合理性检查»): a line can say at most MAX_LINE_BOXES boxes;
 * a store cannot count more than overLimit(ordered) boxes on a line (a typo like 120 for 12 is stopped,
 * a real small over-delivery is kept and shown).
 */

export const TZ = "Europe/Rome";
export const MAX_LINE_BOXES = 5000;
export const MAX_ORDER_LINES = 3000;
export const MAX_ORDERS = 3000;
export const RECENT_DAYS = 14;
export const REFUSE_REASONS = ["damaged", "wrong_goods", "wrong_qty", "no_ddt", "other"] as const;
/** The most boxes a store may count on a line that ordered `ordered`. */
export const overLimit = (ordered: number) => Math.max(ordered * 2, ordered + 10);
const OPEN_STATUSES: StoreOrderStatus[] = ["ordered", "confirmed", "shipped", "partial", "stuck"];

// ------------------------------------------------------------------ purchasing program → platform

const ymd = z.string().regex(/^\d{4}-\d{2}-\d{2}$/);
const boxes = z.number().finite().positive().max(MAX_LINE_BOXES);
const orderLineSchema = z.object({
  ean: z.string().trim().max(20).default(""),
  code: z.string().trim().max(40).default(""),
  name: z.string().trim().max(200).default(""),
  boxes,
  pack: z.number().finite().positive().max(10_000).nullable().default(null),
});
const orderSchema = z
  .object({
    extId: z.string().trim().min(1).max(80),
    entityCode: z.number().int().min(0).max(9999),
    supplier: z.string().trim().min(1).max(120),
    orderedOn: ymd,
    expected: ymd.nullable().default(null),
    status: z.enum(OPEN_STATUSES as [StoreOrderStatus, ...StoreOrderStatus[]]),
    amount: z.number().finite().min(0).max(1_000_000).nullable().default(null),
    note: z.string().trim().max(500).nullable().default(null),
    lines: z.array(orderLineSchema).max(MAX_ORDER_LINES),
  })
  .refine((o) => o.lines.every((l) => l.ean || l.code), { message: "every line needs an EAN or a code" });
const snapshotSchema = z.object({
  /** The last store_receipt.id the program has already written into its order tracking. */
  seen: z.number().int().min(0),
  orders: z.array(orderSchema).max(MAX_ORDERS),
  /** An empty snapshot closes every open order: the program must say so on purpose. */
  allowEmpty: z.boolean().default(false),
});

/**
 * The open orders of every store, as a whole: new and changed orders are written, open orders that are no
 * longer in the snapshot are closed (arrived, cancelled, or older than the program's window).
 * An order a store received after `seen` keeps the store's status: the program has not read that receipt yet.
 */
export async function publishOrders(db: Db, raw: unknown, now = new Date()) {
  const parsed = snapshotSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", z.prettifyError(parsed.error));
  const { seen, orders, allowEmpty } = parsed.data;
  const ids = new Set<string>();
  for (const o of orders) {
    if (ids.has(o.extId)) throw new BookingError("VALIDATION", `Order ${o.extId} is twice in the snapshot`);
    ids.add(o.extId);
  }
  return db.transaction(async (tx) => {
    const open = await tx.select({ id: storeOrder.id, extId: storeOrder.extId }).from(storeOrder).where(eq(storeOrder.isOpen, true));
    if (!orders.length && open.length && !allowEmpty) {
      throw new BookingError("VALIDATION", "Empty snapshot: would close every open order (send allowEmpty to confirm)");
    }
    // Orders with receipts the program has not read yet: the store's status wins until the next round.
    const fresh = new Set(
      (
        await tx
          .select({ extId: storeOrder.extId })
          .from(storeReceipt)
          .innerJoin(storeOrder, eq(storeOrder.id, storeReceipt.orderId))
          .where(gt(storeReceipt.id, seen))
      ).map((r) => r.extId),
    );
    let written = 0;
    for (const o of orders) {
      const lines: StoreOrderLine[] = o.lines.map((l) => ({ ean: l.ean, code: l.code, name: l.name, boxes: l.boxes, pack: l.pack }));
      const total = Math.round(lines.reduce((s, l) => s + l.boxes, 0) * 100) / 100;
      const values = {
        extId: o.extId,
        entityCode: o.entityCode,
        supplier: o.supplier,
        orderedOn: o.orderedOn,
        expected: o.expected,
        status: o.status,
        isOpen: true,
        amount: o.amount,
        boxes: total,
        lines,
        note: o.note,
        publishedAt: now,
        updatedAt: now,
      };
      const { status, isOpen, ...rest } = values;
      await tx
        .insert(storeOrder)
        .values(values)
        .onConflictDoUpdate({ target: storeOrder.extId, set: fresh.has(o.extId) ? rest : { ...rest, status, isOpen } });
      written++;
    }
    const gone = open.filter((r) => !ids.has(r.extId) && !fresh.has(r.extId)).map((r) => r.id);
    if (gone.length) await tx.update(storeOrder).set({ isOpen: false, status: "closed", updatedAt: now }).where(inArray(storeOrder.id, gone));
    return { written, closed: gone.length };
  });
}

/** Receipts after the cursor, oldest first, for the program's order tracking. */
export async function receiptsAfter(db: Db, after: number, limit = 200) {
  const rows = await db
    .select({
      id: storeReceipt.id,
      extId: storeOrder.extId,
      entityCode: storeReceipt.entityCode,
      supplier: storeOrder.supplier,
      result: storeReceipt.result,
      ddt: storeReceipt.ddt,
      reason: storeReceipt.reason,
      note: storeReceipt.note,
      lines: storeReceipt.lines,
      byName: storeReceipt.byName,
      at: storeReceipt.createdAt,
    })
    .from(storeReceipt)
    .innerJoin(storeOrder, eq(storeOrder.id, storeReceipt.orderId))
    .where(gt(storeReceipt.id, Math.max(0, after)))
    .orderBy(asc(storeReceipt.id))
    .limit(Math.min(500, Math.max(1, limit)));
  return { receipts: rows, next: rows.length ? rows[rows.length - 1].id : Math.max(0, after) };
}

// ------------------------------------------------------------------ the store

function lateOf(o: { expected: string | null; isOpen: boolean; status: StoreOrderStatus }, today: string) {
  return o.isOpen && o.status !== "stuck" && !!o.expected && o.expected < today;
}

/** The store's open deliveries and what it received in the last RECENT_DAYS days. */
export async function storeArrivals(db: Db, user: SessionUser, code: number, now = new Date()) {
  assertCanAccessStore(user, code);
  return arrivalsOf(db, code, now);
}

/**
 * The same view for a store's scanner (read only: the scanner app shows «Ordini e arrivi»). A scanner sees
 * only the store it is paired to; one not tied to a store sees nothing.
 */
export async function scannerArrivals(db: Db, device: { entityCode: number | null }, now = new Date()) {
  if (device.entityCode == null) throw new BookingError("FORBIDDEN", "Questo scanner non è collegato a un negozio");
  return arrivalsOf(db, device.entityCode, now);
}

async function arrivalsOf(db: Db, code: number, now: Date) {
  const since = new Date(now.getTime() - RECENT_DAYS * 86_400_000);
  const recentIds = db.selectDistinct({ id: storeReceipt.orderId }).from(storeReceipt).where(and(eq(storeReceipt.entityCode, code), gte(storeReceipt.createdAt, since)));
  const orders = await db
    .select()
    .from(storeOrder)
    .where(and(eq(storeOrder.entityCode, code), or(eq(storeOrder.isOpen, true), inArray(storeOrder.id, recentIds))))
    .orderBy(asc(storeOrder.expected), asc(storeOrder.orderedOn), asc(storeOrder.id));
  const receipts = orders.length
    ? await db
        .select()
        .from(storeReceipt)
        .where(
          inArray(
            storeReceipt.orderId,
            orders.map((o) => o.id),
          ),
        )
        .orderBy(desc(storeReceipt.id))
    : [];
  const today = localDate(now, TZ);
  const view = orders.map((o) => ({
    id: o.id,
    supplier: o.supplier,
    orderedOn: o.orderedOn,
    expected: o.expected,
    status: o.status,
    isOpen: o.isOpen,
    late: lateOf(o, today),
    amount: o.amount,
    boxes: o.boxes,
    note: o.note,
    lines: o.lines,
    receipts: receipts
      .filter((r) => r.orderId === o.id)
      .map((r) => ({ id: r.id, result: r.result, ddt: r.ddt, reason: r.reason, note: r.note, lines: r.lines, byName: r.byName, at: r.createdAt })),
  }));
  return {
    today,
    open: view.filter((o) => o.isOpen),
    recent: view.filter((o) => o.receipts.some((r) => r.at >= since)),
  };
}

/** For «Oggi»: how many deliveries the store waits for, and how many are late. */
export async function arrivalsCount(db: Db, code: number, now = new Date()) {
  const rows = await db
    .select({ expected: storeOrder.expected, isOpen: storeOrder.isOpen, status: storeOrder.status })
    .from(storeOrder)
    .where(and(eq(storeOrder.entityCode, code), eq(storeOrder.isOpen, true)));
  const today = localDate(now, TZ);
  return { open: rows.length, late: rows.filter((o) => lateOf(o, today)).length, refused: rows.filter((o) => o.status === "stuck").length };
}

const receiptSchema = z
  .object({
    /** Idempotency key made by the page for this one confirmation (a retry sends the same key). */
    key: z.string().trim().min(8).max(80),
    result: z.enum(["full", "partial", "refused"]),
    ddt: z.string().trim().max(60).optional(),
    reason: z.enum(REFUSE_REASONS).optional(),
    note: z.string().trim().max(500).optional(),
    /** What the store counted, by line (index into the order's lines). Missing lines = as ordered. */
    lines: z.array(z.object({ i: z.number().int().min(0), got: z.number().finite().min(0).max(MAX_LINE_BOXES) })).max(MAX_ORDER_LINES).default([]),
  })
  .superRefine((v, ctx) => {
    if (v.result === "refused" && !v.reason) ctx.addIssue({ code: "custom", message: "Scegli il motivo del rifiuto", path: ["reason"] });
    if (v.result === "refused" && v.reason === "other" && !v.note) ctx.addIssue({ code: "custom", message: "Scrivi il motivo del rifiuto", path: ["note"] });
  });

/**
 * The store says what arrived. full = every line as ordered; partial = the counts by line (a line not sent
 * counts as ordered); refused = nothing taken, with a reason. The result is recomputed from the counts:
 * «full» with a short line becomes partial, «partial» with every line complete becomes full.
 */
export async function addReceipt(db: Db, user: SessionUser, code: number, orderId: number, raw: unknown, now = new Date()) {
  assertCanAccessStore(user, code);
  if (!isStoreRole(user.role) && user.role !== "admin") throw new BookingError("FORBIDDEN", "Only the store's people register deliveries");
  const parsed = receiptSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", z.prettifyError(parsed.error));
  const v = parsed.data;

  const [done] = await db.select().from(storeReceipt).where(eq(storeReceipt.idemKey, v.key));
  if (done) {
    if (done.orderId !== orderId) throw new BookingError("CONFLICT", "This key belongs to another delivery");
    return { id: done.id, result: done.result, repeated: true };
  }
  const [o] = await db
    .select()
    .from(storeOrder)
    .where(and(eq(storeOrder.id, orderId), eq(storeOrder.entityCode, code)));
  if (!o) throw new BookingError("NOT_FOUND", "Ordine non trovato");
  if (!o.isOpen) throw new BookingError("CONFLICT", "Questo ordine è già chiuso");

  if (v.result === "partial" && !v.lines.length && !v.note) throw new BookingError("VALIDATION", "Indica cosa manca, riga per riga o nella nota");
  const got = new Map<number, number>();
  for (const l of v.lines) {
    if (l.i >= o.lines.length) throw new BookingError("VALIDATION", "Riga non trovata");
    const max = overLimit(o.lines[l.i].boxes);
    if (l.got > max) throw new BookingError("VALIDATION", `${o.lines[l.i].name || o.lines[l.i].ean}: ${l.got} colli su ${o.lines[l.i].boxes} ordinati, controlla il numero`);
    got.set(l.i, l.got);
  }
  const refused = v.result === "refused";
  const lines: StoreReceiptLine[] = o.lines.map((l, i) => ({
    ean: l.ean,
    code: l.code,
    name: l.name,
    ordered: l.boxes,
    got: refused ? 0 : (got.get(i) ?? l.boxes),
  }));
  const short = lines.some((l) => l.got < l.ordered);
  const result: ReceiptResult = refused ? "refused" : short ? "partial" : "full";

  const [me] = await db.select({ name: appUser.name }).from(appUser).where(eq(appUser.id, user.id));
  const status: StoreOrderStatus = result === "full" ? "arrived" : result === "partial" ? "partial" : "stuck";
  try {
    return await db.transaction(async (tx) => {
      const [r] = await tx
        .insert(storeReceipt)
        .values({
          orderId,
          entityCode: code,
          result,
          ddt: v.ddt || null,
          reason: refused ? (v.reason ?? null) : null,
          note: v.note || null,
          lines,
          byUserId: user.id,
          byName: me?.name ?? `user ${user.id}`,
          idemKey: v.key,
          createdAt: now,
        })
        .returning({ id: storeReceipt.id });
      await tx
        .update(storeOrder)
        .set({ status, isOpen: result !== "full", updatedAt: now })
        .where(eq(storeOrder.id, orderId));
      await tx.insert(auditLog).values({
        userId: user.id,
        action: "store.receipt",
        target: `store_order:${orderId}`,
        details: { store: code, receipt: r.id, result, supplier: o.supplier, missing: lines.filter((l) => l.got < l.ordered).length },
      });
      return { id: r.id, result, repeated: false };
    });
  } catch (e) {
    // Two taps at once with the same key: the first one won.
    if (pgErrorCode(e) === PG_UNIQUE_VIOLATION) {
      const [r] = await db.select().from(storeReceipt).where(eq(storeReceipt.idemKey, v.key));
      if (r) return { id: r.id, result: r.result, repeated: true };
    }
    throw e;
  }
}
