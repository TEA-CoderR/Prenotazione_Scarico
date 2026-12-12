import { getDb } from "@/db/client";
import { editRegistration } from "@/lib/store/transfers";
import { bookingErrorResponse } from "../../../../errors";
import { requireDevice } from "../../../auth";

// POST {key, by} → {id, again}: «Modifica» a registration (a new draft that rewrites it on «Aggiorna»)
export async function POST(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  const body = await request.json().catch(() => null);
  try {
    return Response.json(await editRegistration(getDb(), device, body));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
