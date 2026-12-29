import { getDb } from "@/db/client";
import { answerSupplierList } from "@/lib/store/supplier-lists";
import { bookingErrorResponse } from "../../../errors";
import { requireErp } from "../../auth";

// POST /api/erp/supplier-lists/:id {action: "waiting" | "ordered" | "refused" | "reopen", sentAt, by?, reason?, via?, missing?, lines?}
export async function POST(request: Request, { params }: { params: Promise<{ id: string }> }) {
  const denied = await requireErp(request);
  if (denied) return denied;
  const id = Number((await params).id);
  if (!Number.isInteger(id) || id <= 0) return Response.json({ error: "VALIDATION", message: "id" }, { status: 400 });
  const body = await request.json().catch(() => null);
  try {
    return Response.json(await answerSupplierList(getDb(), id, body ?? {}));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
