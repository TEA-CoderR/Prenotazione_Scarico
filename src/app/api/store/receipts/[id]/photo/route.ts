import type { NextRequest } from "next/server";
import { getDb } from "@/db/client";
import { assertCanAccessStore, STORE_APP_ROLES } from "@/lib/store/access";
import { receiptPhoto } from "@/lib/store/arrivals";
import { bookingErrorResponse } from "../../../../errors";
import { requireStaff } from "../../../../staff/auth";

// GET /api/store/receipts/:id/photo?store=3[&page=2] → the photo of the delivery note (image/jpeg) or 404
export async function GET(request: NextRequest, ctx: { params: Promise<{ id: string }> }) {
  const user = await requireStaff(request, { roles: STORE_APP_ROLES });
  if (user instanceof Response) return user;
  const id = Number((await ctx.params).id);
  const raw = request.nextUrl.searchParams.get("store");
  const store = raw !== null && /^\d{1,4}$/.test(raw) ? Number(raw) : NaN;
  try {
    assertCanAccessStore(user, store);
    const page = Number(request.nextUrl.searchParams.get("page") ?? "1");
    const photo = Number.isInteger(id) && id > 0 && Number.isInteger(page) && page >= 1 ? await receiptPhoto(getDb(), id, store, page) : null;
    if (!photo) return Response.json({ error: "NOT_FOUND" }, { status: 404 });
    return new Response(new Uint8Array(photo), { headers: { "content-type": "image/jpeg", "cache-control": "private, max-age=86400" } });
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
