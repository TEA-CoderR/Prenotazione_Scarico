import { cancelTransfers } from "@/lib/store/transfers";
import { storeRoute } from "../../handler";

// POST /api/store/transfers/cancel?store=3 {ids} → {cancelled}: transfers registered by mistake on the scanner, no DDT yet
export const POST = storeRoute(({ db, user, store, body }) => cancelTransfers(db, store, body, user.name));
