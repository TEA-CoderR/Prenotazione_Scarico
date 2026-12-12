import { getDb } from "@/db/client";
import { restoreDraft } from "@/lib/store/transfers";
import { bookingErrorResponse } from "../../../../errors";
import { requireDevice } from "../../../auth";

// POST {draft} → a draft thrown away in the last 7 days comes back («Ripristina»)
export async function POST(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  const body = await request.json().catch(() => null);
  try {
    return Response.json(await restoreDraft(getDb(), device, body));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
