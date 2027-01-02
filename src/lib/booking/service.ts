import { createHash, randomBytes, randomInt } from "node:crypto";
import { and, eq, gte, inArray, isNull, lt, notInArray, or, sql } from "drizzle-orm";
import { z } from "zod";
import type { Db } from "@/db/client";
import {
  booking,
  bookingEvent,
  bookingPolicy,
  closure,
  dock,
  entity,
  openingHours,
  site,
  slotRule,
  vehicleType,
  type ActorType,
  type BookingStatus,
} from "@/db/schema";
import { noopOrderValidator, type OrderValidator } from "@/lib/orders/validator";
import {
  dayWindows,
  isDateBookable,
  type BookingWindowPolicy,
  type HalfDay,
  type HalfDayWindow,
  type OpeningRange,
} from "@/lib/scheduling/availability";
import { DEFAULT_SLOT_RULES, LoadNotAllowedError, resolveDuration, type SlotRule } from "@/lib/scheduling/duration";
import { addDays, isoWeekday, localDate, zonedToUtc } from "@/lib/time";
import { BookingError, PG_UNIQUE_VIOLATION, pgErrorCode } from "./errors";

/** Statuses of a booking still to be handled (waiting, confirmed, at the dock). */
export const LIVE_STATUSES: BookingStatus[] = ["requested", "confirmed", "arrived", "unloading"];
/** Bookings that use up one of the places of a day: all but declined and cancelled ones (a delivery already unloaded still counts). */
export const FREED_STATUSES: BookingStatus[] = ["rejected", "cancelled"];

const ymd = z.string().regex(/^\d{4}-\d{2}-\d{2}$/);
const hhmm = z.string().regex(/^([01]\d|2[0-3]):[0-5]\d$/);
const optText = (max: number) =>
  z
    .string()
    .trim()
    .max(max)
    .optional()
    .transform((v) => (v ? v : null));

export const loadSchema = z.object({
  vehicleType: z.enum(vehicleType.enumValues),
  pallets: z.number().int().min(0).max(40),
  parcels: z.number().int().min(0).max(999),
});

export const createBookingSchema = loadSchema.extend({
  entityCode: z.number().int().min(0),
  date: ymd,
  /** "day" (one booking holds the whole day). Older clients send "am" / "pm" or a `time`: booked for the day all the same. */
  slot: z.enum(["am", "pm", "day"]).optional(),
  time: hhmm.optional(),
  carrierName: z.string().trim().min(1).max(120),
  contactEmail: z.string().trim().toLowerCase().pipe(z.email()),
  driverName: optText(120),
  driverPhone: optText(40),
  plate: z
    .string()
    .trim()
    .max(20)
    .optional()
    .transform((v) => (v ? v.replace(/\s+/g, "").toUpperCase() : null)),
  supplier: optText(120),
  orderNo: optText(60),
  ddtNo: optText(60),
  notes: optText(500),
  lang: z.enum(["it", "en"]).default("it"),
});

export type CreateBookingInput = z.input<typeof createBookingSchema>;

/**
 * Booking entered by the purchasing office (phone bookings, or a time chosen while
 * registering the shipment in the purchasing program): the carrier's e-mail is optional.
 */
export const staffBookingSchema = createBookingSchema.extend({
  contactEmail: z
    .string()
    .trim()
    .toLowerCase()
    .optional()
    .transform((v) => v || "")
    .pipe(z.union([z.literal(""), z.email()])),
});

/** Who enters a booking on the carrier's behalf. Their booking is confirmed at once and may be for today. */
export interface StaffEntry {
  by: string;
}

/** Staff may book any time still ahead, ignoring the carriers' window and cutoff (up to maxDaysAhead). */
function staffDateOk(date: string, now: Date, ctx: SiteContext): boolean {
  const today = localDate(now, ctx.tz);
  return date >= today && date <= addDays(today, Math.max(ctx.policy.maxDaysAhead, 60));
}

interface SiteContext {
  entityId: number;
  entityCode: number;
  siteId: number;
  tz: string;
  policy: BookingWindowPolicy & {
    cancelCutoffHours: number;
    noShowAfterMin: number;
    dailyPalletCap: number | null;
    slotCapacity: number;
  };
  rules: SlotRule[];
  dockIds: number[];
}

export async function loadSiteContext(db: Db, entityCode: number): Promise<SiteContext> {
  const [row] = await db
    .select({
      entityId: entity.id,
      siteId: site.id,
      tz: site.timezone,
      policy: bookingPolicy,
    })
    .from(entity)
    .innerJoin(site, eq(site.id, entity.siteId))
    .leftJoin(bookingPolicy, eq(bookingPolicy.siteId, site.id))
    .where(and(eq(entity.code, entityCode), eq(entity.isActive, true), eq(site.isActive, true)));
  if (!row) throw new BookingError("ENTITY_NOT_FOUND", `Unknown entity ${entityCode}`);

  const ruleRows = await db
    .select()
    .from(slotRule)
    .where(or(eq(slotRule.siteId, row.siteId), isNull(slotRule.siteId)));
  // Site-specific rule overrides the global one, which overrides the built-in default.
  const rules = DEFAULT_SLOT_RULES.map((def) => {
    const pick =
      ruleRows.find((r) => r.siteId === row.siteId && r.vehicleType === def.vehicleType) ??
      ruleRows.find((r) => r.siteId === null && r.vehicleType === def.vehicleType);
    return pick
      ? { vehicleType: pick.vehicleType, maxPallets: pick.maxPallets, maxParcels: pick.maxParcels, durationMin: pick.durationMin }
      : def;
  });

  const docks = await db
    .select({ id: dock.id })
    .from(dock)
    .where(and(eq(dock.siteId, row.siteId), eq(dock.isActive, true)))
    .orderBy(dock.id);

  const p = row.policy;
  return {
    entityId: row.entityId,
    entityCode,
    siteId: row.siteId,
    tz: row.tz,
    policy: {
      maxDaysAhead: p?.maxDaysAhead ?? 14,
      bookingCutoffTime: (p?.bookingCutoffTime ?? "16:00").slice(0, 5),
      cancelCutoffHours: p?.cancelCutoffHours ?? 12,
      noShowAfterMin: p?.noShowAfterMin ?? 30,
      dailyPalletCap: p?.dailyPalletCap ?? null,
      slotCapacity: p?.slotCapacity ?? 5,
    },
    rules,
    dockIds: docks.map((d) => d.id),
  };
}

async function openingFor(db: Db, ctx: SiteContext, date: string, weekend = false): Promise<OpeningRange[]> {
  const closed = await db
    .select({ id: closure.id })
    .from(closure)
    .where(and(eq(closure.date, date), or(eq(closure.siteId, ctx.siteId), isNull(closure.siteId))))
    .limit(1);
  if (closed.length) return [];
  const rows = await db
    .select({ opens: openingHours.opens, closes: openingHours.closes })
    .from(openingHours)
    .where(and(eq(openingHours.siteId, ctx.siteId), eq(openingHours.weekday, isoWeekday(date))));
  if (!rows.length && weekend && isoWeekday(date) > 5) {
    const all = await db
      .select({ weekday: openingHours.weekday, opens: openingHours.opens, closes: openingHours.closes })
      .from(openingHours)
      .where(eq(openingHours.siteId, ctx.siteId));
    return weekendHours(date, all);
  }
  return rows.map((r) => ({ opens: r.opens.slice(0, 5), closes: r.closes.slice(0, 5) }));
}

/**
 * Saturday and Sunday for the stores only (2027-01-02, special cases: a truck that can only come then): a day without hours
 * of its own takes those of the first weekday. Holidays stay closed, and the carriers' site keeps to the opening hours.
 */
function weekendHours(date: string, hours: { weekday: number; opens: string; closes: string }[]): OpeningRange[] {
  const wd = isoWeekday(date);
  if (wd < 6 || hours.some((h) => h.weekday === wd)) return [];
  const first = Math.min(...hours.map((h) => h.weekday));
  const like = hours.filter((h) => h.weekday === first).map((h) => ({ opens: h.opens.slice(0, 5), closes: h.closes.slice(0, 5) }));
  return like.length ? like : [{ opens: "09:00", closes: "18:00" }];
}

/** Places used on a local date (every live booking of the day, whatever it holds: day, half day or an exact time). */
async function takenOnDay(db: Db, ctx: SiteContext, date: string): Promise<number> {
  const dayStart = zonedToUtc(date, "00:00", ctx.tz);
  const dayEnd = zonedToUtc(addDays(date, 1), "00:00", ctx.tz);
  const rows = await db
    .select({ start: booking.startAt })
    .from(booking)
    .where(
      and(
        eq(booking.siteId, ctx.siteId),
        notInArray(booking.status, FREED_STATUSES),
        gte(booking.startAt, dayStart),
        lt(booking.startAt, dayEnd),
      ),
    );
  return rows.length;
}

function durationOrThrow(ctx: SiteContext, load: z.infer<typeof loadSchema>): number {
  try {
    return resolveDuration(ctx.rules, load.vehicleType, load.pallets, load.parcels);
  } catch (e) {
    if (e instanceof LoadNotAllowedError) throw new BookingError("LOAD_NOT_ALLOWED", e.message);
    throw e;
  }
}

export interface HalfDaySlot extends HalfDayWindow {
  /** Most bookings on this day. */
  capacity: number;
  /** Places still free (0 = full). */
  free: number;
}

export interface AvailabilityResult {
  date: string;
  durationMin: number;
  /** Morning and afternoon of that day (only the open ones), with the places still free. */
  slots: HalfDaySlot[];
}

/** The day's window shown to the carrier (or the purchasing office) for an entity, date and load. */
export async function getAvailability(
  db: Db,
  params: { entityCode: number; date: string } & z.input<typeof loadSchema>,
  now: Date = new Date(),
  opts: { staff?: boolean } = {},
): Promise<AvailabilityResult> {
  const load = loadSchema.parse(params);
  const ctx = await loadSiteContext(db, params.entityCode);
  const durationMin = durationOrThrow(ctx, load);
  const dateOk = opts.staff ? staffDateOk(params.date, now, ctx) : isDateBookable(params.date, now, ctx.tz, ctx.policy);
  if (!dateOk) return { date: params.date, durationMin, slots: [] };
  const opening = await openingFor(db, ctx, params.date);
  if (!opening.length || !ctx.dockIds.length) return { date: params.date, durationMin, slots: [] };

  const taken = await takenOnDay(db, ctx, params.date);
  const cap = ctx.policy.slotCapacity;
  const slots = dayWindows(params.date, ctx.tz, opening)
    // The office may still book a day that has started, until it ends.
    .filter((w) => !opts.staff || w.end.getTime() > now.getTime())
    .map((w) => ({ ...w, capacity: cap, free: Math.max(0, cap - taken) }));
  return { date: params.date, durationMin, slots };
}

export interface CalendarDay {
  date: string;
  /** The date's window (none = closed / holiday / past), with the places still free. */
  slots: HalfDaySlot[];
}

/**
 * The office's (or a store's) calendar: every date from `from` for `days` days with its window and free places,
 * read in four queries (not one round per date). Same rules as getAvailability with staff = true.
 */
export async function getCalendar(db: Db, entityCode: number, from: string, days: number, now: Date = new Date(), opts: { weekend?: boolean } = {}): Promise<CalendarDay[]> {
  const ctx = await loadSiteContext(db, entityCode);
  const n = Math.max(1, Math.min(days, 92));
  const last = addDays(from, n - 1);
  const closed = new Set(
    (
      await db
        .select({ date: closure.date })
        .from(closure)
        .where(and(gte(closure.date, from), lt(closure.date, addDays(last, 1)), or(eq(closure.siteId, ctx.siteId), isNull(closure.siteId))))
    ).map((r) => r.date),
  );
  const hours = await db
    .select({ weekday: openingHours.weekday, opens: openingHours.opens, closes: openingHours.closes })
    .from(openingHours)
    .where(eq(openingHours.siteId, ctx.siteId));
  const rows = await db
    .select({ start: booking.startAt })
    .from(booking)
    .where(
      and(
        eq(booking.siteId, ctx.siteId),
        notInArray(booking.status, FREED_STATUSES),
        gte(booking.startAt, zonedToUtc(from, "00:00", ctx.tz)),
        lt(booking.startAt, zonedToUtc(addDays(last, 1), "00:00", ctx.tz)),
      ),
    );
  const taken = new Map<string, number>();
  for (const r of rows) {
    const k = localDate(r.start, ctx.tz);
    taken.set(k, (taken.get(k) ?? 0) + 1);
  }
  const cap = ctx.policy.slotCapacity;
  const out: CalendarDay[] = [];
  for (let i = 0; i < n; i++) {
    const date = addDays(from, i);
    let slots: HalfDaySlot[] = [];
    if (staffDateOk(date, now, ctx) && !closed.has(date) && ctx.dockIds.length) {
      const wd = isoWeekday(date);
      const opening = hours.filter((h) => h.weekday === wd).map((h) => ({ opens: h.opens.slice(0, 5), closes: h.closes.slice(0, 5) }));
      slots = dayWindows(date, ctx.tz, opening.length || !opts.weekend ? opening : weekendHours(date, hours))
        .filter((w) => w.end.getTime() > now.getTime())
        .map((w) => ({ ...w, capacity: cap, free: Math.max(0, cap - (taken.get(date) ?? 0)) }));
    }
    out.push({ date, slots });
  }
  return out;
}

const CODE_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";

function bookingCode(date: string): string {
  let suffix = "";
  for (let i = 0; i < 5; i++) suffix += CODE_ALPHABET[randomInt(CODE_ALPHABET.length)];
  return `P${date.slice(2).replaceAll("-", "")}-${suffix}`;
}

export function hashToken(token: string): string {
  return createHash("sha256").update(token).digest("hex");
}

export interface CreatedBooking {
  id: number;
  code: string;
  siteId: number;
  dockId: number;
  startAt: Date;
  endAt: Date;
  slot: HalfDay | null;
  status: BookingStatus;
  /** Plain token for the carrier's manage link. Only its hash is stored. */
  manageToken: string;
}

/**
 * Creates a booking for a whole day, in status "requested" (the warehouse confirms it manually).
 * The place is held immediately. Bookings for the same site and day are serialised with an
 * advisory lock, so a full day (slot_capacity live bookings) fails with SLOT_UNAVAILABLE.
 */
export async function createBooking(
  db: Db,
  rawInput: CreateBookingInput,
  opts: { now?: Date; orderValidator?: OrderValidator; staff?: StaffEntry; /** Saturday and Sunday too (the stores) */ weekend?: boolean } = {},
): Promise<CreatedBooking> {
  const parsed = (opts.staff ? staffBookingSchema : createBookingSchema).safeParse(rawInput);
  if (!parsed.success) throw new BookingError("VALIDATION", z.prettifyError(parsed.error));
  const input = parsed.data;
  const now = opts.now ?? new Date();
  const validator = opts.orderValidator ?? noopOrderValidator;

  const ctx = await loadSiteContext(db, input.entityCode);
  durationOrThrow(ctx, input); // the load must fit the vehicle
  const dateOk = opts.staff ? staffDateOk(input.date, now, ctx) : isDateBookable(input.date, now, ctx.tz, ctx.policy);
  if (!dateOk) {
    throw new BookingError("DATE_NOT_BOOKABLE", `${input.date} is outside the booking window`);
  }
  const opening = await openingFor(db, ctx, input.date, opts.weekend);
  if (!opening.length) throw new BookingError("SITE_CLOSED", `Site closed on ${input.date}`);

  const wanted = "day" as const;
  const window = dayWindows(input.date, ctx.tz, opening)[0];
  if (!window || !ctx.dockIds.length) throw new BookingError("SLOT_UNAVAILABLE", "The site does not receive on this day");
  const { start: startAt, end: endAt } = window;
  if (opts.staff && endAt.getTime() <= now.getTime()) {
    throw new BookingError("DATE_NOT_BOOKABLE", "This day has already passed");
  }
  const status: BookingStatus = opts.staff ? "confirmed" : "requested";
  const dockId = ctx.dockIds[0];

  const order = await validator.check({ entityCode: input.entityCode, orderNo: input.orderNo, supplier: input.supplier });
  if (!order.ok) throw new BookingError("ORDER_INVALID", order.reason);

  const manageToken = randomBytes(24).toString("base64url");

  return db.transaction(async (tx) => {
    // One booking at a time per site and day, so the day's places and the pallet cap cannot be overbooked.
    const dayNo = Math.round(Date.parse(`${input.date}T00:00:00Z`) / 86_400_000);
    await tx.execute(sql`select pg_advisory_xact_lock(${ctx.siteId}::int, ${dayNo}::int)`);
    const dayStart = zonedToUtc(input.date, "00:00", ctx.tz);
    const dayEnd = zonedToUtc(addDays(input.date, 1), "00:00", ctx.tz);
    const live = await tx
      .select({ start: booking.startAt })
      .from(booking)
      .where(
        and(
          eq(booking.siteId, ctx.siteId),
          notInArray(booking.status, FREED_STATUSES),
          gte(booking.startAt, dayStart),
          lt(booking.startAt, dayEnd),
        ),
      );
    if (live.length >= ctx.policy.slotCapacity) {
      throw new BookingError("SLOT_UNAVAILABLE", "This day is full");
    }
    if (ctx.policy.dailyPalletCap !== null) {
      const [{ total }] = await tx
        .select({ total: sql<number>`coalesce(sum(${booking.pallets}), 0)::int` })
        .from(booking)
        .where(
          and(
            eq(booking.siteId, ctx.siteId),
            inArray(booking.status, LIVE_STATUSES),
            sql`${booking.startAt} >= ${dayStart} and ${booking.startAt} < ${dayEnd}`,
          ),
        );
      if (total + input.pallets > ctx.policy.dailyPalletCap) {
        throw new BookingError("DAILY_CAP_REACHED", "Daily pallet capacity reached for this site");
      }
    }

    for (let attempt = 0; attempt < 3; attempt++) {
      try {
        // Savepoint, so a booking-code collision does not abort the whole transaction.
        const created = await tx.transaction(async (sp) => {
          const [row] = await sp
            .insert(booking)
            .values({
              code: bookingCode(input.date),
              entityId: ctx.entityId,
              siteId: ctx.siteId,
              dockId,
              startAt,
              endAt,
              slot: wanted,
              status,
              carrierName: input.carrierName,
              contactEmail: input.contactEmail,
              driverName: input.driverName,
              driverPhone: input.driverPhone,
              plate: input.plate,
              vehicleType: input.vehicleType,
              pallets: input.pallets,
              parcels: input.parcels,
              supplier: input.supplier,
              orderNo: input.orderNo,
              ddtNo: input.ddtNo,
              notes: input.notes,
              manageTokenHash: hashToken(manageToken),
              lang: input.lang,
              createdAt: now,
              updatedAt: now,
            })
            .returning();
          await sp.insert(bookingEvent).values({
            bookingId: row.id,
            fromStatus: null,
            toStatus: status,
            actorType: opts.staff ? "system" : "carrier",
            note: opts.staff ? `Ufficio acquisti · ${opts.staff.by}`.slice(0, 500) : null,
            createdAt: now,
          });
          return row;
        });
        return {
          id: created.id,
          code: created.code,
          siteId: created.siteId,
          dockId: created.dockId,
          startAt: created.startAt,
          endAt: created.endAt,
          slot: created.slot,
          status: created.status,
          manageToken,
        };
      } catch (err) {
        const code = pgErrorCode(err);
        if (code === PG_UNIQUE_VIOLATION) continue; // booking code collision: retry
        throw err;
      }
    }
    throw new BookingError("SLOT_UNAVAILABLE", "This time is no longer available");
  });
}

/**
 * Allowed status changes. Rescheduling is a cancel + new request (it needs re-confirmation).
 * "refused": the delivery came but was not accepted at the dock (damaged, wrong goods…); the reason is an incident.
 */
export const TRANSITIONS: Record<BookingStatus, BookingStatus[]> = {
  requested: ["confirmed", "rejected", "cancelled"],
  confirmed: ["arrived", "cancelled", "no_show", "refused"],
  arrived: ["unloading", "refused"],
  unloading: ["completed", "refused"],
  completed: [],
  refused: [],
  rejected: [],
  cancelled: [],
  no_show: [],
};

export interface Actor {
  type: ActorType;
  userId?: number;
}

export async function transitionBooking(
  db: Db,
  params: { bookingId: number; to: BookingStatus; actor: Actor; note?: string },
  now: Date = new Date(),
): Promise<{ from: BookingStatus; to: BookingStatus }> {
  return db.transaction(async (tx) => {
    const [row] = await tx
      .select({
        id: booking.id,
        status: booking.status,
        startAt: booking.startAt,
        endAt: booking.endAt,
        slot: booking.slot,
        cancelCutoffHours: bookingPolicy.cancelCutoffHours,
        noShowAfterMin: bookingPolicy.noShowAfterMin,
      })
      .from(booking)
      .leftJoin(bookingPolicy, eq(bookingPolicy.siteId, booking.siteId))
      .where(eq(booking.id, params.bookingId))
      .for("update", { of: booking });
    if (!row) throw new BookingError("BOOKING_NOT_FOUND", `Booking ${params.bookingId} not found`);

    const from = row.status;
    if (!TRANSITIONS[from].includes(params.to)) {
      throw new BookingError("INVALID_TRANSITION", `Cannot go from ${from} to ${params.to}`);
    }
    if (params.actor.type === "carrier") {
      if (params.to !== "cancelled") throw new BookingError("FORBIDDEN", "Carriers can only cancel");
      const cutoff = row.startAt.getTime() - (row.cancelCutoffHours ?? 12) * 3600_000;
      if (now.getTime() > cutoff) {
        throw new BookingError("TOO_LATE", "Too close to the slot to cancel online; please call the warehouse");
      }
    }
    if (params.to === "no_show") {
      const earliest = noShowFrom(row).getTime();
      if (now.getTime() < earliest) throw new BookingError("TOO_EARLY", "The driver is not late enough yet");
    }

    await tx.update(booking).set({ status: params.to, updatedAt: now }).where(eq(booking.id, row.id));
    await tx.insert(bookingEvent).values({
      bookingId: row.id,
      fromStatus: from,
      toStatus: params.to,
      actorType: params.actor.type,
      actorUserId: params.actor.userId ?? null,
      note: params.note ?? null,
      createdAt: now,
    });
    return { from, to: params.to };
  });
}

/** Local date of a booking's start, for display and grouping. */
export function bookingLocalDate(startAt: Date, tz = "Europe/Rome"): string {
  return localDate(startAt, tz);
}

/** From when a confirmed booking may be marked «non presentato»: after its day / half day ends (older exact-time bookings: N minutes late). */
export function noShowFrom(b: { startAt: Date; endAt: Date; slot: HalfDay | null; noShowAfterMin: number | null }): Date {
  if (b.slot) return b.endAt;
  return new Date(b.startAt.getTime() + (b.noShowAfterMin ?? 30) * 60_000);
}

/** A day's window as the APIs return it. `time` = its start, kept for older clients. */
export function slotJson(s: HalfDaySlot) {
  return {
    slot: s.slot,
    time: s.opens,
    endTime: s.closes,
    start: s.start.toISOString(),
    end: s.end.toISOString(),
    capacity: s.capacity,
    free: s.free,
  };
}
