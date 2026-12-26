import { bookArrival, cancelArrivalBooking } from "@/lib/store/store-bookings";
import { storeRoute } from "../../../handler";

// POST /api/store/arrivals/:id/booking?store=3 {date, slot?: day (older: am | pm, booked for the day), pallets?, colli?, note?} — book / move the unloading
export const POST = storeRoute(({ db, user, store, id, body }) => bookArrival(db, user, store, id, body));
// DELETE /api/store/arrivals/:id/booking?store=3 — cancel it
export const DELETE = storeRoute(({ db, user, store, id }) => cancelArrivalBooking(db, user, store, id));
