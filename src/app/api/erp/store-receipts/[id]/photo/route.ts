import type { NextRequest } from "next/server";
import { getDb } from "@/db/client";
import { receiptPhoto } from "@/lib/store/arrivals";
import { requireErp } from "../../../auth";

// GET /api/erp/store-receipts/:id/photo[?page=2] → the photo of the delivery note the store took (image/jpeg) or 404
export async function GET(request: NextRequest, { params }: { params: Promise<{ id: string }> }) {
  const denied = await requireErp(request);
  if (denied) return denied;
  const id = Number((await params).id);
  const page = Number(request.nextUrl.searchParams.get("page") ?? "1");
  const photo = Number.isInteger(id) && id > 0 && Number.isInteger(page) && page >= 1 ? await receiptPhoto(getDb(), id, null, page) : null;
  if (!photo) return Response.json({ error: "NOT_FOUND" }, { status: 404 });
  return new Response(new Uint8Array(photo), { headers: { "content-type": "image/jpeg", "cache-control": "private, max-age=86400" } });
}
