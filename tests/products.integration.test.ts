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
