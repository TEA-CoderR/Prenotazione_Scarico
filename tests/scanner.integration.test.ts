import { sql } from "drizzle-orm";
import { afterAll, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { createDb, type Db } from "@/db/client";
import { runMigrations } from "@/db/migrate";
import { seed } from "@/db/seed";
import { BookingError } from "@/lib/booking/errors";
import { managerStores } from "@/lib/store/manager";
import {
  catalogFor,
  createDevice,
  deleteDevice,
  deviceFor,
  deviceInfoFrom,
  latestCatalog,
  latestCatalogInfo,
  listDevices,
  listSwitches,
  nightReport,
  normCode,
  pair,
  putCatalogPart,
  renewCode,
  setActive,
  updateDevice,
} from "@/lib/scanner";

const url = process.env.TEST_DATABASE_URL;
const NOW = new Date("2026-11-21T10:00:00Z");

async function expectCode(p: Promise<unknown>, code: string) {
  await expect(p).rejects.toSatisfy((e: unknown) => e instanceof BookingError && e.code === code);
}

describe("pairing code", () => {
  it("ignores case, spaces and dashes", () => {
    expect(normCode(" abcd-23 45 ")).toBe("ABCD2345");
  });
});

describe("what a scanner reports about itself", () => {
  it("reads app version, Android and night update; leaves out anything malformed", () => {
    const h = (o: Record<string, string>) => new Headers(o);
    expect(deviceInfoFrom(h({ "X-App-Version": "164", "X-Android": "14", "X-Auto-Update": "tap" }))).toEqual({
      appVersion: 164,
      android: "14",
      autoUpdate: "tap",
    });
    expect(deviceInfoFrom(h({}))).toEqual({}); // an old app sends nothing: the last values stay
    expect(deviceInfoFrom(h({ "X-App-Version": "0", "X-Android": "<script>", "X-Auto-Update": "maybe" }))).toEqual({});
    expect(deviceInfoFrom(h({ "X-Night-Update": "installed;184;1798600000" }))).toEqual({
      nightUpdate: "installed;184",
      nightUpdateAt: new Date(1798600000 * 1000),
    });
    expect(deviceInfoFrom(h({ "X-Night-Update": "hacked;184;1798600000" }))).toEqual({});
    expect(deviceInfoFrom(h({ "X-Night-Update": "screen;184" }))).toEqual({});
  });
});

describe.skipIf(!url)("store scanners (PostgreSQL)", () => {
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
    await db.execute(sql`truncate scanner_device, scanner_switch, catalog_snapshot, catalog_part restart identity cascade`);
  });

  afterAll(async () => close());

  it("pairs a device once with its code, then knows it by its key", async () => {
    const { device, pairCode } = await createDevice(db, { name: "TC22 Foiano", entityCode: 1 }, NOW);
    expect(device).toMatchObject({ name: "TC22 Foiano", entityCode: 1, paired: false, active: true });
    expect(pairCode).toMatch(/^[2-9A-HJ-NP-Z]{8}$/);

    const later = new Date(NOW.getTime() + 3600_000);
    const { token } = await pair(db, pairCode.toLowerCase().slice(0, 4) + "-" + pairCode.slice(4), later);
    expect((await deviceFor(db, token, later))?.name).toBe("TC22 Foiano");
    await expectCode(pair(db, pairCode, later), "NOT_FOUND"); // a code works once
    expect(await deviceFor(db, "forged")).toBeNull();
    expect((await listDevices(db))[0]).toMatchObject({ paired: true, lastSeenAt: later.toISOString() });
    // What the app reports with each call is kept; a call without it (old app) keeps the last values.
    await deviceFor(db, token, later, null, { appVersion: 150, android: "14", autoUpdate: "tap" });
    await deviceFor(db, token, later);
    expect((await listDevices(db))[0]).toMatchObject({ appVersion: 150, android: "14", autoUpdate: "tap" });
    // The night job reports its try: kept, «last seen» unchanged.
    const night = new Date(later.getTime() + 12 * 3600_000);
    expect(await nightReport(db, token, { appVersion: 151, nightUpdate: "installed;151", nightUpdateAt: night })).toBe(true);
    expect((await listDevices(db))[0]).toMatchObject({
      appVersion: 151, nightUpdate: "installed;151", nightUpdateAt: night.toISOString(), lastSeenAt: later.toISOString(),
    });
    expect(await nightReport(db, "forged", { nightUpdate: "screen;151" })).toBe(false);

    // Lost scanner: a new code cuts off the old key.
    const { pairCode: code2 } = await renewCode(db, device.id, later);
    expect(await deviceFor(db, token)).toBeNull();
    const { token: t2 } = await pair(db, code2, later);
    // Deactivated: key and code stop working.
    await setActive(db, device.id, false);
    expect(await deviceFor(db, t2)).toBeNull();
  });

  it("renames / moves a device and deletes it only once deactivated", async () => {
    const { device, pairCode } = await createDevice(db, { name: "TC22 Foiano", entityCode: 1 }, NOW);
    const { token } = await pair(db, pairCode, NOW);
    const d = await updateDevice(db, device.id, { name: "TC22 Marlia 1", entityCode: 2 });
    expect(d).toMatchObject({ name: "TC22 Marlia 1", entityCode: 2, paired: true, active: true });
    expect(await deviceFor(db, token, NOW)).not.toBeNull();
    await expectCode(updateDevice(db, device.id, { name: "  " }), "VALIDATION");
    await expectCode(updateDevice(db, 999, { name: "x" }), "NOT_FOUND");

    await expectCode(deleteDevice(db, device.id), "CONFLICT");
    await setActive(db, device.id, false);
    expect(await deleteDevice(db, device.id)).toEqual({ deleted: device.id });
    expect(await listDevices(db)).toEqual([]);
    await expectCode(deleteDevice(db, device.id), "NOT_FOUND");
  });

  it("expired codes do not pair", async () => {
    const { pairCode } = await createDevice(db, { name: "TC22 Marlia", entityCode: 2 }, NOW);
    await expectCode(pair(db, pairCode, new Date(NOW.getTime() + 8 * 86_400_000)), "NOT_FOUND");
  });

  it("joins catalog parts into one snapshot and keeps the last three", async () => {
    const meta = { week: "47", sources: ["MELONI", "PETRILLO"], directs: ["BAMA"] };
    const r1 = await putCatalogPart(db, { upload: "up-00000001", part: 2, parts: 2, items: [["2", "B", 0, [], null, "", "", 0]] }, "Marco", NOW);
    expect(r1).toEqual({ complete: false, received: 1 });
    expect(await latestCatalogInfo(db)).toBeNull();
    const r2 = await putCatalogPart(db, { upload: "up-00000001", part: 1, parts: 2, meta, items: [["1", "A", 1, [0, 1], 1.5, "", "", -1]] }, "Marco", NOW);
    expect(r2).toMatchObject({ complete: true, items: 2 });
    const c = await latestCatalog(db);
    expect(c?.payload).toMatchObject({ week: "47", sources: ["MELONI", "PETRILLO"], items: [["1", "A", 1, [0, 1], 1.5, "", "", -1], ["2", "B", 0, [], null, "", "", 0]] });
    expect(c?.createdBy).toBe("Marco");
    const parts = await db.execute(sql`select count(*)::int as n from catalog_part`);
    expect(parts.rows[0].n).toBe(0);

    for (let k = 0; k < 4; k++) {
      await putCatalogPart(db, { upload: `up-1000000${k}`, part: 1, parts: 1, items: [["9", "X", 1]] }, "Marco", NOW);
    }
    const n = await db.execute(sql`select count(*)::int as n from catalog_snapshot`);
    expect(n.rows[0].n).toBe(3);
  });

  it("keeps each store's data apart; a scanner only gets its own store", async () => {
    const up = "up-20000001";
    await putCatalogPart(db, { upload: up, part: 1, parts: 3, meta: { week: "48" }, items: [["1", "A", 1, [0], "", "", -1]] }, "M", NOW);
    await putCatalogPart(db, { upload: up, part: 2, parts: 3, store: 1, items: [["1", 9, 22]] }, "M", NOW);
    await putCatalogPart(db, { upload: up, part: 3, parts: 3, store: 2, items: [["1", 3, 5]] }, "M", NOW);
    const c = await latestCatalog(db);
    const foiano = catalogFor(c?.payload, 1);
    expect(foiano).toMatchObject({ week: "48", items: [["1", "A", 1, [0], "", "", -1]], store: [["1", 9, 22]] });
    expect(foiano).not.toHaveProperty("stores");
    expect(catalogFor(c?.payload, 5).store).toEqual([]);
    expect(catalogFor(c?.payload, null).store).toEqual([]);
  });

  it("manager scanner: switches between its stores, each call counts for the chosen one, switches are logged", async () => {
    await expectCode(createDevice(db, { name: "Gestione · Luca", kind: "manager", stores: [] }, NOW), "VALIDATION");
    const { device, pairCode } = await createDevice(db, { name: "Gestione · Luca", kind: "manager", stores: [2, 5, 0, 2], entityCode: 3 }, NOW);
    expect(device).toMatchObject({ kind: "manager", stores: [2, 5, 0], entityCode: null, currentStore: null });
    const { token, device: paired } = await pair(db, pairCode, NOW);
    expect(paired).toMatchObject({ kind: "manager", entityCode: null });

    // no store yet: works, but counts for none
    expect((await deviceFor(db, token, NOW))!.entityCode).toBeNull();
    // MARLIA
    const t1 = new Date(NOW.getTime() + 60_000);
    expect(await deviceFor(db, token, t1, 2)).toMatchObject({ entityCode: 2, currentStore: 2, currentSince: t1.toISOString() });
    // same store again: no new switch; without the header it stays on MARLIA
    await deviceFor(db, token, new Date(NOW.getTime() + 120_000), 2);
    expect((await deviceFor(db, token, NOW))!.entityCode).toBe(2);
    // BMS, then a store it may not use
    expect((await deviceFor(db, token, new Date(NOW.getTime() + 180_000), 0))!.entityCode).toBe(0);
    await expectCode(deviceFor(db, token, NOW, 1), "FORBIDDEN");
    expect(await listSwitches(db, device.id)).toEqual([
      { at: new Date(NOW.getTime() + 180_000).toISOString(), from: 2, to: 0 },
      { at: t1.toISOString(), from: null, to: 2 },
    ]);

    // the office takes BMS away: it has to choose again; a store scanner ignores X-Store
    expect(await updateDevice(db, device.id, { stores: [2, 5] })).toMatchObject({ stores: [2, 5], currentStore: null, entityCode: null });
    await expectCode(updateDevice(db, device.id, { stores: [] }), "VALIDATION");
    const store = await createDevice(db, { name: "TC22 FOIANO", entityCode: 1 }, NOW);
    const st = await pair(db, store.pairCode, NOW);
    expect(await deviceFor(db, st.token, NOW, 4)).toMatchObject({ kind: "store", entityCode: 1, stores: [], currentStore: null });
    expect((await listDevices(db)).map((d) => d.kind)).toEqual(["manager", "store"]);

    // deactivated: the key stops working, the log goes with the device when deleted
    await setActive(db, device.id, false);
    expect(await deviceFor(db, token, NOW, 2)).toBeNull();
    await deleteDevice(db, device.id);
    expect(await listSwitches(db, device.id)).toEqual([]);
  });

  it("manager scanner: one line per store it may switch to (list, transfers, BMS splits)", async () => {
    const { pairCode } = await createDevice(db, { name: "Gestione · Luca", kind: "manager", stores: [2, 0] }, NOW);
    const { token } = await pair(db, pairCode, NOW);
    const dev = (await deviceFor(db, token, NOW, 2))!;
    const got = await managerStores(db, dev, NOW);
    expect(got.current).toBe(2);
    expect(got.stores.map((x) => x.store)).toEqual([2, 0]);
    expect(got.stores[0]).toMatchObject({ list: { items: 0, boxes: 0 }, transfers: { toPick: 0, toReceive: 0 } });
    expect(got.stores[1]).toMatchObject({ bms: { open: 0, todo: 0 } });
  });
});
