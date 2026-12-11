import { sql } from "drizzle-orm";
import { afterAll, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { createDb, type Db } from "@/db/client";
import { runMigrations } from "@/db/migrate";
import { seed } from "@/db/seed";
import { BookingError } from "@/lib/booking/errors";
import {
  bmsSplitByExt,
  bmsSplitEventsAfter,
  bmsSplitsCount,
  postBmsSplitEvent,
  publishBmsSplits,
  scannerBmsSplits,
} from "@/lib/store/bms-splits";

const url = process.env.TEST_DATABASE_URL;
const NOW = new Date("2026-12-11T09:00:00Z");
const bms = { name: "TC22 BMS", entityCode: 0 };
const filippo = { name: "TC22 S.FILIPPO", entityCode: 3 };

async function expectCode(p: Promise<unknown>, code: string) {
  await expect(p).rejects.toSatisfy((e: unknown) => e instanceof BookingError && e.code === code);
}

const split = (extId: string, extra: Record<string, unknown> = {}) => ({
  extId,
  supplier: "GLOBO SPA",
  orderDate: "2026-11-20",
  arrivedOn: "2026-12-10",
  stores: ["3", "4", "5"],
  lines: [
    { key: "c1", ean: "8001234500017", code: "1001", name: "BORSETTA PRINCIPESSA", pack: 6, arrived: 18, alloc: { "3": 6, "4": 6, "5": 6 }, bms: 0, sup: "12", supCode: "GL-1" },
    { key: "c2", ean: "8001234500024", code: "1002", name: "ZAINO UNICORNO", pack: 4, arrived: 10, alloc: { "3": 4, "4": 4 }, bms: 2 },
  ],
  ...extra,
});

let n = 0;
const k = () => `key-${++n}-xxxxxxxx`;

describe.skipIf(!url)("BMS splits (PostgreSQL)", () => {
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

  beforeEach(async () => {
    await db.execute(sql`truncate bms_split_event, bms_split restart identity cascade`);
  });

  afterAll(async () => {
    await close?.();
  });

  it("publishes, checks the sums, and only the BMS scanner sees it", async () => {
    expect(await publishBmsSplits(db, { seen: 0, splits: [split("A1")] }, NOW)).toEqual({ written: 1, closed: 0 });
    // stores + BMS must add up to what arrived
    const bad = split("A2");
    (bad.lines as { bms: number }[])[1].bms = 5;
    await expectCode(publishBmsSplits(db, { seen: 0, splits: [split("A1"), bad] }, NOW), "VALIDATION");
    // pieces to a store not in the split
    const out = split("A3", { stores: ["3", "4"] });
    await expectCode(publishBmsSplits(db, { seen: 0, splits: [out] }, NOW), "VALIDATION");
    await expectCode(scannerBmsSplits(db, filippo, NOW), "FORBIDDEN");
    const v = await scannerBmsSplits(db, bms, NOW);
    expect(v.open).toHaveLength(1);
    expect(v.names["3"]).toBeTruthy();
    expect(v.open[0].stores.map((s) => [s.store, s.pieces, s.products, s.todo])).toEqual([
      ["3", 10, 2, 2],
      ["4", 10, 2, 2],
      ["5", 6, 1, 1],
    ]);
    expect(v.open[0].todo).toBe(2);
    expect(await bmsSplitsCount(db)).toEqual({ open: 1, todo: 2 });
  });

  it("places, gets ready, and the program reads the events", async () => {
    await publishBmsSplits(db, { seen: 0, splits: [split("A1")] }, NOW);
    const id = (await bmsSplitByExt(db, "A1"))!.id;
    // not ready before everything for the store is placed
    await expectCode(postBmsSplitEvent(db, bms, id, { kind: "ready", key: k(), by: "Luca", stores: ["5"] }, NOW), "VALIDATION");
    // a store that does not get the product
    await expectCode(postBmsSplitEvent(db, bms, id, { kind: "placed", key: k(), by: "Luca", line: "c2", stores: ["5"] }, NOW), "VALIDATION");
    const key = k();
    const r = await postBmsSplitEvent(db, bms, id, { kind: "placed", key, by: "Luca", line: "c1", stores: ["3", "4", "5"] }, NOW);
    expect(r.split!.placed).toEqual({ c1: ["3", "4", "5"] });
    // the same request again (bad Wi-Fi) does not book twice
    const again = await postBmsSplitEvent(db, bms, id, { kind: "placed", key, by: "Luca", line: "c1", stores: ["3", "4", "5"] }, NOW);
    expect(again.repeated).toBe(true);
    const ready = await postBmsSplitEvent(db, bms, id, { kind: "ready", key: k(), by: "Luca", stores: ["5"] }, NOW);
    expect(ready.split!.stores.find((s) => s.store === "5")!.ready).toEqual({ by: "Luca", at: NOW.toISOString() });
    // unplacing takes the store's «ready» away
    const un = await postBmsSplitEvent(db, bms, id, { kind: "unplaced", key: k(), by: "Luca", line: "c1", stores: ["5"] }, NOW);
    expect(un.split!.stores.find((s) => s.store === "5")!.ready).toBeNull();
    await postBmsSplitEvent(db, bms, id, { kind: "note", key: k(), by: "Luca", line: "c2", text: "Scatola rotta" }, NOW);
    const ev = await bmsSplitEventsAfter(db, 0);
    expect(ev.events.map((e) => e.kind)).toEqual(["placed", "ready", "unplaced", "note"]);
    expect(ev.events[3]).toMatchObject({ extId: "A1", lineKey: "c2", text: "Scatola rotta", byName: "Luca", device: "TC22 BMS" });
    expect((await bmsSplitEventsAfter(db, ev.next)).events).toHaveLength(0);
    await expectCode(postBmsSplitEvent(db, filippo, id, { kind: "note", key: k(), by: "Luca", text: "x" }, NOW), "FORBIDDEN");
  });

  it("changes quantities at once, with a sanity check", async () => {
    await publishBmsSplits(db, { seen: 0, splits: [split("A1")] }, NOW);
    const id = (await bmsSplitByExt(db, "A1"))!.id;
    await postBmsSplitEvent(db, bms, id, { kind: "placed", key: k(), by: "Luca", line: "c1", stores: ["3", "4", "5"] }, NOW);
    // way more than arrived: refused
    await expectCode(
      postBmsSplitEvent(db, bms, id, { kind: "qty", key: k(), by: "Luca", line: "c1", alloc: { "3": 30, "4": 6, "5": 6 }, bms: 0 }, NOW),
      "VALIDATION",
    );
    // counted 12, not 18: S.CONCORDIO gets nothing
    const r = await postBmsSplitEvent(db, bms, id, { kind: "qty", key: k(), by: "Luca", line: "c1", alloc: { "3": 6, "4": 6, "5": 0 }, bms: 0 }, NOW);
    const l = r.split!.lines.find((x) => x.key === "c1")!;
    expect(l).toMatchObject({ alloc: { "3": 6, "4": 6 }, bms: 0, counted: 12, arrived: 18, by: "Luca" });
    // the unchanged stores keep their tick, the changed one loses it
    expect(r.split!.placed.c1).toEqual(["3", "4"]);
    const ev = (await bmsSplitEventsAfter(db, 0)).events.at(-1)!;
    expect(ev).toMatchObject({ kind: "qty", lineKey: "c1", alloc: { "3": 6, "4": 6 }, bms: 0, counted: 12, stores: ["5"] });
    // the program's snapshot of before (it has not read the event yet) does not overwrite the warehouse
    await publishBmsSplits(db, { seen: 0, splits: [split("A1")] }, NOW);
    expect((await bmsSplitByExt(db, "A1"))!.lines.find((x) => x.key === "c1")!.counted).toBe(12);
  });

  it("the office's change resets the store, the DDT locks it, closing", async () => {
    await publishBmsSplits(db, { seen: 0, splits: [split("A1")] }, NOW);
    const id = (await bmsSplitByExt(db, "A1"))!.id;
    for (const line of ["c1", "c2"]) {
      const stores = line === "c1" ? ["3", "4", "5"] : ["3", "4"];
      await postBmsSplitEvent(db, bms, id, { kind: "placed", key: k(), by: "Luca", line, stores }, NOW);
    }
    for (const s of ["3", "4", "5"]) await postBmsSplitEvent(db, bms, id, { kind: "ready", key: k(), by: "Luca", stores: [s] }, NOW);
    const seen = (await bmsSplitEventsAfter(db, 0)).next;
    // the office moves 2 pieces of c2 from S.MARCO to BMS and made the DDT of S.FILIPPO
    const next = split("A1", { ddt: { "3": "2026-12-11" } });
    (next.lines as { alloc: Record<string, number>; bms: number }[])[1].alloc = { "3": 4, "4": 2 };
    (next.lines as { alloc: Record<string, number>; bms: number }[])[1].bms = 4;
    await publishBmsSplits(db, { seen, splits: [next] }, NOW);
    const v = (await bmsSplitByExt(db, "A1"))!;
    expect(v.placed).toEqual({ c1: ["3", "4", "5"], c2: ["3"] });
    expect(v.stores.map((s) => [s.store, !!s.ready, s.ddt])).toEqual([
      ["3", true, "2026-12-11"],
      ["4", false, null],
      ["5", true, null],
    ]);
    await expectCode(postBmsSplitEvent(db, bms, id, { kind: "unready", key: k(), by: "Luca", stores: ["3"] }, NOW), "CONFLICT");
    // not in the snapshot: not every store ready → cancelled; an empty snapshot needs allowEmpty
    await expectCode(publishBmsSplits(db, { seen, splits: [] }, NOW), "VALIDATION");
    expect(await publishBmsSplits(db, { seen: seen + 10, splits: [], allowEmpty: true }, NOW)).toEqual({ written: 0, closed: 1 });
    expect((await bmsSplitByExt(db, "A1"))!.state).toBe("cancelled");
    expect((await scannerBmsSplits(db, bms, NOW)).open).toHaveLength(0);
  });

  it("all stores ready and left out → closed, shown in the last days", async () => {
    await publishBmsSplits(db, { seen: 0, splits: [split("A1", { stores: ["3", "4", "5"] })] }, NOW);
    const id = (await bmsSplitByExt(db, "A1"))!.id;
    await postBmsSplitEvent(db, bms, id, { kind: "placed", key: k(), by: "Luca", line: "c1", stores: ["3", "4", "5"] }, NOW);
    await postBmsSplitEvent(db, bms, id, { kind: "placed", key: k(), by: "Luca", line: "c2", stores: ["3", "4"] }, NOW);
    for (const s of ["3", "4", "5"]) await postBmsSplitEvent(db, bms, id, { kind: "ready", key: k(), by: "Luca", stores: [s] }, NOW);
    // events the program has not read: not closed yet
    expect(await publishBmsSplits(db, { seen: 0, splits: [], allowEmpty: true }, NOW)).toEqual({ written: 0, closed: 0 });
    const seen = (await bmsSplitEventsAfter(db, 0)).next;
    expect(await publishBmsSplits(db, { seen, splits: [], allowEmpty: true }, NOW)).toEqual({ written: 0, closed: 1 });
    const v = await scannerBmsSplits(db, bms, NOW);
    expect(v.done.map((t) => [t.extId, t.state])).toEqual([["A1", "closed"]]);
    await expectCode(postBmsSplitEvent(db, bms, id, { kind: "note", key: k(), by: "Luca", text: "x" }, NOW), "CONFLICT");
  });
});
