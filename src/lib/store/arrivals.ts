import { and, asc, desc, eq, gt, gte, inArray, or, sql } from "drizzle-orm";
import { z } from "zod";
import type { Db } from "@/db/client";
import {
  appUser,
  auditLog,
  booking,
  entity,
  storeOrder,
  storeReceipt,
  storeReceiptPage,
  storeReceiver,
  type BollaCheck,
  type GoodsIn,
  type ReceiptResult,
  type StoreOrderLine,
  type StoreOrderStatus,
  type StoreReceiptLine,
} from "@/db/schema";
import type { SessionUser } from "@/lib/auth/site-access";
import { BookingError, PG_UNIQUE_VIOLATION, pgErrorCode } from "@/lib/booking/errors";
import { pathTo } from "@/lib/booking/erp";
import { LIVE_STATUSES, transitionBooking } from "@/lib/booking/service";
import { localDate, localTime } from "@/lib/time";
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
 * Phase 2 (0015): the store books the unloading of an order (store-bookings.ts), adds an order the program does
 * not know (manual: a snapshot never closes it), and a delivery is registered with the photo of its delivery note
 * (bolla), the pallets / boxes that came, the amount on the note (optional) and who received it (names offered again).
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
export const MAX_PALLETS = 60;
export const MAX_COLLI = 5000;
export const PHOTO_MAX = 1_500_000; // bytes of JPEG: a delivery note must stay readable
export const DOC_TYPES = ["ddt", "fattura"] as const;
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
    /** The order number the supplier got: a store booking carries it. */
    orderNo: z.string().trim().max(60).nullable().default(null),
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
    // Orders the stores added themselves are not the program's: a snapshot never closes them.
    const open = await tx
      .select({ id: storeOrder.id, extId: storeOrder.extId })
      .from(storeOrder)
      .where(and(eq(storeOrder.isOpen, true), eq(storeOrder.manual, false)));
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
        orderNo: o.orderNo,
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
    return { written, closed: gone.length, bookings: await storeBookings(tx as unknown as Db) };
  });
}

// ------------------------------------------------------------------ ERP goods-in (2026-12-19)

const goodsInLineSchema = z.object({
  ean: z.string().trim().max(20).default(""),
  code: z.string().trim().max(40).default(""),
  name: z.string().trim().max(200).default(""),
  ordered: z.number().finite().min(0).max(MAX_LINE_BOXES),
  got: z.number().finite().min(0).max(MAX_LINE_BOXES),
});
const goodsInSchema = z.object({
  orders: z
    .array(
      z.object({
        extId: z.string().trim().min(1).max(80),
        entityCode: z.number().int().min(0).max(9999),
        supplier: z.string().trim().min(1).max(120),
        orderedOn: ymd,
        on: ymd.nullable().default(null),
        invoices: z.array(z.string().trim().max(60)).max(20).default([]),
        state: z.enum(["ok", "diff", "not_in", "waiting"]),
        lines: z.array(goodsInLineSchema).max(MAX_ORDER_LINES),
      }),
    )
    .max(MAX_ORDERS),
});
/** The most boxes the goods-in may say for a line that ordered `ordered` (an ERP typo is skipped, not shown). */
export const goodsInLimit = (ordered: number) => Math.max(ordered * 5, ordered + 50);

/**
 * The purchasing program sends what the ERP goods-in says arrived for the stores' orders of the last weeks.
 * An order the platform knows keeps everything else (status, receipts, booking); one it never had (already arrived
 * before it was ever published) is added closed, only so the scanner can show what did not arrive.
 * Lines with an impossible quantity are dropped and reported back (project rule «数量 / 金额一定要有合理性检查»).
 */
export async function publishGoodsIn(db: Db, raw: unknown, now = new Date()) {
  const parsed = goodsInSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", z.prettifyError(parsed.error));
  const skipped: string[] = [];
  let updated = 0;
  let added = 0;
  return db.transaction(async (tx) => {
    for (const o of parsed.data.orders) {
      const lines = o.lines.filter((l) => {
        if (!l.ean && !l.code) return false;
        if (l.got > goodsInLimit(l.ordered)) {
          skipped.push(`${o.extId} · ${l.name || l.ean || l.code}: ${l.got} / ${l.ordered}`);
          return false;
        }
        return true;
      });
      const gi: GoodsIn = { on: o.on, invoices: o.invoices, state: o.state, lines, at: now.toISOString() };
      const done = await tx.update(storeOrder).set({ goodsIn: gi, updatedAt: now }).where(eq(storeOrder.extId, o.extId)).returning({ id: storeOrder.id });
      if (done.length) {
        updated++;
        continue;
      }
      const ordered = lines.filter((l) => l.ordered > 0);
      await tx.insert(storeOrder).values({
        extId: o.extId,
        entityCode: o.entityCode,
        supplier: o.supplier,
        orderedOn: o.orderedOn,
        status: "arrived",
        isOpen: false,
        boxes: Math.round(ordered.reduce((s, l) => s + l.ordered, 0) * 100) / 100,
        lines: ordered.map((l) => ({ ean: l.ean, code: l.code, name: l.name, boxes: l.ordered, pack: null })),
        goodsIn: gi,
        publishedAt: now,
        updatedAt: now,
      });
      added++;
    }
    return { updated, added, skipped };
  });
}

/** What did not arrive: the lines of an order whose goods-in has fewer boxes than ordered. */
export function missingLines(gi: GoodsIn | null | undefined) {
  if (!gi || gi.state === "waiting" || gi.state === "not_in") return [];
  return gi.lines.filter((l) => l.got + 1e-9 < l.ordered).map((l) => ({ ...l, missing: Math.round((l.ordered - l.got) * 100) / 100 }));
}

/**
 * The bookings the stores made for open orders, for the program's order tracking (it writes them on the order
 * like the ones it finds by order number). Same fields as /api/erp/bookings.
 */
async function storeBookings(db: Db) {
  const rows = await db
    .select({
      extId: storeOrder.extId,
      id: booking.id,
      code: booking.code,
      status: booking.status,
      startAt: booking.startAt,
      endAt: booking.endAt,
      slot: booking.slot,
      carrierName: booking.carrierName,
      driverPhone: booking.driverPhone,
      vehicleType: booking.vehicleType,
      pallets: booking.pallets,
      parcels: booking.parcels,
      notes: booking.notes,
    })
    .from(storeOrder)
    .innerJoin(booking, eq(booking.id, storeOrder.bookingId))
    .where(and(eq(storeOrder.isOpen, true), eq(storeOrder.manual, false)));
  return rows.map(({ startAt, endAt, ...r }) => ({ ...r, date: localDate(startAt, TZ), time: localTime(startAt, TZ), endTime: localTime(endAt, TZ) }));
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
      docType: storeReceipt.docType,
      pallets: storeReceipt.pallets,
      colli: storeReceipt.colli,
      amount: storeReceipt.docAmount,
      hasPhoto: sql<boolean>`${storeReceipt.photo} is not null`,
      bolla: storeReceipt.bolla,
      device: storeReceipt.device,
      manual: storeOrder.manual,
      orderNo: storeOrder.orderNo,
      orderedOn: storeOrder.orderedOn,
    })
    .from(storeReceipt)
    .innerJoin(storeOrder, eq(storeOrder.id, storeReceipt.orderId))
    .where(gt(storeReceipt.id, Math.max(0, after)))
    .orderBy(asc(storeReceipt.id))
    .limit(Math.min(500, Math.max(1, limit)));
  return { receipts: rows.map((r) => ({ ...r, bolla: bollaSummary(r.bolla) })), next: rows.length ? rows[rows.length - 1].id : Math.max(0, after) };
}

// ------------------------------------------------------------------ the store

/**
 * The stores that unload at the same dock as `code` (the entities of its site), `code` first. SAN FILIPPO (3) and
 * BMS (0) share one dock (site BMS-SFILIPPO): store 3 books and receives the BMS orders too (user 2026-12-20:
 * «三号店有点特殊，因为是和BMS一块，所以三号店也要管BMS订单预约卸货»). Every other store is alone.
 */
export async function dockCodes(db: Db, code: number): Promise<number[]> {
  const rows = await db
    .select({ code: entity.code })
    .from(entity)
    .where(sql`${entity.siteId} = (select site_id from entity where code = ${code})`);
  return [code, ...rows.map((r) => r.code).filter((c) => c !== code).sort((a, b) => a - b)];
}

/** An order of the dock of `code` (see dockCodes), or NOT_FOUND. */
export async function dockOrder(db: Db, code: number, orderId: number) {
  const [o] = await db
    .select()
    .from(storeOrder)
    .where(and(eq(storeOrder.id, orderId), inArray(storeOrder.entityCode, await dockCodes(db, code))));
  if (!o) throw new BookingError("NOT_FOUND", "Ordine non trovato");
  return o;
}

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
  const sinceDay = localDate(since, TZ);
  const codes = await dockCodes(db, code);
  const names = new Map((await db.select({ code: entity.code, name: entity.name }).from(entity).where(inArray(entity.code, codes))).map((e) => [e.code, e.name]));
  const recentIds = db.selectDistinct({ id: storeReceipt.orderId }).from(storeReceipt).where(and(inArray(storeReceipt.entityCode, codes), gte(storeReceipt.createdAt, since)));
  const orders = await db
    .select()
    .from(storeOrder)
    .where(
      and(
        inArray(storeOrder.entityCode, codes),
        or(eq(storeOrder.isOpen, true), inArray(storeOrder.id, recentIds), sql`(${storeOrder.goodsIn}->>'on') >= ${sinceDay}`),
      ),
    )
    .orderBy(asc(storeOrder.expected), asc(storeOrder.orderedOn), asc(storeOrder.id));
  const receipts = orders.length
    ? await db
        .select({
          id: storeReceipt.id,
          orderId: storeReceipt.orderId,
          result: storeReceipt.result,
          ddt: storeReceipt.ddt,
          reason: storeReceipt.reason,
          note: storeReceipt.note,
          lines: storeReceipt.lines,
          byName: storeReceipt.byName,
          createdAt: storeReceipt.createdAt,
          docType: storeReceipt.docType,
          pallets: storeReceipt.pallets,
          colli: storeReceipt.colli,
          docAmount: storeReceipt.docAmount,
          hasPhoto: sql<boolean>`${storeReceipt.photo} is not null`,
          bolla: storeReceipt.bolla,
        })
        .from(storeReceipt)
        .where(
          inArray(
            storeReceipt.orderId,
            orders.map((o) => o.id),
          ),
        )
        .orderBy(desc(storeReceipt.id))
    : [];
  const bookingIds = orders.map((o) => o.bookingId).filter((x): x is number => x != null);
  const bookings = bookingIds.length
    ? await db
        .select({ id: booking.id, code: booking.code, status: booking.status, startAt: booking.startAt, endAt: booking.endAt, slot: booking.slot, pallets: booking.pallets, parcels: booking.parcels })
        .from(booking)
        .where(inArray(booking.id, bookingIds))
    : [];
  const bookingOf = (id: number | null) => {
    const b = id == null ? null : bookings.find((x) => x.id === id);
    if (!b || !LIVE_STATUSES.includes(b.status) && b.status !== "completed") return null;
    return { id: b.id, code: b.code, status: b.status, date: localDate(b.startAt, TZ), slot: b.slot, time: localTime(b.startAt, TZ), endTime: localTime(b.endAt, TZ), pallets: b.pallets, parcels: b.parcels };
  };
  const today = localDate(now, TZ);
  const view = orders.map((o) => ({
    id: o.id,
    /** The store the order is for: another store of the same dock (BMS at SAN FILIPPO) is shown with its name. */
    entityCode: o.entityCode,
    store: names.get(o.entityCode) ?? String(o.entityCode),
    supplier: o.supplier,
    orderedOn: o.orderedOn,
    expected: o.expected,
    status: o.status,
    isOpen: o.isOpen,
    late: lateOf(o, today),
    amount: o.amount,
    boxes: o.boxes,
    note: o.note,
    orderNo: o.orderNo,
    manual: o.manual,
    booking: bookingOf(o.bookingId),
    lines: o.lines,
    goodsIn: o.goodsIn ?? null,
    receipts: receipts
      .filter((r) => r.orderId === o.id)
      .map((r) => ({
        id: r.id,
        result: r.result,
        ddt: r.ddt,
        reason: r.reason,
        note: r.note,
        lines: r.lines,
        byName: r.byName,
        at: r.createdAt,
        docType: r.docType,
        pallets: r.pallets,
        colli: r.colli,
        amount: r.docAmount,
        hasPhoto: r.hasPhoto,
        bolla: bollaSummary(r.bolla),
      })),
  }));
  return {
    today,
    /** The stores of this dock (more than one at SAN FILIPPO: 3 and BMS 0). */
    dock: codes.map((c) => ({ code: c, name: names.get(c) ?? String(c) })),
    receivers: await receiversOf(db, code),
    open: view.filter((o) => o.isOpen),
    recent: view.filter((o) => o.receipts.some((r) => r.at >= since)),
    /** «Non arrivati»: orders loaded in the ERP in the last RECENT_DAYS days with lines short or missing. */
    notArrived: view
      .filter((o) => o.goodsIn?.on && o.goodsIn.on >= sinceDay && missingLines(o.goodsIn).length)
      .map((o) => ({ id: o.id, supplier: o.supplier, orderedOn: o.orderedOn, orderNo: o.orderNo, on: o.goodsIn!.on, invoices: o.goodsIn!.invoices, lines: missingLines(o.goodsIn) }))
      .sort((a, b) => a.supplier.localeCompare(b.supplier) || (b.on ?? "").localeCompare(a.on ?? "")),
  };
}

/** For «Oggi»: how many deliveries the store waits for, and how many are late. */
export async function arrivalsCount(db: Db, code: number, now = new Date()) {
  const rows = await db
    .select({ expected: storeOrder.expected, isOpen: storeOrder.isOpen, status: storeOrder.status })
    .from(storeOrder)
    .where(and(inArray(storeOrder.entityCode, await dockCodes(db, code)), eq(storeOrder.isOpen, true)));
  const today = localDate(now, TZ);
  return { open: rows.length, late: rows.filter((o) => lateOf(o, today)).length, refused: rows.filter((o) => o.status === "stuck").length };
}

const photoSchema = z
  .string()
  .max(Math.ceil((PHOTO_MAX * 4) / 3) + 8)
  .transform((s, ctx) => {
    const b = Buffer.from(s, "base64");
    if (b.length < 100 || b[0] !== 0xff || b[1] !== 0xd8) {
      ctx.addIssue({ code: "custom", message: "La foto deve essere un JPEG" });
      return z.NEVER;
    }
    return b;
  });

/** Who registers: a signed-in store user (web) or the store's scanner. */
export type ArrivalActor = SessionUser | { device: { id: number; name: string; entityCode: number | null } };

/** Checks the actor may act for store `code`; → who it is, for the records. */
export async function actorOf(db: Db, who: ArrivalActor, code: number): Promise<{ userId: number | null; device: string | null; label: string }> {
  if ("device" in who) {
    if (who.device.entityCode == null || who.device.entityCode !== code) throw new BookingError("FORBIDDEN", "Questo scanner non è di questo negozio");
    return { userId: null, device: who.device.name, label: who.device.name };
  }
  assertCanAccessStore(who, code);
  if (!isStoreRole(who.role) && who.role !== "admin") throw new BookingError("FORBIDDEN", "Only the store's people register deliveries");
  const [me] = await db.select({ name: appUser.name }).from(appUser).where(eq(appUser.id, who.id));
  return { userId: who.id, device: null, label: me?.name ?? `user ${who.id}` };
}

/** The names of who receives goods in this store, the most used lately first. */
export async function receiversOf(db: Db, code: number) {
  const rows = await db
    .select({ name: storeReceiver.name })
    .from(storeReceiver)
    .where(eq(storeReceiver.entityCode, code))
    .orderBy(desc(storeReceiver.lastUsedAt))
    .limit(40);
  return rows.map((r) => r.name);
}

/**
 * The photo of a receipt's delivery note (JPEG), or null: page 1 (default) or a later page. `code` limits it to the
 * stores of one dock (null = any, for the office).
 */
export async function receiptPhoto(db: Db, id: number, code: number | null, page = 1) {
  const [r] = await db
    .select({ photo: storeReceipt.photo, entityCode: storeReceipt.entityCode })
    .from(storeReceipt)
    .where(eq(storeReceipt.id, id));
  if (!r || (code != null && !(await dockCodes(db, code)).includes(r.entityCode))) return null;
  if (page <= 1) return r.photo ?? null;
  const [p] = await db
    .select({ photo: storeReceiptPage.photo })
    .from(storeReceiptPage)
    .where(and(eq(storeReceiptPage.receiptId, id), eq(storeReceiptPage.page, page)));
  return p?.photo ?? null;
}

/** What the office and the store see of the bolla check (not the text read). */
export function bollaSummary(b: BollaCheck | null | undefined) {
  if (!b) return null;
  return { readable: b.readable, damaged: b.damaged, tries: b.tries, ddtNo: b.ddtNo, ddtDate: b.ddtDate, supplierMatch: b.supplierMatch, pages: b.pages };
}

export const MAX_PAGES = 3;
const bollaSchema = z.object({
  readable: z.boolean(),
  damaged: z.boolean().default(false),
  tries: z.number().int().min(1).max(50),
  lines: z.number().int().min(0).max(5000),
  chars: z.number().int().min(0).max(200_000),
  ddtNo: z.string().trim().max(40).nullable().default(null),
  ddtDate: z.string().trim().max(20).nullable().default(null),
  supplierMatch: z.boolean().nullable().default(null),
  text: z.string().max(8000).default(""),
});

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
    /** Who received the goods (a name of the store's list, or a new one: kept after the registration). */
    receiver: z.string().trim().min(2, "Scegli chi ha ricevuto la merce").max(60),
    docType: z.enum(DOC_TYPES).optional(),
    pallets: z.number().int().min(0).max(MAX_PALLETS).default(0),
    colli: z.number().int().min(0).max(MAX_COLLI).default(0),
    amount: z.number().finite().min(0).max(1_000_000).optional(),
    /** Photo of the delivery note (base64 JPEG): required unless the goods were refused. */
    photo: photoSchema.optional(),
    /** The pages after the first (base64 JPEG), at most MAX_PAGES - 1. */
    pages: z.array(photoSchema).max(MAX_PAGES - 1).default([]),
    /** What the scanner read on the note (the web app sends none). */
    bolla: bollaSchema.optional(),
  })
  .superRefine((v, ctx) => {
    if (v.result !== "refused" && !v.photo) ctx.addIssue({ code: "custom", message: "Fai la foto della bolla", path: ["photo"] });
    if (v.pages.length && !v.photo) ctx.addIssue({ code: "custom", message: "Manca la prima pagina della bolla", path: ["photo"] });
    // the scanner lets a delivery go on only with a readable note (2026-12-21: no «Bolla rovinata» any more —
    // after three bad photos the store registers it on the site, where the office looks at the photo)
    if (v.bolla && !v.bolla.readable)
      ctx.addIssue({ code: "custom", message: "La bolla non si legge: rifai la foto o registra l'arrivo dal sito", path: ["bolla"] });
    // colli / bancali may stay 0 (2026-12-26: «默认0，不用填数字»): the note (photo) is what counts
    if (v.result === "refused" && !v.reason) ctx.addIssue({ code: "custom", message: "Scegli il motivo del rifiuto", path: ["reason"] });
    if (v.result === "refused" && v.reason === "other" && !v.note) ctx.addIssue({ code: "custom", message: "Scrivi il motivo del rifiuto", path: ["note"] });
  });

/**
 * The store says what arrived. full = every line as ordered; partial = the counts by line (a line not sent
 * counts as ordered); refused = nothing taken, with a reason. The result is recomputed from the counts:
 * «full» with a short line becomes partial, «partial» with every line complete becomes full. «Partial» with only a note
 * (no counts: the scanner writes «Cosa manca?») stays partial and the order stays open (2026-12-29).
 */
export async function addReceipt(db: Db, who: ArrivalActor, code: number, orderId: number, raw: unknown, now = new Date()) {
  const actor = await actorOf(db, who, code);
  const parsed = receiptSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", z.prettifyError(parsed.error));
  const v = parsed.data;

  const [done] = await db
    .select({ id: storeReceipt.id, orderId: storeReceipt.orderId, result: storeReceipt.result })
    .from(storeReceipt)
    .where(eq(storeReceipt.idemKey, v.key));
  if (done) {
    if (done.orderId !== orderId) throw new BookingError("CONFLICT", "This key belongs to another delivery");
    return { id: done.id, result: done.result, repeated: true };
  }
  // an order of this store, or of a store of the same dock (store 3 receives the BMS orders)
  const o = await dockOrder(db, code, orderId);
  if (!o.isOpen) throw new BookingError("CONFLICT", "Questo ordine è già chiuso");
  // Sanity (数量 / 金额合理性): boxes far over the order, an amount far over the order's are typos.
  if (o.boxes > 0 && v.colli > overLimit(o.boxes) && v.colli > 20) throw new BookingError("VALIDATION", `${v.colli} colli su ${o.boxes} ordinati: controlla il numero`);
  if (v.amount != null && o.amount != null && o.amount > 0 && v.amount > Math.max(o.amount * 3, o.amount + 500)) {
    throw new BookingError("VALIDATION", `Importo € ${v.amount} contro € ${o.amount} dell'ordine: controlla il numero`);
  }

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
  // An order without lines (added by the store) keeps what the store chose.
  // «Partial» without counts was accepted for its note (above): the lines can't say it, the store did.
  const result: ReceiptResult = refused ? "refused" : !o.lines.length ? v.result : short || (v.result === "partial" && !v.lines.length) ? "partial" : "full";

  const status: StoreOrderStatus = result === "full" ? "arrived" : result === "partial" ? "partial" : "stuck";
  try {
    const saved = await db.transaction(async (tx) => {
      const [r] = await tx
        .insert(storeReceipt)
        .values({
          orderId,
          // the order's store (a BMS order received at SAN FILIPPO is BMS's receipt)
          entityCode: o.entityCode,
          result,
          ddt: v.ddt || v.bolla?.ddtNo || null,
          reason: refused ? (v.reason ?? null) : null,
          note: v.note || null,
          lines,
          byUserId: actor.userId,
          byName: v.receiver,
          idemKey: v.key,
          docType: v.docType ?? null,
          pallets: v.pallets || null,
          colli: v.colli || null,
          docAmount: v.amount ?? null,
          photo: v.photo ?? null,
          device: actor.device,
          createdAt: now,
          bolla: v.bolla ? { ...v.bolla, pages: v.photo ? 1 + v.pages.length : 0 } : null,
        })
        .returning({ id: storeReceipt.id });
      if (v.pages.length) await tx.insert(storeReceiptPage).values(v.pages.map((photo, k) => ({ receiptId: r.id, page: k + 2, photo })));
      await tx.execute(sql`
        insert into store_receiver (entity_code, name, created_at, last_used_at) values (${code}, ${v.receiver}, ${now}, ${now})
        on conflict (entity_code, lower(name)) do update set last_used_at = excluded.last_used_at`);
      await tx
        .update(storeOrder)
        .set({ status, isOpen: result !== "full", updatedAt: now })
        .where(eq(storeOrder.id, orderId));
      await tx.insert(auditLog).values({
        userId: actor.userId,
        action: "store.receipt",
        target: `store_order:${orderId}`,
        details: {
          store: code,
          receipt: r.id,
          result,
          supplier: o.supplier,
          missing: lines.filter((l) => l.got < l.ordered).length,
          by: actor.label,
          receiver: v.receiver,
          bolla: v.bolla ? (v.bolla.damaged ? "damaged" : v.bolla.readable ? "readable" : "unreadable") : null,
          at: o.entityCode !== code ? code : undefined,
        },
      });
      return { id: r.id, result, repeated: false };
    });
    if (o.bookingId) await closeBooking(db, o.bookingId, result, `${v.receiver} (${actor.label})`, v.reason ?? null, now);
    return saved;
  } catch (e) {
    // Two taps at once with the same key: the first one won.
    if (pgErrorCode(e) === PG_UNIQUE_VIOLATION) {
      const [r] = await db.select({ id: storeReceipt.id, result: storeReceipt.result }).from(storeReceipt).where(eq(storeReceipt.idemKey, v.key));
      if (r) return { id: r.id, result: r.result, repeated: true };
    }
    throw e;
  }
}

/** The store's booking of a delivered order is done: unloaded (full / partial) or refused. Best effort. */
async function closeBooking(db: Db, bookingId: number, result: ReceiptResult, by: string, reason: string | null, now: Date) {
  try {
    const [b] = await db.select({ status: booking.status }).from(booking).where(eq(booking.id, bookingId));
    if (!b || !LIVE_STATUSES.includes(b.status)) return;
    const to = result === "refused" ? "refused" : "completed";
    const path = pathTo(b.status, to);
    if (!path) return;
    const note = `Negozio · ${by}${reason ? ` · ${reason}` : ""}`.slice(0, 500);
    for (const step of path) await transitionBooking(db, { bookingId, to: step, actor: { type: "system" }, note }, now);
  } catch {
    // the receipt is what counts; the warehouse board can still be corrected by hand
  }
}
