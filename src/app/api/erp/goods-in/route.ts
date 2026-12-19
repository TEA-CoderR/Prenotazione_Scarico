import type { NextRequest } from "next/server";
import { getDb } from "@/db/client";
import { publishGoodsIn } from "@/lib/store/arrivals";
import { bookingErrorResponse } from "../../errors";
import { requireErp } from "../auth";

// PUT /api/erp/goods-in {orders: [{extId, entityCode, supplier, orderedOn, on, invoices, state, lines}]} → {updated, added, skipped}
// What the ERP goods-in says arrived for the stores' orders (see publishGoodsIn in src/lib/store/arrivals.ts).
export async function PUT(request: NextRequest) {
  const denied = await requireErp(request);
  if (denied) return denied;
  const body = await request.json().catch(() => null);
  try {
    return Response.json(await publishGoodsIn(getDb(), body));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
