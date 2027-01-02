"use client";

import { useCallback, useState } from "react";
import { Button, ErrorNote } from "../ui";
import { errorText } from "../admin/api";
import { bookingText, OrderCard, type Order, type View } from "./arrivals";
import { Combobox, Counter, Dialog, Section } from "./dialog";
import { StoreBadge } from "./order-board";
import { Card, Loading, PageTitle, useLoad, useStore } from "./store-app";

/**
 * «Calendario» (2026-12-21): the unloading bookings of the store's dock as a calendar — Settimana (default: six days,
 * each box = one day with who is booked and the places left), Mese (how busy the month is), Giorno (the day's list,
 * with the orders still to book on the side). At SAN FILIPPO the BMS trucks are there too.
 * A booking opens its orders on the right (Sposta / Annulla / Registra arrivo); «+ Prenota» on a day books that day
 * in a window in the middle of the screen (2026-12-26: 5 places a day, no morning / afternoon).
 */

interface CalSlot {
  slot: "am" | "pm" | "day";
  time: string;
  endTime: string;
  capacity: number;
  free: number;
}
interface CalBooking {
  id: number;
  code: string;
  status: string;
  date: string;
  slot: "am" | "pm" | "day" | null;
  time: string;
  endTime: string;
  entityCode: number | null;
  store: string;
  supplier: string;
  carrier: string;
  pallets: number;
  parcels: number;
  orderNo: string | null;
  orders: {
    id: number;
    orderNo: string | null;
    store: string;
    boxes: number;
    isOpen: boolean;
  }[];
}
interface Cal {
  today: string;
  from: string;
  days: { date: string; slots: CalSlot[] }[];
  bookings: CalBooking[];
}
type Mode = "month" | "week" | "day";

const WEEK = ["Lun", "Mar", "Mer", "Gio", "Ven", "Sab", "Dom"];
const MONTHS = ["gennaio", "febbraio", "marzo", "aprile", "maggio", "giugno", "luglio", "agosto", "settembre", "ottobre", "novembre", "dicembre"];
const DAYS = ["Domenica", "Lunedì", "Martedì", "Mercoledì", "Giovedì", "Venerdì", "Sabato"];
const MODE_KEY = "negozio.calendario.vista";

const utc = (ymd: string) => new Date(`${ymd}T12:00:00Z`);
const ymdOf = (d: Date) => d.toISOString().slice(0, 10);
const plus = (ymd: string, n: number) => {
  const d = utc(ymd);
  d.setUTCDate(d.getUTCDate() + n);
  return ymdOf(d);
};
const monday = (ymd: string) => plus(ymd, -((utc(ymd).getUTCDay() + 6) % 7));
const firstOfMonth = (ymd: string) => `${ymd.slice(0, 8)}01`;
const dm = (ymd: string) => `${Number(ymd.slice(8, 10))}`;
const DONE = ["completed", "arrived", "unloading"];

/** The first day and how many days each view loads. */
function range(mode: Mode, anchor: string): [string, number] {
  if (mode === "day") return [anchor, 1];
  if (mode === "week") return [monday(anchor), 7];
  return [monday(firstOfMonth(anchor)), 42];
}

function title(mode: Mode, anchor: string) {
  const d = utc(anchor);
  if (mode === "day") return `${DAYS[d.getUTCDay()].slice(0, 3)} ${d.getUTCDate()} ${MONTHS[d.getUTCMonth()]} ${d.getUTCFullYear()}`;
  if (mode === "month") return `${MONTHS[d.getUTCMonth()].replace(/^./, (c) => c.toUpperCase())} ${d.getUTCFullYear()}`;
  const a = utc(monday(anchor));
  const b = utc(plus(monday(anchor), 5));
  return a.getUTCMonth() === b.getUTCMonth()
    ? `${a.getUTCDate()} – ${b.getUTCDate()} ${MONTHS[b.getUTCMonth()]} ${b.getUTCFullYear()}`
    : `${a.getUTCDate()} ${MONTHS[a.getUTCMonth()]} – ${b.getUTCDate()} ${MONTHS[b.getUTCMonth()]} ${b.getUTCFullYear()}`;
}

const freeText = (s: CalSlot | undefined) => (!s ? "Chiuso" : s.free === 0 ? "Pieno" : `${s.free} / ${s.capacity} liberi`);
const load = (b: CalBooking) => [b.pallets ? `${b.pallets} banc.` : null, b.parcels ? `${b.parcels} colli` : null].filter(Boolean).join(" · ");

function Chip({ b, home, showStore, selected, onPick }: { b: CalBooking; home: number; showStore: boolean; selected: boolean; onPick: () => void }) {
  const done = DONE.includes(b.status);
  return (
    <button
      type="button"
      onClick={onPick}
      aria-pressed={selected}
      className={`w-full rounded-md border-l-[3px] px-2 py-1 text-left text-[11.5px] ${
        done ? "border-l-emerald-600 bg-emerald-50 dark:bg-emerald-950/40" : b.status === "requested" ? "border-l-amber-500 bg-amber-50 dark:bg-amber-950/40" : "border-l-blue-700 bg-blue-50 dark:bg-blue-950/40"
      } ${selected ? "ring-2 ring-blue-700" : ""}`}
    >
      <div className="truncate text-xs font-bold">{b.supplier}</div>
      <div className="flex items-center gap-1 whitespace-nowrap text-slate-600 dark:text-slate-300">
        {showStore && b.store && b.entityCode !== home && <StoreBadge name={b.store} other />}
        <span className="truncate">{done ? (b.status === "completed" ? "arrivato" : "al molo") : b.status === "requested" ? "da confermare" : load(b)}</span>
      </div>
    </button>
  );
}

const norm = (x: string) => x.toUpperCase().replace(/\s+/g, " ").trim();

/**
 * «+ Prenota» on a day (2026-12-26): one window in the middle — the supplier from a drop-down list (orders on their
 * way first; any other supplier too), its orders on the same truck ticked, colli / bancali from 0, «Prenota».
 */
function BookHere({ date, data, dock, home, onDone, onCancel }: { date: string; data: View; dock: { code: number; name: string }[]; home: number; onDone: (t: string) => void; onCancel: () => void }) {
  const { post } = useStore();
  const [q, setQ] = useState("");
  const [supplier, setSupplier] = useState<string | null>(null);
  const [ticked, setTicked] = useState<number[]>([]);
  const [forStore, setForStore] = useState(home);
  const [colli, setColli] = useState(0);
  const [pallets, setPallets] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const when = `${DAYS[utc(date).getUTCDay()].toLowerCase()} ${dm(date)} ${MONTHS[utc(date).getUTCMonth()]}`;
  const bySupplier = new Map<string, Order[]>();
  for (const o of data.open) bySupplier.set(norm(o.supplier), [...(bySupplier.get(norm(o.supplier)) ?? []), o]);
  const options = [
    ...[...bySupplier.values()]
      .sort((a, b) => Number(a.every((o) => !!o.booking)) - Number(b.every((o) => !!o.booking)) || a[0].supplier.localeCompare(b[0].supplier))
      .map((os) => ({
        value: os[0].supplier,
        sub: [os.length === 1 ? (os[0].orderNo ? `Ordine ${os[0].orderNo}` : "1 ordine") : `${os.length} ordini`, os.reduce((n, o) => n + o.boxes, 0) ? `${Math.round(os.reduce((n, o) => n + o.boxes, 0))} colli` : null]
          .filter(Boolean)
          .join(" · "),
        tag: os.some((o) => !o.booking) ? (
          <span className="shrink-0 rounded-full bg-amber-100 px-2 py-0.5 text-[11px] font-semibold text-amber-900">Da prenotare</span>
        ) : (
          <span className="shrink-0 rounded-full bg-emerald-100 px-2 py-0.5 text-[11px] font-semibold text-emerald-900">Prenotato</span>
        ),
      })),
    ...(data.suppliers ?? []).filter((x) => !bySupplier.has(norm(x))).map((x) => ({ value: x, sub: "Nessun ordine aperto" })),
  ];
  const orders = supplier ? (bySupplier.get(norm(supplier)) ?? []) : [];
  function choose(name: string) {
    setSupplier(name);
    setQ(name);
    const os = bySupplier.get(norm(name)) ?? [];
    setTicked(os.map((o) => o.id));
  }
  async function book() {
    if (!supplier) return;
    setBusy(true);
    setError(null);
    let ids = orders.filter((o) => ticked.includes(o.id)).map((o) => o.id);
    if (!ids.length) {
      const m = await post<{ id: number }>("arrivals/manual", {
        supplier,
        note: "Prenotato dal calendario",
        entityCode: forStore !== home ? forStore : undefined,
      });
      if (!m.ok) return (setBusy(false), setError(errorText(m)));
      ids = [m.data.id];
    }
    const r = await post<{ moved: boolean }>(`arrivals/${ids[0]}/booking`, {
      date,
      slot: "day",
      colli,
      pallets,
      also: ids.slice(1),
    });
    setBusy(false);
    if (!r.ok) return setError(errorText(r));
    onDone(`${supplier}: scarico ${r.data.moved ? "spostato a" : "prenotato per"} ${when}.`);
  }
  const box = "rounded-xl border border-slate-200 bg-white dark:border-slate-700 dark:bg-slate-900";
  return (
    <Dialog
      title="Prenota scarico"
      sub={<span className="first-letter:uppercase">{when}</span>}
      onClose={onCancel}
      footer={
        <>
          <Button variant="secondary" onClick={onCancel} disabled={busy}>
            Chiudi
          </Button>
          <Button onClick={book} disabled={!supplier || busy || (orders.length > 0 && ticked.length === 0)}>
            {busy ? "Prenotazione…" : `Prenota ${when}`}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-6">
        <Section label="Fornitore">
          {supplier ? (
            <div className={box}>
              <div className="flex items-center gap-3 px-4 py-3">
                <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-blue-50 text-sm font-bold text-blue-800 dark:bg-blue-950 dark:text-blue-200">{supplier.slice(0, 2)}</span>
                <span className="min-w-0 flex-1">
                  <span className="block truncate text-base font-bold">{supplier}</span>
                  <span className="block text-xs text-slate-500">{orders.length ? (orders.length > 1 ? `${orders.length} ordini · stesso camion` : "1 ordine") : "Nessun ordine in elenco: lo aggiungo e lo prenoto"}</span>
                </span>
                <button type="button" onClick={() => (setSupplier(null), setTicked([]))} className="text-sm font-semibold text-blue-700 hover:underline dark:text-blue-400">
                  Cambia
                </button>
              </div>
              {orders.map((o) => (
                <label key={o.id} className="flex cursor-pointer items-center gap-3 border-t border-slate-100 px-4 py-2.5 text-sm dark:border-slate-800">
                  <input type="checkbox" className="h-4 w-4 accent-blue-700" checked={ticked.includes(o.id)} onChange={(e) => setTicked(e.target.checked ? [...ticked, o.id] : ticked.filter((x) => x !== o.id))} />
                  <span className="font-medium">{o.orderNo ? `Ordine ${o.orderNo}` : "Ordine"}</span>
                  {dock.length > 1 && o.entityCode !== home && <StoreBadge name={o.store} other />}
                  <span className="ml-auto text-xs text-slate-500">{[o.boxes ? `${Math.round(o.boxes)} colli` : null, o.booking ? `ora ${bookingText(o.booking)} · si sposta` : null].filter(Boolean).join(" · ")}</span>
                </label>
              ))}
              {orders.length === 0 && dock.length > 1 && (
                <div className="flex items-center gap-2 border-t border-slate-100 px-4 py-2.5 text-sm dark:border-slate-800">
                  <span className="text-slate-500">Per</span>
                  {dock.map((d) => (
                    <button
                      key={d.code}
                      type="button"
                      onClick={() => setForStore(d.code)}
                      aria-pressed={forStore === d.code}
                      className={`min-h-8 rounded-full border px-3 text-sm ${forStore === d.code ? "border-blue-700 bg-blue-700 text-white" : "border-slate-300 dark:border-slate-700"}`}
                    >
                      {d.name}
                    </button>
                  ))}
                </div>
              )}
            </div>
          ) : (
            <Combobox
              label="Fornitore"
              value={q}
              onChange={setQ}
              options={options}
              placeholder="Scrivi le prime lettere del fornitore"
              autoFocus
              showEmpty
              addLabel={(t) => `Nuovo fornitore «${t.toUpperCase()}»`}
              onPick={(v) => choose(v)}
            />
          )}
        </Section>
        <Section label="Se il fornitore lo dice">
          <div className="flex gap-3">
            <Counter label="Colli" value={colli} onChange={setColli} max={999} />
            <Counter label="Bancali" value={pallets} onChange={setPallets} max={33} />
          </div>
        </Section>
      </div>
      {error && (
        <div className="mt-4">
          <ErrorNote>{error}</ErrorNote>
        </div>
      )}
    </Dialog>
  );
}

export function CalendarView() {
  const { me, store, get } = useStore();
  const [mode, setMode] = useState<Mode>(() => {
    try {
      const m = localStorage.getItem(MODE_KEY);
      return m === "month" || m === "day" ? m : "week";
    } catch {
      return "week";
    }
  });
  const [anchor, setAnchor] = useState<string | null>(null);
  const [whoPicked, setWho] = useState<number | null>(null);
  const [picked, setPicked] = useState<number | null>(null);
  const [pickedOrder, setPickedOrder] = useState<number | null>(null);
  const [adding, setAdding] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const orders = useLoad<View>(useCallback(() => get("arrivals"), [get]));
  const today = orders.data?.today ?? null;
  const at = anchor ?? today;
  const [from, days] = at ? range(mode, at) : ["", 0];
  const cal = useLoad<Cal>(useCallback(() => (from ? get("calendar", { from, days: String(days) }) : Promise.resolve({ ok: false as const, status: 0, error: "" })), [get, from, days]));
  const data = orders.data;
  const c = cal.data && cal.data.from === from ? cal.data : null;
  const dock = data?.dock ?? [];
  // the filter belongs to the dock it was chosen on: after changing store it must not hide everything (2027-01-02)
  const who = dock.some((d) => d.code === whoPicked) ? whoPicked : null;
  const whoName = dock.find((d) => d.code === who)?.name;
  const bookings = (c?.bookings ?? []).filter((b) => who == null || b.entityCode === who || b.orders.some((o) => o.store === whoName));
  if (!data || !at) return <Loading error={orders.error} />;
  const canRegister = me.user.role !== "buyer";
  const showStore = dock.length > 1;
  const setView = (m: Mode) => {
    setMode(m);
    try {
      localStorage.setItem(MODE_KEY, m);
    } catch {}
  };
  const step = (dir: number) => {
    if (mode === "day") return setAnchor(plus(at, dir));
    if (mode === "week") return setAnchor(plus(at, dir * 7));
    const d = utc(at);
    d.setUTCDate(1);
    d.setUTCMonth(d.getUTCMonth() + dir);
    setAnchor(ymdOf(d));
  };
  const done = (t: string) => {
    setNotice(t);
    setAdding(null);
    setPicked(null);
    setPickedOrder(null);
    orders.reload();
    cal.reload();
  };
  // a day's places (older half-day data: summed)
  const slotOf = (date: string): CalSlot | undefined => {
    const ss = c?.days.find((d) => d.date === date)?.slots ?? [];
    return ss.length
      ? {
          slot: "day",
          time: ss[0].time,
          endTime: ss[ss.length - 1].endTime,
          capacity: ss.reduce((n, x) => n + x.capacity, 0),
          free: ss.reduce((n, x) => n + x.free, 0),
        }
      : undefined;
  };
  const at_ = (date: string) => bookings.filter((b) => b.date === date);
  const sel = picked == null ? null : (bookings.find((b) => b.id === picked) ?? null);
  const allOrders = [...data.open, ...data.recent];
  const selOrders = sel ? sel.orders.map((o) => allOrders.find((x) => x.id === o.id)).filter((x): x is Order => !!x) : pickedOrder != null ? allOrders.filter((x) => x.id === pickedOrder) : [];
  const pick = (id: number) => (setAdding(null), setPickedOrder(null), setPicked(picked === id ? null : id));
  const addAt = (date: string) => (setPicked(null), setPickedOrder(null), setAdding(date));
  const seg = (on: boolean) => `min-h-9 rounded-md px-3 text-sm font-semibold ${on ? "bg-white shadow-sm dark:bg-slate-800" : "text-slate-600 dark:text-slate-400"}`;
  const toBook = data.open.filter((o) => !o.booking && (who == null || o.entityCode === who));

  const addButton = (date: string, s: CalSlot | undefined) =>
    canRegister && s && s.free > 0 ? (
      <button
        type="button"
        onClick={() => addAt(date)}
        className="min-h-8 w-full rounded-md border border-dashed border-slate-300 text-xs font-bold text-blue-700 hover:bg-blue-50 dark:border-slate-700 dark:text-blue-400 dark:hover:bg-slate-800"
      >
        + Prenota
      </button>
    ) : null;

  // --------------------------------------------------------------- the views
  let body: React.ReactNode;
  if (!c) body = <Loading error={cal.error} />;
  else if (mode === "week") {
    const cols = Array.from({ length: 7 }, (_, i) => plus(from, i)).filter((d, i) => i < 6 || c.days.find((x) => x.date === d)?.slots.length || at_(d).length);
    body = (
      <div className="overflow-x-auto">
        <div
          className="grid min-w-[760px] gap-1.5"
          style={{
            gridTemplateColumns: `repeat(${cols.length}, minmax(0, 1fr))`,
          }}
        >
          {cols.map((d) => (
            <button
              key={d}
              type="button"
              onClick={() => (setAnchor(d), setView("day"))}
              className={`flex items-center justify-between rounded-lg border px-2.5 py-1.5 text-sm ${d === today ? "border-blue-700 bg-blue-700 text-white" : "border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900"}`}
            >
              <b>
                {WEEK[(utc(d).getUTCDay() + 6) % 7]} {dm(d)}
              </b>
              {d === today && <span className="text-xs text-blue-100">Oggi</span>}
            </button>
          ))}
          {cols.map((d) => {
            const s = slotOf(d);
            const bs = at_(d);
            const closed = !s && bs.length === 0;
            return (
              <div
                key={d + "box"}
                className={`flex min-h-[340px] flex-col gap-1 rounded-lg border p-1.5 ${
                  closed
                    ? "border-slate-200 bg-[repeating-linear-gradient(135deg,#f1f5f9_0_8px,#f8fafc_8px_16px)] dark:border-slate-800 dark:bg-none dark:bg-slate-900/40"
                    : "border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900"
                }`}
              >
                {bs.map((b) => (
                  <Chip key={b.id} b={b} home={store.code} showStore={showStore} selected={picked === b.id} onPick={() => pick(b.id)} />
                ))}
                <div className={`mt-auto pt-1 text-center text-[11px] font-bold ${!s ? "text-slate-400" : s.free === 0 ? "text-red-700 dark:text-red-400" : "text-emerald-700 dark:text-emerald-400"}`}>
                  {s || bs.length === 0 ? freeText(s) : d < (today ?? "") ? "" : "Chiuso"}
                </div>
                {addButton(d, s)}
              </div>
            );
          })}
        </div>
      </div>
    );
  } else if (mode === "month") {
    const month = at.slice(0, 7);
    body = (
      <div className="grid grid-cols-7 gap-1">
        {WEEK.map((w) => (
          <div key={w} className="px-1.5 text-xs font-bold text-slate-500">
            {w}
          </div>
        ))}
        {Array.from({ length: 42 }, (_, i) => plus(from, i)).map((d) => {
          const other = d.slice(0, 7) !== month;
          const bs = at_(d);
          const slots = c.days.find((x) => x.date === d)?.slots ?? [];
          const cap = slots.reduce((n, s) => n + s.capacity, 0);
          const free = slots.reduce((n, s) => n + s.free, 0);
          const past = !!today && d < today;
          const closed = !past && slots.length === 0;
          return (
            <button
              key={d}
              type="button"
              onClick={() => (setAnchor(d), setView("day"))}
              className={`flex h-24 flex-col gap-0.5 overflow-hidden rounded-lg border p-1.5 text-left text-[11px] sm:h-28 ${other ? "opacity-40" : ""} ${
                d === today ? "border-2 border-blue-700" : "border-slate-200 dark:border-slate-800"
              } ${closed && !other ? "bg-[repeating-linear-gradient(135deg,#f1f5f9_0_8px,#f8fafc_8px_16px)] dark:bg-none dark:bg-slate-900/40" : past ? "bg-slate-50 dark:bg-slate-900/60" : "bg-white dark:bg-slate-900"}`}
            >
              <div className="flex justify-between text-xs">
                <b className={d === today ? "rounded-full bg-blue-700 px-1.5 text-white" : ""}>{dm(d)}</b>
                {closed && !other && <span className="text-slate-400">Chiuso</span>}
              </div>
              {bs.slice(0, 3).map((b) => (
                <span
                  key={b.id}
                  className={`truncate rounded px-1 font-bold ${DONE.includes(b.status) ? "bg-emerald-50 text-emerald-800 dark:bg-emerald-950/50 dark:text-emerald-200" : "bg-blue-50 text-blue-900 dark:bg-blue-950/50 dark:text-blue-200"}`}
                >
                  {b.supplier}
                </span>
              ))}
              {bs.length > 3 && <span className="font-semibold text-slate-500">+{bs.length - 3} altri</span>}
              {cap > 0 && (
                <span className="mt-auto">
                  <span className="block h-1 rounded bg-slate-200 dark:bg-slate-700">
                    <span
                      className="block h-1 rounded bg-blue-700"
                      style={{
                        width: `${Math.round(((cap - free) / cap) * 100)}%`,
                      }}
                    />
                  </span>
                  <span className="text-[10px] text-slate-500">{free === 1 ? "1 posto libero" : `${free} posti liberi`}</span>
                </span>
              )}
            </button>
          );
        })}
      </div>
    );
  } else {
    body = (
      <div className="grid gap-3 lg:grid-cols-[minmax(0,1fr)_280px]">
        <div className="flex flex-col gap-3">
          {[at].map((h) => {
            const s = slotOf(at);
            const bs = at_(at);
            return (
              <Card key={h} className="p-4">
                <div className="mb-1 flex items-center gap-2">
                  <b className="text-base">Scarichi del giorno</b>
                  {s && (
                    <span className="text-sm text-slate-500">
                      {s.time}–{s.endTime}
                    </span>
                  )}
                  <span
                    className={`ml-auto rounded-full px-2.5 py-0.5 text-xs font-bold ${!s ? "bg-slate-100 text-slate-500 dark:bg-slate-800" : s.free === 0 ? "bg-red-100 text-red-800" : "bg-emerald-100 text-emerald-800 dark:bg-emerald-950 dark:text-emerald-200"}`}
                  >
                    {s ? (s.free === 0 ? "Pieno" : `${s.free} posti liberi su ${s.capacity}`) : bs.length ? "" : "Chiuso"}
                  </span>
                </div>
                {bs.length === 0 && <p className="py-2 text-sm text-slate-500">Nessuno scarico prenotato.</p>}
                {bs.map((b) => (
                  <button
                    key={b.id}
                    type="button"
                    onClick={() => pick(b.id)}
                    className={`flex w-full items-center gap-3 border-t border-slate-100 py-2.5 text-left dark:border-slate-800 ${picked === b.id ? "bg-blue-50 dark:bg-blue-950/40" : "hover:bg-slate-50 dark:hover:bg-slate-800/60"}`}
                  >
                    <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-indigo-100 text-xs font-extrabold text-indigo-800 dark:bg-indigo-950 dark:text-indigo-200">
                      {b.supplier.slice(0, 2)}
                    </span>
                    <span className="min-w-0 flex-1">
                      <span className="flex flex-wrap items-center gap-1.5 font-bold">
                        {b.supplier}
                        {showStore && b.store && b.entityCode !== store.code && <StoreBadge name={b.store} other />}
                        <span
                          className={`rounded-full px-2 py-0.5 text-[11px] font-bold ${DONE.includes(b.status) ? "bg-emerald-100 text-emerald-800" : b.status === "requested" ? "bg-amber-100 text-amber-900" : "bg-blue-100 text-blue-900"}`}
                        >
                          {b.status === "completed" ? "Arrivato" : DONE.includes(b.status) ? "Al molo" : b.status === "requested" ? "Da confermare" : "Prenotato"}
                        </span>
                      </span>
                      <span className="block truncate text-xs text-slate-500">
                        {[b.orders.length ? b.orders.map((o) => `Ordine ${o.orderNo ?? ""}${showStore ? ` (${o.store})` : ""}`).join(" + ") : b.orderNo ? `Ordine ${b.orderNo}` : null, load(b), `codice ${b.code}`]
                          .filter(Boolean)
                          .join(" · ")}
                      </span>
                    </span>
                  </button>
                ))}
                {addButton(at, s) && <div className="mt-2">{addButton(at, s)}</div>}
              </Card>
            );
          })}
        </div>
        <Card className="self-start p-4">
          <div className="flex items-center">
            <b>Da prenotare</b>
            <span className="ml-auto rounded-full bg-amber-100 px-2 text-xs font-bold text-amber-900">{toBook.length}</span>
          </div>
          <p className="mb-1 text-xs text-slate-500">Ordini in arrivo senza scarico prenotato</p>
          {toBook.slice(0, 15).map((o) => (
            <button
              key={o.id}
              type="button"
              onClick={() => (setPicked(null), setAdding(null), setPickedOrder(o.id))}
              className={`block w-full border-t border-slate-100 py-2 text-left text-sm dark:border-slate-800 ${pickedOrder === o.id ? "bg-blue-50 dark:bg-blue-950/40" : ""}`}
            >
              <span className="flex items-center gap-1.5 font-semibold">
                <span className="truncate">{o.supplier}</span>
                {showStore && o.entityCode !== store.code && <StoreBadge name={o.store} other />}
              </span>
              <span className={`text-xs ${o.late ? "text-red-700" : "text-slate-500"}`}>
                {[o.boxes ? `${Math.round(o.boxes)} colli` : null, o.late ? "in ritardo" : o.expected ? `previsto ${dm(o.expected)}/${o.expected.slice(5, 7)}` : null].filter(Boolean).join(" · ")}
              </span>
            </button>
          ))}
        </Card>
      </div>
    );
  }

  const panel =
    sel || selOrders.length ? (
      <div className="flex flex-col gap-3">
        {sel && (
          <Card className="p-4">
            <div className="flex items-start justify-between gap-2">
              <div className="min-w-0">
                <h2 className="truncate text-lg font-bold">{sel.supplier}</h2>
                <p className="text-sm text-slate-500">
                  {[`${DAYS[utc(sel.date).getUTCDay()]} ${dm(sel.date)}/${sel.date.slice(5, 7)}`, sel.slot === "am" ? "Mattina" : sel.slot === "pm" ? "Pomeriggio" : null, `codice ${sel.code}`]
                    .filter(Boolean)
                    .join(" · ")}
                </p>
              </div>
              <button type="button" onClick={() => setPicked(null)} aria-label="Chiudi" className="min-h-9 rounded-md px-2 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800">
                ✕
              </button>
            </div>
            <p className="mt-2 text-sm">
              {[load(sel), sel.carrier && sel.carrier !== sel.supplier ? `trasportatore ${sel.carrier}` : null, showStore && sel.store ? `per ${sel.store}` : null].filter(Boolean).join(" · ") || "—"}
            </p>
            {selOrders.length === 0 && (
              <p className="mt-2 text-sm text-slate-500">
                Prenotato dal trasportatore sul sito
                {sel.orderNo ? ` con l'ordine ${sel.orderNo}` : ""}: nessun ordine del negozio collegato.
              </p>
            )}
          </Card>
        )}
        {selOrders.map((o) => (
          <div key={o.id}>
            {sel && sel.orders.length > 1 && <div className="mb-1 px-1 text-xs font-bold uppercase text-slate-500">{showStore ? o.store : `Ordine ${o.orderNo ?? ""}`}</div>}
            <OrderCard o={o} inPanel={!!sel} canRegister={canRegister && o.isOpen} receivers={data.receivers ?? []} onDone={done} />
          </div>
        ))}
      </div>
    ) : null;

  return (
    <>
      <PageTitle
        title="Calendario scarichi"
        sub={`${store.name}${
          showStore
            ? ` · con ${dock
                .filter((d) => d.code !== store.code)
                .map((d) => d.name)
                .join(", ")} (stesso scarico)`
            : ""
        }`}
      />
      {notice && (
        <div role="status" className="mb-4 rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-emerald-900 dark:border-emerald-900 dark:bg-emerald-950/50 dark:text-emerald-100">
          {notice}
        </div>
      )}
      <div className="mb-3 flex flex-wrap items-center gap-2">
        <div role="tablist" aria-label="Vista" className="inline-flex rounded-lg bg-slate-200 p-1 dark:bg-slate-900">
          {(
            [
              ["month", "Mese"],
              ["week", "Settimana"],
              ["day", "Giorno"],
            ] as const
          ).map(([m, label]) => (
            <button key={m} role="tab" aria-selected={mode === m} className={seg(mode === m)} onClick={() => setView(m)}>
              {label}
            </button>
          ))}
        </div>
        <Button variant="secondary" className="min-h-10 px-3" onClick={() => step(-1)} aria-label="Indietro">
          ‹
        </Button>
        <Button variant="secondary" className="min-h-10 px-3" onClick={() => setAnchor(today)}>
          Oggi
        </Button>
        <Button variant="secondary" className="min-h-10 px-3" onClick={() => step(1)} aria-label="Avanti">
          ›
        </Button>
        <b className="whitespace-nowrap text-base first-letter:uppercase">{title(mode, at)}</b>
        {showStore && (
          <div role="tablist" aria-label="Negozio" className="ml-auto inline-flex rounded-lg bg-slate-200 p-1 dark:bg-slate-900">
            <button role="tab" aria-selected={who == null} className={seg(who == null)} onClick={() => setWho(null)}>
              Tutti
            </button>
            {dock.map((d) => (
              <button key={d.code} role="tab" aria-selected={who === d.code} className={seg(who === d.code)} onClick={() => setWho(d.code)}>
                {d.name}
              </button>
            ))}
          </div>
        )}
      </div>
      <div className="min-w-0">{body}</div>
      {/* the detail slides in on the right, over the calendar (the week keeps its width) */}
      {panel && (
        <aside aria-label="Dettaglio" className="fixed inset-y-0 right-0 z-30 w-full overflow-y-auto border-l border-slate-200 bg-slate-50 p-3 shadow-2xl sm:w-[380px] dark:border-slate-800 dark:bg-slate-950">
          {!sel && (
            <div className="mb-2 flex justify-end">
              <Button variant="secondary" className="min-h-9 px-3" onClick={() => setPickedOrder(null)}>
                Chiudi
              </Button>
            </div>
          )}
          {panel}
        </aside>
      )}
      {adding && <BookHere key={adding} date={adding} data={data} dock={dock} home={store.code} onDone={done} onCancel={() => setAdding(null)} />}
    </>
  );
}
