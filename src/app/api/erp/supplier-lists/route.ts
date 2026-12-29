import type { NextRequest } from "next/server";
import { getDb } from "@/db/client";
import { erpSupplierLists } from "@/lib/store/supplier-lists";
import { requireErp } from "../auth";

// GET /api/erp/supplier-lists[?days=14] → {lists, plans}   (what the stores sent for the other suppliers)
export async function GET(request: NextRequest) {
  const denied = await requireErp(request);
  if (denied) return denied;
  const days = Number(request.nextUrl.searchParams.get("days") ?? 14);
  return Response.json(await erpSupplierLists(getDb(), Number.isFinite(days) ? Math.min(Math.max(days, 1), 180) : 14));
}
