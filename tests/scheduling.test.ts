import { describe, expect, it } from "vitest";
import { bookableDateRange, halfDayOf, halfDayWindows } from "@/lib/scheduling/availability";
import { DEFAULT_SLOT_RULES, LoadNotAllowedError, resolveDuration } from "@/lib/scheduling/duration";
import { localTime, zonedToUtc } from "@/lib/time";

const TZ = "Europe/Rome";
const HOURS = [{ opens: "09:00", closes: "18:00" }];

describe("resolveDuration", () => {
  it("uses the agreed defaults", () => {
    expect(resolveDuration(DEFAULT_SLOT_RULES, "parcel", 0, 20)).toBe(15);
    expect(resolveDuration(DEFAULT_SLOT_RULES, "van", 6, 0)).toBe(30);
    expect(resolveDuration(DEFAULT_SLOT_RULES, "truck", 18, 0)).toBe(60);
    expect(resolveDuration(DEFAULT_SLOT_RULES, "semi", 33, 0)).toBe(90);
  });

  it("rejects loads that do not fit the vehicle", () => {
    expect(() => resolveDuration(DEFAULT_SLOT_RULES, "parcel", 0, 21)).toThrow(LoadNotAllowedError);
    expect(() => resolveDuration(DEFAULT_SLOT_RULES, "van", 7, 0)).toThrow(LoadNotAllowedError);
    expect(() => resolveDuration(DEFAULT_SLOT_RULES, "van", 0, 0)).toThrow(LoadNotAllowedError);
  });
});

describe("halfDayWindows", () => {
  const show = (opening: { opens: string; closes: string }[]) =>
    halfDayWindows("2026-11-10", TZ, opening).map((w) => [w.slot, localTime(w.start, TZ), localTime(w.end, TZ)]);

  it("splits a 09:00–18:00 day at 13:00", () => {
    expect(show(HOURS)).toEqual([
      ["am", "09:00", "13:00"],
      ["pm", "13:00", "18:00"],
    ]);
  });

  it("follows a lunch break expressed as two opening ranges", () => {
    expect(show([{ opens: "14:00", closes: "18:00" }, { opens: "08:30", closes: "12:30" }])).toEqual([
      ["am", "08:30", "12:30"],
      ["pm", "14:00", "18:00"],
    ]);
  });

  it("leaves out a half day without opening hours", () => {
    expect(show([{ opens: "08:00", closes: "12:00" }]).map((x) => x[0])).toEqual(["am"]);
    expect(show([{ opens: "13:30", closes: "17:00" }]).map((x) => x[0])).toEqual(["pm"]);
    expect(show([])).toEqual([]);
  });

  it("puts a time in its half day", () => {
    expect(halfDayOf("12:59")).toBe("am");
    expect(halfDayOf("13:00")).toBe("pm");
  });
});

describe("bookableDateRange", () => {
  const policy = { maxDaysAhead: 14, bookingCutoffTime: "16:00" };

  it("allows tomorrow before 16:00", () => {
    const now = zonedToUtc("2026-11-09", "15:59", TZ);
    expect(bookableDateRange(now, TZ, policy)).toEqual({ first: "2026-11-10", last: "2026-11-23" });
  });

  it("starts the day after tomorrow from 16:00", () => {
    const now = zonedToUtc("2026-11-09", "16:00", TZ);
    expect(bookableDateRange(now, TZ, policy).first).toBe("2026-11-11");
  });
});
