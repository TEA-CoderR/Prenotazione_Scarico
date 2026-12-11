import type { NextRequest } from "next/server";
import { getDb } from "@/db/client";
import { assertCanAccessStore, STORE_APP_ROLES } from "@/lib/store/access";
import { transferDdtFile } from "@/lib/store/transfers";
import { bookingErrorResponse } from "../../../../errors";
import { requireStaff } from "../../../../staff/auth";

// GET /api/store/transfers/12/ddt?store=3 → the DDT list (.xlsx) to import into the ERP
export async function GET(request: NextRequest, ctx: { params: Promise<{ id: string }> }) {
  const user = await requireStaff(request, { roles: STORE_APP_ROLES });
  if (user instanceof Response) return user;
  const id = Number((await ctx.params).id);
  const raw = request.nextUrl.searchParams.get("store");
  const store = raw !== null && /^\d{1,4}$/.test(raw) ? Number(raw) : NaN;
  if (!Number.isInteger(id)) return Response.json({ error: "VALIDATION" }, { status: 400 });
  try {
    assertCanAccessStore(user, store);
    const { file, name } = await transferDdtFile(getDb(), store, id);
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
