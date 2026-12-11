import { getDb } from "@/db/client";
import { scannerBmsSplits } from "@/lib/store/bms-splits";
import { bookingErrorResponse } from "../../errors";
import { requireDevice } from "../auth";

// GET /api/scanner/bms → {names, open, done (last 7 days)} — only for the BMS warehouse scanners
export async function GET(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  try {
    return Response.json(await scannerBmsSplits(getDb(), device));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
