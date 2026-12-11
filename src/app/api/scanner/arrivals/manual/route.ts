import { addManualOrder } from "@/lib/store/store-bookings";
import { deviceRoute } from "../../handler";

// POST /api/scanner/arrivals/manual {supplier, orderNo?, colli?, amount?, note?} — an order the program does not know
export const POST = deviceRoute(({ db, device, store, body }) => addManualOrder(db, { device }, store, body));
