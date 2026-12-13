import { getDb } from "@/db/client";
import { managerStores } from "@/lib/store/manager";
import { bookingErrorResponse } from "../../errors";
import { requireDevice } from "../auth";

// GET /api/scanner/stores → {current, stores: [{store, list?, transfers?, bms?}]} — only for manager scanners:
// one line per store it may switch to (no X-Store needed; sending one also switches).
export async function GET(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  if (device.kind !== "manager") return Response.json({ error: "FORBIDDEN", message: "Solo per gli scanner di gestione" }, { status: 403 });
  try {
    return Response.json(await managerStores(getDb(), device));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
