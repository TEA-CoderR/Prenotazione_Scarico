import { getDb } from "@/db/client";
import { scannerArrivals } from "@/lib/store/arrivals";
import { bookingErrorResponse } from "../../errors";
import { requireDevice } from "../auth";

// GET /api/scanner/arrivals → {today, open: [orders on the way], recent: [received in the last 14 days]} (read only)
export async function GET(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  try {
    return Response.json(await scannerArrivals(getDb(), device));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
