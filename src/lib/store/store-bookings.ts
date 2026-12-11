import { randomBytes } from "node:crypto";
import { and, eq, gte, sql } from "drizzle-orm";
import { z } from "zod";
import type { Db } from "@/db/client";
import { auditLog, booking, entity, storeOrder } from "@/db/schema";
import { BookingError } from "@/lib/booking/errors";
import { createBooking, getCalendar, transitionBooking } from "@/lib/booking/service";
import { addDays, localDate } from "@/lib/time";
import { actorOf, TZ, type ArrivalActor } from "./arrivals";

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

/** The calendar of the store's dock: the next two months, half days with the places still free. */
export async function arrivalCalendar(db: Db, who: ArrivalActor, code: number, now = new Date()) {
  await actorOf(db, who, code);
  const today = localDate(now, TZ);
  const days = await getCalendar(db, code, today, CALENDAR_DAYS, now);
  return {
    today,
    last: addDays(today, CALENDAR_DAYS - 1),
    days: days.map((d) => ({
      date: d.date,
      slots: d.slots.map((s) => ({ slot: s.slot, time: s.opens, endTime: s.closes, capacity: s.capacity, free: s.free })),
    })),
  };
}

const bookSchema = z.object({
  date: ymd,
  slot: z.enum(["am", "pm"]),
  pallets: z.number().int().min(0).max(33).default(0),
  colli: z.number().int().min(0).max(999).default(0),
  note: z.string().trim().max(300).optional(),
});

/** The smallest vehicle the warehouse board expects for this load (the half-day places are what limit). */
export function vehicleFor(pallets: number, colli: number): "parcel" | "van" | "truck" | "semi" {
  if (pallets === 0 && colli <= 20) return "parcel";
  if (pallets <= 6) return "van";
  if (pallets <= 18) return "truck";
  return "semi";
}

async function openOrder(db: Db, code: number, orderId: number) {
  const [o] = await db
    .select()
    .from(storeOrder)
    .where(and(eq(storeOrder.id, orderId), eq(storeOrder.entityCode, code)));
  if (!o) throw new BookingError("NOT_FOUND", "Ordine non trovato");
  if (!o.isOpen) throw new BookingError("CONFLICT", "Questo ordine è già chiuso");
  return o;
}

async function cancelLive(db: Db, bookingId: number | null, note: string, now: Date) {
  if (!bookingId) return false;
  const [b] = await db.select({ status: booking.status }).from(booking).where(eq(booking.id, bookingId));
  if (!b) return false;
  if (b.status === "arrived" || b.status === "unloading") throw new BookingError("CONFLICT", "Il camion è già arrivato: registra l'arrivo");
  if (b.status !== "requested" && b.status !== "confirmed") return false;
  await transitionBooking(db, { bookingId, to: "cancelled", actor: { type: "system" }, note }, now);
  return true;
}

/** Books (or moves) the unloading of an order: date + morning / afternoon. → the booking. */
export async function bookArrival(db: Db, who: ArrivalActor, code: number, orderId: number, raw: unknown, now = new Date()) {
  const actor = await actorOf(db, who, code);
  const parsed = bookSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", z.prettifyError(parsed.error));
  const v = parsed.data;
  const o = await openOrder(db, code, orderId);
  const [st] = await db.select({ name: entity.name }).from(entity).where(eq(entity.code, code));
  const by = `${st?.name ?? code} · ${actor.label}`;
  const moved = await cancelLive(db, o.bookingId, `Spostato dal negozio · ${actor.label}`, now);
  const created = await createBooking(
    db,
    {
      entityCode: code,
      date: v.date,
      slot: v.slot,
      vehicleType: vehicleFor(v.pallets, v.colli),
      pallets: v.pallets,
      // Not known yet on the phone: one parcel, so the board shows the delivery (the places are what limit).
      parcels: v.colli || (v.pallets ? 0 : 1),
      carrierName: o.supplier,
      contactEmail: "",
      supplier: o.supplier,
      orderNo: o.orderNo ?? o.extId,
      notes: [`Prenotato dal negozio · ${actor.label}`, v.note].filter(Boolean).join(" · "),
      lang: "it",
    },
    { now, staff: { by: `Negozio ${by}` } },
  );
  await db.update(storeOrder).set({ bookingId: created.id, updatedAt: now }).where(eq(storeOrder.id, o.id));
  await db.insert(auditLog).values({
    userId: actor.userId,
    action: moved ? "store.booking_moved" : "store.booking",
    target: `store_order:${o.id}`,
    details: { store: code, booking: created.id, code: created.code, date: v.date, slot: v.slot, supplier: o.supplier, by: actor.label },
  });
  return { id: created.id, code: created.code, date: v.date, slot: v.slot, moved };
}

/** Cancels the store's booking of an order (the order stays). */
export async function cancelArrivalBooking(db: Db, who: ArrivalActor, code: number, orderId: number, now = new Date()) {
  const actor = await actorOf(db, who, code);
  const o = await openOrder(db, code, orderId);
  if (!o.bookingId) throw new BookingError("NOT_FOUND", "Questo ordine non ha una prenotazione");
  await cancelLive(db, o.bookingId, `Annullato dal negozio · ${actor.label}`, now);
  await db.update(storeOrder).set({ bookingId: null, updatedAt: now }).where(eq(storeOrder.id, o.id));
  await db.insert(auditLog).values({
    userId: actor.userId,
    action: "store.booking_cancelled",
    target: `store_order:${o.id}`,
    details: { store: code, booking: o.bookingId, supplier: o.supplier, by: actor.label },
  });
  return { ok: true };
}

const manualSchema = z.object({
  supplier: z.string().trim().min(2, "Scrivi il fornitore").max(120),
  orderNo: z.string().trim().max(60).optional(),
  colli: z.number().int().min(0).max(5000).default(0),
  amount: z.number().finite().min(0).max(100_000).optional(),
  note: z.string().trim().max(300).optional(),
});

/** Adds an order the program does not know (phone order, unexpected delivery). → {id} */
export async function addManualOrder(db: Db, who: ArrivalActor, code: number, raw: unknown, now = new Date()) {
  const actor = await actorOf(db, who, code);
  const parsed = manualSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", z.prettifyError(parsed.error));
  const v = parsed.data;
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

/** Suppliers the stores ordered from lately, for the «add an order» suggestions. */
export async function recentSuppliers(db: Db, now = new Date()) {
  const since = addDays(localDate(now, TZ), -180);
  const rows = await db
    .selectDistinct({ supplier: storeOrder.supplier })
    .from(storeOrder)
    .where(gte(storeOrder.orderedOn, since));
  return rows.map((r) => r.supplier).sort((a, b) => a.localeCompare(b, "it"));
}

