import { eq, sql } from "drizzle-orm";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { createDb, type Db } from "@/db/client";
import { runMigrations } from "@/db/migrate";
import { booking, storeReceipt } from "@/db/schema";
import { seed } from "@/db/seed";
import { BookingError } from "@/lib/booking/errors";
import { addReceipt, arrivalsCount, dockCodes, publishOrders, receiptPhoto, receiptsAfter, scannerArrivals } from "@/lib/store/arrivals";
import { addManualOrder, bookArrival, cancelArrivalBooking, dockCalendar, recentSuppliers } from "@/lib/store/store-bookings";
import { zonedToUtc } from "@/lib/time";

// 2026-12-20: store 3 (SAN FILIPPO) shares the dock with BMS (0) and books / receives its orders; one truck, several
// orders = one booking; a delivery note is read by the scanner before the delivery is confirmed.
const url = process.env.TEST_DATABASE_URL;
const NOW = zonedToUtc("2026-12-02", "10:00", "Europe/Rome");
const jpeg = (fill: number) => Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe0]), Buffer.alloc(300, fill)]).toString("base64");

async function expectCode(p: Promise<unknown>, code: string) {
  await expect(p).rejects.toSatisfy((e: unknown) => e instanceof BookingError && e.code === code);
}

const order = (extId: string, entityCode: number, extra: Record<string, unknown> = {}) => ({
  extId,
  entityCode,
  supplier: "COLZANI S.P.A",
  orderedOn: "2026-11-25",
  expected: "2026-12-04",
  status: "confirmed",
  amount: 600,
  orderNo: `ORD-${extId}`,
  lines: [{ ean: "8001090213465", code: "A1", name: "STENDINO", boxes: 10, pack: 6 }],
  ...extra,
});

const read = { readable: true, damaged: false, tries: 1, lines: 18, chars: 640, ddtNo: "4471", ddtDate: "19/12/2026", supplierMatch: true, text: "COLZANI S.P.A. DOCUMENTO DI TRASPORTO N. 4471" };

describe.skipIf(!url)("shared dock (SAN FILIPPO + BMS), one booking for one truck, the bolla check (PostgreSQL)", () => {
  let db: Db;
  let close: () => Promise<void>;
  const sf = { device: { id: 1, name: "Scanner SF", entityCode: 3 } };
  const marlia = { device: { id: 2, name: "Scanner MARLIA", entityCode: 2 } };

  beforeAll(async () => {
    const c = createDb(url!);
    db = c.db;
    close = () => c.pool.end();
    await db.execute(sql`drop schema if exists public cascade`);
    await db.execute(sql`drop schema if exists drizzle cascade`);
    await db.execute(sql`create schema public`);
    await runMigrations(db);
    await seed(db, { holidayYears: [2026] });
    await publishOrders(db, { seen: 0, orders: [order("BMS1", 0), order("SF1", 3), order("MA1", 2), order("SF2", 3, { supplier: "ZAMBETTI" })] }, NOW);
  });
  afterAll(async () => {
    await close?.();
  });

  it("store 3 sees its orders and the BMS ones, with the store's name; other stores only their own", async () => {
    expect(await dockCodes(db, 3)).toEqual([3, 0]);
    expect(await dockCodes(db, 0)).toEqual([0, 3]);
    expect(await dockCodes(db, 2)).toEqual([2]);
    const v = await scannerArrivals(db, { entityCode: 3 }, NOW);
    expect(v.open.map((o) => `${o.store}:${o.supplier}`).sort()).toEqual(["BMS:COLZANI S.P.A", "SAN FILIPPO:COLZANI S.P.A", "SAN FILIPPO:ZAMBETTI"]);
    expect(v.dock.map((d) => d.code)).toEqual([3, 0]);
    expect((await scannerArrivals(db, { entityCode: 2 }, NOW)).open.map((o) => o.store)).toEqual(["MARLIA"]);
    expect((await arrivalsCount(db, 3, NOW)).open).toBe(3);
  });

  it("one truck, two orders (BMS + store 3): one booking, one place; moving or cancelling moves both", async () => {
    const v = await scannerArrivals(db, { entityCode: 3 }, NOW);
    const bms = v.open.find((o) => o.entityCode === 0)!;
    const own = v.open.find((o) => o.entityCode === 3 && o.supplier === "COLZANI S.P.A")!;
    const b = await bookArrival(db, sf, 3, bms.id, { date: "2026-12-03", slot: "am", pallets: 2, also: [own.id] }, NOW);
    expect(b.orders.sort()).toEqual([bms.id, own.id].sort());
    const [row] = await db.select().from(booking).where(eq(booking.id, b.id));
    expect(row).toMatchObject({ orderNo: "ORD-BMS1, ORD-SF1", parcels: 20, status: "confirmed" });
    const after = await scannerArrivals(db, { entityCode: 3 }, NOW);
    expect(after.open.filter((o) => o.booking?.id === b.id)).toHaveLength(2);
    // MARLIA cannot book a BMS order
    await expectCode(bookArrival(db, marlia, 2, bms.id, { date: "2026-12-03", slot: "am" }, NOW), "NOT_FOUND");
    await expectCode(bookArrival(db, sf, 3, bms.id, { date: "2026-12-03", slot: "am", also: [(await scannerArrivals(db, { entityCode: 2 }, NOW)).open[0].id] }, NOW), "NOT_FOUND");
    // move only the BMS one: the old booking is cancelled, the other order loses it too
    const moved = await bookArrival(db, sf, 3, bms.id, { date: "2026-12-04", slot: "pm" }, NOW);
    expect(moved.moved).toBe(true);
    const m = await scannerArrivals(db, { entityCode: 3 }, NOW);
    expect(m.open.find((o) => o.id === own.id)!.booking).toBeNull();
    // book both again, then cancel from either: both lose it
    const again = await bookArrival(db, sf, 3, own.id, { date: "2026-12-07", slot: "am", also: [bms.id] }, NOW);
    await cancelArrivalBooking(db, sf, 3, own.id, NOW);
    const c = await scannerArrivals(db, { entityCode: 3 }, NOW);
    expect(c.open.filter((o) => o.booking != null)).toHaveLength(0);
    const [x] = await db.select({ status: booking.status }).from(booking).where(eq(booking.id, again.id));
    expect(x.status).toBe("cancelled");
  });

  it("the web calendar: the dock's bookings of the week with their orders and the places left; MARLIA sees none", async () => {
    const v = await scannerArrivals(db, { entityCode: 3 }, NOW);
    const bms = v.open.find((o) => o.entityCode === 0 && o.supplier === "COLZANI S.P.A")!;
    const own = v.open.find((o) => o.entityCode === 3 && o.supplier === "COLZANI S.P.A")!;
    const b = await bookArrival(db, sf, 3, bms.id, { date: "2026-12-03", slot: "am", pallets: 2, colli: 30, also: [own.id] }, NOW);
    const cal = await dockCalendar(db, sf, 3, "2026-11-30", 7, NOW);
    expect(cal.days).toHaveLength(7);
    expect(cal.from).toBe("2026-11-30");
    const got = cal.bookings.find((x) => x.id === b.id)!;
    expect(got).toMatchObject({ date: "2026-12-03", slot: "day", store: "BMS", supplier: "COLZANI S.P.A", pallets: 2, parcels: 30 });
    expect(got.orders.map((o) => o.store).sort()).toEqual(["BMS", "SAN FILIPPO"]);
    const am = cal.days.find((d) => d.date === "2026-12-03")!.slots.find((x) => x.slot === "day")!;
    expect(am.free).toBe(am.capacity - 1);
    expect((await dockCalendar(db, marlia, 2, "2026-11-30", 7, NOW)).bookings).toHaveLength(0);
    // the week after: not in this week; a bad «from» means today; at most 42 days
    expect((await dockCalendar(db, sf, 3, "2026-12-07", 7, NOW)).bookings.find((x) => x.id === b.id)).toBeUndefined();
    expect((await dockCalendar(db, sf, 3, "junk", 99, NOW)).days).toHaveLength(42);
    await cancelArrivalBooking(db, sf, 3, own.id, NOW);
    expect((await dockCalendar(db, sf, 3, "2026-11-30", 7, NOW)).bookings.find((x) => x.id === b.id)).toBeUndefined();
  });

  it("store 3 adds a BMS delivery the program does not know; MARLIA cannot", async () => {
    const m = await addManualOrder(db, sf, 3, { supplier: "WOLSEN", entityCode: 0 }, NOW);
    const v = await scannerArrivals(db, { entityCode: 3 }, NOW);
    expect(v.open.find((o) => o.id === m.id)).toMatchObject({ entityCode: 0, store: "BMS", manual: true });
    await expectCode(addManualOrder(db, marlia, 2, { supplier: "WOLSEN", entityCode: 0 }, NOW), "FORBIDDEN");
    // a supplier only in the ERP products (never ordered from by a store) is suggested too
    await db.execute(sql`INSERT INTO product_info (ean, supplier, upload) VALUES ('8000000000017', 'SAIS SRL', 't') ON CONFLICT DO NOTHING`);
    const names = await recentSuppliers(db, NOW);
    expect(names).toEqual(expect.arrayContaining(["SAIS SRL", "WOLSEN", "COLZANI S.P.A"]));
  });

  it("the scanner needs a readable bolla (never «rovinata»: that one goes on the site); pages and what was read are kept", async () => {
    const v = await scannerArrivals(db, { entityCode: 3 }, NOW);
    const bms = v.open.find((o) => o.entityCode === 0 && o.supplier === "COLZANI S.P.A")!;
    const base = { key: "k-bolla-0001", result: "full", receiver: "Anna", colli: 10, photo: jpeg(1) };
    await expectCode(addReceipt(db, sf, 3, bms.id, { ...base, bolla: { ...read, readable: false } }, NOW), "VALIDATION");
    await expectCode(addReceipt(db, sf, 3, bms.id, { ...base, bolla: { ...read, readable: false, damaged: true, tries: 3 } }, NOW), "VALIDATION");
    await expectCode(addReceipt(db, sf, 3, bms.id, { ...base, pages: [jpeg(2), jpeg(3), jpeg(4)] }, NOW), "VALIDATION");
    const r = await addReceipt(db, sf, 3, bms.id, { ...base, pages: [jpeg(2)], bolla: read }, NOW);
    const [row] = await db.select().from(storeReceipt).where(eq(storeReceipt.id, r.id));
    // a BMS order received at SAN FILIPPO is BMS's receipt; the DDT number read fills the empty field
    expect(row).toMatchObject({ entityCode: 0, ddt: "4471" });
    expect(row.bolla).toMatchObject({ readable: true, pages: 2, ddtDate: "19/12/2026" });
    expect((await receiptPhoto(db, r.id, 3, 2))?.[4]).toBe(2);
    expect((await receiptPhoto(db, r.id, 0, 1))?.[4]).toBe(1);
    expect(await receiptPhoto(db, r.id, 3, 3)).toBeNull();
    expect(await receiptPhoto(db, r.id, 2, 1)).toBeNull();

    // the same unreadable note photographed on the site (no scanner reading) is taken: the office looks at it
    const own = v.open.find((o) => o.supplier === "ZAMBETTI")!;
    const web = await addReceipt(db, sf, 3, own.id, { ...base, key: "k-bolla-0002" }, NOW);
    const back = (await receiptsAfter(db, 0)).receipts;
    expect(back.find((x) => x.id === r.id)!.bolla).toEqual({ readable: true, damaged: false, tries: 1, ddtNo: "4471", ddtDate: "19/12/2026", supplierMatch: true, pages: 2 });
    expect(back.find((x) => x.id === web.id)!.bolla).toBeNull();
    expect(back.find((x) => x.id === r.id)).not.toHaveProperty("bolla.text");
  });
});

describe("supplier names for the suggestions", () => {
  it("one per name, case and spaces do not count, A→Z, empty dropped", async () => {
    const { supplierList } = await import("@/lib/store/store-bookings");
    expect(supplierList(["SAIS", "sais ", "COLZANI  S.P.A", "", null, "A", "Colzani S.P.A", "BIALETTI"])).toEqual(["BIALETTI", "COLZANI S.P.A", "SAIS"]);
  });
});
