import { arrivalCalendar } from "@/lib/store/store-bookings";
import { deviceRoute } from "../../handler";

// GET /api/scanner/arrivals/calendar[?weekend=1] → the next two months of the store's dock (weekend = Saturday and Sunday open too)
export const GET = deviceRoute(({ db, device, store, query }) => arrivalCalendar(db, { device }, store, new Date(), query.get("weekend") === "1"));
