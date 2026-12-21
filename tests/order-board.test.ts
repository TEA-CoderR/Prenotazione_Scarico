import { describe, expect, it } from "vitest";
import { boardLanes, cardHint, laneOf, timeline, workdays, type BoardOrder } from "@/lib/store/order-board";

const T = "2026-12-21";
const o = (id: number, x: Partial<BoardOrder> = {}): BoardOrder => ({
  id,
  supplier: `S${id}`,
  orderedOn: "2026-12-10",
  expected: "2026-12-23",
  status: "ordered",
  isOpen: true,
  late: false,
  booking: null,
  receipts: [],
  ...x,
});
const bk = (status: string, date = "2026-12-22") => ({ status, date, slot: "am" as const, time: "09:00" });

describe("order board (same lanes as the program's)", () => {
  it("puts an order in its lane; a live booking = Spedito", () => {
    expect(laneOf(o(1))).toBe("ordered");
    expect(laneOf(o(2, { status: "confirmed" }))).toBe("confirmed");
    expect(laneOf(o(3, { status: "confirmed", booking: bk("confirmed") }))).toBe("shipped");
    expect(laneOf(o(4, { status: "ordered", booking: bk("requested") }))).toBe("shipped");
    expect(laneOf(o(5, { status: "confirmed", booking: bk("completed") }))).toBe("confirmed");
    expect(laneOf(o(6, { status: "partial" }))).toBe("shipped");
    expect(laneOf(o(7, { status: "stuck" }))).toBe("ordered");
    expect(laneOf(o(8, { isOpen: false, receipts: [{ result: "full", at: "2026-12-20T10:00:00Z", byName: "Ronaldo", hasPhoto: true }] }))).toBe("arrived");
    expect(laneOf(o(9, { isOpen: false }))).toBeNull();
  });

  it("writes the hint like the program: booking, late, arrived", () => {
    expect(cardHint(o(1, { status: "confirmed", booking: bk("confirmed", T) }), T)).toEqual(["Scarico oggi · mattina", "accent"]);
    expect(cardHint(o(2, { status: "confirmed", booking: bk("confirmed") }), T)).toEqual(["Scarico mar 22/12 · mattina", "accent"]);
    expect(cardHint(o(3, { late: true, expected: "2026-12-16" }), T)).toEqual(["In ritardo 3 giorni lav. · non confermato", "err"]);
    expect(cardHint(o(4, { status: "confirmed" }), T)).toEqual(["Previsto 23/12 · da prenotare", "warn"]);
    expect(cardHint(o(5), T)).toEqual(["Attesa conferma · previsto 23/12", "muted"]);
    expect(cardHint(o(6, { isOpen: false, receipts: [{ result: "full", at: "2026-12-20T10:00:00Z", byName: "Ronaldo", hasPhoto: true }] }), T)).toEqual(["Tutto · bolla ✓ · Ronaldo", "ok"]);
    expect(workdays("2026-12-18", "2026-12-21")).toBe(1);
  });

  it("sorts what needs doing first; an order in both lists once", () => {
    const late = o(1, { late: true, expected: "2026-12-15" });
    const soon = o(2, { expected: "2026-12-22" });
    const later = o(3, { expected: "2026-12-30" });
    const lanes = boardLanes([later, soon, late], [soon]);
    expect(lanes.ordered.map((x) => x.id)).toEqual([1, 2, 3]);
  });

  it("the steps: a booked order has Confermato and Spedito passed, Scarico prenotato done, Arrivato now", () => {
    const t = timeline(o(1, { status: "confirmed", booking: bk("confirmed") }), T);
    expect(t.map((s) => s.state)).toEqual(["done", "done", "done", "done", "now"]);
    expect(timeline(o(2, { status: "confirmed" }), T).map((s) => s.state)).toEqual(["done", "done", "now", "todo", "todo"]);
    expect(timeline(o(3, { late: true }), T)[1].state).toBe("late");
  });
});
