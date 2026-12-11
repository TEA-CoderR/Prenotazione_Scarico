import { addManualOrder } from "@/lib/store/store-bookings";
import { storeRoute } from "../../handler";

// POST /api/store/arrivals/manual?store=3 {supplier, orderNo?, colli?, amount?, note?} — an order the program does not know
export const POST = storeRoute(({ db, user, store, body }) => addManualOrder(db, user, store, body));
