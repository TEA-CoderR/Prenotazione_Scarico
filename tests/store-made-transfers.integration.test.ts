import { sql } from "drizzle-orm";
import { afterAll, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { createDb, type Db } from "@/db/client";
import { runMigrations } from "@/db/migrate";
import { seed } from "@/db/seed";
import { BookingError } from "@/lib/booking/errors";
import { putProductsPart } from "@/lib/products";
import {
  clearDraft,
  publishTransfers,
  receiveTransfer,
  scannerTransfers,
  setDraftLine,
  storeTransfers,
  submitDraft,
  transferDdtFile,
  transferDraft,
  transferEventsAfter,
} from "@/lib/store/transfers";

// «Nuovo trasferimento» (2026-12-12): S.FILIPPO scans its own goods and divides them among the other stores.
const url = process.env.TEST_DATABASE_URL;
const NOW = new Date("2026-12-12T09:00:00Z");
const filippo = { name: "TC22 S.FILIPPO", entityCode: 3 };
const filippo2 = { name: "TC22 S.FILIPPO 2", entityCode: 3 };
const marlia = { name: "TC22 MARLIA", entityCode: 2 };
const ACE = "8000000000048";
const DIXAN = "8000000000017";

async function expectCode(p: Promise<unknown>, code: string) {
  await expect(p).rejects.toSatisfy((e: unknown) => e instanceof BookingError && e.code === code);
}

describe.skipIf(!url)("store-made transfers (PostgreSQL)", () => {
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
    await putProductsPart(db, {
      upload: "up-1212",
      part: 0,
      parts: 1,
      dataDate: "2026-12-11",
      rows: [
        [ACE, "1001", "ACE CANDEGGINA 2 L", "BUCATO", "P&G", 1.99, null, null, { "3": 40, "2": 0 }, null, ["123", "ACE-2L"]],
        [DIXAN, "1002", "DIXAN LAV. 40 MISURINI", "BUCATO", "HENKEL", 5.49, null, null, { "3": 20 }],
      ],
    });
  });

  beforeEach(async () => {
    await db.execute(sql`truncate store_transfer_event, store_transfer, store_transfer_draft restart identity cascade`);
  });

  afterAll(async () => close?.());

  it("keeps the draft line by line, shared by the store's scanners, with this store's stock", async () => {
    await setDraftLine(db, filippo, { ean: ACE, code: "1001", name: "ACE CANDEGGINA 2 L", alloc: { "1": 10, "2": 10, "4": 6 }, by: "Marco" }, NOW);
    await setDraftLine(db, filippo2, { ean: DIXAN, code: "1002", name: "DIXAN", alloc: { "4": 12, "5": 0 }, by: "Anna" }, NOW);
    await setDraftLine(db, filippo, { ean: ACE, code: "1001", name: "ACE CANDEGGINA 2 L", alloc: { "1": 8, "2": 10 }, by: "Marco" }, NOW);
    const d = await transferDraft(db, filippo2);
    expect(d.lines.map((l) => [l.ean, l.alloc, l.stock])).toEqual([
      [ACE, { "1": 8, "2": 10 }, 40], // a correction keeps the product's place
      [DIXAN, { "4": 12 }, 20], // zero pieces are not kept
    ]);
    expect(d.updatedBy).toBe("Marco");
    await expectCode(setDraftLine(db, filippo, { ean: ACE, alloc: { "3": 1 }, by: "Marco" }), "VALIDATION"); // to itself
    await expectCode(setDraftLine(db, filippo, { ean: ACE, alloc: { "2": 99999 }, by: "Marco" }), "VALIDATION");
    await setDraftLine(db, filippo, { ean: DIXAN, alloc: { "4": 0 }, by: "Marco" }, NOW); // all zero: removed
    expect((await transferDraft(db, filippo)).lines.map((l) => l.ean)).toEqual([ACE]);
    expect((await transferDraft(db, marlia)).lines).toEqual([]); // another store's draft
    await clearDraft(db, filippo);
    expect((await transferDraft(db, filippo)).lines).toEqual([]);
  });

  it("registers one picked transfer per store with the DDT details; a retry writes nothing more", async () => {
    await expectCode(submitDraft(db, filippo, { key: "k-12345678", by: "Marco" }, NOW), "VALIDATION"); // empty
    await setDraftLine(db, filippo, { ean: ACE, code: "1001", name: "ACE CANDEGGINA 2 L", alloc: { "1": 10, "2": 10, "4": 6 }, by: "Marco" }, NOW);
    await setDraftLine(db, filippo, { ean: DIXAN, code: "1002", name: "DIXAN", alloc: { "4": 12 }, by: "Marco" }, NOW);
    const r = await submitDraft(db, filippo, { key: "k-12345678", by: "Marco" }, NOW);
    expect(r.repeated).toBe(false);
    expect(r.transfers.map((t) => t.to)).toEqual([1, 2, 4]);
    expect((await transferDraft(db, filippo)).lines).toEqual([]);
    const again = await submitDraft(db, filippo, { key: "k-12345678", by: "Marco" }, NOW);
    expect(again.repeated).toBe(true);
    expect(again.transfers).toHaveLength(3);

    const v = await scannerTransfers(db, filippo, NOW);
    const sm = v.out.find((t) => t.to === 4)!;
    expect(sm.status).toBe("picked");
    expect(sm.origin).toBe("scanner");
    expect(sm.lines.map((l) => [l.ean, l.qty, l.sup, l.supCode])).toEqual([
      [ACE, 6, "123", "ACE-2L"],
      [DIXAN, 12, "", ""],
    ]);
    // the receiving store sees it coming; the sending store's web gives the ERP list
    expect((await scannerTransfers(db, marlia, NOW)).in.map((t) => t.from)).toEqual([3]);
    const web = await storeTransfers(db, 3, NOW);
    expect(web.out).toHaveLength(3);
    const f = await transferDdtFile(db, 3, sm.id);
    expect(f.name).toContain("DDT_");
  });

  it("the program's snapshot never closes it; received = closed", async () => {
    await setDraftLine(db, filippo, { ean: ACE, code: "1001", name: "ACE", alloc: { "2": 5 }, by: "Marco" }, NOW);
    const r = await submitDraft(db, filippo, { key: "k-abcdefgh", by: "Marco" }, NOW);
    await publishTransfers(db, { seen: 999, transfers: [], allowEmpty: true }, NOW);
    const t = (await scannerTransfers(db, marlia, NOW)).in[0];
    expect(t.id).toBe(r.transfers[0].id);
    await receiveTransfer(db, marlia, t.id, { key: "rcv-abcdefgh", by: "Lucia" }, NOW);
    const done = (await scannerTransfers(db, marlia, NOW)).done;
    expect(done.find((x) => x.id === r.transfers[0].id)!.status).toBe("closed");
  });

  it("the program gets each scanner transfer once, with its lines, to export the DDT and count it on the way", async () => {
    await setDraftLine(db, filippo, { ean: ACE, code: "1001", name: "ACE", alloc: { "2": 5, "4": 2 }, by: "Marco" }, NOW);
    const r = await submitDraft(db, filippo, { key: "k-events01", by: "Marco" }, NOW);
    const ev = await transferEventsAfter(db, 0);
    expect(ev.events).toHaveLength(2);
    const e = ev.events.find((x) => x.extId.endsWith("-2"))!;
    expect(e).toMatchObject({ kind: "picked", origin: "scanner", byName: "Marco", lines: [{ i: 0, qty: 5, reason: null }] });
    expect("transfer" in e && e.transfer).toMatchObject({ from: 3, to: 2, lines: [{ code: "1001", qty: 5, sup: "123", supCode: "ACE-2L" }] });
    // asked again: nothing new (no second event); after receiving, the «received» event follows
    expect((await transferEventsAfter(db, ev.next)).events).toHaveLength(0);
    await receiveTransfer(db, marlia, r.transfers.find((t) => t.to === 2)!.id, { key: "rcv-events01", by: "Lucia" }, NOW);
    const ev2 = await transferEventsAfter(db, ev.next);
    expect(ev2.events.map((x) => [x.kind, x.origin])).toEqual([["received", "scanner"]]);
  });
});
