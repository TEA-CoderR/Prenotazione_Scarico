import { getDb } from "@/db/client";
import { joinDraft } from "@/lib/store/transfers";
import { bookingErrorResponse } from "../../../../errors";
import { requireDevice } from "../../../auth";

// POST {draft} → this scanner works on another scanner's draft («Lavora insieme»)
export async function POST(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  const body = await request.json().catch(() => null);
  try {
    return Response.json(await joinDraft(getDb(), device, body));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
