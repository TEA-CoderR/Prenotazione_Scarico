import { getDb } from "@/db/client";
import { submitDraft } from "@/lib/store/transfers";
import { bookingErrorResponse } from "../../../../errors";
import { requireDevice } from "../../../auth";

// POST {key, by} → {transfers: [{id, to}], repeated}: one transfer per receiving store, already picked
export async function POST(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  const body = await request.json().catch(() => null);
  try {
    return Response.json(await submitDraft(getDb(), device, body));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
