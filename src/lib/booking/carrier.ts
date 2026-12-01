// Carrier-facing reads and actions: entity list, bookable days, manage-by-link, mails.
import { and, asc, eq, gte, isNull, lt, lte, notInArray, or } from "drizzle-orm";
import type { Db } from "@/db/client";
import { booking, bookingPolicy, closure, entity, notificationLog, openingHours, site, slotRule, type BookingStatus } from "@/db/schema";
import { renderBookingMail, type Lang, type MailKind } from "@/lib/mail/templates";
import type { Mailer } from "@/lib/mail/mailer";
import { bookableDateRange, halfDayOf, halfDayWindows } from "@/lib/scheduling/availability";
import { DEFAULT_SLOT_RULES, type SlotRule } from "@/lib/scheduling/duration";
import { addDays, isoWeekday, localDate, localTime, zonedToUtc } from "@/lib/time";
import { BookingError } from "./errors";
import { FREED_STATUSES, hashToken, loadSiteContext, transitionBooking } from "./service";

export interface EntityOption {
  code: number;
  name: string;
  siteName: string;
  siteAddress: string | null;
  /** Other entities unloading at the same site (0 ↔ 3). */
  sharedWith: string[];
}

export async function listEntities(db: Db): Promise<EntityOption[]> {
  const rows = await db
    .select({ code: entity.code, name: entity.name, siteId: site.id, siteName: site.name, siteAddress: site.address })
    .from(entity)
    .innerJoin(site, eq(site.id, entity.siteId))
    .where(and(eq(entity.isActive, true), eq(site.isActive, true)))
    .orderBy(asc(entity.code));
  return rows.map((r) => ({
    code: r.code,
    name: r.name,
    siteName: r.siteName,
    siteAddress: r.siteAddress,
    sharedWith: rows.filter((o) => o.siteId === r.siteId && o.code !== r.code).map((o) => o.name),
  }));
}

export interface BookableDay {
  date: string;
  open: boolean;
  /** Open, but morning and afternoon are both fully booked. */
  full: boolean;
}

/** Every date in the booking window, marked open/closed (weekend, holiday, no hours) and full. */
export async function getBookableDays(db: Db, entityCode: number, now: Date = new Date()): Promise<BookableDay[]> {
  const ctx = await loadSiteContext(db, entityCode);
  const { first, last } = bookableDateRange(now, ctx.tz, ctx.policy);
  const [hours, closed, held] = await Promise.all([
    db
      .select({ weekday: openingHours.weekday, opens: openingHours.opens, closes: openingHours.closes })
      .from(openingHours)
      .where(eq(openingHours.siteId, ctx.siteId)),
    db
      .select({ date: closure.date })
      .from(closure)
      .where(
        and(
          gte(closure.date, first),
          lte(closure.date, last),
          or(eq(closure.siteId, ctx.siteId), isNull(closure.siteId)),
        ),
      ),
    db
      .select({ startAt: booking.startAt })
      .from(booking)
      .where(
        and(
          eq(booking.siteId, ctx.siteId),
          notInArray(booking.status, FREED_STATUSES),
          gte(booking.startAt, zonedToUtc(first, "00:00", ctx.tz)),
          lt(booking.startAt, zonedToUtc(addDays(last, 1), "00:00", ctx.tz)),
        ),
      ),
  ]);
  const closedDates = new Set(closed.map((c) => c.date));
  const taken = new Map<string, number>(); // "YYYY-MM-DD:am" → places used
  for (const b of held) {
    const key = `${localDate(b.startAt, ctx.tz)}:${halfDayOf(localTime(b.startAt, ctx.tz))}`;
    taken.set(key, (taken.get(key) ?? 0) + 1);
  }
  const days: BookableDay[] = [];
  for (let d = first; d <= last; d = addDays(d, 1)) {
    const opening = hours
      .filter((h) => h.weekday === isoWeekday(d))
      .map((h) => ({ opens: h.opens.slice(0, 5), closes: h.closes.slice(0, 5) }));
    const open = opening.length > 0 && !closedDates.has(d);
    const windows = open ? halfDayWindows(d, ctx.tz, opening) : [];
    const full = windows.length > 0 && windows.every((w) => (taken.get(`${d}:${w.slot}`) ?? 0) >= ctx.policy.slotCapacity);
    days.push({ date: d, open, full });
  }
  return days;
}

export interface ManagedBooking {
  code: string;
  status: BookingStatus;
  lang: Lang;
  entityName: string;
  siteName: string;
  siteAddress: string | null;
  date: string;
  /** Half day booked; null = older booking at an exact time. */
  slot: "am" | "pm" | null;
  time: string;
  endTime: string;
  vehicleType: string;
  pallets: number;
  parcels: number;
  canCancel: boolean;
  /** ISO instant after which online cancellation is no longer possible. */
  cancelDeadline: string;
}

async function findByToken(db: Db, token: string) {
  if (!token || token.length > 100) return undefined;
  const [row] = await db
    .select({
      id: booking.id,
      code: booking.code,
      status: booking.status,
      lang: booking.lang,
      startAt: booking.startAt,
      endAt: booking.endAt,
      slot: booking.slot,
      vehicleType: booking.vehicleType,
      pallets: booking.pallets,
      parcels: booking.parcels,
      entityName: entity.name,
      siteName: site.name,
      siteAddress: site.address,
      tz: site.timezone,
      cancelCutoffHours: bookingPolicy.cancelCutoffHours,
    })
    .from(booking)
    .innerJoin(entity, eq(entity.id, booking.entityId))
    .innerJoin(site, eq(site.id, booking.siteId))
    .leftJoin(bookingPolicy, eq(bookingPolicy.siteId, booking.siteId))
    .where(eq(booking.manageTokenHash, hashToken(token)));
  return row;
}

export async function getBookingByToken(db: Db, token: string, now: Date = new Date()): Promise<ManagedBooking | null> {
  const r = await findByToken(db, token);
  if (!r) return null;
  const deadline = new Date(r.startAt.getTime() - (r.cancelCutoffHours ?? 12) * 3600_000);
  return {
    code: r.code,
    status: r.status,
    lang: r.lang,
    entityName: r.entityName,
    siteName: r.siteName,
    siteAddress: r.siteAddress,
    date: localDate(r.startAt, r.tz),
    slot: r.slot,
    time: localTime(r.startAt, r.tz),
    endTime: localTime(r.endAt, r.tz),
    vehicleType: r.vehicleType,
    pallets: r.pallets,
    parcels: r.parcels,
    canCancel: (r.status === "requested" || r.status === "confirmed") && now <= deadline,
    cancelDeadline: deadline.toISOString(),
  };
}

export async function cancelByToken(
  db: Db,
  token: string,
  opts: { now?: Date; mailer?: Mailer } = {},
): Promise<ManagedBooking> {
  const now = opts.now ?? new Date();
  const r = await findByToken(db, token);
  if (!r) throw new BookingError("BOOKING_NOT_FOUND", "Booking not found");
  await transitionBooking(db, { bookingId: r.id, to: "cancelled", actor: { type: "carrier" } }, now);
  if (opts.mailer) await sendBookingMail(db, opts.mailer, { bookingId: r.id, kind: "cancelled" });
  return (await getBookingByToken(db, token, now))!;
}

/**
 * Sends a booking mail in the carrier's language and records it in notification_log.
 * Never throws: a mail problem must not undo a booking.
 */
export async function sendBookingMail(
  db: Db,
  mailer: Mailer,
  params: { bookingId: number; kind: MailKind; manageUrl?: string; note?: string | null },
): Promise<boolean> {
  const [b] = await db
    .select({
      code: booking.code,
      email: booking.contactEmail,
      lang: booking.lang,
      startAt: booking.startAt,
      endAt: booking.endAt,
      slot: booking.slot,
      entityName: entity.name,
      siteName: site.name,
      siteAddress: site.address,
      tz: site.timezone,
    })
    .from(booking)
    .innerJoin(entity, eq(entity.id, booking.entityId))
    .innerJoin(site, eq(site.id, booking.siteId))
    .where(eq(booking.id, params.bookingId));
  if (!b) return false;

  const mail = renderBookingMail(params.kind, b.lang, {
    code: b.code,
    entityName: b.entityName,
    siteName: b.siteName,
    siteAddress: b.siteAddress,
    date: localDate(b.startAt, b.tz),
    time: localTime(b.startAt, b.tz),
    endTime: localTime(b.endAt, b.tz),
    slot: b.slot,
    manageUrl: params.manageUrl,
    note: params.note,
  });
  let ok = true;
  let error: string | null = null;
  try {
    await mailer.send({ to: b.email, ...mail });
  } catch (e) {
    ok = false;
    error = e instanceof Error ? e.message : String(e);
    console.error(`[mail] ${params.kind} for ${b.code} failed: ${error}`);
  }
  await db.insert(notificationLog).values({
    bookingId: params.bookingId,
    channel: "email",
    template: params.kind,
    recipient: b.email,
    ok,
    error,
  });
  return ok;
}

/** Load limits and durations shown on the booking form (the all-sites rules set by the admin). */
export async function publicSlotRules(db: Db): Promise<SlotRule[]> {
  const rows = await db.select().from(slotRule).where(isNull(slotRule.siteId));
  return DEFAULT_SLOT_RULES.map((d) => {
    const r = rows.find((x) => x.vehicleType === d.vehicleType);
    return r ? { vehicleType: r.vehicleType, maxPallets: r.maxPallets, maxParcels: r.maxParcels, durationMin: r.durationMin } : d;
  });
}
