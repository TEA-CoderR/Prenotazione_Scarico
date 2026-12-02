import type { Db } from "@/db/client";
import { storeRequests } from "@/lib/product-requests";
import { currentList, storeHistory } from "@/lib/store-lists";
import { arrivalsCount } from "./arrivals";

/**
 * «Oggi» of the store web app: what the store has to look at today, in one call.
 * Only reads what the platform already has: lists, requests, past orders and deliveries on the way.
 */
export async function storeOverview(db: Db, code: number, now = new Date()) {
  const [cur, requests, history, arrivals] = await Promise.all([
    currentList(db, code, now),
    storeRequests(db, code, now),
    storeHistory(db, code, now, 4),
    arrivalsCount(db, code, now),
  ]);
  const list = cur.list;
  const answersToRead = requests.filter((r) => r.status === "answered" && !r.seenAt);
  const officeAsks = requests.filter((r) => r.status === "info");
  const waiting = requests.filter((r) => r.status === "open");
  const last = history.lists[0] ?? null;
  return {
    now: now.toISOString(),
    arrivals,
    list: {
      week: cur.week,
      deadline: cur.deadline,
      status: list?.status ?? "draft",
      items: list?.lines.filter((l) => l.boxes > 0).length ?? 0,
      boxes: list?.lines.reduce((s, l) => s + Math.max(0, l.boxes), 0) ?? 0,
      submittedAt: list?.submittedAt ?? null,
      submittedBy: list?.submittedBy ?? null,
    },
    requests: {
      answersToRead: answersToRead.length,
      officeAsks: officeAsks.length,
      waiting: waiting.length,
      latest: [...officeAsks, ...answersToRead].slice(0, 5).map((r) => ({ id: r.id, name: r.name || r.ean, status: r.status, answer: r.answer })),
    },
    lastOrder: last
      ? {
          week: last.week,
          items: last.lines.length,
          // Items on the real order (the office's feedback, boxes > 0); null before the office answered.
          ordered: last.feedback
            ? Object.values((last.feedback as { lines?: Record<string, { boxes?: number }> }).lines ?? {}).filter((l) => (l.boxes ?? 0) > 0).length
            : null,
        }
      : null,
  };
}
