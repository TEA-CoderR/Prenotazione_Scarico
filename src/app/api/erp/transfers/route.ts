import type { NextRequest } from "next/server";
import { getDb } from "@/db/client";
import { publishTransfers } from "@/lib/store/transfers";
import { bookingErrorResponse } from "../../errors";
import { requireErp } from "../auth";

// PUT /api/erp/transfers {seen, transfers: [...], allowEmpty?} → {written, closed}
// The open transfers between stores as one snapshot (see src/lib/store/transfers.ts).
export async function PUT(request: NextRequest) {
  const denied = await requireErp(request);
  if (denied) return denied;
  const body = await request.json().catch(() => null);
  try {
    return Response.json(await publishTransfers(getDb(), body));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
