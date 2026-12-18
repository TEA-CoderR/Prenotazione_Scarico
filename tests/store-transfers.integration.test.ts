import { inflateRawSync } from "node:zlib";
import { eq, sql } from "drizzle-orm";
import { afterAll, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { createDb, type Db } from "@/db/client";
import { runMigrations } from "@/db/migrate";
import { productInfo } from "@/db/schema";
import { seed } from "@/db/seed";
import { BookingError } from "@/lib/booking/errors";
import { putProductsPart } from "@/lib/products";
import {
  pickTransfer,
  publishTransfers,
  receiveTransfer,
  scannerTransfers,
  storeTransfers,
  transferByExt,
  transferDdtFile,
  transfersDdtFile,
  transferEventsAfter,
  transfersCount,
} from "@/lib/store/transfers";

const url = process.env.TEST_DATABASE_URL;
const NOW = new Date("2026-12-08T09:00:00Z");
const filippo = { name: "TC22 S.FILIPPO", entityCode: 3 };
const concordio = { name: "TC22 S.CONCORDIO", entityCode: 5 };
const marlia = { name: "TC22 MARLIA", entityCode: 2 };

/** The first worksheet of an .xlsx (stored or deflated ZIP entries). */
function sheetXml(buf: Buffer): string {
  let p = 0;
  while (buf.readUInt32LE(p) === 0x04034b50) {
    const method = buf.readUInt16LE(p + 8);
    const size = buf.readUInt32LE(p + 18);
    const n = buf.readUInt16LE(p + 26);
    const x = buf.readUInt16LE(p + 28);
    const name = buf.subarray(p + 30, p + 30 + n).toString("utf8");
    const data = buf.subarray(p + 30 + n + x, p + 30 + n + x + size);
    if (name === "xl/worksheets/sheet1.xml") return (method === 8 ? inflateRawSync(data) : data).toString("utf8");
    p += 30 + n + x + size;
  }
  return "";
}

async function expectCode(p: Promise<unknown>, code: string) {
  await expect(p).rejects.toSatisfy((e: unknown) => e instanceof BookingError && e.code === code);
}

const tr = (extId: string, extra: Record<string, unknown> = {}) => ({
  extId,
  from: 3,
  to: 5,
  due: "2026-12-10",
  lines: [
    { ean: "8001090213465", code: "198486", name: "VIT BOBINA", dept: "CARTA", qty: 24 },
    { ean: "8001480000017", code: "59047", name: "DOTS BICCH.", dept: "CASA", qty: 6 },
  ],
  ...extra,
});

describe.skipIf(!url)("store transfers (PostgreSQL)", () => {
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
    await db.execute(sql`truncate store_transfer_event, store_transfer restart identity cascade`);
  });

  afterAll(async () => close());

  it("publishes a snapshot, refuses bad input and an accidental empty snapshot", async () => {
    await expectCode(publishTransfers(db, { seen: 0, transfers: [tr("T1", { to: 3 })] }), "VALIDATION");
    await expectCode(publishTransfers(db, { seen: 0, transfers: [tr("T1", { lines: [{ ean: "1", qty: 6000 }] })] }), "VALIDATION");
    await expectCode(publishTransfers(db, { seen: 0, transfers: [tr("T1"), tr("T1")] }), "VALIDATION");
    expect(await publishTransfers(db, { seen: 0, transfers: [tr("T1")] }, NOW)).toEqual({ written: 1, closed: 0, ddts: 0 });
    await expectCode(publishTransfers(db, { seen: 0, transfers: [] }), "VALIDATION");
    const s = await scannerTransfers(db, filippo, NOW);
    expect(s.out.map((t) => t.status)).toEqual(["approved"]);
    expect((await scannerTransfers(db, concordio, NOW)).in).toEqual([]); // nothing picked yet
    expect(await transfersCount(db, 3)).toEqual({ toPick: 1, toReceive: 0 });
  });

  it("shows this store's stock next to each line (from the published product table)", async () => {
    await putProductsPart(db, {
      upload: "up-tr-01",
      part: 0,
      parts: 1,
      rows: [["08001090213465", "198486", "VIT BOBINA", "CARTA", "X", 1, null, null, { "3": 40, "5": 2 }]],
    });
    await publishTransfers(db, { seen: 0, transfers: [tr("T1")] }, NOW);
    const s = await scannerTransfers(db, filippo, NOW);
    expect(s.out[0].lines.map((l) => l.stock)).toEqual([40, null]); // leading zero ignored · not published = null
  });

  it("pick → DDT → receive, with checks at each step, and events read back by cursor", async () => {
    await publishTransfers(db, { seen: 0, transfers: [tr("T1")] }, NOW);
    const id = (await transferByExt(db, "T1"))!.id;
    const pick = { key: "pick-0001", by: "Marco", colli: 2, lines: [{ i: 0, qty: 24 }, { i: 1, qty: 4, reason: "not_found" }] };
    await expectCode(pickTransfer(db, marlia, id, pick, NOW), "FORBIDDEN");
    await expectCode(pickTransfer(db, filippo, id, { ...pick, lines: [{ i: 0, qty: 30 }, { i: 1, qty: 6 }] }, NOW), "VALIDATION"); // more than asked
    await expectCode(pickTransfer(db, filippo, id, { ...pick, lines: [{ i: 0, qty: 24 }, { i: 1, qty: 4 }] }, NOW), "VALIDATION"); // short, no reason
    await expectCode(pickTransfer(db, filippo, id, { ...pick, lines: [{ i: 0, qty: 24 }] }, NOW), "VALIDATION"); // a line not checked
    await expectCode(pickTransfer(db, filippo, id, { ...pick, colli: 0 }, NOW), "VALIDATION");
    await expectCode(receiveTransfer(db, concordio, id, { key: "recv-0001", by: "Anna" }, NOW), "CONFLICT"); // not picked yet
    const p = await pickTransfer(db, filippo, id, pick, NOW);
    expect(p.repeated).toBe(false);
    expect((await pickTransfer(db, filippo, id, pick, NOW)).repeated).toBe(true); // retry, same key
    await expectCode(pickTransfer(db, filippo, id, { ...pick, key: "pick-0002" }, NOW), "CONFLICT"); // second scanner
    expect((await transferByExt(db, "T1"))!.status).toBe("picked");
    expect(await transfersCount(db, 5)).toEqual({ toPick: 0, toReceive: 1 });

    // the program read the pick, then matched the DDT in the ERP
    const ev = await transferEventsAfter(db, 0);
    expect(ev.events.map((e) => [e.extId, e.kind, e.colli])).toEqual([["T1", "picked", 2]]);
    await publishTransfers(db, { seen: ev.next, transfers: [tr("T1", { ddt: "2603/548", ddtOn: "2026-12-08", lines: [{ ean: "9", qty: 1 }] })] }, NOW);
    const shipped = (await transferByExt(db, "T1"))!;
    expect(shipped.status).toBe("shipped");
    expect(shipped.lines).toHaveLength(2); // lines are frozen once picked

    await expectCode(receiveTransfer(db, concordio, id, { key: "recv-0001", by: "Anna", lines: [{ i: 0, got: 90 }] }, NOW), "VALIDATION"); // typo
    await expectCode(receiveTransfer(db, concordio, id, { key: "recv-0001", by: "Anna", lines: [{ i: 1, got: 2, damaged: 3 }] }, NOW), "VALIDATION");
    await receiveTransfer(db, concordio, id, { key: "recv-0001", by: "Anna", lines: [{ i: 1, got: 4, damaged: 1 }] }, NOW);
    const r = (await transferByExt(db, "T1"))!;
    expect(r.status).toBe("received");
    expect(r.received).toEqual([
      { i: 0, got: 24, damaged: 0 },
      { i: 1, got: 4, damaged: 1 },
    ]);
    const ev2 = await transferEventsAfter(db, ev.next);
    expect(ev2.events.map((e) => e.kind)).toEqual(["received"]);
    expect((await scannerTransfers(db, concordio, NOW)).done.map((t) => t.status)).toEqual(["received"]);
  });

  it("a transfer with unread store events is not closed by the program; missing ones are cancelled", async () => {
    await publishTransfers(db, { seen: 0, transfers: [tr("T1"), tr("T2", { from: 2 })] }, NOW);
    const id = (await transferByExt(db, "T1"))!.id;
    await pickTransfer(db, filippo, id, { key: "pick-0001", by: "Marco", colli: 1, lines: [{ i: 0, qty: 24 }, { i: 1, qty: 6 }] }, NOW);
    // the program has not read the pick (seen 0) and leaves both out: T1 stays, T2 is cancelled
    expect(await publishTransfers(db, { seen: 0, transfers: [], allowEmpty: true }, NOW)).toEqual({ written: 0, closed: 1, ddts: 0 });
    expect((await transferByExt(db, "T1"))!.status).toBe("picked");
    expect((await transferByExt(db, "T2"))!.status).toBe("cancelled");
    await expectCode(pickTransfer(db, marlia, (await transferByExt(db, "T2"))!.id, { key: "pick-0009", by: "Lia", colli: 1, lines: [] }, NOW), "CONFLICT");
    // after reading it, the program can cancel it on purpose
    await publishTransfers(db, { seen: 1, transfers: [tr("T1", { state: "cancelled" })] }, NOW);
    expect((await transferByExt(db, "T1"))!.status).toBe("cancelled");
  });

  it("the DDT ends it (2026-12-18): nothing to receive, a difference can still be reported for 7 days", async () => {
    await publishTransfers(db, { seen: 0, transfers: [tr("T1")] }, NOW);
    const id = (await transferByExt(db, "T1"))!.id;
    await pickTransfer(db, filippo, id, { key: "pick-0001", by: "Marco", colli: 1, lines: [{ i: 0, qty: 24 }, { i: 1, qty: 6 }] }, NOW);
    expect(await transfersCount(db, 5)).toEqual({ toPick: 0, toReceive: 1 }); // coming, no DDT yet
    await publishTransfers(db, { seen: 1, transfers: [tr("T1", { ddt: "2603/600", ddtOn: "2026-12-08" })] }, NOW);
    expect(await transfersCount(db, 5)).toEqual({ toPick: 0, toReceive: 0 }); // arrived: nothing to do
    expect((await scannerTransfers(db, concordio, NOW)).in.map((t) => t.status)).toEqual(["shipped"]); // still listed, «Segnala»
    // a week later the program leaves it out: done, not cancelled
    const later = new Date("2026-12-16T09:00:00Z");
    expect(await publishTransfers(db, { seen: 1, transfers: [], allowEmpty: true }, later)).toEqual({ written: 0, closed: 1, ddts: 0 });
    expect((await transferByExt(db, "T1"))!.status).toBe("closed");
    const late = receiveTransfer(db, concordio, id, { key: "recv-0001", by: "Anna", lines: [{ i: 1, got: 4 }] }, later);
    await expect(late).rejects.toThrow(/giorni dal DDT/);
  });

  it("nothing found: picked with zero pieces and no boxes, the receiving store does not see it", async () => {
    await publishTransfers(db, { seen: 0, transfers: [tr("T1")] }, NOW);
    const id = (await transferByExt(db, "T1"))!.id;
    await pickTransfer(db, filippo, id, { key: "pick-0001", by: "Marco", colli: 0, lines: [{ i: 0, qty: 0, reason: "not_found" }, { i: 1, qty: 0, reason: "damaged" }] }, NOW);
    expect((await scannerTransfers(db, concordio, NOW)).in).toEqual([]);
    expect(await transfersCount(db, 5)).toEqual({ toPick: 0, toReceive: 0 });
    await expectCode(scannerTransfers(db, { name: "x", entityCode: null }, NOW), "FORBIDDEN");
  });

  it("on pallets (no boxes); the store web lists it and gives the DDT list with the ERP details", async () => {
    const lines = [
      { ean: "8001090213465", code: "198486", name: "VIT BOBINA", dept: "CARTA", qty: 24, sup: "301", supCode: "VB-1", stock: 80 },
      { ean: "8001480000017", code: "59047", name: "DOTS BICCH.", dept: "CASA", qty: 6 },
    ];
    await publishTransfers(db, { seen: 0, transfers: [tr("T1", { lines })] }, NOW);
    const id = (await transferByExt(db, "T1"))!.id;
    await expectCode(transferDdtFile(db, 3, id), "CONFLICT"); // not picked yet
    const pick = { key: "pick-0001", by: "Marco", colli: 0, pallets: 1, lines: [{ i: 0, qty: 24 }, { i: 1, qty: 2, reason: "not_found" }] };
    await expectCode(pickTransfer(db, filippo, id, { ...pick, pallets: 0 }, NOW), "VALIDATION"); // neither boxes nor pallets
    await expectCode(pickTransfer(db, filippo, id, { ...pick, pallets: 60 }, NOW), "VALIDATION");
    await pickTransfer(db, filippo, id, pick, NOW);
    expect((await transferByExt(db, "T1"))!.pallets).toBe(1);
    expect((await transferEventsAfter(db, 0)).events.map((e) => [e.colli, e.pallets])).toEqual([[0, 1]]);
    // a later snapshot may fill in the DDT details of the same rows, never change the rows
    await publishTransfers(db, { seen: 1, transfers: [tr("T1", { lines: [lines[0], { ...lines[1], sup: "77", stock: 5 }] })] }, NOW);
    expect((await transferByExt(db, "T1"))!.lines[1]).toMatchObject({ ean: "8001480000017", sup: "77", stock: 5, qty: 6 });

    const web = await storeTransfers(db, 3, NOW);
    expect(web.out.map((t) => [t.toName, t.status, t.ddtRows])).toEqual([[expect.any(String), "picked", 2]]);
    expect((await storeTransfers(db, 5, NOW)).in.map((t) => t.id)).toEqual([id]);
    await expectCode(transferDdtFile(db, 5, id), "FORBIDDEN"); // only the sending store
    const { file, name } = await transferDdtFile(db, 3, id);
    expect(name).toMatch(/^DDT_.+\.xlsx$/);
    expect(file.subarray(0, 2).toString()).toBe("PK");
    // the product table knows VIT BOBINA by another (main) barcode: the list carries that one, ITO imports only it (2026-12-18)
    await db.delete(productInfo).where(eq(productInfo.code, "198486"));
    await db.insert(productInfo).values({ ean: "8001090299999", code: "198486", name: "VIT BOBINA", upload: "t" });
    const sheet = sheetXml((await transferDdtFile(db, 3, id)).file);
    expect(sheet).toContain(">8001090299999<");
    expect(sheet).not.toContain(">8001090213465<");
    expect((await transferByExt(db, "T1"))!.lines[0].ean).toBe("8001090213465"); // the stored line is not changed
    await db.delete(productInfo).where(eq(productInfo.ean, "8001090299999"));
  });

  it("merges the lists of several transfers to the same store into one file (2026-12-17)", async () => {
    const l1 = [{ ean: "8001090213465", code: "198486", name: "VIT BOBINA", dept: "CARTA", qty: 24 }];
    const l2 = [{ ean: "8001090213465", code: "198486", name: "VIT BOBINA", dept: "CARTA", qty: 6 }, { ean: "8001480000017", code: "59047", name: "DOTS", dept: "CASA", qty: 3 }];
    await publishTransfers(db, { seen: 0, transfers: [tr("T1", { lines: l1 }), tr("T2", { lines: l2 }), tr("T3", { to: 2, lines: l1 }), tr("T4", { lines: l1 })] }, NOW);
    const [a, b, c, d] = await Promise.all(["T1", "T2", "T3", "T4"].map(async (x) => (await transferByExt(db, x))!.id));
    for (const [id, l, k] of [[a, l1, "pick-0001"], [b, l2, "pick-0002"], [c, l1, "pick-0003"]] as const)
      await pickTransfer(db, filippo, id, { key: k, by: "Marco", colli: 1, lines: l.map((x, i) => ({ i, qty: x.qty })) }, NOW);
    const { file, name, lists, rows } = await transfersDdtFile(db, 3, [a, b], NOW);
    expect([lists, rows]).toEqual([2, 2]); // VIT BOBINA once: 24 + 6
    expect(name).toMatch(/^DDT_.+_2liste_20261208\.xlsx$/);
    expect(file.subarray(0, 2).toString()).toBe("PK");
    expect((await storeTransfers(db, 3, NOW)).out.filter((t) => t.listedAt).map((t) => t.id).sort()).toEqual([a, b].sort());
    await expectCode(transfersDdtFile(db, 3, [a, c], NOW), "CONFLICT"); // two different stores
    await expectCode(transfersDdtFile(db, 3, [a, d], NOW), "CONFLICT"); // not prepared yet
    await expectCode(transfersDdtFile(db, 5, [a, b], NOW), "FORBIDDEN"); // only the sending store
    await expectCode(transfersDdtFile(db, 3, [], NOW), "VALIDATION");
    await expectCode(transfersDdtFile(db, 3, Array.from({ length: 13 }, (_, i) => a + i), NOW), "VALIDATION");
  });
});
