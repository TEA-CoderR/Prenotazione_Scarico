"use client";

import { useEffect, useId, useMemo, useRef, useState, type ReactNode } from "react";
import { createPortal } from "react-dom";

/**
 * The pieces of «Prenota scarico» and «Registra arrivo» on the store site (2026-12-26, the user: «点击预约卸货或者确认收货，
 * 页面全是挤在右下角» — they opened inside the narrow side panel): a window in the middle of the screen, a field with a
 * drop-down list of names (SAI → SAIS…, RONA → RONALDO), the days with the places left, a − / + counter starting at 0.
 */

// ---------------------------------------------------------------- the window
export function Dialog({ title, sub, onClose, footer, size = "md", children }: { title: ReactNode; sub?: ReactNode; onClose: () => void; footer?: ReactNode; size?: "md" | "lg"; children: ReactNode }) {
  const id = useId();
  useEffect(() => {
    const key = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    document.addEventListener("keydown", key);
    return () => document.removeEventListener("keydown", key);
  }, [onClose]);
  useEffect(() => {
    const overflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    return () => {
      document.body.style.overflow = overflow;
    };
  }, []);
  // opened by a click, so always in the browser
  if (typeof document === "undefined") return null;
  return createPortal(
    <div className="fixed inset-0 z-50 flex items-end justify-center bg-slate-900/45 backdrop-blur-[2px] sm:items-center sm:p-6" onMouseDown={(e) => e.target === e.currentTarget && onClose()}>
      <div
        role="dialog"
        aria-modal="true"
        aria-labelledby={id}
        className={`flex max-h-[94vh] w-full flex-col overflow-hidden rounded-t-2xl bg-white shadow-2xl sm:rounded-2xl dark:bg-slate-900 ${size === "lg" ? "sm:max-w-[920px]" : "sm:max-w-[680px]"}`}
      >
        <div className="flex items-start gap-3 border-b border-slate-100 px-6 pb-4 pt-5 dark:border-slate-800">
          <div className="min-w-0 flex-1">
            <h2 id={id} className="truncate text-xl font-bold tracking-tight">
              {title}
            </h2>
            {sub && <div className="mt-0.5 text-sm text-slate-500">{sub}</div>}
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Chiudi"
            className="-mr-2 flex h-10 w-10 items-center justify-center rounded-full text-slate-400 hover:bg-slate-100 hover:text-slate-700 dark:hover:bg-slate-800"
          >
            <svg viewBox="0 0 24 24" className="h-5 w-5" fill="none" stroke="currentColor" strokeWidth={2.2} strokeLinecap="round" aria-hidden>
              <path d="M6 6l12 12M18 6L6 18" />
            </svg>
          </button>
        </div>
        <div className="min-h-0 flex-1 overflow-y-auto px-6 py-5">{children}</div>
        {footer && <div className="flex flex-wrap items-center justify-end gap-2 border-t border-slate-100 bg-slate-50/70 px-6 py-4 dark:border-slate-800 dark:bg-slate-950/40">{footer}</div>}
      </div>
    </div>,
    document.body,
  );
}

/** A small grey title over a part of a window. */
export function Section({ label, right, children }: { label: ReactNode; right?: ReactNode; children: ReactNode }) {
  return (
    <section>
      <div className="mb-2 flex items-baseline justify-between gap-2">
        <h3 className="text-[13px] font-semibold text-slate-500">{label}</h3>
        {right && <div className="text-[13px] font-semibold text-blue-700 dark:text-blue-400">{right}</div>}
      </div>
      {children}
    </section>
  );
}

// ---------------------------------------------------------------- names with a drop-down list
const norm = (s: string) =>
  s
    .normalize("NFD")
    .replace(/[\u0300-\u036f]/g, "")
    .toUpperCase()
    .replace(/\s+/g, " ")
    .trim();

/** The names that fit what is typed, best first: starts with it, then a word starts with it, then it is inside (shorter first). */
export function suggest(all: string[], q: string, max = 8): string[] {
  const k = norm(q);
  if (!k) return all.slice(0, max);
  const rank = (n: string) => {
    const v = norm(n);
    if (v.startsWith(k)) return 0;
    if (v.split(/[\s.\-/&]+/).some((w) => w.startsWith(k))) return 1;
    return v.includes(k) ? 2 : -1;
  };
  return all
    .map((n) => [n, rank(n)] as const)
    .filter(([, r]) => r >= 0)
    .sort((a, b) => a[1] - b[1] || a[0].length - b[0].length || a[0].localeCompare(b[0]))
    .slice(0, max)
    .map(([n]) => n);
}

/** «SAIS» with the typed letters underlined. */
function Marked({ name, q }: { name: string; q: string }) {
  const k = norm(q);
  const i = k ? norm(name).indexOf(k) : -1;
  if (i < 0 || norm(name).length !== name.length) return <>{name}</>;
  return (
    <>
      {name.slice(0, i)}
      <span className="text-blue-700 underline decoration-2 underline-offset-[3px] dark:text-blue-400">{name.slice(i, i + k.length)}</span>
      {name.slice(i + k.length)}
    </>
  );
}

export interface ComboOption {
  value: string;
  sub?: string;
  tag?: ReactNode;
}

/**
 * A text field with its drop-down list under it (2026-12-26: «我需要的是那种下拉框！比如输入SAI，下面的下拉框会显示对应的供应商列表»).
 * Arrows + Enter or a click choose; `addLabel` adds a last line to take the typed text as it is.
 */
export function Combobox({
  value,
  onChange,
  options,
  placeholder,
  label,
  icon,
  addLabel,
  showEmpty = false,
  autoFocus,
  max = 8,
  onPick,
}: {
  value: string;
  onChange: (v: string) => void;
  options: ComboOption[];
  placeholder?: string;
  label: string;
  icon?: ReactNode;
  addLabel?: (typed: string) => string;
  showEmpty?: boolean;
  autoFocus?: boolean;
  max?: number;
  onPick?: (v: string, option: ComboOption | null) => void;
}) {
  const id = useId();
  const [open, setOpen] = useState(false);
  const [hi, setHi] = useState(0);
  const box = useRef<HTMLDivElement>(null);
  const byName = useMemo(() => new Map(options.map((o) => [o.value, o])), [options]);
  const names = useMemo(
    () =>
      suggest(
        options.map((o) => o.value),
        value,
        max,
      ),
    [options, value, max],
  );
  const exact = names.some((n) => norm(n) === norm(value));
  const add = addLabel && value.trim().length >= 2 && !exact ? addLabel(value.trim()) : null;
  const rows = value.trim() || showEmpty ? names : [];
  const count = rows.length + (add ? 1 : 0);
  const shown = open && count > 0 && !(exact && rows.length === 1);

  useEffect(() => {
    const out = (e: MouseEvent) => box.current && !box.current.contains(e.target as Node) && setOpen(false);
    document.addEventListener("mousedown", out);
    return () => document.removeEventListener("mousedown", out);
  }, []);

  function choose(k: number) {
    if (k < rows.length) {
      onChange(rows[k]);
      onPick?.(rows[k], byName.get(rows[k]) ?? null);
    } else if (add) {
      const v = value.trim();
      onChange(v);
      onPick?.(v, null);
    }
    setOpen(false);
  }

  return (
    <div ref={box} className="relative">
      <div className="flex h-12 items-center gap-2.5 rounded-xl border border-slate-300 bg-white px-3.5 transition-shadow focus-within:border-blue-700 focus-within:ring-4 focus-within:ring-blue-700/15 dark:border-slate-700 dark:bg-slate-900">
        {icon && <span className="text-slate-400">{icon}</span>}
        <input
          role="combobox"
          aria-label={label}
          aria-expanded={shown}
          aria-controls={`${id}-list`}
          aria-autocomplete="list"
          autoComplete="off"
          autoFocus={autoFocus}
          value={value}
          placeholder={placeholder}
          onFocus={() => setOpen(true)}
          onChange={(e) => (onChange(e.target.value), setOpen(true), setHi(0))}
          onKeyDown={(e) => {
            if (e.key === "ArrowDown") {
              e.preventDefault();
              setOpen(true);
              setHi((h) => Math.min(count - 1, h + 1));
            } else if (e.key === "ArrowUp") {
              e.preventDefault();
              setHi((h) => Math.max(0, h - 1));
            } else if (e.key === "Enter" && shown) {
              e.preventDefault();
              choose(hi);
            } else if (e.key === "Escape" && shown) {
              e.nativeEvent.stopImmediatePropagation();
              setOpen(false);
            }
          }}
          className="h-full min-w-0 flex-1 bg-transparent text-base outline-none placeholder:text-slate-400"
        />
        {value && (
          <button
            type="button"
            aria-label="Cancella"
            onClick={() => (onChange(""), setOpen(true))}
            className="flex h-7 w-7 items-center justify-center rounded-full text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
          >
            <svg viewBox="0 0 24 24" className="h-4 w-4" fill="none" stroke="currentColor" strokeWidth={2.4} strokeLinecap="round" aria-hidden>
              <path d="M7 7l10 10M17 7L7 17" />
            </svg>
          </button>
        )}
      </div>
      {shown && (
        <ul id={`${id}-list`} role="listbox" className="absolute inset-x-0 top-full z-20 mt-1.5 max-h-80 overflow-y-auto rounded-xl bg-white py-1 shadow-xl ring-1 ring-slate-900/10 dark:bg-slate-900 dark:ring-slate-700">
          {rows.map((n, k) => {
            const o = byName.get(n);
            return (
              <li
                key={n}
                role="option"
                aria-selected={k === hi}
                onMouseDown={(e) => (e.preventDefault(), choose(k))}
                onMouseEnter={() => setHi(k)}
                className={`flex cursor-pointer items-center gap-3 px-3.5 py-2.5 ${k === hi ? "bg-blue-50 dark:bg-blue-950/40" : ""}`}
              >
                <span className="min-w-0 flex-1">
                  <span className="block truncate font-semibold">
                    <Marked name={n} q={value} />
                  </span>
                  {o?.sub && <span className="block truncate text-xs text-slate-500">{o.sub}</span>}
                </span>
                {o?.tag}
              </li>
            );
          })}
          {add && (
            <li
              role="option"
              aria-selected={hi === rows.length}
              onMouseDown={(e) => (e.preventDefault(), choose(rows.length))}
              onMouseEnter={() => setHi(rows.length)}
              className={`cursor-pointer border-t border-slate-100 px-3.5 py-2.5 text-sm font-semibold text-blue-700 dark:border-slate-800 dark:text-blue-400 ${hi === rows.length ? "bg-blue-50 dark:bg-blue-950/40" : ""}`}
            >
              + {add}
            </li>
          )}
        </ul>
      )}
    </div>
  );
}

// ---------------------------------------------------------------- − 0 +
/** A − / + counter that starts at 0 (2026-12-26: «默认0，不用填数字»); the number can also be typed. */
export function Counter({ label, value, onChange, max }: { label: string; value: number; onChange: (n: number) => void; max: number }) {
  const btn = "flex h-10 w-10 items-center justify-center rounded-lg bg-slate-100 text-xl font-medium text-slate-700 hover:bg-slate-200 disabled:opacity-40 dark:bg-slate-800 dark:text-slate-200";
  return (
    <div className="flex-1 rounded-xl border border-slate-200 bg-white px-3 py-2.5 dark:border-slate-700 dark:bg-slate-900">
      <div className="text-[13px] font-semibold text-slate-500">{label}</div>
      <div className="mt-1.5 flex items-center justify-between gap-2">
        <button type="button" aria-label={`${label}: uno in meno`} className={btn} disabled={value <= 0} onClick={() => onChange(Math.max(0, value - 1))}>
          −
        </button>
        <input
          aria-label={label}
          inputMode="numeric"
          value={value}
          onFocus={(e) => e.target.select()}
          onChange={(e) => {
            const v = Number(e.target.value.replace(/\D/g, "") || 0);
            if (v <= max) onChange(v);
          }}
          className={`w-16 bg-transparent text-center text-2xl font-bold tabular-nums outline-none ${value === 0 ? "text-slate-300 dark:text-slate-600" : ""}`}
        />
        <button type="button" aria-label={`${label}: uno in più`} className={btn} disabled={value >= max} onClick={() => onChange(Math.min(max, value + 1))}>
          +
        </button>
      </div>
    </div>
  );
}
