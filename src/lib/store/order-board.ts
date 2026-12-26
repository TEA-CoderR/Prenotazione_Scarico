/**
 * «Ordini» board of the store site (2026-12-21): the same lanes as the purchasing program's order tracking board
 * (tracking_board.py), without «da inviare» — the site only has the orders already sent:
 *   Ordinato · Confermato · Spedito · Arrivato (last 14 days).
 * An order with an unloading booking that still counts is «Spedito» (user 2026-12-21: a booking means the goods are
 * coming; it moves to «Arrivato» when the store registers the delivery). Only where it is shown: the status the
 * program keeps is not changed. No React here: tested on its own (tests/order-board.test.ts).
 */

export type Lane = "ordered" | "confirmed" | "shipped" | "arrived";
export const LANES: [Lane, string][] = [
  ["ordered", "Ordinato"],
  ["confirmed", "Confermato"],
  ["shipped", "Spedito"],
  ["arrived", "Arrivato"],
];
const BOOKED = ["requested", "confirmed", "arrived", "unloading"];

export interface BoardBooking {
  status: string;
  date: string;
  slot: "am" | "pm" | "day" | null;
  time: string;
}
export interface BoardReceipt {
  result: string;
  at: string;
  byName: string;
  hasPhoto: boolean;
}
export interface BoardOrder {
  id: number;
  supplier: string;
  orderedOn: string;
  expected: string | null;
  status: string;
  isOpen: boolean;
  late: boolean;
  booking: BoardBooking | null;
  receipts: BoardReceipt[];
}
export type Tone = "muted" | "accent" | "warn" | "err" | "ok";

const dm = (ymd: string | null | undefined) => (ymd ? `${ymd.slice(8, 10)}/${ymd.slice(5, 7)}` : "");
const HALF: Record<string, string> = { am: "mattina", pm: "pomeriggio" };

/** Working days between two dates (Mon–Fri), `to` excluded: how late an order is. */
export function workdays(from: string, to: string): number {
  let n = 0;
  const d = new Date(`${from}T12:00:00Z`);
  const end = new Date(`${to}T12:00:00Z`);
  while (d < end) {
    const w = d.getUTCDay();
    if (w !== 0 && w !== 6) n++;
    d.setUTCDate(d.getUTCDate() + 1);
  }
  return n;
}

export const bookedLive = (o: BoardOrder) => !!o.booking && BOOKED.includes(o.booking.status);

/** Which lane an order is in; null = not on the board. */
export function laneOf(o: BoardOrder): Lane | null {
  if (!o.isOpen) return o.receipts.length ? "arrived" : null;
  if (o.status === "shipped" || o.status === "partial") return "shipped";
  if (bookedLive(o)) return "shipped";
  if (o.status === "confirmed") return "confirmed";
  if (o.status === "ordered" || o.status === "stuck") return "ordered";
  if (o.status === "arrived" || o.status === "closed") return "arrived";
  return "ordered";
}

/** «Scarico oggi» / «Scarico mar 22/12» (older half-day bookings: «· mattina»; exact time: «· 10:30») */
export function bookingHint(b: BoardBooking, today: string): string {
  const when = b.date === today ? "oggi" : `${["dom", "lun", "mar", "mer", "gio", "ven", "sab"][new Date(`${b.date}T12:00:00Z`).getUTCDay()]} ${dm(b.date)}`;
  return `Scarico ${when}${b.slot === "day" ? "" : b.slot ? ` · ${HALF[b.slot]}` : ` · ${b.time}`}`;
}

/** The last line of a card: what is going on / what to do next, and its colour. */
export function cardHint(o: BoardOrder, today: string): [string, Tone] {
  const lane = laneOf(o);
  const last = o.receipts[0];
  if (lane === "arrived") {
    const what = last?.result === "partial" ? "Manca qualcosa" : last?.result === "refused" ? "Respinto" : "Tutto";
    return [`${what}${last?.hasPhoto ? " · bolla ✓" : ""}${last?.byName ? ` · ${last.byName}` : ""}`, last?.result === "full" ? "ok" : "warn"];
  }
  if (o.status === "stuck") return ["Respinto · si attende nuova consegna", "err"];
  const late = o.late && o.expected ? `In ritardo ${workdays(o.expected, today)} giorni lav.` : "";
  if (bookedLive(o)) {
    const b = bookingHint(o.booking!, today);
    return [late ? `${late} · ${b}` : b, late ? "err" : "accent"];
  }
  if (o.status === "partial") return [`Arrivato in parte${last ? ` · ${dm(last.at.slice(0, 10))}` : ""}`, "warn"];
  if (late) return [`${late}${o.status === "ordered" ? " · non confermato" : " · da prenotare"}`, "err"];
  if (lane === "shipped" || lane === "confirmed") return [o.expected ? `Previsto ${dm(o.expected)} · da prenotare` : "Da prenotare", "warn"];
  return [o.expected ? `Attesa conferma · previsto ${dm(o.expected)}` : "Attesa conferma", "muted"];
}

/** Inside a lane: what needs doing first on top (late, then soonest); the arrived ones newest first. */
export function laneSort<T extends BoardOrder>(lane: Lane, os: T[]): T[] {
  const far = "9999-12-31";
  if (lane === "arrived") return [...os].sort((a, b) => (b.receipts[0]?.at ?? "").localeCompare(a.receipts[0]?.at ?? "") || a.supplier.localeCompare(b.supplier));
  const when = (o: T) => (bookedLive(o) ? o.booking!.date : (o.expected ?? far));
  const alert = (o: T) => (o.status === "stuck" ? 0 : o.late ? 1 : 2);
  return [...os].sort((a, b) => alert(a) - alert(b) || when(a).localeCompare(when(b)) || a.supplier.localeCompare(b.supplier));
}

/** The four lanes; an order in both lists (open with a recent partial receipt) is shown once. */
export function boardLanes<T extends BoardOrder>(open: T[], recent: T[]): Record<Lane, T[]> {
  const seen = new Set<number>();
  const out: Record<Lane, T[]> = { ordered: [], confirmed: [], shipped: [], arrived: [] };
  for (const o of [...open, ...recent]) {
    if (seen.has(o.id)) continue;
    seen.add(o.id);
    const l = laneOf(o);
    if (l) out[l].push(o);
  }
  for (const [l] of LANES) out[l] = laneSort(l, out[l]);
  return out;
}

/** The detail's steps: Ordinato → Confermato → Spedito → Scarico prenotato → Arrivato; state done / now / late / todo. */
export function timeline(o: BoardOrder, today: string): { name: string; sub: string; state: "done" | "now" | "late" | "todo" }[] {
  const lane = laneOf(o);
  const arrived = lane === "arrived";
  const booked = bookedLive(o) || (arrived && !!o.booking);
  const done = [
    true,
    o.status !== "ordered" && o.status !== "stuck" ? true : arrived,
    o.status === "shipped" || o.status === "partial" || arrived,
    booked,
    arrived,
  ];
  // a booking means the goods are coming: «Confermato» and «Spedito» count as passed
  if (booked) done[1] = done[2] = true;
  const last = o.receipts[0];
  const subs = [
    `il ${dm(o.orderedOn)}`,
    done[1] ? "" : "",
    done[2] ? "" : o.expected ? `previsto ${dm(o.expected)}` : "",
    o.booking ? bookingHint(o.booking, today).replace("Scarico ", "") : "",
    arrived && last ? `${dm(last.at.slice(0, 10))} · ${last.byName}` : "",
  ];
  const names = ["Ordinato", "Confermato dal fornitore", "Spedito", "Scarico prenotato", "Arrivato"];
  const cur = done.findIndex((d) => !d);
  return names.map((name, i) => {
    if (done[i]) return { name, sub: subs[i], state: "done" as const };
    if (i === cur) {
      if (o.status === "stuck") return { name, sub: "Respinto · si attende nuova consegna", state: "late" as const };
      if (o.late) return { name, sub: `In ritardo${o.expected ? ` · previsto ${dm(o.expected)}` : ""}`, state: "late" as const };
      return { name, sub: i === 3 ? "Da prenotare" : subs[i] || "In attesa", state: "now" as const };
    }
    return { name, sub: "", state: "todo" as const };
  });
}
