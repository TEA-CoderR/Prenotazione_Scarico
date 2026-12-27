import { eq, sql } from "drizzle-orm";
import { afterAll, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { createDb, type Db } from "@/db/client";
import { storeTransfer } from "@/db/schema";
import { runMigrations } from "@/db/migrate";
import { seed } from "@/db/seed";
import { BookingError } from "@/lib/booking/errors";
import { putProductsPart } from "@/lib/products";
import {
  cancelTransfers,
  clearDraft,
  editRegistration,
  joinDraft,
  madeTransfers,
  newDraft,
  publishTransfers,
  receiveTransfer,
  restoreDraft,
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
const bms = { name: "TC22 BMS", entityCode: 0 };
const ACE = "8000000000048";
const DIXAN = "8000000000017";
const ACE_PACK = "8001234567895"; // another barcode of ACE in the ERP (printed on the pack)

/** Two scanners of S.FILIPPO (their own drafts). */
async function devices(db: Db) {
  const rows = await db.execute<{ id: number }>(sql`insert into scanner_device (name, entity_code) values ('TC22 A', 3), ('TC22 B', 3) returning id`);
  return rows.rows.map((r: { id: number }, i: number) => ({ id: r.id, name: `TC22 ${"AB"[i]}`, entityCode: 3 }));
}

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
        [ACE, "1001", "ACE CANDEGGINA 2 L", "BUCATO", "P&G", 1.99, null, null, { "3": 40, "2": 0, "0": 120 }, null, ["123", "ACE-2L"], null, null, [ACE_PACK]],
        [DIXAN, "1002", "DIXAN LAV. 40 MISURINI", "BUCATO", "HENKEL", 5.49, null, null, { "3": 20 }],
      ],
    });
  });

  beforeEach(async () => {
    await db.execute(sql`truncate store_transfer_event, store_transfer, store_transfer_draft restart identity cascade`);
    await db.execute(sql`delete from scanner_device where name like 'TC22 %'`);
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
    await expectCode(setDraftLine(db, filippo, { ean: ACE, alloc: { "6": 1 }, by: "Marco" }), "VALIDATION"); // no such store
    await expectCode(setDraftLine(db, filippo, { ean: ACE, alloc: { "2": 99999 }, by: "Marco" }), "VALIDATION");
    await setDraftLine(db, filippo, { ean: DIXAN, alloc: { "4": 0 }, by: "Marco" }, NOW); // all zero: removed
    expect((await transferDraft(db, filippo)).lines.map((l) => l.ean)).toEqual([ACE]);
    expect((await transferDraft(db, marlia)).lines).toEqual([]); // another store's draft
    await clearDraft(db, filippo);
    expect((await transferDraft(db, filippo)).lines).toEqual([]);
  });

  it("a product read with one of its other barcodes goes on the line of its main barcode", async () => {
    await setDraftLine(db, filippo, { ean: ACE_PACK, name: "ACE CANDEGGINA 2 L", alloc: { "1": 4 }, by: "Marco" }, NOW);
    await setDraftLine(db, filippo, { ean: ACE, code: "1001", name: "ACE CANDEGGINA 2 L", alloc: { "1": 6 }, by: "Marco" }, NOW);
    const d = await transferDraft(db, filippo);
    expect(d.lines.map((l) => [l.ean, l.code, l.alloc, l.stock])).toEqual([[ACE, "1001", { "1": 6 }, 40]]);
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

  it("the BMS warehouse (store 0) makes a transfer to all five stores, with its own stock (2026-12-19)", async () => {
    await setDraftLine(db, bms, { ean: ACE, code: "1001", name: "ACE CANDEGGINA 2 L", alloc: { "1": 6, "2": 12, "3": 6, "4": 6, "5": 6 }, by: "Luca" }, NOW);
    const d = await transferDraft(db, bms);
    expect(d.store).toBe(0);
    expect(d.lines.map((l) => [l.alloc, l.stock])).toEqual([[{ "1": 6, "2": 12, "3": 6, "4": 6, "5": 6 }, 120]]);
    const r = await submitDraft(db, bms, { key: "k-bms00001", by: "Luca" }, NOW);
    expect(r.transfers.map((t) => t.to)).toEqual([1, 2, 3, 4, 5]);
    const v = await scannerTransfers(db, bms, NOW);
    expect(v.out.map((t) => [t.from, t.to, t.status])).toEqual([[0, 1, "picked"], [0, 2, "picked"], [0, 3, "picked"], [0, 4, "picked"], [0, 5, "picked"]]);
    expect(v.out[1].lines.map((l) => [l.ean, l.qty, l.stock])).toEqual([[ACE, 12, 120]]);
    // the stores see it coming from BMS; the program gets it with «from» 0 (its BMS) for the ITO list and the DDT
    expect((await scannerTransfers(db, marlia, NOW)).in.map((t) => t.from)).toEqual([0]);
    const evs = await transferEventsAfter(db, 0);
    expect(evs.events.filter((e) => e.kind === "picked").map((e) => (e.origin === "scanner" ? e.transfer.from : null))).toEqual([0, 0, 0, 0, 0]);
    expect((await madeTransfers(db, bms, NOW)).made[0].stores.map((s) => s.to)).toEqual([1, 2, 3, 4, 5]);
  });

  it("a store sends goods to the BMS warehouse to keep them there (2026-12-27): registered, seen by BMS, DDT, program", async () => {
    const line = (alloc: Record<string, number>) => setDraftLine(db, filippo, { ean: ACE, code: "1001", name: "ACE", alloc, by: "Marco" }, NOW);
    await line({ "2": 5, "0": 12 });
    expect((await transferDraft(db, filippo)).bms).toBe(true);
    expect((await transferDraft(db, bms)).bms).toBe(false); // BMS never to itself
    await expectCode(setDraftLine(db, bms, { ean: ACE, alloc: { "0": 1 }, by: "Luca" }), "VALIDATION");
    expect((await madeTransfers(db, filippo, NOW)).drafts[0].stores).toEqual([2, 0]);
    // a scanner of before (it never says BMS) changes MARLIA: what goes to BMS stays; a new one says 0 = none
    await line({ "2": 6 });
    expect((await transferDraft(db, filippo)).lines[0].alloc).toEqual({ "2": 6, "0": 12 });
    await line({ "2": 6, "0": 0 });
    expect((await transferDraft(db, filippo)).lines[0].alloc).toEqual({ "2": 6 });
    await line({ "2": 6, "0": 12 });
    await line({}); // «Togli dal trasferimento»: also from an old scanner the product leaves
    expect((await transferDraft(db, filippo)).lines).toEqual([]);

    await line({ "2": 6, "0": 12 });
    const r = await submitDraft(db, filippo, { key: "k-tobms0001", by: "Marco" }, NOW);
    expect(r.transfers.map((t) => t.to)).toEqual([2, 0]);
    const id = r.transfers[1].id;
    const inc = (await scannerTransfers(db, bms, NOW)).in;
    expect(inc.map((t) => [t.id, t.from, t.to, t.lines[0].qty])).toEqual([[id, 3, 0, 12]]);
    expect((await storeTransfers(db, 3, NOW)).out.find((t) => t.id === id)!.toName).toBe("BMS");
    expect((await transferDdtFile(db, 3, id)).name).toContain("-BMS_");
    const evs = (await transferEventsAfter(db, 0)).events.filter((e) => e.kind === "picked");
    expect(evs.map((e) => (e.origin === "scanner" ? [e.transfer.from, e.transfer.to] : null))).toEqual([[3, 2], [3, 0]]);

    // «Modifica» keeps BMS, «Aggiorna» rewrites the same transfer
    const key = (await madeTransfers(db, filippo, NOW)).made[0].key;
    await editRegistration(db, filippo, { key, by: "Marco" }, NOW);
    expect((await transferDraft(db, filippo)).lines[0].alloc).toEqual({ "2": 6, "0": 12 });
    await line({ "2": 6, "0": 18 });
    const u = await submitDraft(db, filippo, { key: "k-tobms0002", by: "Marco" }, NOW);
    expect(u.transfers).toContainEqual({ id, to: 0 });
    // the DDT to BMS: locked, said by name
    const [row] = await db.select().from(storeTransfer).where(eq(storeTransfer.id, id));
    await publishTransfers(db, { seen: 999, transfers: [], allowEmpty: true, scannerDdts: [{ extId: row.extId, ddt: "2603/623", ddtOn: "2026-12-12" }] }, NOW);
    expect((await madeTransfers(db, filippo, NOW)).made[0].locked).toMatch(/^Il BMS ha già il DDT/);
    expect((await scannerTransfers(db, bms, NOW)).in[0].ddt).toBe("2603/623");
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

  it("the program sends back the DDT it found for a scanner transfer: the web shows it shipped, nothing else changes", async () => {
    await setDraftLine(db, filippo, { ean: ACE, code: "1001", name: "ACE", alloc: { "2": 5 }, by: "Marco" }, NOW);
    const r = await submitDraft(db, filippo, { key: "k-ddtback1", by: "Marco" }, NOW);
    const t = r.transfers[0];
    const [row] = await db.select().from(storeTransfer).where(eq(storeTransfer.id, t.id));
    const res = await publishTransfers(
      db,
      { seen: 999, transfers: [], allowEmpty: true, scannerDdts: [{ extId: row.extId, ddt: "2603/575", ddtOn: "2026-12-13" }, { extId: "nope", ddt: "1" }] },
      NOW,
    );
    expect(res.ddts).toBe(1);
    const [after] = await db.select().from(storeTransfer).where(eq(storeTransfer.id, t.id));
    expect([after.ddt, after.ddtOn, after.status, after.state]).toEqual(["2603/575", "2026-12-13", "shipped", "open"]);
    expect(after.lines).toEqual(row.lines);
    expect((await storeTransfers(db, 3, NOW)).out.find((x) => x.id === t.id)!.status).toBe("shipped");
    // the same again: nothing to write; the old program (no scannerDdts) still works
    expect((await publishTransfers(db, { seen: 999, transfers: [], allowEmpty: true, scannerDdts: [{ extId: row.extId, ddt: "2603/575", ddtOn: "2026-12-13" }] }, NOW)).ddts).toBe(0);
    expect((await publishTransfers(db, { seen: 999, transfers: [], allowEmpty: true }, NOW)).ddts).toBe(0);
    // with the DDT made the store can no longer change it on the scanner
    expect((await madeTransfers(db, filippo, NOW)).made[0].locked).toMatch(/DDT/);
  });

  it("a scanner transfer with its DDT is closed once the DDT is older than 7 days (2026-12-18)", async () => {
    await setDraftLine(db, filippo, { ean: ACE, code: "1001", name: "ACE", alloc: { "2": 5 }, by: "Marco" }, NOW);
    const r = await submitDraft(db, filippo, { key: "k-ddtold01", by: "Marco" }, NOW);
    const [row] = await db.select().from(storeTransfer).where(eq(storeTransfer.id, r.transfers[0].id));
    const ddts = [{ extId: row.extId, ddt: "2603/575", ddtOn: "2026-12-13" }];
    // within 7 days: open, the store can still report a difference
    await publishTransfers(db, { seen: 999, transfers: [], allowEmpty: true, scannerDdts: ddts }, new Date("2026-12-20T09:00:00Z"));
    let [after] = await db.select().from(storeTransfer).where(eq(storeTransfer.id, row.id));
    expect([after.status, after.state]).toEqual(["shipped", "open"]);
    // later: closed; one without a DDT stays open
    await setDraftLine(db, filippo, { ean: DIXAN, code: "1002", name: "DIXAN", alloc: { "4": 2 }, by: "Marco" }, NOW);
    const r2 = await submitDraft(db, filippo, { key: "k-ddtold02", by: "Marco" }, NOW);
    const res = await publishTransfers(db, { seen: 999, transfers: [], allowEmpty: true, scannerDdts: ddts }, new Date("2026-12-22T09:00:00Z"));
    expect(res.closed).toBe(1);
    [after] = await db.select().from(storeTransfer).where(eq(storeTransfer.id, row.id));
    expect([after.status, after.state]).toEqual(["closed", "closed"]);
    const [other] = await db.select().from(storeTransfer).where(eq(storeTransfer.id, r2.transfers[0].id));
    expect(other.state).toBe("open");
  });

  it("the program sends it back with its DDT: the DDT is taken, the store's name, date and rows stay", async () => {
    await setDraftLine(db, filippo, { ean: ACE, code: "1001", name: "ACE", alloc: { "2": 5 }, by: "Marco" }, NOW);
    const r = await submitDraft(db, filippo, { key: "k-ddtback1", by: "Marco" }, NOW);
    const ext = (await transferEventsAfter(db, 0)).events.find((x) => x.extId.endsWith("-2"))!.extId;
    const before = (await scannerTransfers(db, filippo, NOW)).out.find((t) => t.id === r.transfers[0].id)!;
    await publishTransfers(
      db,
      {
        seen: 999,
        transfers: [
          { extId: ext, from: 3, to: 2, due: "2026-12-20", note: "Marco", ddt: "2603/573", ddtOn: "2026-12-14", state: "open",
            lines: [{ ean: ACE, code: "1001", name: "ACE 2L", qty: 5, sup: "123", supCode: "ACE-2L", stock: 7 }] },
        ],
      },
      NOW,
    );
    const web = await storeTransfers(db, 3, NOW);
    const t = web.out.find((x) => x.id === r.transfers[0].id)!;
    expect(t.status).toBe("shipped");
    expect(t.ddt).toBe("2603/573");
    expect([t.note, t.due]).toEqual([before.note, before.due]);
    expect(t.lines.map((l) => [l.ean, l.qty])).toEqual(before.lines.map((l) => [l.ean, l.qty]));
    expect(t.picked).toEqual(before.picked);
    // the next snapshot without it does not close or cancel it
    await publishTransfers(db, { seen: 999, transfers: [], allowEmpty: true }, NOW);
    expect((await storeTransfers(db, 3, NOW)).out.find((x) => x.id === r.transfers[0].id)!.status).toBe("shipped");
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

  it("every scanner makes its own draft; another one adds to it only after «Lavora insieme»; only the owner throws it away", async () => {
    const [a, b] = await devices(db);
    const da = await newDraft(db, a, { by: "Marco", name: "Riordino Natale" }, NOW);
    const dbb = await newDraft(db, b, { by: "Anna" }, NOW);
    await setDraftLine(db, a, { draft: da.id, ean: ACE, code: "1001", name: "ACE", alloc: { "2": 5 }, by: "Marco" }, NOW);
    await setDraftLine(db, b, { draft: dbb.id, ean: DIXAN, code: "1002", name: "DIXAN", alloc: { "4": 3 }, by: "Anna" }, NOW);
    expect((await transferDraft(db, a, da.id)).lines.map((l) => l.ean)).toEqual([ACE]); // nothing of Anna's
    expect((await transferDraft(db, a)).id).toBe(da.id); // no id (older scanners): this scanner's own
    const list = await madeTransfers(db, a, NOW);
    expect(list.drafts.map((d) => [d.name, d.owner, d.mine, d.articles])).toEqual([
      ["Riordino Natale", "Marco", true, 1],
      ["", "Anna", false, 1],
    ]);
    // Anna cannot add to Marco's, nor throw it away
    await expectCode(setDraftLine(db, b, { draft: da.id, ean: DIXAN, alloc: { "1": 1 }, by: "Anna" }, NOW), "FORBIDDEN");
    await expectCode(clearDraft(db, b, da.id, NOW), "FORBIDDEN");
    await joinDraft(db, b, { draft: da.id });
    await setDraftLine(db, b, { draft: da.id, ean: DIXAN, code: "1002", name: "DIXAN", alloc: { "1": 2 }, by: "Anna" }, NOW);
    expect((await clearDraft(db, b, da.id, NOW)).left).toBe(true); // she only stops working on it
    expect((await transferDraft(db, a, da.id)).lines).toHaveLength(2);
    await expectCode(setDraftLine(db, b, { draft: da.id, ean: DIXAN, alloc: { "1": 3 }, by: "Anna" }, NOW), "FORBIDDEN");
    // a change sent again later (no Wi-Fi) never overwrites a newer one
    await setDraftLine(db, a, { draft: da.id, ean: ACE, code: "1001", alloc: { "2": 9 }, by: "Marco", at: NOW.getTime() + 2000 }, NOW);
    expect((await setDraftLine(db, a, { draft: da.id, ean: ACE, code: "1001", alloc: { "2": 1 }, by: "Marco", at: NOW.getTime() + 1000 }, NOW)).older).toBe(true);
    expect((await transferDraft(db, a, da.id)).lines[0].alloc).toEqual({ "2": 9 });
    // thrown away by Marco: kept, he can restore it
    await clearDraft(db, a, da.id, NOW);
    const after = await madeTransfers(db, a, NOW);
    expect(after.drafts.map((d) => d.id)).toEqual([dbb.id]);
    expect(after.deleted.map((d) => d.id)).toEqual([da.id]);
    await expectCode(restoreDraft(db, b, { draft: da.id }, NOW), "FORBIDDEN");
    await restoreDraft(db, a, { draft: da.id }, NOW);
    expect((await transferDraft(db, a, da.id)).lines).toHaveLength(2);
    await clearDraft(db, a, da.id, NOW);
    await expectCode(restoreDraft(db, a, { draft: da.id }, new Date(NOW.getTime() + 8 * 86_400_000)), "NOT_FOUND");
  });

  it("the store's one draft of before is kept: the first scanner opening it takes it", async () => {
    const [a] = await devices(db);
    await setDraftLine(db, filippo, { ean: ACE, code: "1001", name: "ACE", alloc: { "2": 5 }, by: "Marco" }, NOW); // a scanner of before
    const list = await madeTransfers(db, a, NOW);
    expect(list.drafts.map((d) => [d.free, d.owner])).toEqual([[true, "Marco"]]);
    expect((await transferDraft(db, a)).lines.map((l) => l.ean)).toEqual([ACE]);
    await setDraftLine(db, a, { ean: DIXAN, code: "1002", alloc: { "4": 2 }, by: "Marco" }, NOW);
    expect((await madeTransfers(db, a, NOW)).drafts.map((d) => [d.mine, d.articles])).toEqual([[true, 2]]);
  });

  it("«Modifica» any registration: the transfers stay valid until «Aggiorna» rewrites them in one go", async () => {
    const [a, b] = await devices(db);
    const LATER = new Date("2026-12-12T10:00:00Z");
    const d = await newDraft(db, a, { by: "Marco", name: "Riordino Natale" }, NOW);
    await setDraftLine(db, a, { draft: d.id, ean: ACE, code: "1001", name: "ACE", alloc: { "2": 5, "4": 2 }, by: "Marco" }, NOW);
    await setDraftLine(db, a, { draft: d.id, ean: DIXAN, code: "1002", name: "DIXAN", alloc: { "4": 3 }, by: "Marco" }, NOW);
    const r = await submitDraft(db, a, { draft: d.id, key: "k-first001", by: "Marco" }, NOW);
    const first = await transferEventsAfter(db, 0);
    const to2 = r.transfers.find((t) => t.to === 2)!.id;
    const to4 = r.transfers.find((t) => t.to === 4)!.id;
    const made = (await madeTransfers(db, a, NOW)).made;
    expect(made.map((m) => [m.name, m.locked, m.pieces, m.stores.map((s) => [s.to, s.step])])).toEqual([
      ["Riordino Natale", null, 10, [[2, "ddt"], [4, "ddt"]]],
    ]);
    await transferDdtFile(db, 3, to2, NOW); // MARLIA's list is already in ITO

    const e = await editRegistration(db, a, { key: made[0].key, by: "Marco" }, LATER);
    const ed = await transferDraft(db, a, e.id);
    expect(ed.name).toBe("Riordino Natale");
    expect(ed.editing).toMatchObject({ stores: [2, 4], pieces: 10, locked: null, listed: true });
    expect(ed.lines.map((l) => [l.ean, l.alloc])).toEqual([
      [ACE, { "2": 5, "4": 2 }],
      [DIXAN, { "4": 3 }],
    ]);
    // meanwhile everything stays valid, the web says it is being changed; nobody else can change it too
    const web = await storeTransfers(db, 3, LATER);
    expect(web.out.map((t) => [t.to, t.editingBy])).toEqual([[2, "Marco"], [4, "Marco"]]);
    await expectCode(editRegistration(db, b, { key: made[0].key, by: "Anna" }, LATER), "CONFLICT");
    expect((await transferEventsAfter(db, first.next)).events).toHaveLength(0);

    // thrown away: nothing happened
    await clearDraft(db, a, e.id, LATER);
    expect((await storeTransfers(db, 3, LATER)).out.map((t) => [t.to, t.editingBy, t.lines.map((l) => l.qty)])).toEqual([[2, null, [5]], [4, null, [2, 3]]]);

    // changed: more to MARLIA, nothing more to S.MARCO, FOIANO joins
    const e2 = await editRegistration(db, a, { key: made[0].key, by: "Marco" }, LATER);
    await setDraftLine(db, a, { draft: e2.id, ean: ACE, code: "1001", name: "ACE", alloc: { "2": 8, "1": 4 }, by: "Marco" }, LATER);
    await setDraftLine(db, a, { draft: e2.id, ean: DIXAN, code: "1002", name: "DIXAN", alloc: {}, by: "Marco" }, LATER);
    const r2 = await submitDraft(db, a, { draft: e2.id, key: "k-second01", by: "Marco" }, LATER);
    expect(r2).toMatchObject({ repeated: false, updated: true });
    expect(r2.transfers.find((t) => t.to === 2)!.id).toBe(to2); // the same transfer, same number
    const v = await storeTransfers(db, 3, LATER);
    expect(v.out.map((t) => [t.to, t.lines.map((l) => l.qty), t.stale]).sort()).toEqual([
      [1, [4], false],
      [2, [8], true], // its list was downloaded before: download it again
    ]);
    expect(v.done.find((t) => t.id === to4)!.status).toBe("cancelled");
    const groups = (await madeTransfers(db, a, LATER)).made;
    expect(groups).toHaveLength(1); // FOIANO joined the same registration
    expect(groups[0].stores.map((s) => [s.to, s.step, s.stale])).toEqual([[1, "ddt", false], [2, "ddt", true], [4, "cancelled", false]]);
    expect(groups[0].stores.find((s) => s.to === 4)).toMatchObject({ pieces: 0, articles: 0 });
    expect((await submitDraft(db, a, { draft: e2.id, key: "k-second01", by: "Marco" }, LATER)).repeated).toBe(true);
    // the program: one more event per changed transfer, with the transfer as it is now
    const ev = await transferEventsAfter(db, first.next);
    const byTo = (to: number) => ev.events.map((x) => ("transfer" in x ? x.transfer : null)).find((x) => x?.to === to);
    expect(byTo(2)).toMatchObject({ state: "open", lines: [{ qty: 8 }] });
    expect(byTo(4)).toMatchObject({ state: "cancelled" });
    expect(byTo(1)).toMatchObject({ state: "open", lines: [{ qty: 4 }] });
    await transferDdtFile(db, 3, to2, new Date("2026-12-12T11:00:00Z"));
    expect((await storeTransfers(db, 3, LATER)).out.find((t) => t.id === to2)!.stale).toBe(false);

    // a store got the goods: no more changes; a change already open can be saved as a new transfer
    const e3 = await editRegistration(db, a, { key: made[0].key, by: "Marco" }, LATER);
    await receiveTransfer(db, marlia, to2, { key: "rcv-second01", by: "Lucia" }, LATER);
    await expectCode(submitDraft(db, a, { draft: e3.id, key: "k-third001", by: "Marco" }, LATER), "CONFLICT");
    const asNew = await submitDraft(db, a, { draft: e3.id, key: "k-third001", by: "Marco", asNew: true }, LATER);
    expect(asNew).toMatchObject({ repeated: false, updated: false });
    await expectCode(editRegistration(db, a, { key: made[0].key, by: "Marco" }, LATER), "CONFLICT");
    expect((await madeTransfers(db, a, LATER)).made.find((m) => m.key === made[0].key)!.locked).toContain("negozio 2");
  });

  it("«Annulla» on the web: before the DDT, one or all of a registration; the program hears it", async () => {
    const [a] = await devices(db);
    const LATER = new Date("2026-12-12T10:00:00Z");
    const d = await newDraft(db, a, { by: "Marco", name: "" }, NOW);
    await setDraftLine(db, a, { draft: d.id, ean: ACE, code: "1001", name: "ACE", alloc: { "1": 4, "2": 5, "4": 2 }, by: "Marco" }, NOW);
    const r = await submitDraft(db, a, { draft: d.id, key: "k-cancel01", by: "Marco" }, NOW);
    const idOf = (to: number) => r.transfers.find((t) => t.to === to)!.id;
    const seen = (await transferEventsAfter(db, 0)).next;
    const web = (await storeTransfers(db, 3, NOW)).out;
    expect(web.every((t) => t.canCancel)).toBe(true);
    expect(new Set(web.map((t) => t.group)).size).toBe(1);
    expect((await storeTransfers(db, 2, NOW)).in[0].canCancel).toBe(false); // not the receiving store's to cancel

    await expectCode(cancelTransfers(db, 2, { ids: [idOf(2)] }, "Lucia", LATER), "NOT_FOUND");
    await expectCode(cancelTransfers(db, 3, { ids: [] }, "Marco", LATER), "VALIDATION");
    // being changed on a scanner: refused, nothing happens
    const key = (await madeTransfers(db, a, NOW)).made[0].key;
    const e = await editRegistration(db, a, { key, by: "Marco" }, LATER);
    await expectCode(cancelTransfers(db, 3, { ids: [idOf(2)] }, "Marco", LATER), "CONFLICT");
    await clearDraft(db, a, e.id, LATER);

    expect(await cancelTransfers(db, 3, { ids: [idOf(2)] }, "Marco", LATER)).toEqual({ cancelled: [idOf(2)] });
    expect(await cancelTransfers(db, 3, { ids: [idOf(2)] }, "Marco", LATER)).toEqual({ cancelled: [] }); // again: nothing more
    const ev = (await transferEventsAfter(db, seen)).events;
    expect(ev).toHaveLength(1);
    expect(ev[0]).toMatchObject({ kind: "picked", byName: "Marco", transfer: { to: 2, state: "cancelled" } });
    expect((await storeTransfers(db, 2, LATER)).in).toEqual([]);

    // one has its DDT: all or none
    await publishTransfers(db, { seen: ev[0].id, transfers: [], allowEmpty: true, scannerDdts: [{ extId: key + "1", ddt: "2612/9", ddtOn: "2026-12-12" }] }, LATER);
    await expectCode(cancelTransfers(db, 3, { ids: [idOf(1), idOf(4)] }, "Marco", LATER), "CONFLICT");
    expect((await storeTransfers(db, 3, LATER)).out.map((t) => [t.to, t.canCancel]).sort()).toEqual([[1, false], [4, true]]);
  });

  it("a scanner transfer cancelled in the program is cancelled here too, not one with the DDT or changed since", async () => {
    const [a] = await devices(db);
    const d = await newDraft(db, a, { by: "Marco", name: "" }, NOW);
    await setDraftLine(db, a, { draft: d.id, ean: ACE, code: "1001", name: "ACE", alloc: { "1": 4, "2": 5 }, by: "Marco" }, NOW);
    await submitDraft(db, a, { draft: d.id, key: "k-office01", by: "Marco" }, NOW);
    const seen = (await transferEventsAfter(db, 0)).next;
    const key = (await madeTransfers(db, a, NOW)).made[0].key;
    const body = { transfers: [], allowEmpty: true, scannerCancelled: [key + "1", key + "2"], scannerDdts: [{ extId: key + "1", ddt: "2612/9", ddtOn: "2026-12-12" }] };
    await publishTransfers(db, { ...body, seen: 0 }, NOW); // events not read yet: nothing cancelled
    expect((await storeTransfers(db, 3, NOW)).out).toHaveLength(2);
    await publishTransfers(db, { ...body, seen }, NOW);
    expect((await storeTransfers(db, 3, NOW)).out.map((t) => t.to)).toEqual([1]);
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
