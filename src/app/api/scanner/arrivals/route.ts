import { scannerArrivals } from "@/lib/store/arrivals";
import { recentSuppliers } from "@/lib/store/store-bookings";
import { deviceRoute } from "../handler";

// GET /api/scanner/arrivals → {today, receivers, suppliers, open: [orders on the way], recent: [received in the last 14 days]}
export const GET = deviceRoute(async ({ db, device }) => ({ ...(await scannerArrivals(db, device)), suppliers: await recentSuppliers(db) }));
