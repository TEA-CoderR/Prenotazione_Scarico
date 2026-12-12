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
  reopenLast,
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

  it("«Continua»: the last registration goes back in the draft and registering again rewrites the same transfers", async () => {
    const LATER = new Date("2026-12-12T10:00:00Z");
    await expectCode(reopenLast(db, filippo, { by: "Marco" }, NOW), "CONFLICT"); // nothing registered
    await setDraftLine(db, filippo, { ean: ACE, code: "1001", name: "ACE", alloc: { "2": 5, "4": 2 }, by: "Marco" }, NOW);
    await setDraftLine(db, filippo, { ean: DIXAN, code: "1002", name: "DIXAN", alloc: { "4": 3 }, by: "Marco" }, NOW);
    const r = await submitDraft(db, filippo, { key: "k-first001", by: "Marco" }, NOW);
    const first = await transferEventsAfter(db, 0);
    const to2 = r.transfers.find((t) => t.to === 2)!.id;
    const to4 = r.transfers.find((t) => t.to === 4)!.id;

    expect((await transferDraft(db, filippo)).last).toMatchObject({ stores: [2, 4], pieces: 10 });
    const o = await reopenLast(db, filippo2, { by: "Anna" }, LATER);
    expect(o).toEqual({ transfers: 2, lines: 2 });
    const d = await transferDraft(db, filippo);
    expect(d.lines.map((l) => [l.ean, l.alloc])).toEqual([
      [ACE, { "2": 5, "4": 2 }],
      [DIXAN, { "4": 3 }],
    ]);
    expect(d.editing).toMatchObject({ stores: [2, 4], pieces: 10 });
    expect(d.last).toBeNull();
    expect((await storeTransfers(db, 3, LATER)).out).toHaveLength(0); // off the list to ship while it is changed
    await expectCode(reopenLast(db, filippo, { by: "Marco" }, LATER), "CONFLICT"); // already in the draft
    const ev = await transferEventsAfter(db, first.next);
    expect(ev.events.map((e) => [e.kind, e.extId.slice(-1), "transfer" in e && e.transfer.state]).sort()).toEqual([
      ["picked", "2", "cancelled"],
      ["picked", "4", "cancelled"],
    ]);

    // more pieces to MARLIA, nothing left for S.MARCO, a new store (FOIANO)
    await setDraftLine(db, filippo, { ean: ACE, code: "1001", name: "ACE", alloc: { "2": 8, "1": 4 }, by: "Anna" }, LATER);
    await setDraftLine(db, filippo, { ean: DIXAN, code: "1002", name: "DIXAN", alloc: {}, by: "Anna" }, LATER);
    const r2 = await submitDraft(db, filippo, { key: "k-second01", by: "Anna" }, LATER);
    expect(r2.repeated).toBe(false);
    expect(r2.transfers.find((t) => t.to === 2)!.id).toBe(to2); // the same transfer, same number
    const v = await storeTransfers(db, 3, LATER);
    expect(v.out.map((t) => [t.to, t.lines.map((l) => l.qty)]).sort()).toEqual([
      [1, [4]],
      [2, [8]],
    ]);
    const ext = (await db.execute<{ ext_id: string }>(sql`select ext_id from store_transfer order by id`)).rows.map((x) => x.ext_id.slice(0, -1));
    expect(new Set(ext).size).toBe(1); // the new store joins the same registration
    expect(v.done.find((t) => t.id === to4)!.status).toBe("cancelled");
    expect((await submitDraft(db, filippo, { key: "k-second01", by: "Anna" }, LATER)).repeated).toBe(true);
    const ev2 = await transferEventsAfter(db, ev.next);
    const re = ev2.events.find((e) => e.kind === "picked" && e.extId.endsWith("-2"))!;
    expect("transfer" in re && re.transfer).toMatchObject({ to: 2, state: "open", lines: [{ code: "1001", qty: 8 }] });
    expect(ev2.events.some((e) => e.kind === "picked" && e.extId.endsWith("-1"))).toBe(true);

    // continued again, then thrown away: back as registered
    await reopenLast(db, filippo, { by: "Marco" }, LATER);
    await clearDraft(db, filippo, LATER);
    expect((await storeTransfers(db, 3, LATER)).out.map((t) => [t.to, t.lines.map((l) => l.qty)]).sort()).toEqual([
      [1, [4]],
      [2, [8]],
    ]);
    // once a store received its goods the registration cannot be continued any more
    await receiveTransfer(db, marlia, to2, { key: "rcv-second01", by: "Lucia" }, LATER);
    await expectCode(reopenLast(db, filippo, { by: "Marco" }, LATER), "CONFLICT");
  });

  it("the DDT list fills the supplier from the product table when the transfer was registered without it", async () => {
    await setDraftLine(db, filippo, { ean: ACE, code: "", name: "ACE", alloc: { "2": 5 }, by: "Marco" }, NOW);
    const r = await submitDraft(db, filippo, { key: "k-ddtsup01", by: "Marco" }, NOW);
    const id = r.transfers[0].id;
    await db.execute(sql`update store_transfer set lines = jsonb_set(jsonb_set(lines, '{0,sup}', '""'), '{0,supCode}', '""') where id = ${id}`);
    const f = await transferDdtFile(db, 3, id);
    const xml = f.file.toString("latin1"); // stored ZIP: the sheet's XML is readable as it is
    expect(xml).toContain("ACE-2L");
    expect(xml).toContain("<v>123</v>");
  });
});
