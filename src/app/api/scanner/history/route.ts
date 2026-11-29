import { getDb } from "@/db/client";
import { storeHistory } from "@/lib/store-lists";
import { bookingErrorResponse } from "../../errors";
import { requireDevice } from "../auth";

// GET /api/scanner/history?weeks=12 → {week, lists} the store's past DETERSIVO lists (newest first) with what
// the purchasing office ordered for each item (feedback), for the scanner's «Ordini passati» page.
export async function GET(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  const weeks = Math.min(26, Math.max(1, Number(new URL(request.url).searchParams.get("weeks")) || 12));
  try {
    return Response.json(await storeHistory(getDb(), device.entityCode, new Date(), weeks));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
