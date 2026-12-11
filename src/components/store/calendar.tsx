"use client";

import { useMemo, useState } from "react";

/**
 * Month calendar for the unloading bookings (two months ahead). A day with free places is a filled button with
 * a dot for each open half day (green = places left, red = full); a closed day (weekend, holiday, past) is faded.
 * Picking a day shows Mattina / Pomeriggio with the places left.
 */

export interface CalSlot {
  slot: "am" | "pm";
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
export const HALF_TEXT = { am: "Mattina", pm: "Pomeriggio" } as const;
const DAY_NAMES = ["domenica", "lunedì", "martedì", "mercoledì", "giovedì", "venerdì", "sabato"];

const utc = (ymd: string) => new Date(`${ymd}T12:00:00Z`);
/** «giovedì 3 dicembre» */
export function longDay(ymd: string) {
  const d = utc(ymd);
  return `${DAY_NAMES[d.getUTCDay()]} ${d.getUTCDate()} ${MONTHS[d.getUTCMonth()].toLowerCase()}`;
}

export function BookingCalendar({
  days,
  today,
  value,
  onChange,
}: {
  days: CalDay[];
  today: string;
  value: { date: string; slot: "am" | "pm" } | null;
  onChange: (v: { date: string; slot: "am" | "pm" } | null) => void;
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
    const at = value ? utc(value.date) : utc(today);
    return Math.max(0, months.findIndex((o) => o.y === at.getUTCFullYear() && o.m === at.getUTCMonth()));
  });
  const [picked, setPicked] = useState<string | null>(value?.date ?? null);
  const cur = months[Math.min(page, months.length - 1)];
  if (!cur) return null;

  const first = new Date(Date.UTC(cur.y, cur.m, 1, 12));
  const lead = (first.getUTCDay() + 6) % 7; // Monday first
  const count = new Date(Date.UTC(cur.y, cur.m + 1, 0, 12)).getUTCDate();
  const cells: (string | null)[] = [...Array(lead).fill(null)];
  for (let d = 1; d <= count; d++) cells.push(`${cur.y}-${String(cur.m + 1).padStart(2, "0")}-${String(d).padStart(2, "0")}`);
  while (cells.length % 7) cells.push(null);
  const day = picked ? byDate.get(picked) : undefined;

  return (
    <div className="grid gap-4 md:grid-cols-[minmax(0,22rem)_1fr]">
      <div>
        <div className="mb-2 flex items-center justify-between">
          <button
            type="button"
            aria-label="Mese prima"
            disabled={page === 0}
            onClick={() => setPage(page - 1)}
            className="h-10 w-10 rounded-full text-xl text-slate-600 hover:bg-slate-100 disabled:opacity-30 dark:text-slate-300 dark:hover:bg-slate-800"
          >
            ‹
          </button>
          <div className="font-semibold">
            {MONTHS[cur.m]} {cur.y}
          </div>
          <button
            type="button"
            aria-label="Mese dopo"
            disabled={page >= months.length - 1}
            onClick={() => setPage(page + 1)}
            className="h-10 w-10 rounded-full text-xl text-slate-600 hover:bg-slate-100 disabled:opacity-30 dark:text-slate-300 dark:hover:bg-slate-800"
          >
            ›
          </button>
        </div>
        <div className="grid grid-cols-7 gap-1 text-center text-xs font-semibold uppercase tracking-wide text-slate-500">
          {WEEK.map((w) => (
            <div key={w} className="py-1">
              {w}
            </div>
          ))}
        </div>
        <div className="grid grid-cols-7 gap-1">
          {cells.map((c, i) => {
            if (!c) return <div key={i} />;
            const d = byDate.get(c);
            const open = !!d && d.slots.length > 0;
            const free = d ? d.slots.reduce((s, x) => s + x.free, 0) : 0;
            const sel = picked === c;
            return (
              <button
                key={c}
                type="button"
                disabled={!open}
                aria-pressed={sel}
                aria-label={`${longDay(c)}${open ? `, ${free} posti liberi` : ", chiuso"}`}
                onClick={() => (setPicked(c), onChange(null))}
                className={`relative flex aspect-square flex-col items-center justify-center rounded-xl text-sm tabular-nums transition-colors ${
                  sel
                    ? "bg-blue-700 font-semibold text-white"
                    : open
                      ? free
                        ? "bg-white font-medium ring-1 ring-slate-200 hover:bg-blue-50 dark:bg-slate-900 dark:ring-slate-700 dark:hover:bg-slate-800"
                        : "bg-slate-50 text-slate-400 ring-1 ring-slate-200 dark:bg-slate-900 dark:ring-slate-800"
                      : "text-slate-300 dark:text-slate-700"
                } ${c === today && !sel ? "outline outline-2 outline-blue-700/40" : ""}`}
              >
                {Number(c.slice(8))}
                {open && (
                  <span className="mt-0.5 flex gap-0.5">
                    {d!.slots.map((s) => (
                      <span key={s.slot} className={`h-1.5 w-1.5 rounded-full ${sel ? "bg-white" : s.free ? "bg-emerald-500" : "bg-red-400"}`} />
                    ))}
                  </span>
                )}
              </button>
            );
          })}
        </div>
      </div>

      <div className="flex flex-col justify-start">
        {day ? (
          <>
            <div className="mb-2 text-sm font-semibold capitalize">{longDay(day.date)}</div>
            <div className="flex flex-col gap-2">
              {(["am", "pm"] as const).map((h) => {
                const s = day.slots.find((x) => x.slot === h);
                const on = value?.date === day.date && value.slot === h;
                return (
                  <button
                    key={h}
                    type="button"
                    disabled={!s || s.free === 0}
                    aria-pressed={on}
                    onClick={() => onChange({ date: day.date, slot: h })}
                    className={`flex min-h-16 items-center justify-between rounded-xl border px-4 text-left transition-colors disabled:cursor-not-allowed disabled:opacity-40 ${
                      on ? "border-blue-700 bg-blue-50 ring-2 ring-blue-700/20 dark:bg-blue-950/40" : "border-slate-300 bg-white hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-900"
                    }`}
                  >
                    <span>
                      <span className="block font-semibold">{HALF_TEXT[h]}</span>
                      <span className="text-sm text-slate-500">{s ? `${s.time} – ${s.endTime}` : "chiuso"}</span>
                    </span>
                    {s && (
                      <span className={`rounded-full px-2.5 py-0.5 text-xs font-semibold ${s.free ? "bg-emerald-100 text-emerald-900 dark:bg-emerald-950 dark:text-emerald-200" : "bg-red-100 text-red-900"}`}>
                        {s.free ? `${s.free} ${s.free === 1 ? "posto libero" : "posti liberi"}` : "pieno"}
                      </span>
                    )}
                  </button>
                );
              })}
            </div>
          </>
        ) : (
          <p className="text-sm text-slate-500">Scegli il giorno sul calendario.</p>
        )}
      </div>
    </div>
  );
}
