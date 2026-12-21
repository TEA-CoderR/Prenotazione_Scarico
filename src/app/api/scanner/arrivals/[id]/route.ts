import { addReceipt } from "@/lib/store/arrivals";
import { deviceRoute } from "../../handler";

// POST /api/scanner/arrivals/:id {key, result, receiver, photo (base64 JPEG), pages?: [base64 JPEG], bolla?: {readable, damaged, tries, …}, pallets?, colli?, amount?, docType?, ddt?, reason?, note?, lines?}
export const POST = deviceRoute(({ db, device, store, id, body }) => addReceipt(db, { device }, store, id, body));
