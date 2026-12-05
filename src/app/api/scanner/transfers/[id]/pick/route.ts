import { getDb } from "@/db/client";
import { pickTransfer } from "@/lib/store/transfers";
import { bookingErrorResponse } from "../../../../errors";
import { requireDevice } from "../../../auth";

// POST /api/scanner/transfers/:id/pick {key, by, colli, lines: [{i, qty, reason?}]} — the sending store picked
export async function POST(request: Request, { params }: { params: Promise<{ id: string }> }) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  const id = Number((await params).id);
  if (!Number.isInteger(id) || id <= 0) return Response.json({ error: "VALIDATION", message: "id" }, { status: 400 });
  const body = await request.json().catch(() => null);
  try {
    return Response.json(await pickTransfer(getDb(), device, id, body ?? {}));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
