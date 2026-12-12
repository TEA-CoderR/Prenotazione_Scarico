import { getDb } from "@/db/client";
import { submitDraft } from "@/lib/store/transfers";
import { bookingErrorResponse } from "../../../../errors";
import { requireDevice } from "../../../auth";

// POST {key, by, draft?, asNew?} → {transfers: [{id, to}], repeated, updated}: one transfer per receiving store, already picked;
// a «Modifica» draft rewrites its registration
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
