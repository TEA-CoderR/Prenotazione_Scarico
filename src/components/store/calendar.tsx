"use client";

import { useMemo, useState } from "react";

/**
 * The days for an unloading booking (two months ahead). Since 2026-12-26 a booking holds the whole day and each day has
 * 5 places («不用分上午和下午，就每天最多五个卸货位置»): one click on a day chooses it. A day shows how many places are left
 * (a bar of 5); a full day is red, a closed one (weekend, holiday, past) faded.
 */

export interface CalSlot {
  slot: "am" | "pm" | "day";
  time: string;
  endTime: string;
  capacity: number;
  free: number;
}
export interface CalDay {
  date: string;
  slots: CalSlot[];
}

const WEEK = ["Lun", "Mar", "Mer", "Gio", "Ven", "Sab", "Dom"];
const MONTHS = ["Gennaio", "Febbraio", "Marzo", "Aprile", "Maggio", "Giugno", "Luglio", "Agosto", "Settembre", "Ottobre", "Novembre", "Dicembre"];
/** Older bookings still say which half day they hold. */
export const HALF_TEXT = { am: "Mattina", pm: "Pomeriggio" } as const;
const DAY_NAMES = ["domenica", "lunedì", "martedì", "mercoledì", "giovedì", "venerdì", "sabato"];

const utc = (ymd: string) => new Date(`${ymd}T12:00:00Z`);
/** «giovedì 3 dicembre» */
export function longDay(ymd: string) {
  const d = utc(ymd);
  return `${DAY_NAMES[d.getUTCDay()]} ${d.getUTCDate()} ${MONTHS[d.getUTCMonth()].toLowerCase()}`;
}

/** Places of a day: free / capacity (a day of older half-day data: summed). */
export function placesOf(d: CalDay | undefined): { free: number; capacity: number } | null {
  if (!d || !d.slots.length) return null;
  return {
    free: d.slots.reduce((n, s) => n + s.free, 0),
    capacity: d.slots.reduce((n, s) => n + s.capacity, 0),
  };
}

export function BookingCalendar({
  days,
  today,
  value,
  current,
  onChange,
}: {
  days: CalDay[];
  today: string;
  value: string | null;
  /** the day already booked (shown with a green ring, «ora qui») */
  current?: string | null;
  onChange: (date: string) => void;
}) {
  const byDate = useMemo(() => new Map(days.map((d) => [d.date, d])), [days]);
  const months = useMemo(() => {
    const out: { y: number; m: number }[] = [];
    for (const d of days) {
      const x = utc(d.date);
      const k = { y: x.getUTCFullYear(), m: x.getUTCMonth() };
      if (!out.some((o) => o.y === k.y && o.m === k.m)) out.push(k);
    }
    return out;
  }, [days]);
  const [page, setPage] = useState(() => {
    const at = utc(value ?? current ?? today);
    return Math.max(
      0,
      months.findIndex((o) => o.y === at.getUTCFullYear() && o.m === at.getUTCMonth()),
    );
  });
  const cur = months[Math.min(page, months.length - 1)];
  if (!cur) return null;

  const first = new Date(Date.UTC(cur.y, cur.m, 1, 12));
  const lead = (first.getUTCDay() + 6) % 7; // Monday first
  const count = new Date(Date.UTC(cur.y, cur.m + 1, 0, 12)).getUTCDate();
  const cells: (string | null)[] = [...Array(lead).fill(null)];
  for (let d = 1; d <= count; d++) cells.push(`${cur.y}-${String(cur.m + 1).padStart(2, "0")}-${String(d).padStart(2, "0")}`);
  while (cells.length % 7) cells.push(null);
  const nav = "flex h-9 w-9 items-center justify-center rounded-full text-xl text-slate-600 hover:bg-slate-100 disabled:opacity-25 dark:text-slate-300 dark:hover:bg-slate-800";

  return (
    <div>
      <div className="mb-2 flex items-center justify-between">
        <button type="button" aria-label="Mese prima" disabled={page === 0} onClick={() => setPage(page - 1)} className={nav}>
          ‹
        </button>
        <div className="font-semibold">
          {MONTHS[cur.m]} {cur.y}
        </div>
        <button type="button" aria-label="Mese dopo" disabled={page >= months.length - 1} onClick={() => setPage(page + 1)} className={nav}>
          ›
        </button>
      </div>
      <div className="grid grid-cols-7 gap-1.5 text-center text-[11px] font-semibold uppercase tracking-wide text-slate-500">
        {WEEK.map((w) => (
          <div key={w} className="py-1">
            {w}
          </div>
        ))}
      </div>
      <div className="grid grid-cols-7 gap-1.5">
        {cells.map((c, i) => {
          if (!c) return <div key={i} />;
          const p = placesOf(byDate.get(c));
          const open = !!p && p.free > 0;
          const sel = value === c;
          const here = current === c;
          return (
            <button
              key={c}
              type="button"
              disabled={!open && !here}
              aria-pressed={sel}
              aria-label={`${longDay(c)}${p ? (p.free ? `, ${p.free} posti liberi` : ", pieno") : ", chiuso"}`}
              onClick={() => onChange(c)}
              className={`flex h-[62px] flex-col items-center justify-center rounded-xl text-sm tabular-nums transition-colors ${
                sel
                  ? "bg-blue-700 font-semibold text-white shadow-sm"
                  : open
                    ? "bg-white font-semibold ring-1 ring-slate-200 hover:bg-blue-50 hover:ring-blue-600 dark:bg-slate-900 dark:ring-slate-700 dark:hover:bg-slate-800"
                    : p
                      ? "bg-red-50/60 text-slate-400 dark:bg-red-950/20"
                      : "text-slate-300 dark:text-slate-700"
              } ${here && !sel ? "ring-2 ring-emerald-600" : ""} ${c === today && !sel ? "underline decoration-2 underline-offset-4" : ""}`}
            >
              <span className="text-base leading-none">{Number(c.slice(8))}</span>
              {p && (
                <span className={`mt-1.5 text-[10.5px] font-medium leading-none ${sel ? "text-blue-50" : p.free ? "text-slate-500" : "text-red-600"}`}>
                  {here && !sel ? "ora qui" : p.free ? `${p.free} liberi` : "pieno"}
                </span>
              )}
              {p && (
                <span className="mt-1 flex gap-[3px]" aria-hidden>
                  {Array.from({ length: Math.min(p.capacity, 8) }, (_, k) => (
                    <span key={k} className={`h-1 w-1 rounded-full ${k < p.capacity - p.free ? (sel ? "bg-white" : "bg-blue-700") : sel ? "bg-white/35" : "bg-slate-200 dark:bg-slate-700"}`} />
                  ))}
                </span>
              )}
            </button>
          );
        })}
      </div>
    </div>
  );
}
