import { sql } from "drizzle-orm";
import { afterAll, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { createDb, type Db } from "@/db/client";
import { runMigrations } from "@/db/migrate";
import { seed } from "@/db/seed";
import { BookingError } from "@/lib/booking/errors";
import {
  currentList,
  erpLists,
  markReceived,
  nextDeadline,
  orderWeek,
  putLines,
  setFeedback,
  setOfficeFeedback,
  setRule,
  storeHistory,
  submitList,
} from "@/lib/store-lists";

const url = process.env.TEST_DATABASE_URL;
// Saturday 21/11/2026 12:00 Rome
const SAT = new Date("2026-11-21T11:00:00Z");
const foiano = { name: "TC22 FOIANO 1", entityCode: 1 };
const foiano2 = { name: "TC22 FOIANO 2", entityCode: 1 };

async function expectCode(p: Promise<unknown>, code: string) {
  await expect(p).rejects.toSatisfy((e: unknown) => e instanceof BookingError && e.code === code);
}

describe("weekly deadline", () => {
  it("is the next given weekday and time in Rome", () => {
    const r = { day: 7, time: "10:00" };
    expect(nextDeadline(SAT, r)).toEqual({ week: "2026-11-22", deadline: new Date("2026-11-22T09:00:00Z") });
    // Sunday 10:00 exactly → next week's list
    expect(nextDeadline(new Date("2026-11-22T09:00:00Z"), r).week).toBe("2026-11-29");
    expect(nextDeadline(new Date("2026-11-22T08:59:00Z"), r).week).toBe("2026-11-22");
    // summer time: Sunday 10:00 = 08:00 UTC
    expect(nextDeadline(new Date("2026-06-20T10:00:00Z"), r).deadline).toEqual(new Date("2026-06-21T08:00:00Z"));
    expect(nextDeadline(SAT, { day: 3, time: "12:00" }).week).toBe("2026-11-25");
  });
});

describe("order week", () => {
  it("is the nearest deadline: Monday's comparison → Sunday just passed, Saturday's → the coming one", () => {
    const r = { day: 7, time: "10:00" };
    expect(orderWeek(new Date("2026-11-23T10:00:00Z"), r).week).toBe("2026-11-22");
    expect(orderWeek(new Date("2026-11-25T10:00:00Z"), r).week).toBe("2026-11-22");
    expect(orderWeek(SAT, r).week).toBe("2026-11-22");
    expect(orderWeek(new Date("2026-11-26T10:00:00Z"), r).week).toBe("2026-11-29");
  });
});

describe.skipIf(!url)("store lists (PostgreSQL)", () => {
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
    await db.execute(sql`truncate store_list, store_list_line, app_setting restart identity cascade`);
  });

  afterAll(async () => close());

  it("is one list per store shared by its scanners, editable until the deadline", async () => {
    expect((await currentList(db, 1, SAT)).list).toBeNull();
    await putLines(db, foiano, { lines: [{ ean: "08015100572212", name: "DIXAN 40", boxes: 2 }] }, SAT);
    const v = await putLines(db, foiano2, { lines: [{ ean: "8000036022017", name: "AMUCHINA", boxes: 1, kind: "urgent", reason: "Scaffale vuoto" }] }, SAT);
    expect(v.week).toBe("2026-11-22");
    expect(v.list?.lines.map((l) => [l.ean, l.boxes, l.kind, l.updatedBy])).toEqual([
      ["8015100572212", 2, "griglia", "TC22 FOIANO 1"],
      ["8000036022017", 1, "urgent", "TC22 FOIANO 2"],
    ]);
    // the other store sees nothing
    expect((await currentList(db, 2, SAT)).list).toBeNull();
    // set to 3, then 0 removes it
    await putLines(db, foiano, { lines: [{ ean: "8015100572212", boxes: 3 }] }, SAT);
    expect((await currentList(db, 1, SAT)).list?.lines.find((l) => l.ean === "8015100572212")?.boxes).toBe(3);
    await putLines(db, foiano, { lines: [{ ean: "8015100572212", boxes: 0 }] }, SAT);
    expect((await currentList(db, 1, SAT)).list?.lines).toHaveLength(1);
    // urgent needs a reason; a scanner without a store cannot make lists
    await expectCode(putLines(db, foiano, { lines: [{ ean: "1", boxes: 1, kind: "urgent" }] }, SAT), "VALIDATION");
    await expectCode(putLines(db, { name: "x", entityCode: null }, { lines: [{ ean: "1", boxes: 1 }] }, SAT), "FORBIDDEN");

    const s = await submitList(db, foiano, SAT);
    expect(s.list).toMatchObject({ status: "submitted", submittedBy: "TC22 FOIANO 1" });
    // after the deadline a scan goes into next week's list
    const mon = new Date("2026-11-23T08:00:00Z");
    const n = await putLines(db, foiano, { lines: [{ ean: "123", boxes: 1 }] }, mon);
    expect(n.week).toBe("2026-11-29");
    expect(n.previous?.week).toBe("2026-11-22");
  });

  it("empty lists cannot be sent; reminders come back the next weeks", async () => {
    await expectCode(submitList(db, foiano, SAT), "VALIDATION");
    await putLines(db, foiano, { lines: [{ ean: "8001090213465", name: "SVELTO", boxes: 0, kind: "remind" }] }, SAT);
    const next = await currentList(db, 1, new Date("2026-11-24T08:00:00Z"));
    expect(next.reminders).toEqual([{ ean: "8001090213465", name: "SVELTO", week: "2026-11-22" }]);
  });

  it("a store that sent its old list sees what was really ordered, not the scans it did not use", async () => {
    // FOIANO scanned something, but sent its old Excel list: the scans were not used
    await putLines(db, foiano, { lines: [{ ean: "555", name: "SCANSIONATO", boxes: 4 }] }, SAT);
    const mon = new Date("2026-11-23T09:00:00Z");
    const fb = {
      lines: {
        "1": { name: "DIXAN", boxes: 2, status: "ordered", supplier: "MELONI", pieces: 12 },
        "2": { name: "SVELTO", boxes: 1, status: "missing", why: "Nessun grossista lo aveva questa settimana" },
      },
      orderedAt: "2026-11-23T09:00:00+00:00",
      run: "20261123_100000",
    };
    const r = await setOfficeFeedback(db, { entityCode: 1, at: "2026-11-23T09:00:00+00:00", feedback: fb }, mon);
    expect(r).toMatchObject({ skipped: null, week: "2026-11-22", lines: 2 });
    // MARLIA never scanned anything: the list is made
    expect((await setOfficeFeedback(db, { entityCode: 2, at: "2026-11-23T09:00:00+00:00", feedback: fb }, mon)).skipped).toBeNull();

    const h = await storeHistory(db, 1, mon);
    expect(h.lists[0]).toMatchObject({ week: "2026-11-22", status: "ordered", feedback: { source: "office" } });
    expect(h.lists[0].lines.map((l) => [l.ean, l.name, l.boxes])).toEqual([["1", "DIXAN", 2], ["2", "SVELTO", 1]]);
    expect((await storeHistory(db, 2, mon)).lists[0].lines).toHaveLength(2);
    const cur = await currentList(db, 1, mon);
    expect(cur.previous?.lines.map((l) => l.ean)).toEqual(["1", "2"]);
    // the purchasing program still gets the scans as they are
    expect((await erpLists(db, "2026-11-22", mon)).lists.find((l) => l.entityCode === 1)?.lines.map((l) => l.ean)).toEqual(["555"]);

    // an older comparison does not replace a newer one; a newer one does
    expect((await setOfficeFeedback(db, { entityCode: 1, at: "2026-11-23T08:00:00Z", feedback: { ...fb, run: "20261123_090000" } }, mon)).skipped).toBe("older");
    const newer = { ...fb, run: "20261124_090000", lines: { "1": { name: "DIXAN", boxes: 3, status: "ordered", supplier: "PETRILLO" } } };
    expect((await setOfficeFeedback(db, { entityCode: 1, at: "2026-11-24T08:00:00Z", feedback: newer }, mon)).skipped).toBeNull();
    expect((await storeHistory(db, 1, mon)).lists[0].lines.map((l) => [l.ean, l.boxes])).toEqual([["1", 3]]);
    await expectCode(setOfficeFeedback(db, { entityCode: 1, at: "boh", feedback: fb }, mon), "VALIDATION");
  });

  it("the order of a scanner list that was used is not replaced by the office order", async () => {
    await putLines(db, foiano, { lines: [{ ean: "1", name: "A", boxes: 2 }] }, SAT);
    const mon = new Date("2026-11-23T08:00:00Z");
    const id = (await erpLists(db, null, mon)).lists[0].id;
    await setFeedback(db, id, { lines: { "1": { boxes: 2 } } }, mon);
    const r = await setOfficeFeedback(db, { entityCode: 1, at: "2026-11-23T09:00:00Z", feedback: { lines: { "9": { boxes: 1 } } } }, mon);
    expect(r).toMatchObject({ skipped: "list", week: "2026-11-22" });
    expect((await storeHistory(db, 1, mon)).lists[0].lines.map((l) => l.ean)).toEqual(["1"]);
  });

  it("past list shows the names on the real order and the items the office added", async () => {
    await putLines(db, foiano, {
      lines: [
        { ean: "1", name: "CHICCO BABY MOMENTS", boxes: 1 },
        { ean: "2", name: "", boxes: 1 },
        { ean: "3", name: "VECCHIO", boxes: 1, kind: "sub", origEan: "30", origName: "ORIG" },
      ],
    }, SAT);
    const mon = new Date("2026-11-23T08:00:00Z");
    const id = (await erpLists(db, null, mon)).lists[0].id;
    await setFeedback(db, id, {
      lines: {
        "1": { boxes: 1, status: "missing", why: "Nessun grossista", name: "CHICCO BABY BAGNO 500", orderEan: "9" },
        "2": { boxes: 1, status: "ordered", supplier: "MELONI", name: "SUNSILK BALSAMO RICCI" },
        "3": { boxes: 1, status: "ordered", supplier: "MELONI", name: "SHOULD NOT REPLACE" },
        "7": { boxes: 1, status: "ordered", supplier: "NEW GRIECO", name: "BAGNO DOVE 750ML", added: true },
      },
      orderedAt: "2026-11-23T10:00:00Z",
    }, mon);
    const h = await storeHistory(db, 1, mon);
    expect(Object.fromEntries(h.lists[0].lines.map((l) => [l.ean, l.name]))).toEqual({
      "1": "CHICCO BABY BAGNO 500",
      "2": "SUNSILK BALSAMO RICCI",
      "3": "VECCHIO",
      "7": "BAGNO DOVE 750ML",
    });
    expect(h.lists[0].feedback).toMatchObject({ lines: { "1": { orderEan: "9" }, "7": { added: true } } });
    // not among last week's items the store can put back in its new list (it did not ask for it)
    expect((await currentList(db, 1, mon)).previous?.lines.map((l) => l.ean)).not.toContain("7");
    // the purchasing program still reads the store's own scans
    expect((await erpLists(db, null, mon)).lists[0].lines.map((l) => l.name).sort()).toEqual(["", "CHICCO BABY MOMENTS", "VECCHIO"]);
  });

  it("the purchasing program reads, marks received, sends back what was ordered; deadline can change", async () => {
    await putLines(db, foiano, { lines: [{ ean: "1", name: "A", boxes: 2 }] }, SAT);
    await submitList(db, foiano, SAT);
    const mon = new Date("2026-11-23T08:00:00Z");
    const r = await erpLists(db, null, mon);
    expect(r.current).toBe("2026-11-29");
    expect(r.lists.map((l) => [l.entityCode, l.week, l.status, l.lines.length])).toEqual([[1, "2026-11-22", "submitted", 1]]);
    const id = r.lists[0].id;
    expect((await markReceived(db, id, mon)).receivedAt).toBe(mon.toISOString());
    await setFeedback(db, id, { lines: { "1": { boxes: 1, note: "ridotto" } }, deliveries: [{ supplier: "MELONI", when: "27/11 09:00" }] }, mon);
    const v = await currentList(db, 1, mon);
    expect(v.previous).toMatchObject({ status: "ordered", feedback: { lines: { "1": { boxes: 1 } } } });
    await expectCode(setFeedback(db, 999, {}, mon), "NOT_FOUND");

    // the wholesalers were compared: status, wholesaler, why not ordered, substitute
    await setFeedback(db, id, {
      lines: {
        "1": { boxes: 1, note: "ridotto", status: "ordered", supplier: "MELONI", pieces: 6 },
        "2": { boxes: 2, status: "missing", why: "Nessun grossista lo ha questa settimana" },
        "3": { boxes: 1, status: "ordered", supplier: "PETRILLO", subEan: "800", subName: "NUOVO" },
      },
      orderedAt: "2026-11-23T10:00:00Z",
    }, mon);
    const h = await storeHistory(db, 1, mon);
    expect(h.lists.map((l) => l.week)).toEqual(["2026-11-22"]);
    expect(h.lists[0].feedback).toMatchObject({ orderedAt: "2026-11-23T10:00:00Z", lines: { "2": { status: "missing" }, "3": { subName: "NUOVO" } } });
    expect((await storeHistory(db, 2, mon)).lists).toEqual([]);
    await expectCode(setFeedback(db, id, { lines: { "1": { boxes: 1, status: "boh" } } }, mon), "VALIDATION");
    await expectCode(storeHistory(db, null, mon), "FORBIDDEN");

    await setRule(db, { day: 3, time: "12:00" }, mon);
    expect((await currentList(db, 1, mon)).week).toBe("2026-11-25");
    await expectCode(setRule(db, { day: 8, time: "10:00" }), "VALIDATION");
  });
});
