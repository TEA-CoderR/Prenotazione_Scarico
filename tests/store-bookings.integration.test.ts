import { eq, sql } from "drizzle-orm";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { createDb, type Db } from "@/db/client";
import { runMigrations } from "@/db/migrate";
import { appUser, booking, userStore } from "@/db/schema";
import { seed } from "@/db/seed";
import type { SessionUser } from "@/lib/auth/site-access";
import { BookingError } from "@/lib/booking/errors";
import { addReceipt, publishOrders, receiptPhoto, receiptsAfter, scannerArrivals, storeArrivals } from "@/lib/store/arrivals";
import { createBooking } from "@/lib/booking/service";
import { addManualOrder, arrivalCalendar, bookArrival, cancelArrivalBooking, cancelManualOrder, vehicleFor } from "@/lib/store/store-bookings";
import { zonedToUtc } from "@/lib/time";

const url = process.env.TEST_DATABASE_URL;
// Wednesday 2 December 2026, 10:00 in Italy
const NOW = zonedToUtc("2026-12-02", "10:00", "Europe/Rome");
const JPEG = Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe0]), Buffer.alloc(300, 7)]).toString("base64");

async function expectCode(p: Promise<unknown>, code: string) {
  await expect(p).rejects.toSatisfy((e: unknown) => e instanceof BookingError && e.code === code);
}

const order = (extId: string, entityCode: number, extra: Record<string, unknown> = {}) => ({
  extId,
  entityCode,
  supplier: "DOPLA",
  orderedOn: "2026-11-25",
  expected: "2026-12-04",
  status: "confirmed",
  amount: 600,
  orderNo: `SF-2511-${extId}`,
  lines: [{ ean: "8001090213465", code: "A1", name: "PIATTI", boxes: 10, pack: 6 }],
  ...extra,
});

describe.skipIf(!url)("store bookings, manual orders, delivery notes (PostgreSQL)", () => {
  let db: Db;
  let close: () => Promise<void>;
  let staff: SessionUser;
  const scanner = { device: { id: 1, name: "Scanner SF 1", entityCode: 3 } };
  const otherScanner = { device: { id: 2, name: "Scanner MARLIA", entityCode: 2 } };

  beforeAll(async () => {
    const c = createDb(url!);
    db = c.db;
    close = () => c.pool.end();
    await db.execute(sql`drop schema if exists public cascade`);
    await db.execute(sql`drop schema if exists drizzle cascade`);
    await db.execute(sql`create schema public`);
    await runMigrations(db);
    await seed(db, { holidayYears: [2026] });
    const [s] = await db.insert(appUser).values({ email: "marco@casa-te.com", name: "Marco", role: "store_staff" }).returning();
    await db.insert(userStore).values({ userId: s.id, entityCode: 3 });
    staff = { id: s.id, role: "store_staff", siteIds: [], storeCodes: [3] };
    await publishOrders(db, { seen: 0, orders: [order("A", 3), order("B", 3, { supplier: "FACCO" }), order("C", 2)] }, NOW);
  });
  afterAll(async () => {
    await close?.();
  });

  it("the calendar shows two months of days, weekends and the past closed", async () => {
    const c = await arrivalCalendar(db, staff, 3, NOW);
    expect(c.days).toHaveLength(61);
    expect(c.today).toBe("2026-12-02");
    const day = (d: string) => c.days.find((x) => x.date === d)!;
    expect(day("2026-12-02").slots.map((s) => s.slot)).toEqual(["day"]); // today: the day is still on
    expect(day("2026-12-05").slots).toEqual([]); // Saturday
    expect(day("2026-12-25").slots).toEqual([]); // Christmas
    expect(day("2026-12-03").slots[0]).toMatchObject({ slot: "day", time: "09:00", endTime: "18:00", free: 5 });
    await expectCode(arrivalCalendar(db, otherScanner, 3, NOW), "FORBIDDEN");
  });

  it("the store books an order; the booking carries the order number and uses a place", async () => {
    const { open } = await storeArrivals(db, staff, 3, NOW);
    const a = open.find((o) => o.supplier === "DOPLA")!;
    const b = await bookArrival(db, scanner, 3, a.id, { date: "2026-12-03", slot: "am", pallets: 2 }, NOW);
    expect(b).toMatchObject({ date: "2026-12-03", slot: "day", moved: false });
    const [row] = await db.select().from(booking).where(eq(booking.id, b.id));
    expect(row).toMatchObject({ status: "confirmed", orderNo: "SF-2511-A", supplier: "DOPLA", vehicleType: "van", pallets: 2 });
    const c = await arrivalCalendar(db, staff, 3, NOW);
    expect(c.days.find((x) => x.date === "2026-12-03")!.slots[0].free).toBe(4);
    const view = (await scannerArrivals(db, { entityCode: 3 }, NOW)).open.find((o) => o.id === a.id)!;
    expect(view.booking).toMatchObject({ date: "2026-12-03", slot: "day", status: "confirmed" });
    // The program reads it back with its snapshot.
    const r = await publishOrders(db, { seen: 0, orders: [order("A", 3), order("B", 3, { supplier: "FACCO" }), order("C", 2)] }, NOW);
    expect(r.bookings).toEqual([expect.objectContaining({ extId: "A", date: "2026-12-03", slot: "day", status: "confirmed" })]);
  });

  it("Saturday and Sunday: open for a scanner that asks, booked by the store; holidays and the carriers' site stay closed", async () => {
    const c = await arrivalCalendar(db, scanner, 3, NOW, true);
    const day = (d: string) => c.days.find((x) => x.date === d)!;
    for (const d of ["2026-12-05", "2026-12-06"]) expect(day(d).slots).toEqual([{ slot: "day", time: "09:00", endTime: "18:00", capacity: 5, free: 5 }]);
    expect(day("2026-12-08").slots).toEqual([]); // Immacolata
    expect(day("2026-12-26").slots).toEqual([]); // Santo Stefano, a Saturday
    const a = (await storeArrivals(db, staff, 3, NOW)).open.find((o) => o.supplier === "DOPLA")!;
    const b = await bookArrival(db, scanner, 3, a.id, { date: "2026-12-05", pallets: 1 }, NOW);
    expect(b).toMatchObject({ date: "2026-12-05", slot: "day" });
    expect((await arrivalCalendar(db, scanner, 3, NOW, true)).days.find((x) => x.date === "2026-12-05")!.slots[0].free).toBe(4);
    await expectCode(bookArrival(db, scanner, 3, a.id, { date: "2026-12-26" }, NOW), "SITE_CLOSED");
    const carrier = { entityCode: 3, date: "2026-12-05", slot: "day", vehicleType: "van", pallets: 1, parcels: 0, carrierName: "X", contactEmail: "x@example.com", lang: "it" } as const;
    await expectCode(createBooking(db, carrier, { now: NOW }), "SITE_CLOSED");
    await expectCode(createBooking(db, carrier, { now: NOW, staff: { by: "Ufficio" } }), "SITE_CLOSED");
  });

  it("moving a booking frees the old place; cancelling removes it; outside two months or on a closed day is refused", async () => {
    const { open } = await storeArrivals(db, staff, 3, NOW);
    const a = open.find((o) => o.supplier === "DOPLA")!;
    const old = a.booking!.id;
    const moved = await bookArrival(db, staff, 3, a.id, { date: "2026-12-07", slot: "pm" }, NOW);
    expect(moved.moved).toBe(true);
    const [o] = await db.select().from(booking).where(eq(booking.id, old));
    expect(o.status).toBe("cancelled");
    await expectCode(bookArrival(db, staff, 3, a.id, { date: "2026-12-08", slot: "am" }, NOW), "SITE_CLOSED");
    await expectCode(bookArrival(db, staff, 3, a.id, { date: "2027-03-01", slot: "am" }, NOW), "DATE_NOT_BOOKABLE");
    // Another store's scanner cannot touch it.
    await expectCode(bookArrival(db, otherScanner, 3, a.id, { date: "2026-12-07", slot: "am" }, NOW), "FORBIDDEN");
    await cancelArrivalBooking(db, staff, 3, a.id, NOW);
    const after = (await storeArrivals(db, staff, 3, NOW)).open.find((x) => x.id === a.id)!;
    expect(after.booking).toBeNull();
    expect(vehicleFor(0, 5)).toBe("parcel");
    expect(vehicleFor(20, 0)).toBe("semi");
  });

  it("a registration needs the photo of the note and who received (colli / bancali may stay 0); the name is kept", async () => {
    const { open } = await storeArrivals(db, staff, 3, NOW);
    const a = open.find((o) => o.supplier === "DOPLA")!;
    await bookArrival(db, scanner, 3, a.id, { date: "2026-12-02", slot: "pm" }, NOW);
    const base = { key: "k-dopla-0001", result: "full", receiver: "Lucas", colli: 10, photo: JPEG };
    await expectCode(addReceipt(db, scanner, 3, a.id, { ...base, photo: undefined }, NOW), "VALIDATION");
    await expectCode(addReceipt(db, scanner, 3, a.id, { ...base, receiver: "" }, NOW), "VALIDATION");
    await expectCode(addReceipt(db, scanner, 3, a.id, { ...base, photo: Buffer.from("not a jpeg at all, sorry".repeat(10)).toString("base64") }, NOW), "VALIDATION");
    // Sanity: 500 boxes for an order of 10, € 9,000 for an order of € 600.
    await expectCode(addReceipt(db, scanner, 3, a.id, { ...base, colli: 500 }, NOW), "VALIDATION");
    await expectCode(addReceipt(db, scanner, 3, a.id, { ...base, amount: 9000 }, NOW), "VALIDATION");
    await expectCode(addReceipt(db, otherScanner, 3, a.id, base, NOW), "FORBIDDEN");

    const r = await addReceipt(db, scanner, 3, a.id, { ...base, pallets: 1, amount: 598.4, docType: "ddt", ddt: "1234" }, NOW);
    expect(r).toMatchObject({ result: "full", repeated: false });
    const v = await storeArrivals(db, staff, 3, NOW);
    expect(v.receivers).toEqual(["Lucas"]);
    const got = v.recent.find((o) => o.id === a.id)!;
    expect(got.receipts[0]).toMatchObject({ byName: "Lucas", pallets: 1, colli: 10, amount: 598.4, docType: "ddt", hasPhoto: true });
    expect(got.booking).toMatchObject({ status: "completed" });
    expect((await receiptPhoto(db, r.id, 3))?.subarray(0, 2)).toEqual(Buffer.from([0xff, 0xd8]));
    expect(await receiptPhoto(db, r.id, 2)).toBeNull();

    // The same person with another capital letter is the same name.
    const b = v.open.find((o) => o.supplier === "FACCO")!;
    await addReceipt(db, staff, 3, b.id, { key: "k-facco-0001", result: "refused", reason: "damaged", receiver: "lucas" }, NOW);
    expect((await storeArrivals(db, staff, 3, NOW)).receivers).toEqual(["Lucas"]);
  });

  it("cancelling a booking takes away the order added only for it; one with a number, and the program's, stay", async () => {
    const isOpen = async (id: number) => (await storeArrivals(db, staff, 3, NOW)).open.some((o) => o.id === id);
    for (const note of [undefined, "Prenotato dal calendario", "Prenotato al telefono"]) {
      const m = await addManualOrder(db, scanner, 3, { supplier: "AREXONS SPA", note }, NOW);
      await bookArrival(db, staff, 3, m.id, { date: "2026-12-03" }, NOW);
      await bookArrival(db, staff, 3, m.id, { date: "2026-12-04" }, NOW); // moved: still there
      expect(await isOpen(m.id)).toBe(true);
      expect(await cancelArrivalBooking(db, staff, 3, m.id, NOW)).toEqual({ ok: true, removed: true });
      expect(await isOpen(m.id)).toBe(false);
    }
    const keep = await addManualOrder(db, staff, 3, { supplier: "BAMA", orderNo: "77" }, NOW);
    await bookArrival(db, staff, 3, keep.id, { date: "2026-12-03" }, NOW);
    expect(await cancelArrivalBooking(db, staff, 3, keep.id, NOW)).toEqual({ ok: true, removed: false });
    expect(await isOpen(keep.id)).toBe(true);
    await cancelManualOrder(db, staff, 3, keep.id, NOW);
  });

  it("«Annulla ordine»: only the store's own orders without receipts; a shared truck keeps its booking", async () => {
    const live = async (id: number) => (await db.select({ s: booking.status }).from(booking).where(eq(booking.id, id)))[0].s;
    const a = await addManualOrder(db, staff, 3, { supplier: "SAIS", orderNo: "1" }, NOW);
    const b = await addManualOrder(db, staff, 3, { supplier: "SAIS", orderNo: "2" }, NOW);
    const bk = await bookArrival(db, staff, 3, a.id, { date: "2026-12-03", also: [b.id] }, NOW);
    await expectCode(cancelManualOrder(db, otherScanner, 3, a.id, NOW), "FORBIDDEN");
    await cancelManualOrder(db, staff, 3, a.id, NOW);
    expect(await live(bk.id)).toBe("confirmed");
    await cancelManualOrder(db, staff, 3, b.id, NOW);
    expect(await live(bk.id)).toBe("cancelled");
    await expectCode(cancelManualOrder(db, staff, 3, b.id, NOW), "CONFLICT"); // already closed
    await publishOrders(db, { seen: 999, orders: [order("C", 2), order("P", 3, { supplier: "GICOS" })] }, NOW);
    const p = (await storeArrivals(db, staff, 3, NOW)).open.find((o) => o.supplier === "GICOS")!;
    await expectCode(cancelManualOrder(db, staff, 3, p.id, NOW), "FORBIDDEN"); // the program's
  });

  it("the store adds an order the program does not know; a snapshot does not close it; the program reads it with its receipt", async () => {
    const m = await addManualOrder(db, scanner, 3, { supplier: "NEW GREEN", orderNo: "13391", colli: 3, note: "Ordinato al telefono" }, NOW);
    expect(m.extId).toMatch(/^NEG-3-261202-/);
    await expectCode(addManualOrder(db, staff, 3, { supplier: "new green", orderNo: "13391" }, NOW), "CONFLICT");
    await expectCode(addManualOrder(db, staff, 3, { supplier: "" }, NOW), "VALIDATION");
    const r = await publishOrders(db, { seen: 999, orders: [order("C", 2)] }, NOW);
    expect(r.closed).toBe(1); // B (the program has read everything and dropped it); the manual one stays open
    let v = await storeArrivals(db, staff, 3, NOW);
    const mo = v.open.find((o) => o.id === m.id)!;
    expect(mo).toMatchObject({ manual: true, supplier: "NEW GREEN", orderNo: "13391", boxes: 3, lines: [] });
    await bookArrival(db, staff, 3, m.id, { date: "2026-12-04", slot: "am", colli: 3 }, NOW);
    // No lines: «partial» stays partial (the note says what is missing).
    const rc = await addReceipt(db, staff, 3, m.id, { key: "k-green-0001", result: "partial", receiver: "Barbara", colli: 2, photo: JPEG, note: "Manca un collo" }, NOW);
    expect(rc.result).toBe("partial");
    await expectCode(cancelManualOrder(db, staff, 3, m.id, NOW), "CONFLICT"); // it has a receipt
    v = await storeArrivals(db, staff, 3, NOW);
    expect([...v.receivers].sort()).toEqual(["Barbara", "Lucas"]);
    const page = await receiptsAfter(db, 0);
    const last = page.receipts.at(-1)!;
    expect(last).toMatchObject({ extId: m.extId, manual: true, orderNo: "13391", supplier: "NEW GREEN", byName: "Barbara", colli: 2, hasPhoto: true, device: null });
  });
});
