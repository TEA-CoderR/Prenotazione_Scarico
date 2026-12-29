import { getDb } from "@/db/client";
import { putPlan } from "@/lib/store/supplier-lists";
import { bookingErrorResponse } from "../../errors";
import { requireErp } from "../auth";

// PUT /api/erp/supplier-plans {entityCode, by?, payload: {date, suppliers}} → {entityCode, suppliers, items}   (one store)
export async function PUT(request: Request) {
  const denied = await requireErp(request);
  if (denied) return denied;
  const body = await request.json().catch(() => null);
  try {
    return Response.json(await putPlan(getDb(), body ?? {}));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
