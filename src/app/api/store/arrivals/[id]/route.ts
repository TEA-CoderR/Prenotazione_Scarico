import { addReceipt } from "@/lib/store/arrivals";
import { storeRoute } from "../../handler";

// POST /api/store/arrivals/:id?store=3 {key, result: full | partial | refused, receiver, photo (base64 JPEG), pallets?, colli?,
//   amount?, docType?, ddt?, reason?, note?, lines?: [{i, got}]}
export const POST = storeRoute(({ db, user, store, id, body }) => addReceipt(db, user, store, id, body));
