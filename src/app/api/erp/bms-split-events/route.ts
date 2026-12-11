import type { NextRequest } from "next/server";
import { getDb } from "@/db/client";
import { bmsSplitEventsAfter } from "@/lib/store/bms-splits";
import { requireErp } from "../auth";

// GET /api/erp/bms-split-events?after=<last id read> → {events (oldest first), next}
export async function GET(request: NextRequest) {
  const denied = await requireErp(request);
  if (denied) return denied;
  const after = Number(request.nextUrl.searchParams.get("after"));
  return Response.json(await bmsSplitEventsAfter(getDb(), Number.isInteger(after) && after > 0 ? after : 0));
}
