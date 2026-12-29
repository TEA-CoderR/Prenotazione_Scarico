import { sql } from "drizzle-orm";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { createDb, type Db } from "@/db/client";
import { runMigrations } from "@/db/migrate";
import { appUser, auditLog, userStore } from "@/db/schema";
import { seed } from "@/db/seed";
import type { SessionUser } from "@/lib/auth/site-access";
import { BookingError } from "@/lib/booking/errors";
import { addReceipt, arrivalsCount, publishGoodsIn, publishOrders, receiptsAfter, scannerArrivals, storeArrivals } from "@/lib/store/arrivals";
import { storeOverview } from "@/lib/store/overview";
import { zonedToUtc } from "@/lib/time";

const url = process.env.TEST_DATABASE_URL;
const JPEG = Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe0]), Buffer.alloc(300, 7)]).toString("base64");
/** What every registration carries now: who received, the photo of the delivery note, how many boxes. */
const R = { receiver: "Ronaldo", photo: JPEG, colli: 6 };
const NOW = zonedToUtc("2026-12-02", "10:00", "Europe/Rome");

async function expectCode(p: Promise<unknown>, code: string) {
  await expect(p).rejects.toSatisfy((e: unknown) => e instanceof BookingError && e.code === code);
}

const order = (extId: string, entityCode: number, extra: Record<string, unknown> = {}) => ({
  extId,
  entityCode,
  supplier: "MEGA CASH",
  orderedOn: "2026-11-25",
  expected: "2026-12-01",
  status: "confirmed",
  amount: 812.4,
  lines: [
    { ean: "8001090213465", code: "A1", name: "DASH 30 MIS", boxes: 4, pack: 3 },
    { ean: "8001480000017", code: "A2", name: "SVELTO LIMONE", boxes: 2, pack: 12 },
  ],
  ...extra,
});

describe.skipIf(!url)("store arrivals (PostgreSQL)", () => {
  let db: Db;
  let close: () => Promise<void>;
  let staff: SessionUser;
  let buyer: SessionUser;
  const otherStore: SessionUser = { id: 0, role: "store_staff", siteIds: [], storeCodes: [2] };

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
    const [b] = await db.insert(appUser).values({ email: "acquisti@casa-te.com", name: "Ufficio", role: "buyer" }).returning();
    buyer = { id: b.id, role: "buyer", siteIds: [] };
  });
  afterAll(async () => {
    await close?.();
  });

  it("the program publishes the open orders; each store sees only its own", async () => {
    const r = await publishOrders(db, { seen: 0, orders: [order("O-1", 3), order("O-2", 3, { expected: "2026-12-10", supplier: "SOGEGROSS" }), order("O-3", 2)] }, NOW);
    expect(r).toEqual({ written: 3, closed: 0, bookings: [] });
    const a = await storeArrivals(db, staff, 3, NOW);
    expect(a.open.map((o) => o.supplier)).toEqual(["MEGA CASH", "SOGEGROSS"]);
    expect(a.open[0]).toMatchObject({ boxes: 6, amount: 812.4, late: true });
    expect(a.open[1].late).toBe(false);
    await expectCode(storeArrivals(db, otherStore, 3, NOW), "FORBIDDEN");
    expect(await arrivalsCount(db, 3, NOW)).toEqual({ open: 2, late: 1, refused: 0 });
    expect((await storeOverview(db, 3, NOW)).arrivals).toMatchObject({ open: 2, late: 1 });
  });

  it("the store's scanner sees the same deliveries, and only its store's", async () => {
    const a = await scannerArrivals(db, { entityCode: 3 }, NOW);
    expect(a.open.map((o) => o.supplier)).toEqual(["MEGA CASH", "SOGEGROSS"]);
    expect((await scannerArrivals(db, { entityCode: 2 }, NOW)).open.map((o) => o.supplier)).toEqual(["MEGA CASH"]);
    await expectCode(scannerArrivals(db, { entityCode: null }, NOW), "FORBIDDEN");
  });

  it("stops wrong quantities and duplicate orders in the snapshot", async () => {
    const huge = order("O-9", 3, { lines: [{ ean: "1", code: "", name: "X", boxes: 50_000, pack: null }] });
    await expectCode(publishOrders(db, { seen: 0, orders: [huge] }, NOW), "VALIDATION");
    await expectCode(publishOrders(db, { seen: 0, orders: [order("O-1", 3), order("O-1", 3)] }, NOW), "VALIDATION");
    // An empty snapshot would close everything: only on purpose.
    await expectCode(publishOrders(db, { seen: 0, orders: [] }, NOW), "VALIDATION");
  });

  it("the store registers a delivery once, even if the phone sends it twice", async () => {
    const { open } = await storeArrivals(db, staff, 3, NOW);
    const o1 = open.find((o) => o.supplier === "MEGA CASH")!;
    // The office reads, the store registers.
    await expectCode(addReceipt(db, buyer, 3, o1.id, { ...R, key: "k-buyer-0001", result: "full" }, NOW), "FORBIDDEN");
    await expectCode(addReceipt(db, otherStore, 3, o1.id, { ...R, key: "k-other-0001", result: "full" }, NOW), "FORBIDDEN");
    // 40 boxes counted on a line of 4: a typo, stopped.
    await expectCode(addReceipt(db, staff, 3, o1.id, { ...R, key: "k-typo-00001", result: "partial", lines: [{ i: 0, got: 40 }] }, NOW), "VALIDATION");
    // Partial without saying what is missing.
    await expectCode(addReceipt(db, staff, 3, o1.id, { ...R, key: "k-empty-0001", result: "partial" }, NOW), "VALIDATION");

    const body = { ...R, key: "k-partial-001", result: "partial", ddt: "DDT 1234", lines: [{ i: 1, got: 1 }] };
    const first = await addReceipt(db, staff, 3, o1.id, body, NOW);
    const again = await addReceipt(db, staff, 3, o1.id, body, NOW);
    expect(first).toMatchObject({ result: "partial", repeated: false });
    expect(again).toEqual({ ...first, repeated: true });

    const a = await storeArrivals(db, staff, 3, NOW);
    const after = a.open.find((o) => o.id === o1.id)!;
    expect(after.status).toBe("partial");
    expect(after.receipts).toHaveLength(1);
    expect(after.receipts[0].lines.map((l) => [l.ordered, l.got])).toEqual([
      [4, 4],
      [2, 1],
    ]);
    expect(a.recent.map((o) => o.id)).toEqual([o1.id]);
    const audits = await db.select().from(auditLog);
    expect(audits.filter((x) => x.action === "store.receipt")).toHaveLength(1);
  });

  it("«full» with a short line is partial; a refusal needs a reason", async () => {
    const { open } = await storeArrivals(db, staff, 3, NOW);
    const o2 = open.find((o) => o.supplier === "SOGEGROSS")!;
    await expectCode(addReceipt(db, staff, 3, o2.id, { ...R, key: "k-ref-000001", result: "refused" }, NOW), "VALIDATION");
    await expectCode(addReceipt(db, staff, 3, o2.id, { ...R, key: "k-ref-000002", result: "refused", reason: "other" }, NOW), "VALIDATION");
    const r = await addReceipt(db, staff, 3, o2.id, { ...R, key: "k-ref-000003", result: "refused", reason: "damaged", note: "Cartoni bagnati" }, NOW);
    expect(r.result).toBe("refused");
    expect(await arrivalsCount(db, 3, NOW)).toEqual({ open: 2, late: 1, refused: 1 });
  });

  it("«partial» with only a note stays partial and the order stays open, also when the order has its lines", async () => {
    // rolled back at the end: the tests after this one count receipts and orders
    const undo = new Error("undo");
    await db
      .transaction(async (tx) => {
        const t = tx as unknown as Db;
        await publishOrders(t, { seen: 0, orders: [order("O-1", 3), order("O-2", 3, { supplier: "SOGEGROSS" }), order("O-9", 3, { supplier: "NOTA SRL" })] }, NOW);
        const o = (await storeArrivals(t, staff, 3, NOW)).open.find((x) => x.supplier === "NOTA SRL")!;
        const rc = await addReceipt(t, staff, 3, o.id, { ...R, key: "k-note-00001", result: "partial", colli: 5, note: "Manca un collo di Dash" }, NOW);
        expect(rc.result).toBe("partial");
        const after = (await storeArrivals(t, staff, 3, NOW)).open.find((x) => x.id === o.id)!;
        expect(after).toMatchObject({ status: "partial" });
        expect(after.receipts[0]).toMatchObject({ result: "partial", note: "Manca un collo di Dash" });
        // the rest comes: everything is there, the order closes
        const end = await addReceipt(t, staff, 3, o.id, { ...R, key: "k-note-00002", result: "full", colli: 1 }, NOW);
        expect(end.result).toBe("full");
        expect((await storeArrivals(t, staff, 3, NOW)).open.some((x) => x.id === o.id)).toBe(false);
        // counts sent and all complete: still «full», as before
        const o1 = (await storeArrivals(t, staff, 3, NOW)).open.find((x) => x.supplier === "MEGA CASH")!;
        const all = await addReceipt(t, staff, 3, o1.id, { ...R, key: "k-note-00003", result: "partial", lines: [{ i: 0, got: 4 }, { i: 1, got: 2 }] }, NOW);
        expect(all.result).toBe("full");
        throw undo;
      })
      .catch((e) => {
        if (e !== undo) throw e;
      });
  });

  it("the program reads receipts by cursor; its next snapshot does not undo what it has not read yet", async () => {
    const page = await receiptsAfter(db, 0);
    expect(page.receipts.map((r) => [r.extId, r.result, r.byName])).toEqual([
      ["O-1", "partial", "Ronaldo"],
      ["O-2", "refused", "Ronaldo"],
    ]);
    expect(page.receipts[1]).toMatchObject({ reason: "damaged", note: "Cartoni bagnati" });
    expect((await receiptsAfter(db, page.next)).receipts).toEqual([]);

    // Snapshot built before the program read receipt 2: O-2 keeps «refused» (stuck).
    const first = page.receipts[0].id;
    await publishOrders(db, { seen: first, orders: [order("O-1", 3, { status: "partial" }), order("O-2", 3, { supplier: "SOGEGROSS" }), order("O-3", 2)] }, NOW);
    let a = await storeArrivals(db, staff, 3, NOW);
    expect(a.open.find((o) => o.supplier === "SOGEGROSS")?.status).toBe("stuck");

    // Next round, after reading everything: O-1 arrived for the program (no longer in the snapshot) → closed.
    const r = await publishOrders(db, { seen: page.next, orders: [order("O-2", 3, { status: "stuck", supplier: "SOGEGROSS" }), order("O-3", 2)] }, NOW);
    expect(r.closed).toBe(1);
    a = await storeArrivals(db, staff, 3, NOW);
    expect(a.open.map((o) => o.supplier)).toEqual(["SOGEGROSS"]);
    // A closed order cannot get a receipt.
    const closed = a.recent.find((o) => !o.isOpen)!;
    await expectCode(addReceipt(db, staff, 3, closed.id, { ...R, key: "k-late-00001", result: "full" }, NOW), "CONFLICT");
  });

  it("ERP goods-in: «Arrivati / Mancano» on the order, «Non arrivati» for the last days, impossible quantities dropped", async () => {
    const gi = (extId: string, extra: Record<string, unknown> = {}) => ({
      extId,
      entityCode: 3,
      supplier: "SOGEGROSS",
      orderedOn: "2026-11-25",
      on: "2026-11-30",
      invoices: ["FT 812"],
      state: "diff",
      lines: [
        { ean: "8001090213465", code: "A1", name: "DASH 30 MIS", ordered: 4, got: 4 },
        { ean: "8001480000017", code: "A2", name: "SVELTO LIMONE", ordered: 2, got: 0 },
        { ean: "8000000000001", code: "A3", name: "TYPO", ordered: 1, got: 900 },
      ],
      ...extra,
    });
    // O-2 is known (open, stuck); O-9 arrived before the platform ever had it → added closed.
    const r = await publishGoodsIn(db, { orders: [gi("O-2"), gi("O-9", { supplier: "ACME", on: "2026-12-01" }), gi("O-8", { on: "2026-11-01" })] }, NOW);
    expect(r).toMatchObject({ updated: 1, added: 2 });
    expect(r.skipped).toHaveLength(3);
    const a = await scannerArrivals(db, { entityCode: 3 }, NOW);
    const o2 = a.open.find((o) => o.supplier === "SOGEGROSS")!;
    expect(o2.status).toBe("stuck");
    expect(o2.goodsIn?.lines.map((l) => [l.code, l.got])).toEqual([["A1", 4], ["A2", 0]]);
    expect(a.notArrived.map((o) => [o.supplier, o.on, o.lines.map((l) => [l.code, l.missing])])).toEqual([
      ["ACME", "2026-12-01", [["A2", 2]]],
      ["SOGEGROSS", "2026-11-30", [["A2", 2]]],
    ]);
    // Older than RECENT_DAYS: not shown. Another store: nothing.
    expect(a.notArrived.some((o) => o.on === "2026-11-01")).toBe(false);
    expect((await scannerArrivals(db, { entityCode: 2 }, NOW)).notArrived).toEqual([]);
    // Waiting / not in stock yet: nothing to call missing.
    await publishGoodsIn(db, { orders: [gi("O-9", { supplier: "ACME", state: "waiting" })] }, NOW);
    expect((await scannerArrivals(db, { entityCode: 3 }, NOW)).notArrived.map((o) => o.supplier)).toEqual(["SOGEGROSS"]);
    // A later snapshot keeps the goods-in.
    await publishOrders(db, { seen: 999, orders: [order("O-2", 3, { status: "stuck", supplier: "SOGEGROSS" }), order("O-3", 2)] }, NOW);
    expect((await storeArrivals(db, staff, 3, NOW)).open[0].goodsIn?.invoices).toEqual(["FT 812"]);
  });
});
