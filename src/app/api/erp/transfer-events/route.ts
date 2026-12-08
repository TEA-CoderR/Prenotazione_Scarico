import type { NextRequest } from "next/server";
import { getDb } from "@/db/client";
import { transferEventsAfter } from "@/lib/store/transfers";
import { requireErp } from "../auth";

// GET /api/erp/transfer-events?after=<last id read> → {events (oldest first), next}
export async function GET(request: NextRequest) {
  const denied = await requireErp(request);
  if (denied) return denied;
  const after = Number(request.nextUrl.searchParams.get("after"));
  return Response.json(await transferEventsAfter(getDb(), Number.isInteger(after) && after > 0 ? after : 0));
}
