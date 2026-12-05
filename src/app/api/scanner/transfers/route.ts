import { getDb } from "@/db/client";
import { scannerTransfers } from "@/lib/store/transfers";
import { bookingErrorResponse } from "../../errors";
import { requireDevice } from "../auth";

// GET /api/scanner/transfers → {store, out (to pick / picked), in (to receive), done (last 7 days)}
export async function GET(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  try {
    return Response.json(await scannerTransfers(getDb(), device));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
