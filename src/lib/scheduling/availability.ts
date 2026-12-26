import { addDays, localDate, localTime, toMinutes, zonedToUtc, fromMinutes } from "@/lib/time";

export interface OpeningRange {
  opens: string; // "HH:MM" local
  closes: string; // "HH:MM" local
}

export interface BookingWindowPolicy {
  maxDaysAhead: number;
  /** Bookings for day D must be placed before this local time on D-1, e.g. "16:00". */
  bookingCutoffTime: string;
}

export interface Interval {
  start: Date;
  end: Date;
}

/** First and last local dates a carrier may book right now. */
export function bookableDateRange(now: Date, tz: string, policy: BookingWindowPolicy) {
  const today = localDate(now, tz);
  const beforeCutoff = toMinutes(localTime(now, tz)) < toMinutes(policy.bookingCutoffTime);
  return {
    first: addDays(today, beforeCutoff ? 1 : 2),
    last: addDays(today, policy.maxDaysAhead),
  };
}

export function isDateBookable(ymd: string, now: Date, tz: string, policy: BookingWindowPolicy): boolean {
  const { first, last } = bookableDateRange(now, tz, policy);
  return ymd >= first && ymd <= last;
}

/**
 * What a booking holds: the whole day ("day", since 2026-12-26: «每天最多五个卸货位置», no morning / afternoon any more),
 * or a half day ("am" / "pm", bookings made before). All of them count in the day's places.
 */
export type HalfDay = "am" | "pm" | "day";

/** Morning ends / afternoon starts here (local). A booking's half day is decided by its start time. */
export const MIDDAY = "13:00";

export interface HalfDayWindow extends Interval {
  slot: HalfDay;
  /** "HH:MM" local */
  opens: string;
  closes: string;
}

/** Which half day a local "HH:MM" falls in. */
export function halfDayOf(hhmm: string): "am" | "pm" {
  return toMinutes(hhmm) < toMinutes(MIDDAY) ? "am" : "pm";
}

/**
 * The bookable half days of one local date: morning = the opening hours before 13:00,
 * afternoon = the opening hours from 13:00. A lunch break (two opening rows) just shortens them,
 * e.g. 9:00–12:30 + 14:00–18:00 → mattina 09:00–12:30, pomeriggio 14:00–18:00.
 * A half day with no opening hours is left out (e.g. a site open only in the morning).
 */
export function halfDayWindows(date: string, tz: string, opening: OpeningRange[]): HalfDayWindow[] {
  const mid = toMinutes(MIDDAY);
  const parts: Record<"am" | "pm", [number, number][]> = { am: [], pm: [] };
  for (const r of opening) {
    const open = toMinutes(r.opens);
    const close = toMinutes(r.closes);
    if (open < mid) parts.am.push([open, Math.min(close, mid)]);
    if (close > mid) parts.pm.push([Math.max(open, mid), close]);
  }
  const out: HalfDayWindow[] = [];
  for (const slot of ["am", "pm"] as const) {
    const ranges = parts[slot].filter(([a, b]) => b > a);
    if (!ranges.length) continue;
    const opens = fromMinutes(Math.min(...ranges.map((x) => x[0])));
    const closes = fromMinutes(Math.max(...ranges.map((x) => x[1])));
    out.push({ slot, opens, closes, start: zonedToUtc(date, opens, tz), end: zonedToUtc(date, closes, tz) });
  }
  return out;
}

/**
 * The bookable window of one local date (2026-12-26): from the first opening to the last closing, one slot "day".
 * Closed (no opening hours) = none.
 */
export function dayWindows(date: string, tz: string, opening: OpeningRange[]): HalfDayWindow[] {
  const ranges = opening.map((r) => [toMinutes(r.opens), toMinutes(r.closes)] as const).filter(([a, b]) => b > a);
  if (!ranges.length) return [];
  const opens = fromMinutes(Math.min(...ranges.map((x) => x[0])));
  const closes = fromMinutes(Math.max(...ranges.map((x) => x[1])));
  return [{ slot: "day", opens, closes, start: zonedToUtc(date, opens, tz), end: zonedToUtc(date, closes, tz) }];
}
