import type { NextRequest } from "next/server";
import { getDb } from "@/db/client";
import { setOfficeFeedback } from "@/lib/store-lists";
import { bookingErrorResponse } from "../../../errors";
import { requireErp } from "../../auth";

// POST /api/erp/store-lists/office {entityCode, at, feedback: {lines: {ean: {name, boxes, status, …}}, orderedAt, run}}
// → {skipped: null | "list" | "older", week, id}: what was really ordered for a store that did not use the scanner list.
export async function POST(request: NextRequest) {
  const denied = await requireErp(request);
  if (denied) return denied;
  const body = await request.json().catch(() => null);
  try {
    return Response.json(await setOfficeFeedback(getDb(), body ?? {}));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
