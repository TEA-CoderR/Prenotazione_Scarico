import { dockCalendar } from "@/lib/store/store-bookings";
import { storeRoute } from "../handler";

// GET /api/store/calendar?store=3&from=2026-12-21&days=7 → {today, from, days: [{date, slots}], bookings: [...]}
// The unloading bookings of the store's dock (month 42 days, week 7, day 1), with the places left per half day.
export const GET = storeRoute(({ db, user, store, query }) => dockCalendar(db, user, store, query.get("from"), Number(query.get("days") ?? 7)));
