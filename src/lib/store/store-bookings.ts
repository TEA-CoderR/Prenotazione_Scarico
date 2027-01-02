import { randomBytes } from "node:crypto";
import { and, asc, eq, gte, inArray, lt, notInArray, sql } from "drizzle-orm";
import { z } from "zod";
import type { Db } from "@/db/client";
import { auditLog, booking, entity, productInfo, storeOrder, storeReceipt } from "@/db/schema";
import { BookingError } from "@/lib/booking/errors";
import { createBooking, FREED_STATUSES, getCalendar, loadSiteContext, transitionBooking } from "@/lib/booking/service";
import { addDays, localDate, localTime, zonedToUtc } from "@/lib/time";
import { actorOf, dockCodes, dockOrder, TZ, type ArrivalActor } from "./arrivals";

/**
 * «Arrivi» phase 2, the store's side of the unloading bookings.
 *
 * Today most suppliers still phone the store: the store picks the day and the half day on a calendar (two
 * months ahead, the same places per half day as the warehouse board: a store booking is a real booking,
 * confirmed at once, carrying the order number so the purchasing program finds it). Moving a booking cancels
 * the old one first. A delivery the program does not know about (a phone order, a supplier that just turned
 * up) is added by the store as a manual order: it can be booked and received like the others, and the program
 * reads it with its receipt.
 */

export const CALENDAR_DAYS = 61;
const ymd = z.string().regex(/^\d{4}-\d{2}-\d{2}$/);

/**
 * The calendar of the store's dock: the next two months, half days with the places still free. `weekend` = Saturday and Sunday
 * open too (the scanner asks for them since 2027-01-02; older apps do not and see them closed as before).
 */
export async function arrivalCalendar(db: Db, who: ArrivalActor, code: number, now = new Date(), weekend = false) {
  await actorOf(db, who, code);
  const today = localDate(now, TZ);
  const days = await getCalendar(db, code, today, CALENDAR_DAYS, now, { weekend });
  return {
    today,
    last: addDays(today, CALENDAR_DAYS - 1),
    days: days.map((d) => ({
      date: d.date,
      slots: d.slots.map((s) => ({ slot: s.slot, time: s.opens, endTime: s.closes, capacity: s.capacity, free: s.free })),
    })),
  };
}

/**
 * «Calendario» of the store web app (2026-12-21): the unloading bookings of the store's dock from `from` for `days`
 * days (a month grid = 42, a week = 7, a day = 1), whoever made them (the store, the scanner, the purchasing
 * program, the carrier on the site), with the places still free per half day. At SAN FILIPPO the BMS bookings are
 * there too (same dock). Cancelled / rejected bookings are left out.
 */
export async function dockCalendar(db: Db, who: ArrivalActor, code: number, fromRaw: string | null, daysRaw: number, now = new Date()) {
  await actorOf(db, who, code);
  const today = localDate(now, TZ);
  const from = fromRaw && /^\d{4}-\d{2}-\d{2}$/.test(fromRaw) ? fromRaw : today;
  const days = Number.isInteger(daysRaw) ? Math.max(1, Math.min(42, daysRaw)) : 7;
  const ctx = await loadSiteContext(db, code);
  const codes = await dockCodes(db, code);
  const ents = await db.select({ id: entity.id, code: entity.code, name: entity.name }).from(entity).where(eq(entity.siteId, ctx.siteId));
  const cal = await getCalendar(db, code, from, days, now);
  const rows = await db
    .select({
      id: booking.id,
      code: booking.code,
      status: booking.status,
      startAt: booking.startAt,
      endAt: booking.endAt,
      slot: booking.slot,
      entityId: booking.entityId,
      supplier: booking.supplier,
      carrier: booking.carrierName,
      pallets: booking.pallets,
      parcels: booking.parcels,
      orderNo: booking.orderNo,
      notes: booking.notes,
    })
    .from(booking)
    .where(
      and(
        eq(booking.siteId, ctx.siteId),
        notInArray(booking.status, FREED_STATUSES),
        gte(booking.startAt, zonedToUtc(from, "00:00", TZ)),
        lt(booking.startAt, zonedToUtc(addDays(from, days), "00:00", TZ)),
      ),
    )
    .orderBy(asc(booking.startAt), asc(booking.id));
  const orders = rows.length
    ? await db
        .select({ id: storeOrder.id, bookingId: storeOrder.bookingId, entityCode: storeOrder.entityCode, orderNo: storeOrder.orderNo, boxes: storeOrder.boxes, isOpen: storeOrder.isOpen })
        .from(storeOrder)
        .where(inArray(storeOrder.bookingId, rows.map((r) => r.id)))
    : [];
  const ent = new Map(ents.map((e) => [e.id, e]));
  const nameOf = new Map(ents.map((e) => [e.code, e.name]));
  return {
    today,
    from,
    days: cal.map((d) => ({ date: d.date, slots: d.slots.map((x) => ({ slot: x.slot, time: x.opens, endTime: x.closes, capacity: x.capacity, free: x.free })) })),
    bookings: rows
      .map((r) => {
        const e = ent.get(r.entityId);
        const os = orders.filter((o) => o.bookingId === r.id && codes.includes(o.entityCode));
        const time = localTime(r.startAt, TZ);
        return {
          id: r.id,
          code: r.code,
          status: r.status,
          date: localDate(r.startAt, TZ),
          slot: r.slot ?? (time < "13:00" ? "am" : "pm"),
          time,
          endTime: localTime(r.endAt, TZ),
          entityCode: e?.code ?? null,
          store: e?.name ?? "",
          supplier: r.supplier || r.carrier,
          carrier: r.carrier,
          pallets: r.pallets,
          parcels: r.parcels,
          orderNo: r.orderNo,
          /** the store's orders on this truck (none = a carrier's booking the program has not matched yet) */
          orders: os.map((o) => ({ id: o.id, orderNo: o.orderNo, store: nameOf.get(o.entityCode) ?? String(o.entityCode), boxes: o.boxes, isOpen: o.isOpen })),
        };
      })
      // only this dock's stores (a site can host stores of another dock in the future)
      .filter((b) => b.entityCode == null || codes.includes(b.entityCode)),
  };
}

const bookSchema = z.object({
  date: ymd,
  /** the whole day (2026-12-26); older apps still send am / pm: booked for the day all the same */
  slot: z.enum(["am", "pm", "day"]).default("day"),
  pallets: z.number().int().min(0).max(33).default(0),
  colli: z.number().int().min(0).max(999).default(0),
  note: z.string().trim().max(300).optional(),
  /** Other open orders that come on the same truck (same dock): one booking, one place, for all of them. */
  also: z.array(z.number().int().positive()).max(9).default([]),
});

/** The smallest vehicle the warehouse board expects for this load (the half-day places are what limit). */
export function vehicleFor(pallets: number, colli: number): "parcel" | "van" | "truck" | "semi" {
  if (pallets === 0 && colli <= 20) return "parcel";
  if (pallets <= 6) return "van";
  if (pallets <= 18) return "truck";
  return "semi";
}

/** An open order of the dock of `code` (store 3 books the BMS orders too, see dockCodes). */
async function openOrder(db: Db, code: number, orderId: number) {
  const o = await dockOrder(db, code, orderId);
  if (!o.isOpen) throw new BookingError("CONFLICT", "Questo ordine è già chiuso");
  return o;
}

/** Cancels a live booking; every order that shared it (one truck, several orders) loses it. */
async function cancelLive(db: Db, bookingId: number | null, note: string, now: Date) {
  if (!bookingId) return false;
  const [b] = await db.select({ status: booking.status }).from(booking).where(eq(booking.id, bookingId));
  if (!b) return false;
  if (b.status === "arrived" || b.status === "unloading") throw new BookingError("CONFLICT", "Il camion è già arrivato: registra l'arrivo");
  if (b.status !== "requested" && b.status !== "confirmed") return false;
  await transitionBooking(db, { bookingId, to: "cancelled", actor: { type: "system" }, note }, now);
  await db.update(storeOrder).set({ bookingId: null, updatedAt: now }).where(eq(storeOrder.bookingId, bookingId));
  return true;
}

/**
 * Books (or moves) the unloading of an order: date + morning / afternoon. → the booking. `also` = other orders
 * coming on the same truck: they share the one booking (one place on the dock), and its order number lists them all.
 */
export async function bookArrival(db: Db, who: ArrivalActor, code: number, orderId: number, raw: unknown, now = new Date()) {
  const actor = await actorOf(db, who, code);
  const parsed = bookSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", z.prettifyError(parsed.error));
  const v = parsed.data;
  const o = await openOrder(db, code, orderId);
  const others = [];
  for (const id of new Set(v.also.filter((id) => id !== orderId))) others.push(await openOrder(db, code, id));
  const all = [o, ...others];
  const [st] = await db.select({ name: entity.name }).from(entity).where(eq(entity.code, code));
  const by = `${st?.name ?? code} · ${actor.label}`;
  const old = [...new Set(all.map((x) => x.bookingId).filter((x): x is number => x != null))];
  // a truck already at the dock cannot be moved (checked before the new booking is made)
  if (old.length) {
    const live = await db.select({ status: booking.status }).from(booking).where(inArray(booking.id, old));
    if (live.some((b) => b.status === "arrived" || b.status === "unloading")) throw new BookingError("CONFLICT", "Il camion è già arrivato: registra l'arrivo");
  }
  const colli = v.colli || Math.round(all.reduce((s, x) => s + (x.boxes || 0), 0));
  const created = await createBooking(
    db,
    {
      // the first order's store: BMS and SAN FILIPPO share the dock, so the places are the same
      entityCode: o.entityCode,
      date: v.date,
      slot: "day",
      vehicleType: vehicleFor(v.pallets, v.colli),
      pallets: v.pallets,
      // Not known yet on the phone: one parcel, so the board shows the delivery (the places are what limit).
      parcels: Math.min(999, colli || (v.pallets ? 0 : 1)),
      carrierName: o.supplier,
      contactEmail: "",
      supplier: o.supplier,
      orderNo: all.map((x) => x.orderNo ?? x.extId).join(", ").slice(0, 60),
      notes: [`Prenotato dal negozio · ${actor.label}`, v.note].filter(Boolean).join(" · "),
      lang: "it",
    },
    { now, staff: { by: `Negozio ${by}` }, weekend: true },
  );
  // the new place is taken: only now the old one is let go (a refused move keeps the booking it had)
  let moved = false;
  for (const bid of old) moved = (await cancelLive(db, bid, `Spostato dal negozio · ${actor.label}`, now)) || moved;
  await db.update(storeOrder).set({ bookingId: created.id, updatedAt: now }).where(inArray(storeOrder.id, all.map((x) => x.id)));
  await db.insert(auditLog).values({
    userId: actor.userId,
    action: moved ? "store.booking_moved" : "store.booking",
    target: `store_order:${o.id}`,
    details: { store: code, booking: created.id, code: created.code, date: v.date, slot: created.slot, supplier: o.supplier, by: actor.label, orders: all.map((x) => x.id) },
  });
  return { id: created.id, code: created.code, date: v.date, slot: created.slot, moved, orders: all.map((x) => x.id) };
}

/** The notes the app writes by itself when it adds an order only to book its unloading (calendar, scanner). */
const AUTO_NOTES = ["Prenotato dal calendario", "Prenotato al telefono"];

/**
 * An order added by the store that holds nothing but the supplier's name (no number, boxes, amount, own note or
 * receipt): it was only there to carry the booking, so it goes away with it (user 2027-01-02: the test orders
 * stayed in «Ordini» after their booking was cancelled, and nothing ever closed them).
 */
const isBookingOnly = (o: { manual: boolean; orderNo: string | null; amount: number | null; boxes: number; note: string | null }) =>
  o.manual && !o.orderNo && o.amount == null && !o.boxes && (!o.note || AUTO_NOTES.includes(o.note));

/** Of these orders, the ones without any receipt. */
async function withoutReceipts(db: Db, ids: number[]) {
  if (!ids.length) return [];
  const got = new Set((await db.select({ id: storeReceipt.orderId }).from(storeReceipt).where(inArray(storeReceipt.orderId, ids))).map((r) => r.id));
  return ids.filter((id) => !got.has(id));
}

/**
 * Cancels the store's booking of an order. The order stays, except the ones that were added only to carry the
 * booking (isBookingOnly): those are closed too. → removed = is this order gone from the list
 */
export async function cancelArrivalBooking(db: Db, who: ArrivalActor, code: number, orderId: number, now = new Date()) {
  const actor = await actorOf(db, who, code);
  const o = await openOrder(db, code, orderId);
  if (!o.bookingId) throw new BookingError("NOT_FOUND", "Questo ordine non ha una prenotazione");
  const shared = await db.select().from(storeOrder).where(and(eq(storeOrder.bookingId, o.bookingId), eq(storeOrder.isOpen, true)));
  await cancelLive(db, o.bookingId, `Annullato dal negozio · ${actor.label}`, now);
  // a booking that was already over: the orders that shared it let go of it too
  await db.update(storeOrder).set({ bookingId: null, updatedAt: now }).where(eq(storeOrder.bookingId, o.bookingId));
  const removed = await withoutReceipts(db, shared.filter(isBookingOnly).map((x) => x.id));
  if (removed.length) await db.update(storeOrder).set({ isOpen: false, status: "closed", updatedAt: now }).where(inArray(storeOrder.id, removed));
  await db.insert(auditLog).values({
    userId: actor.userId,
    action: "store.booking_cancelled",
    target: `store_order:${o.id}`,
    details: { store: code, booking: o.bookingId, supplier: o.supplier, by: actor.label, removed },
  });
  return { ok: true, removed: removed.includes(o.id) };
}

/**
 * «Annulla ordine»: takes an order the store added itself off the list (added by mistake, a test). Never an order
 * of the purchasing program, nor one with a receipt. Its booking is cancelled too, unless other orders come on the
 * same truck. The row stays in the database, closed.
 */
export async function cancelManualOrder(db: Db, who: ArrivalActor, code: number, orderId: number, now = new Date()) {
  const actor = await actorOf(db, who, code);
  const o = await openOrder(db, code, orderId);
  if (!o.manual) throw new BookingError("FORBIDDEN", "Questo ordine è dell'ufficio acquisti: si annulla solo dal programma");
  if (!(await withoutReceipts(db, [o.id])).length) throw new BookingError("CONFLICT", "Questo ordine ha già un arrivo registrato");
  if (o.bookingId) {
    const shared = await db.select({ id: storeOrder.id }).from(storeOrder).where(eq(storeOrder.bookingId, o.bookingId));
    if (shared.length === 1) await cancelLive(db, o.bookingId, `Ordine annullato dal negozio · ${actor.label}`, now);
  }
  await db.update(storeOrder).set({ isOpen: false, status: "closed", bookingId: null, updatedAt: now }).where(eq(storeOrder.id, o.id));
  await db.insert(auditLog).values({
    userId: actor.userId,
    action: "store.manual_order_cancelled",
    target: `store_order:${o.id}`,
    details: { store: code, extId: o.extId, supplier: o.supplier, orderNo: o.orderNo, booking: o.bookingId, by: actor.label },
  });
  return { ok: true };
}

const manualSchema = z.object({
  supplier: z.string().trim().min(2, "Scrivi il fornitore").max(120),
  orderNo: z.string().trim().max(60).optional(),
  colli: z.number().int().min(0).max(5000).default(0),
  amount: z.number().finite().min(0).max(100_000).optional(),
  note: z.string().trim().max(300).optional(),
  /** For a store of the same dock (store 3 adds a BMS delivery: 0); default the store itself. */
  entityCode: z.number().int().min(0).max(9999).optional(),
});

/** Adds an order the program does not know (phone order, unexpected delivery). → {id} */
export async function addManualOrder(db: Db, who: ArrivalActor, code: number, raw: unknown, now = new Date()) {
  const actor = await actorOf(db, who, code);
  const parsed = manualSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", z.prettifyError(parsed.error));
  const v = parsed.data;
  if (v.entityCode != null && v.entityCode !== code) {
    if (!(await dockCodes(db, code)).includes(v.entityCode)) throw new BookingError("FORBIDDEN", "Questo negozio non riceve per quel negozio");
    code = v.entityCode;
  }
  // The same supplier and order number twice (double tap, two people): one order.
  const since = new Date(now.getTime() - 30 * 86_400_000);
  const [dup] = await db
    .select({ id: storeOrder.id })
    .from(storeOrder)
    .where(
      and(
        eq(storeOrder.entityCode, code),
        eq(storeOrder.manual, true),
        eq(storeOrder.isOpen, true),
        gte(storeOrder.createdAt, since),
        sql`lower(${storeOrder.supplier}) = lower(${v.supplier})`,
        sql`coalesce(${storeOrder.orderNo}, '') = ${v.orderNo ?? ""}`,
      ),
    );
  if (dup) throw new BookingError("CONFLICT", "Questo ordine è già in elenco");
  const extId = `NEG-${code}-${localDate(now, TZ).slice(2).replaceAll("-", "")}-${randomBytes(3).toString("hex").toUpperCase()}`;
  const [o] = await db
    .insert(storeOrder)
    .values({
      extId,
      entityCode: code,
      supplier: v.supplier,
      orderedOn: localDate(now, TZ),
      expected: null,
      status: "ordered",
      isOpen: true,
      amount: v.amount ?? null,
      boxes: v.colli,
      lines: [],
      note: v.note || null,
      orderNo: v.orderNo || null,
      manual: true,
      createdBy: actor.label,
      publishedAt: now,
      createdAt: now,
      updatedAt: now,
    })
    .returning({ id: storeOrder.id });
  await db.insert(auditLog).values({
    userId: actor.userId,
    action: "store.manual_order",
    target: `store_order:${o.id}`,
    details: { store: code, extId, supplier: v.supplier, orderNo: v.orderNo ?? null, by: actor.label },
  });
  return { id: o.id, extId };
}

/**
 * Every supplier name the stores may need when they book or add an order (2026-12-21: «SAI» must find SAIS even
 * when no order of SAIS was published): the stores' orders of the last two years, the bookings of the last year
 * and the ERP products' suppliers. Same name written twice (case, spaces) is kept once; sorted A→Z.
 */
export async function recentSuppliers(db: Db, now = new Date()) {
  const today = localDate(now, TZ);
  const [orders, booked, products] = await Promise.all([
    db.selectDistinct({ s: storeOrder.supplier }).from(storeOrder).where(gte(storeOrder.orderedOn, addDays(today, -730))),
    db.selectDistinct({ s: booking.supplier }).from(booking).where(gte(booking.startAt, new Date(now.getTime() - 365 * 86400_000))),
    db.selectDistinct({ s: productInfo.supplier }).from(productInfo),
  ]);
  return supplierList([...orders, ...booked, ...products].map((r) => r.s));
}

/** Clean, one per name (case and spaces do not count), A→Z. The first spelling met wins (orders come first). */
export function supplierList(names: (string | null | undefined)[]) {
  const seen = new Map<string, string>();
  for (const raw of names) {
    const n = (raw ?? "").replace(/\s+/g, " ").trim();
    const k = n.toUpperCase();
    if (n.length < 2 || seen.has(k)) continue;
    seen.set(k, n);
  }
  return [...seen.values()].sort((a, b) => a.localeCompare(b, "it"));
}

