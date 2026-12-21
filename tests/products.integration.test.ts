import { sql } from "drizzle-orm";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { createDb, type Db } from "@/db/client";
import { runMigrations } from "@/db/migrate";
import { seed } from "@/db/seed";
import { BookingError } from "@/lib/booking/errors";
import { productCard, putProductsPart, searchProducts } from "@/lib/products";

const url = process.env.TEST_DATABASE_URL;
const row = (ean: string, name: string, stock: Record<string, number>) => [ean, "173783", name, "CASALINGHI", "DOPLA", 2.99, null, null, stock];

describe.skipIf(!url)("scanner product card (PostgreSQL)", () => {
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
    await seed(db, { holidayYears: [2026] });
  });
  afterAll(async () => {
    await close?.();
  });

  it("an upload in parts replaces the table only when its last part arrives", async () => {
    await putProductsPart(db, { upload: "up-000001", part: 0, parts: 1, dataDate: "2026-12-07", rows: [row("0800494400520", "TELO TNT", { "1": 4, "3": 12 }), row("111", "OLD", { "3": 1 })] });
    const r1 = await putProductsPart(db, { upload: "up-000002", part: 0, parts: 2, rows: [row("800494400520", "TELO TNT 2", { "1": 0, "3": 10, "5": 2 })] });
    expect(r1).toMatchObject({ done: false, removed: 0 });
    expect(await productCard(db, "111", 3)).not.toBeNull(); // not removed yet
    const r2 = await putProductsPart(db, { upload: "up-000002", part: 1, parts: 2, rows: [] });
    expect(r2).toMatchObject({ done: true, removed: 1 });
    expect(await productCard(db, "111", 3)).toBeNull();
    const p = await productCard(db, "0800494400520", 3);
    expect(p).toMatchObject({ name: "TELO TNT 2", price: 2.99, dept: "CASALINGHI" });
    // this store first, then the others in store order, with their names
    expect(p!.stock.map((s) => [s.code, s.qty, s.mine])).toEqual([
      [3, 10, true],
      [1, 0, false],
      [5, 2, false],
    ]);
    expect(p!.stock[0].name).toBe("SAN FILIPPO");
  });

  it("keeps the pieces per box when the program sends them (12th item)", async () => {
    const base = ["8001090000200", "4471", "SCOTTEX 4 ROT", "CARTA", "MEGA", 3.5, null, null, { "3": 40 }, null];
    await putProductsPart(db, { upload: "up-000003", part: 0, parts: 1, rows: [[...base, ["12", "SC4"], 12], [...base.slice(0, 1).map(() => "8001090000217"), ...base.slice(1), null, 0]] });
    expect((await productCard(db, "8001090000200", 3))!.pack).toBe(12);
    expect((await productCard(db, "8001090000217", 3))!.pack).toBeNull(); // 0 = not known
  });

  it("keeps the purchase price (13th item) and gives it only to manager scanners", async () => {
    const base = ["8001090000224", "4472", "SCOTTEX 8 ROT", "CARTA", "MEGA", 6.5, null, null, { "3": 40 }, null];
    await putProductsPart(db, { upload: "up-cost-1", part: 0, parts: 1, rows: [[...base, ["12", "SC8"], 6, 3.125], [...base.slice(0, 1).map(() => "8001090000231"), ...base.slice(1), null, null, 0]] });
    expect((await productCard(db, "8001090000224", 3, true))!.cost).toBe(3.125);
    expect((await productCard(db, "8001090000224", 3))!.cost).toBeNull(); // a store scanner never gets it
    expect((await productCard(db, "8001090000231", 3, true))!.cost).toBeNull(); // 0 = not known
    await expect(putProductsPart(db, { upload: "up-cost-2", part: 0, parts: 1, rows: [[...base, null, null, -1]] })).rejects.toBeInstanceOf(BookingError);
  });

  it("keeps the monthly sales of every store when the program sends them", async () => {
    const months = (n: number) => ({ m: [...Array(23).fill(0), n], d30: n + 1 });
    await putProductsPart(db, {
      upload: "up-sales-1",
      part: 0,
      parts: 1,
      salesMonth: "2026-12",
      rows: [
        [...row("8001090000101", "SVELTO 1 L", { "3": 4 }), { "1": months(7), "3": months(2) }],
        [...row("8001090000102", "SVELTO 2 L", { "3": 1 }), null],
        row("8001090000103", "SVELTO 3 L", {}),
      ],
    });
    const p = await productCard(db, "8001090000101", 3);
    expect(p!.salesMonth).toBe("2026-12");
    expect(p!.sales.map((s) => [s.code, s.months[23], s.d30, s.mine])).toEqual([
      [3, 2, 3, true],
      [1, 7, 8, false],
    ]);
    expect(p!.sales[1].name).not.toBe("");
    for (const ean of ["8001090000102", "8001090000103"]) {
      const q = await productCard(db, ean, 3);
      expect([q!.sales, q!.salesMonth]).toEqual([[], null]);
    }
    // sales without the month they end in are not kept; a wrong month is refused
    await putProductsPart(db, { upload: "up-sales-2", part: 0, parts: 1, rows: [[...row("8001090000101", "SVELTO 1 L", {}), { "1": months(7) }]] });
    expect((await productCard(db, "8001090000101", 3))!.sales).toEqual([]);
    await expect(
      putProductsPart(db, { upload: "up-sales-3", part: 0, parts: 1, salesMonth: "2026-13", rows: [row("8001090000101", "X", {})] }),
    ).rejects.toBeInstanceOf(BookingError);
    await expect(
      putProductsPart(db, { upload: "up-sales-4", part: 0, parts: 1, salesMonth: "2026-12", rows: [[...row("8001090000101", "X", {}), { "1": { m: [], d30: 0 } }]] }),
    ).rejects.toBeInstanceOf(BookingError);
  });

  it("finds a product by one of its other barcodes (14th item), on the card and in the search", async () => {
    // 2026-12-21: 8000187083638 is printed on the pack; the ERP's main barcode is 8052464020225
    const base = ["8052464020225", "183010", "CUSCINO CUCCIA 50X80CM", "ANIMALI", "MAGIC MACCIONI", 9.99, null, null, { "3": 2 }, null, ["668", "MAG-8363"], null, 4.635];
    await putProductsPart(db, {
      upload: "up-alt-1",
      part: 0,
      parts: 1,
      rows: [
        [...base, ["8000187083638", "06621230000208", "8052464020225"]],
        ["8000000000019", "9", "ALTRO", "", "", 1, null, null, { "3": 1 }, null, null, null, null, ["6621230000208"]], // the same other barcode on a second product
      ],
    });
    const p = await productCard(db, "8000187083638", 3);
    expect(p).toMatchObject({ ean: "8052464020225", code: "183010", name: "CUSCINO CUCCIA 50X80CM" }); // the card shows the main barcode
    expect((await productCard(db, "08000187083638", 3))!.ean).toBe("8052464020225"); // leading zeros ignored
    expect((await productCard(db, "6621230000208", 3))!.ean).toBe("8000000000019"); // on two products: the first by main barcode, always the same
    expect(await productCard(db, "8000187083621", 3)).toBeNull();
    const [r] = await db.execute<{ alt: string[] }>(sql`select alt from product_info where ean = '8052464020225'`).then((x) => x.rows);
    expect(r.alt).toEqual(["8000187083638", "6621230000208"]); // without leading zeros, the main one left out
    expect((await searchProducts(db, "8000187083638")).map((x) => x.ean)).toEqual(["8052464020225"]);
    // a 15th item or a wrong barcode is refused; a program that sends no other barcodes clears them
    await expect(putProductsPart(db, { upload: "up-alt-2", part: 0, parts: 1, rows: [[...base, ["80x"]]] })).rejects.toBeInstanceOf(BookingError);
    await putProductsPart(db, { upload: "up-alt-3", part: 0, parts: 1, rows: [base] });
    expect(await productCard(db, "8000187083638", 3)).toBeNull();
  });

  it("refuses broken rows and barcodes", async () => {
    await expect(putProductsPart(db, { upload: "up-000003", part: 0, parts: 1, rows: [["abc", "", "", "", "", null, null, null, {}]] })).rejects.toBeInstanceOf(BookingError);
    await expect(productCard(db, "12a", 3)).rejects.toBeInstanceOf(BookingError);
  });

  it("searches by name words or by barcode / code digits", async () => {
    await putProductsPart(db, {
      upload: "up-search-1",
      part: 0,
      parts: 1,
      rows: [row("8001090213465", "DASH LIQUIDO 23 LAV", { "3": 4 }), row("8001090000001", "DASH POLVERE 50%", {}), row("8000000000002", "ACE 2 L", {})],
    });
    expect((await searchProducts(db, "dash 23")).map((p) => p.name)).toEqual(["DASH LIQUIDO 23 LAV"]);
    expect((await searchProducts(db, "dash")).length).toBe(2);
    expect((await searchProducts(db, "50%")).map((p) => p.name)).toEqual(["DASH POLVERE 50%"]); // % is a letter here
    expect((await searchProducts(db, "0213465")).map((p) => p.ean)).toEqual(["8001090213465"]);
    expect(await searchProducts(db, "a")).toEqual([]);
  });
});
