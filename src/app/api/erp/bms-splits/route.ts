import type { NextRequest } from "next/server";
import { getDb } from "@/db/client";
import { publishBmsSplits } from "@/lib/store/bms-splits";
import { bookingErrorResponse } from "../../errors";
import { requireErp } from "../auth";

// PUT /api/erp/bms-splits {seen, splits: [...], allowEmpty?} → {written, closed}
// The open BMS splits the office sent to the warehouse scanner, as one snapshot (see src/lib/store/bms-splits.ts).
export async function PUT(request: NextRequest) {
  const denied = await requireErp(request);
  if (denied) return denied;
  const body = await request.json().catch(() => null);
  try {
    return Response.json(await publishBmsSplits(getDb(), body));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
