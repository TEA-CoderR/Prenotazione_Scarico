"use client";

import type { ReactNode } from "react";
import { boardLanes, cardHint, LANES, timeline, type BoardOrder, type Lane, type Tone } from "@/lib/store/order-board";

/**
 * «Ordini» as a board (2026-12-21), like the purchasing program's order tracking board: four lanes, one card per
 * order (supplier · amount · store · ordered / boxes · what is next), the late ones with a red edge. A card opens the
 * order on the right (`detail`): steps, booking, delivery and its buttons.
 */

export interface BoardCardOrder extends BoardOrder {
  amount: number | null;
  boxes: number;
  orderNo: string | null;
  entityCode?: number;
  store?: string;
}

const LANE_DOT: Record<Lane, string> = { ordered: "bg-violet-600", confirmed: "bg-cyan-600", shipped: "bg-amber-500", arrived: "bg-emerald-600" };
export const TONE_TEXT: Record<Tone, string> = {
  muted: "text-slate-500",
  accent: "text-blue-700 dark:text-blue-400",
  warn: "text-amber-700 dark:text-amber-400",
  err: "text-red-700 dark:text-red-400",
  ok: "text-emerald-700 dark:text-emerald-400",
};
const euro0 = (n: number | null) => (n == null ? "" : new Intl.NumberFormat("it-IT", { style: "currency", currency: "EUR", maximumFractionDigits: 0 }).format(n));
const dm = (ymd: string | null) => (ymd ? `${ymd.slice(8, 10)}/${ymd.slice(5, 7)}` : "");

export function StoreBadge({ name, other }: { name: string; other: boolean }) {
  return (
    <span
      className={`shrink-0 rounded-full px-2 py-0.5 text-[11px] font-bold ${other ? "bg-violet-100 text-violet-800 dark:bg-violet-950 dark:text-violet-200" : "bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-200"}`}
    >
      {name}
    </span>
  );
}

function BoardCard({ o, today, home, showStore, selected, onPick }: { o: BoardCardOrder; today: string; home: number; showStore: boolean; selected: boolean; onPick: () => void }) {
  const [hint, tone] = cardHint(o, today);
  const alert = o.status === "stuck" || (o.late && o.isOpen);
  const arrivedOn = o.receipts[0]?.at?.slice(0, 10) ?? null;
  return (
    <button
      type="button"
      onClick={onPick}
      aria-pressed={selected}
      className={`w-full rounded-lg border bg-white px-2.5 py-2 text-left text-xs transition-shadow hover:shadow-sm dark:bg-slate-900 ${
        selected ? "border-blue-700 ring-2 ring-blue-200 dark:ring-blue-900" : "border-slate-200 dark:border-slate-800"
      } ${alert ? "border-l-[3px] border-l-red-600" : ""}`}
    >
      <div className="flex items-baseline justify-between gap-2">
        <span className="truncate text-[13px] font-bold">{o.supplier}</span>
        {o.amount != null && <span className="shrink-0 tabular-nums font-semibold text-slate-600 dark:text-slate-300">{euro0(o.amount)}</span>}
      </div>
      <div className="mt-1 flex items-center gap-1.5 whitespace-nowrap text-slate-500">
        {/* only the other store of the dock gets a badge (BMS at SAN FILIPPO): the store's own orders need none */}
        {showStore && o.store && o.entityCode !== home && <StoreBadge name={o.store} other />}
        <span className="truncate">{laneLabel(o) === "arrived" && arrivedOn ? `arrivato ${dm(arrivedOn)}` : `${dm(o.orderedOn)}${o.boxes ? ` · ${Math.round(o.boxes)} colli` : ""}`}</span>
      </div>
      <div className={`mt-1 text-[11.5px] font-semibold ${TONE_TEXT[tone]}`}>{hint}</div>
    </button>
  );
}

const laneLabel = (o: BoardCardOrder) => (!o.isOpen && o.receipts.length ? "arrived" : "");

/** The steps of one order, as in the program's detail (Ordinato → … → Arrivato). */
export function Steps({ o, today }: { o: BoardOrder; today: string }) {
  const steps = timeline(o, today);
  return (
    <ol className="flex flex-col">
      {steps.map((s, i) => (
        <li key={s.name} className="flex gap-3 text-sm">
          <div className="flex w-4 flex-col items-center">
            <span
              className={`mt-0.5 h-3.5 w-3.5 shrink-0 rounded-full border-2 ${
                s.state === "done"
                  ? "border-emerald-600 bg-emerald-600"
                  : s.state === "now"
                    ? "border-blue-700 bg-white ring-2 ring-blue-200 dark:bg-slate-900 dark:ring-blue-900"
                    : s.state === "late"
                      ? "border-red-600 bg-white ring-2 ring-red-200 dark:bg-slate-900"
                      : "border-slate-300 bg-white dark:border-slate-600 dark:bg-slate-900"
              }`}
            />
            {i < steps.length - 1 && <span className={`w-0.5 flex-1 ${s.state === "done" ? "bg-emerald-200 dark:bg-emerald-900" : "bg-slate-200 dark:bg-slate-800"}`} />}
          </div>
          <div className="pb-3">
            <div className={`font-semibold ${s.state === "todo" ? "text-slate-400" : ""}`}>{s.name}</div>
            {s.sub && <div className={`text-xs ${s.state === "late" ? "text-red-700 dark:text-red-400" : "text-slate-500"}`}>{s.sub}</div>}
          </div>
        </li>
      ))}
    </ol>
  );
}

export function OrderBoard<T extends BoardCardOrder>({
  open,
  recent,
  today,
  home,
  showStore,
  selected,
  onPick,
  detail,
}: {
  open: T[];
  recent: T[];
  today: string;
  home: number;
  showStore: boolean;
  selected: number | null;
  onPick: (id: number | null) => void;
  detail: ReactNode;
}) {
  const lanes = boardLanes(open, recent);
  return (
    <div className={`grid gap-3 ${detail ? "xl:grid-cols-[minmax(0,1fr)_340px]" : ""}`}>
      <div className="grid grid-cols-2 gap-2 lg:grid-cols-4">
        {LANES.map(([k, name]) => (
          <section key={k} aria-label={name} className="flex min-w-0 flex-col gap-1.5 rounded-xl bg-slate-100 p-2 dark:bg-slate-900/60">
            <h2 className="flex items-center gap-2 px-1 pb-1 pt-0.5 text-[13px] font-bold">
              <span className={`h-2.5 w-2.5 rounded-full ${LANE_DOT[k]}`} aria-hidden />
              {name}
              <span className="ml-auto rounded-full bg-white px-2 text-xs font-semibold tabular-nums text-slate-600 dark:bg-slate-800 dark:text-slate-300">{lanes[k].length}</span>
            </h2>
            {lanes[k].length === 0 && <p className="px-1 py-3 text-center text-xs text-slate-400">—</p>}
            {lanes[k].map((o) => (
              <BoardCard key={o.id} o={o} today={today} home={home} showStore={showStore} selected={selected === o.id} onPick={() => onPick(selected === o.id ? null : o.id)} />
            ))}
          </section>
        ))}
      </div>
      {detail && <div className="xl:sticky xl:top-4 xl:self-start">{detail}</div>}
    </div>
  );
}
