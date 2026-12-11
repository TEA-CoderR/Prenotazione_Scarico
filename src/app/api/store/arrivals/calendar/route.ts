import { arrivalCalendar } from "@/lib/store/store-bookings";
import { storeRoute } from "../../handler";

// GET /api/store/arrivals/calendar?store=3 → {today, last, days: [{date, slots: [{slot, time, endTime, capacity, free}]}]} (two months)
export const GET = storeRoute(({ db, user, store }) => arrivalCalendar(db, user, store));
