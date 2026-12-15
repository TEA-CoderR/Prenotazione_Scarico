/**
 * «Arrivi» on the store site: which orders each filter shows and what the search finds. No React here, so it is
 * tested on its own (tests/arrivals-find.test.ts).
 *
 * The search looks in the supplier, the order number, the note and the articles (name, barcode, code). An order
 * found only by its articles opens its article list showing just those articles.
 */

export interface FindLine {
  ean: string;
  code: string;
  name: string;
}
export interface FindOrder {
  supplier: string;
  orderNo: string | null;
  note: string | null;
  isOpen: boolean;
  late: boolean;
  status: string;
  booking: unknown | null;
  lines: FindLine[];
}

export const ARRIVAL_TABS = [
  ["open", "In arrivo"],
  ["tobook", "Da prenotare"],
  ["booked", "Prenotati"],
  ["late", "In ritardo"],
  ["done", "Arrivati"],
] as const;
export type ArrivalTab = (typeof ARRIVAL_TABS)[number][0];

/** Lower case, no accents, single spaces: «Caffè  Borbone» → «caffe borbone». */
export function norm(s: string | null | undefined): string {
  return (s ?? "")
    .normalize("NFD")
    .replace(/[̀-ͯ]/g, "")
    .toLowerCase()
    .replace(/\s+/g, " ")
    .trim();
}

const digits = (s: string) => s.replace(/\D/g, "").replace(/^0+/, "");

/** Does an article match the search? Every word must be in the name / code; a number also matches the barcode. */
export function lineMatches(l: FindLine, q: string): boolean {
  const words = norm(q).split(" ").filter(Boolean);
  if (!words.length) return true;
  const text = norm(`${l.name} ${l.code} ${l.ean}`);
  const ean = digits(l.ean);
  return words.every((w) => text.includes(w) || (/^\d{4,}$/.test(w) && ean.includes(digits(w))));
}

/** What the search finds in an order: `order` = the order itself matches; `lines` = indexes of the matching articles. */
export function findInOrder(o: FindOrder, q: string): { order: boolean; lines: number[] } {
  const words = norm(q).split(" ").filter(Boolean);
  if (!words.length) return { order: true, lines: o.lines.map((_, i) => i) };
  const head = norm(`${o.supplier} ${o.orderNo ?? ""} ${o.note ?? ""}`);
  const order = words.every((w) => head.includes(w));
  const lines = o.lines.flatMap((l, i) => (lineMatches(l, q) ? [i] : []));
  return { order, lines };
}

/** The orders under each filter: the open ones split by state, and the ones already arrived. */
export function groupArrivals<T extends FindOrder>(open: T[], recent: T[]): Record<ArrivalTab, T[]> {
  const arrived = recent.filter((o) => !o.isOpen);
  return {
    open,
    tobook: open.filter((o) => !o.booking),
    booked: open.filter((o) => !!o.booking),
    late: open.filter((o) => o.late || o.status === "stuck"),
    done: arrived,
  };
}
