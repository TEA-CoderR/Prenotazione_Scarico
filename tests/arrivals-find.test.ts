import { describe, expect, it } from "vitest";
import { findInOrder, groupArrivals, lineMatches, norm, type FindOrder } from "@/lib/store/arrivals-find";

const order = (over: Partial<FindOrder> = {}): FindOrder => ({
  supplier: "SAIS",
  orderNo: "FO-2010-7795",
  note: null,
  isOpen: true,
  late: false,
  status: "ordered",
  booking: null,
  lines: [
    { ean: "8004360085013", code: "580212", name: "GLIT C/6 BICCH.ACQUA CL.29,5" },
    { ean: "8411712769482", code: "", name: "GRANGUSTO PIATTO CM.32 ALTA CUCINA" },
    { ean: "08001133884408", code: "", name: "FRIGOVERRE TONDA CM 15 88440 MA2" },
  ],
  ...over,
});

describe("arrivals search", () => {
  it("normalises accents, case and spaces", () => {
    expect(norm("  Caffè   BORBONE ")).toBe("caffe borbone");
  });

  it("finds an order by supplier or order number", () => {
    expect(findInOrder(order(), "sais").order).toBe(true);
    expect(findInOrder(order(), "7795").order).toBe(true);
    expect(findInOrder(order(), "comart").order).toBe(false);
  });

  it("finds the articles: every word, in any order", () => {
    expect(findInOrder(order(), "piatto grangusto").lines).toEqual([1]);
    expect(findInOrder(order(), "piatto bicch").lines).toEqual([]);
  });

  it("a barcode matches with or without leading zeros, also a part of it", () => {
    const l = order().lines[2];
    expect(lineMatches(l, "8001133884408")).toBe(true);
    expect(lineMatches(l, "008001133884408")).toBe(true);
    expect(lineMatches(l, "884408")).toBe(true);
    expect(lineMatches(l, "999999")).toBe(false);
  });

  it("an empty search shows everything", () => {
    expect(findInOrder(order(), "  ")).toEqual({ order: true, lines: [0, 1, 2] });
  });

  it("groups the orders under the filters", () => {
    const a = order({ supplier: "A" });
    const b = order({ supplier: "B", booking: { id: 1 } });
    const c = order({ supplier: "C", late: true });
    const d = order({ supplier: "D", status: "stuck", booking: { id: 2 } });
    const e = order({ supplier: "E", isOpen: false });
    const g = groupArrivals([a, b, c, d], [e, a]);
    expect(g.open.map((o) => o.supplier)).toEqual(["A", "B", "C", "D"]);
    expect(g.tobook.map((o) => o.supplier)).toEqual(["A", "C"]);
    expect(g.booked.map((o) => o.supplier)).toEqual(["B", "D"]);
    expect(g.late.map((o) => o.supplier)).toEqual(["C", "D"]);
    expect(g.done.map((o) => o.supplier)).toEqual(["E"]);
  });
});
