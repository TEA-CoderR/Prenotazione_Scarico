import { sql } from "drizzle-orm";
import { afterAll, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { createDb, type Db } from "@/db/client";
import { runMigrations } from "@/db/migrate";
import { seed } from "@/db/seed";
import { BookingError } from "@/lib/booking/errors";
import { answerSupplierList, changeSupplierList, changeToCount, erpSupplierLists, putPlan, scannerSuppliers } from "@/lib/store/supplier-lists";

const url = process.env.TEST_DATABASE_URL;
const T = (m: number) => new Date(Date.parse("2026-12-29T15:00:00Z") + m * 60_000);
const one = { name: "TC22 MARLIA 1", entityCode: 2 };
const two = { name: "TC22 MARLIA 2", entityCode: 2 };
const other = { name: "TC22 FOIANO 1", entityCode: 1 };
const item = (e: string, sugg = 2) => [e, "ART " + e, 12, 14.4, sugg, 40, 1.5, -2, 0, 3, 60];
const plan = { entityCode: 2, by: "Ufficio", payload: { date: "2026-12-29", suppliers: [{ key: "ALFA", name: "ALFA SRL", day: 2, min: { unit: "eur" as const, value: 650 }, items: [item("8000000000017"), item("8000000000024", 0)] }] } };
const line = (e: string, boxes: number, ok = true) => ({ ean: e, name: "ART", boxes, ok });

async function expectCode(p: Promise<unknown>, code: string) {
  await expect(p).rejects.toSatisfy((e: unknown) => e instanceof BookingError && e.code === code);
}

describe.skipIf(!url)("other suppliers (PostgreSQL)", () => {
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
    await db.execute(sql`truncate supplier_plan, supplier_list, supplier_list_line, count_item restart identity cascade`);
  });
  afterAll(async () => close());

  it("each store gets its own plan, a new one replaces it", async () => {
    expect((await scannerSuppliers(db, one, null, T(0))).planAt).toBeNull();
    expect(await putPlan(db, plan, T(0))).toEqual({ entityCode: 2, suppliers: 1, items: 2 });
    await putPlan(db, { ...plan, payload: { ...plan.payload, date: "2026-12-30" } }, T(1));
    expect((await scannerSuppliers(db, one, null, T(2)))).toMatchObject({ planAt: T(1).toISOString(), plan: { date: "2026-12-30" } });
    // already on the scanner: not sent again
    expect(await scannerSuppliers(db, one, T(1).toISOString(), T(2))).not.toHaveProperty("plan");
    expect((await scannerSuppliers(db, other, null, T(2))).planAt).toBeNull();
    await expectCode(putPlan(db, { ...plan, payload: { ...plan.payload, suppliers: [...plan.payload.suppliers, ...plan.payload.suppliers] } }), "VALIDATION");
    await expectCode(scannerSuppliers(db, { name: "x", entityCode: null }), "FORBIDDEN");
  });

  it("the scanners of a store share the list, only the checked lines are sent", async () => {
    await expectCode(changeSupplierList(db, one, { supplier: "ALFA", action: "send" }, T(0)), "VALIDATION");
    await changeSupplierList(db, one, { supplier: "ALFA", lines: [line("08000000000017", 3), line("8000000000024", 1, false)] }, T(0));
    const v = await changeSupplierList(db, two, { supplier: "ALFA", lines: [line("8000000000031", 0)], action: "send" }, T(5));
    expect(v.lists).toHaveLength(1);
    expect(v.lists[0]).toMatchObject({ status: "sent", sentBy: "TC22 MARLIA 2", sent: [{ ean: "8000000000017", boxes: 3 }] });
    expect(v.lists[0].lines).toHaveLength(3);
    expect((await scannerSuppliers(db, other, null, T(6))).lists).toEqual([]);
    expect((await erpSupplierLists(db, 14, T(6))).lists).toHaveLength(1);
    // changed after sending: the office still has what was sent
    const c = await changeSupplierList(db, one, { supplier: "ALFA", lines: [line("8000000000017", 5)] }, T(7));
    expect(c.lists[0].sent![0].boxes).toBe(3);
    const r = await changeSupplierList(db, one, { supplier: "ALFA", lines: [{ ...line("8000000000024", 1), remove: true }], action: "send" }, T(8));
    expect(r.lists[0]).toMatchObject({ sent: [{ boxes: 5 }], sentAt: T(8).toISOString() });
    expect(r.lists[0].lines).toHaveLength(2);
    await expectCode(changeSupplierList(db, one, { supplier: "ALFA", lines: [line("8000000000017", 1000)] }), "VALIDATION");
  });

  it("ordering together through BMS: the share in the plan, how many stores sent", async () => {
    const s0 = plan.payload.suppliers[0];
    await putPlan(db, { ...plan, payload: { ...plan.payload, suppliers: [{ ...s0, how: "bms", share: 405, group: [1, 2] }] } }, T(0));
    expect((await scannerSuppliers(db, one, null, T(1))).plan).toMatchObject({ suppliers: [{ how: "bms", share: 405, group: [1, 2] }] });
    await expectCode(putPlan(db, { ...plan, payload: { ...plan.payload, suppliers: [{ ...s0, how: "other" }] } }), "VALIDATION");
    const v = await changeSupplierList(db, one, { supplier: "ALFA", lines: [line("8000000000017", 3)], action: "send", via: "bms" }, T(2));
    expect(v).toMatchObject({ groupSent: { ALFA: [2] }, lists: [{ via: "bms" }] });
    await changeSupplierList(db, other, { supplier: "ALFA", lines: [line("8000000000017", 1)], action: "send", via: "bms" }, T(3));
    expect((await scannerSuppliers(db, one, null, T(4))).groupSent).toEqual({ ALFA: [1, 2] });
    expect((await erpSupplierLists(db, 14, T(4))).lists.map((l) => l.via)).toEqual(["bms", "bms"]);
    // sent again as its own order: no longer one of the group, and it sees nothing of the others
    const d = await changeSupplierList(db, one, { supplier: "ALFA", action: "send", via: "direct" }, T(5));
    expect(d).toMatchObject({ groupSent: {}, lists: [{ via: "direct" }] });
    expect((await scannerSuppliers(db, other, null, T(6))).groupSent).toEqual({ ALFA: [1] });
  });

  it("the office answers what it read; ordered closes the list and keeps what was not sent", async () => {
    const s = (await changeSupplierList(db, one, { supplier: "ALFA", lines: [line("8000000000017", 3), line("8000000000024", 1, false)], action: "send" }, T(0))).lists[0];
    await expectCode(answerSupplierList(db, s.id, { action: "ordered", sentAt: T(-1).toISOString() }), "CONFLICT");
    await expectCode(answerSupplierList(db, s.id, { action: "refused", sentAt: s.sentAt! }), "VALIDATION");
    expect((await answerSupplierList(db, s.id, { action: "waiting", sentAt: s.sentAt!, missing: "€97" }, T(1))).status).toBe("waiting");
    expect((await answerSupplierList(db, s.id, { action: "reopen", sentAt: s.sentAt! }, T(1))).status).toBe("sent");
    const o = await answerSupplierList(db, s.id, { action: "ordered", sentAt: s.sentAt!, via: "direct", lines: { "8000000000017": { boxes: 2, note: "Ridotto" } } }, T(2));
    expect(o).toMatchObject({ status: "ordered", office: { via: "direct", lines: { "8000000000017": { boxes: 2 } } } });
    const v = await scannerSuppliers(db, one, null, T(3));
    expect(v.lists.map((l) => [l.status, l.lines.map((x) => x.ean)])).toEqual([["draft", ["8000000000024"]], ["ordered", ["8000000000017"]]]);
    await expectCode(answerSupplierList(db, s.id, { action: "refused", reason: "x", sentAt: s.sentAt! }), "CONFLICT");
    // the next list of the same supplier
    const n = await changeSupplierList(db, one, { supplier: "ALFA", lines: [line("8000000000017", 1)], action: "send" }, T(4));
    expect(n.lists.map((l) => l.status)).toEqual(["sent", "ordered"]);
    // an ordered list leaves the scanner after two weeks
    expect((await scannerSuppliers(db, one, null, T(60 * 24 * 15))).lists).toHaveLength(1);
  });

  it("«Non serve niente» can be changed, a refused list can be sent again", async () => {
    const s = (await changeSupplierList(db, one, { supplier: "ALFA", action: "none" }, T(0))).lists[0];
    expect(s).toMatchObject({ status: "none", sent: [] });
    await expectCode(answerSupplierList(db, s.id, { action: "ordered", sentAt: s.sentAt! }), "CONFLICT");
    const l = (await changeSupplierList(db, one, { supplier: "ALFA", lines: [line("8000000000017", 2)], action: "send" }, T(1))).lists[0];
    expect([l.id, l.status]).toEqual([s.id, "sent"]);
    await answerSupplierList(db, l.id, { action: "refused", reason: "Chiuso", sentAt: l.sentAt! }, T(2));
    const again = (await changeSupplierList(db, one, { supplier: "ALFA", action: "send" }, T(3))).lists[0];
    expect(again).toMatchObject({ status: "sent", office: null, sent: [{ boxes: 2 }] });
  });

  it("«Da contare» is the same on every scanner of the store", async () => {
    await changeToCount(db, one, { add: [{ ean: "08000000000017", name: "A" }, { ean: "8000000000024" }] }, T(0));
    await changeToCount(db, two, { add: [{ ean: "8000000000017", name: "again" }], remove: ["8000000000024"] }, T(1));
    expect((await scannerSuppliers(db, one, null, T(2))).toCount).toMatchObject([{ ean: "8000000000017", name: "A", by: "TC22 MARLIA 1" }]);
    expect((await scannerSuppliers(db, other, null, T(2))).toCount).toEqual([]);
  });
});
