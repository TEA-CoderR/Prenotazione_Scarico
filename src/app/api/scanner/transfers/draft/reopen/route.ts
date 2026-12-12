import { getDb } from "@/db/client";
import { reopenLast } from "@/lib/store/transfers";
import { bookingErrorResponse } from "../../../../errors";
import { requireDevice } from "../../../auth";

// POST {by} → {transfers, lines}: «Continua» — the store's last registration goes back into the draft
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
