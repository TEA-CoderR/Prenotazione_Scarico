import type { NextRequest } from "next/server";
import { getDb } from "@/db/client";
import { publishOrders } from "@/lib/store/arrivals";
import { bookingErrorResponse } from "../../errors";
import { requireErp } from "../auth";

// PUT /api/erp/store-orders {seen, orders: [...], allowEmpty?} → {written, closed}
// The open orders of every store as one snapshot (see src/lib/store/arrivals.ts).
export async function PUT(request: NextRequest) {
  const denied = await requireErp(request);
  if (denied) return denied;
  const body = await request.json().catch(() => null);
  try {
    return Response.json(await publishOrders(getDb(), body));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
