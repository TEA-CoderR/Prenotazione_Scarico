import { bookArrival, cancelArrivalBooking } from "@/lib/store/store-bookings";
import { deviceRoute } from "../../../handler";

// POST /api/scanner/arrivals/:id/booking {date, slot?: day, pallets?, colli?, note?, also?: [other order ids, same truck]} — book / move the unloading
export const POST = deviceRoute(({ db, device, store, id, body }) => bookArrival(db, { device }, store, id, body));
// DELETE /api/scanner/arrivals/:id/booking — cancel it
export const DELETE = deviceRoute(({ db, device, store, id }) => cancelArrivalBooking(db, { device }, store, id));
