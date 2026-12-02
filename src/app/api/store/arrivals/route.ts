import { storeArrivals } from "@/lib/store/arrivals";
import { storeRoute } from "../handler";

// GET /api/store/arrivals?store=3 → {today, open: [orders on the way], recent: [orders received in the last 14 days]}
export const GET = storeRoute(({ db, user, store }) => storeArrivals(db, user, store));
