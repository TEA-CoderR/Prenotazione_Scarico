import { storeArrivals } from "@/lib/store/arrivals";
import { recentSuppliers } from "@/lib/store/store-bookings";
import { storeRoute } from "../handler";

// GET /api/store/arrivals?store=3 → {today, receivers, suppliers, open: [orders on the way], recent: [received in the last 14 days]}
export const GET = storeRoute(async ({ db, user, store }) => ({ ...(await storeArrivals(db, user, store)), suppliers: await recentSuppliers(db) }));
