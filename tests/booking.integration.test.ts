// Runs against a real PostgreSQL (the half-day places are guarded with a database lock).
// Set TEST_DATABASE_URL to a throwaway database; the test wipes it.
import { sql } from "drizzle-orm";
import { afterAll, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { createDb, type Db } from "@/db/client";
import { runMigrations } from "@/db/migrate";
import { seed } from "@/db/seed";
import { getBookableDays } from "@/lib/booking/carrier";
import { BookingError } from "@/lib/booking/errors";
import { createBooking, getAvailability, transitionBooking, type CreateBookingInput } from "@/lib/booking/service";
import { localTime, zonedToUtc } from "@/lib/time";

const url = process.env.TEST_DATABASE_URL;
const TZ = "Europe/Rome";
// Monday 9 Nov 2026, 10:00 in Rome. Tuesday 10 Nov is bookable; Wed 11 Nov too.
const NOW = zonedToUtc("2026-11-09", "10:00", TZ);
const DAY = "2026-11-10";

const base = (over: Partial<CreateBookingInput> = {}): CreateBookingInput => ({
  entityCode: 1,
  date: DAY,
  time: "10:00",
  vehicleType: "van",
  pallets: 4,
  parcels: 0,
  carrierName: "Trasporti Rossi srl",
  contactEmail: "Logistica@Rossi.example",
  driverName: "Mario",
  plate: "ab 123 cd",
  orderNo: "PO-1",
  ...over,
});

async function expectCode(p: Promise<unknown>, code: string) {
  await expect(p).rejects.toSatisfy((e: unknown) => e instanceof BookingError && e.code === code);
}

describe.skipIf(!url)("booking service (PostgreSQL)", () => {
  let db: Db;
  let close: () => Promise<void>;

  beforeAll(async () => {
    const c = createDb(url!);
    db = c.db;
    close = () => c.pool.end();
    await db.execute(sql`drop schema if exists public cascade`);
    await db.execute(sql`drop schema if exists drizzle cascade`);
    await db.execute(sql`create schema public`);
    await runMigrations(db);
    await seed(db, { holidayYears: [2026, 2027] });
    await seed(db, { holidayYears: [2026, 2027] }); // idempotent
  });

  beforeEach(async () => {
    await db.execute(sql`truncate booking restart identity cascade`);
  });

  afterAll(async () => close());

  it("seeds 6 entities on 5 sites, with 0 and 3 sharing one site", async () => {
    const rows = await db.execute<{ code: number; site_code: string }>(
      sql`select e.code, s.code as site_code from entity e join site s on s.id = e.site_id order by e.code`,
    );
    expect(rows.rows).toHaveLength(6);
    expect(rows.rows[0].site_code).toBe(rows.rows[3].site_code);
    const docks = await db.execute(sql`select count(*)::int as n from dock`);
    expect(docks.rows[0].n).toBe(5);
  });

  it("creates a requested booking, normalises input and logs the event", async () => {
    const b = await createBooking(db, base(), { now: NOW });
    expect(b.status).toBe("requested");
    expect(b.code).toMatch(/^P261110-[2-9A-Z]{5}$/);
    expect(b.manageToken.length).toBeGreaterThan(20);
    const row = (await db.execute(sql`select plate, contact_email, manage_token_hash from booking where id = ${b.id}`)).rows[0];
    expect(row.plate).toBe("AB123CD");
    expect(row.contact_email).toBe("logistica@rossi.example");
    expect(row.manage_token_hash).not.toBe(b.manageToken);
    const ev = await db.execute(sql`select to_status from booking_event where booking_id = ${b.id}`);
    expect(ev.rows).toEqual([{ to_status: "requested" }]);
  });

  const avail = (entityCode = 1, now = NOW) =>
    getAvailability(db, { entityCode, date: DAY, vehicleType: "van", pallets: 4, parcels: 0 }, now);

  it("offers morning and afternoon with the places left, and books the whole half day", async () => {
    const before = await avail();
    expect(before.slots.map((s) => [s.slot, s.opens, s.closes, s.capacity, s.free])).toEqual([
      ["am", "09:00", "13:00", 5, 5],
      ["pm", "13:00", "18:00", 5, 5],
    ]);
    const b = await createBooking(db, base({ time: undefined, slot: "pm" }), { now: NOW });
    expect(b.slot).toBe("pm");
    expect(localTime(b.startAt, TZ)).toBe("13:00");
    expect(localTime(b.endAt, TZ)).toBe("18:00");
    // Older clients still send a time: it picks the half day it falls in.
    const c = await createBooking(db, base({ time: "10:45" }), { now: NOW });
    expect([c.slot, localTime(c.startAt, TZ)]).toEqual(["am", "09:00"]);
    const after = await avail();
    expect(after.slots.map((s) => s.free)).toEqual([4, 4]);
    await expectCode(createBooking(db, base({ time: undefined, slot: undefined }), { now: NOW }), "VALIDATION");
  });

  it("takes at most 5 bookings per half day; a declined or cancelled one frees its place", async () => {
    const made = [];
    for (let i = 0; i < 5; i++) made.push(await createBooking(db, base({ carrierName: `C${i}` }), { now: NOW }));
    await expectCode(createBooking(db, base({ carrierName: "sixth" }), { now: NOW }), "SLOT_UNAVAILABLE");
    expect((await avail()).slots.map((s) => s.free)).toEqual([0, 5]);
    await createBooking(db, base({ carrierName: "afternoon", slot: "pm" }), { now: NOW });
    await transitionBooking(db, { bookingId: made[0].id, to: "rejected", actor: { type: "user" } }, NOW);
    await createBooking(db, base({ carrierName: "sixth" }), { now: NOW });
    // The site's own setting wins over the default 5.
    await db.execute(sql`insert into booking_policy (site_id, slot_capacity) select site_id, 7 from entity where code = 1
                         on conflict (site_id) do update set slot_capacity = 7`);
    expect((await avail()).slots.map((s) => [s.capacity, s.free])).toEqual([[7, 2], [7, 6]]);
    await db.execute(sql`update booking_policy set slot_capacity = 5`);
  });

  it("marks a day full for carriers once morning and afternoon are both full", async () => {
    for (const slot of ["am", "pm"] as const)
      for (let i = 0; i < 5; i++) await createBooking(db, base({ carrierName: `${slot}${i}`, slot }), { now: NOW });
    const days = await getBookableDays(db, 1, NOW);
    expect(days.find((d) => d.date === DAY)).toEqual({ date: DAY, open: true, full: true });
    expect(days.find((d) => d.date === "2026-11-11")).toEqual({ date: "2026-11-11", open: true, full: false });
  });

  it("counts older exact-time bookings in the half day they start in", async () => {
    const b = await createBooking(db, base(), { now: NOW });
    await db.execute(sql`update booking set slot = null, start_at = ${zonedToUtc(DAY, "12:45", TZ)}, end_at = ${zonedToUtc(DAY, "13:15", TZ)} where id = ${b.id}`);
    expect((await avail()).slots.map((s) => s.free)).toEqual([4, 5]);
  });

  it("makes BMS (0) and SAN FILIPPO (3) share the same warehouse places", async () => {
    for (let i = 0; i < 5; i++) await createBooking(db, base({ entityCode: i % 2 === 0 ? 0 : 3, carrierName: `C${i}` }), { now: NOW });
    await expectCode(createBooking(db, base({ entityCode: 3 }), { now: NOW }), "SLOT_UNAVAILABLE");
    expect((await avail(0)).slots[0].free).toBe(0);
    // A different warehouse is unaffected.
    await createBooking(db, base({ entityCode: 2 }), { now: NOW });
  });

  it("lets exactly 5 of many concurrent requests win the same half day", async () => {
    const attempts = await Promise.allSettled(
      Array.from({ length: 12 }, (_, i) =>
        createBooking(db, base({ entityCode: i % 2 === 0 ? 0 : 3, carrierName: `Carrier ${i}` }), { now: NOW }),
      ),
    );
    expect(attempts.filter((a) => a.status === "fulfilled")).toHaveLength(5);
    for (const a of attempts.filter((x) => x.status === "rejected")) {
      expect((a as PromiseRejectedResult).reason).toBeInstanceOf(BookingError);
      expect(((a as PromiseRejectedResult).reason as BookingError).code).toBe("SLOT_UNAVAILABLE");
    }
  });

  it("lunch breaks shorten the half days; a site open only in the morning has no afternoon", async () => {
    const siteOf = sql`(select site_id from entity where code = 2)`;
    await db.execute(sql`delete from opening_hours where site_id = ${siteOf} and weekday = 2`);
    await db.execute(sql`insert into opening_hours (site_id, weekday, opens, closes)
                         values (${siteOf}, 2, '08:30', '12:30'), (${siteOf}, 2, '14:00', '17:00')`);
    expect((await avail(2)).slots.map((s) => [s.slot, s.opens, s.closes])).toEqual([
      ["am", "08:30", "12:30"],
      ["pm", "14:00", "17:00"],
    ]);
    await db.execute(sql`delete from opening_hours where site_id = ${siteOf} and weekday = 2 and opens = '14:00'`);
    expect((await avail(2)).slots.map((s) => s.slot)).toEqual(["am"]);
    await expectCode(createBooking(db, base({ entityCode: 2, slot: "pm" }), { now: NOW }), "SLOT_UNAVAILABLE");
    await db.execute(sql`delete from opening_hours where site_id = ${siteOf} and weekday = 2`);
    await db.execute(sql`insert into opening_hours (site_id, weekday, opens, closes) values (${siteOf}, 2, '09:00', '18:00')`);
  });

  it("frees the slot after a rejection", async () => {
    const b = await createBooking(db, base(), { now: NOW });
    await transitionBooking(db, { bookingId: b.id, to: "rejected", actor: { type: "user" } }, NOW);
    await createBooking(db, base({ carrierName: "Another carrier" }), { now: NOW });
  });

  it("enforces the booking window, opening hours, closures and load rules", async () => {
    const after16 = zonedToUtc("2026-11-09", "16:30", TZ);
    await expectCode(createBooking(db, base(), { now: after16 }), "DATE_NOT_BOOKABLE");
    await expectCode(createBooking(db, base({ date: "2026-11-30" }), { now: NOW }), "DATE_NOT_BOOKABLE");
    await expectCode(createBooking(db, base({ date: "2026-11-14" }), { now: NOW }), "SITE_CLOSED"); // Saturday
    await expectCode(createBooking(db, base({ pallets: 9 }), { now: NOW }), "LOAD_NOT_ALLOWED");
    await expectCode(createBooking(db, base({ entityCode: 9 }), { now: NOW }), "ENTITY_NOT_FOUND");
    await expectCode(createBooking(db, base({ contactEmail: "not-an-email" }), { now: NOW }), "VALIDATION");

    // 8 Dec is a national holiday (Immacolata).
    const early = zonedToUtc("2026-12-01", "10:00", TZ);
    await expectCode(createBooking(db, base({ date: "2026-12-08" }), { now: early }), "SITE_CLOSED");
  });

  it("follows the status flow and the carrier cancellation cutoff", async () => {
    const b = await createBooking(db, base(), { now: NOW });
    await expectCode(
      transitionBooking(db, { bookingId: b.id, to: "arrived", actor: { type: "user" } }, NOW),
      "INVALID_TRANSITION",
    );
    await transitionBooking(db, { bookingId: b.id, to: "confirmed", actor: { type: "user" } }, NOW);

    // Morning of the 10th (from 09:00); cancelling online closes 12 h before.
    const tooLate = zonedToUtc("2026-11-09", "21:30", TZ);
    await expectCode(
      transitionBooking(db, { bookingId: b.id, to: "cancelled", actor: { type: "carrier" } }, tooLate),
      "TOO_LATE",
    );
    await expectCode(
      transitionBooking(db, { bookingId: b.id, to: "no_show", actor: { type: "system" } }, zonedToUtc(DAY, "12:50", TZ)),
      "TOO_EARLY",
    ); // «non presentato» only once the morning is over

    const arrival = zonedToUtc(DAY, "10:05", TZ);
    await transitionBooking(db, { bookingId: b.id, to: "arrived", actor: { type: "user" } }, arrival);
    await transitionBooking(db, { bookingId: b.id, to: "unloading", actor: { type: "user" } }, arrival);
    await transitionBooking(db, { bookingId: b.id, to: "completed", actor: { type: "user" } }, arrival);
    const ev = await db.execute(sql`select to_status from booking_event where booking_id = ${b.id} order by id`);
    expect(ev.rows.map((r) => r.to_status)).toEqual(["requested", "confirmed", "arrived", "unloading", "completed"]);
  });
});
