import type { NextRequest } from "next/server";
import { getDb } from "@/db/client";
import { assertCanAccessStore, STORE_APP_ROLES } from "@/lib/store/access";
import { MERGE_MAX, transfersDdtFile } from "@/lib/store/transfers";
import { bookingErrorResponse } from "../../../errors";
import { requireStaff } from "../../../staff/auth";

// GET /api/store/transfers/ddt?store=3&ids=12,13,15 → the DDT lists of these transfers merged into one .xlsx for the ERP
export async function GET(request: NextRequest) {
  const user = await requireStaff(request, { roles: STORE_APP_ROLES });
  if (user instanceof Response) return user;
  const q = request.nextUrl.searchParams;
  const raw = q.get("store");
  const store = raw !== null && /^\d{1,4}$/.test(raw) ? Number(raw) : NaN;
  const parts = (q.get("ids") ?? "").split(",").filter(Boolean);
  if (!parts.length || parts.length > MERGE_MAX || !parts.every((p) => /^\d{1,9}$/.test(p)))
    return Response.json({ error: "VALIDATION" }, { status: 400 });
  try {
    assertCanAccessStore(user, store);
    const { file, name } = await transfersDdtFile(getDb(), store, parts.map(Number));
    return new Response(new Uint8Array(file), {
      headers: {
        "Content-Type": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "Content-Disposition": `attachment; filename="${name}"`,
        "Cache-Control": "no-store",
      },
    });
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
