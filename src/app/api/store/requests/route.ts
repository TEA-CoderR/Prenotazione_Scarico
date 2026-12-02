import { storeRequests } from "@/lib/product-requests";
import { storeRoute } from "../handler";

// GET /api/store/requests?store=2 → the store's requests to the office of the last 90 days (newest first)
export const GET = storeRoute(async ({ db, store }) => ({ requests: await storeRequests(db, store) }));
