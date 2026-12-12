import { getDb } from "@/db/client";
import { reopenLast } from "@/lib/store/transfers";
import { bookingErrorResponse } from "../../../../errors";
import { requireDevice } from "../../../auth";

// POST {by} → {id}: «Continua» of the scanners before 2026-12-13 = «Modifica» of the store's last registration
export async function POST(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  const body = await request.json().catch(() => null);
  try {
    return Response.json(await reopenLast(getDb(), device, body));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
