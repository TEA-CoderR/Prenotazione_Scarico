import type { NextRequest } from "next/server";
import { getDb } from "@/db/client";
import { receiptsAfter } from "@/lib/store/arrivals";
import { requireErp } from "../auth";

// GET /api/erp/store-receipts?after=<last id read> → {receipts (oldest first), next}
export async function GET(request: NextRequest) {
  const denied = await requireErp(request);
  if (denied) return denied;
  const after = Number(request.nextUrl.searchParams.get("after"));
  return Response.json(await receiptsAfter(getDb(), Number.isInteger(after) && after > 0 ? after : 0));
}
