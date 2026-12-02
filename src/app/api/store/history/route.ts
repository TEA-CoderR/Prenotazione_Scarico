import { storeHistory } from "@/lib/store-lists";
import { storeRoute } from "../handler";

// GET /api/store/history?store=2&weeks=12 → the store's past DETERSIVO lists with what the office ordered
export const GET = storeRoute(({ db, store, query }) =>
  storeHistory(db, store, new Date(), Math.min(26, Math.max(1, Number(query.get("weeks")) || 12))),
);
