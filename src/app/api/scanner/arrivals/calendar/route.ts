import { arrivalCalendar } from "@/lib/store/store-bookings";
import { deviceRoute } from "../../handler";

// GET /api/scanner/arrivals/calendar → the next two months of the store's dock
export const GET = deviceRoute(({ db, device, store }) => arrivalCalendar(db, { device }, store));
