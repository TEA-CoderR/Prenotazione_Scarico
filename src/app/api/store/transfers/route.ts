import { storeTransfers } from "@/lib/store/transfers";
import { storeRoute } from "../handler";

// GET /api/store/transfers?store=3 → {out: [what the store sends], in: [what comes to it], done: [last 7 days]}
export const GET = storeRoute(({ db, store }) => storeTransfers(db, store));
