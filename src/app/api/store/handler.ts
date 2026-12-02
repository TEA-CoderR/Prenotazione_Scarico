import type { NextRequest } from "next/server";
import { getDb, type Db } from "@/db/client";
import type { StaffUser } from "@/lib/auth/session";
import { assertCanAccessStore, STORE_APP_ROLES } from "@/lib/store/access";
import { bookingErrorResponse } from "../errors";
import { rejectCrossSite, requireStaff } from "../staff/auth";

type Ctx = { params: Promise<Record<string, string>> };
type Handler = (args: { db: Db; user: StaffUser; store: number; body: unknown; id: number; query: URLSearchParams }) => Promise<unknown>;

/**
 * Wraps a store web app endpoint (/api/store/*): sign-in + 2FA, a store role, same-origin JSON for writes,
 * and ?store=<entity code> that the user must be allowed to open — every store endpoint is scoped here,
 * so no page can forget it.
 */
export function storeRoute(handler: Handler) {
  return async (request: NextRequest, ctx: Ctx) => {
    const write = request.method !== "GET";
    if (write) {
      const blocked = rejectCrossSite(request);
      if (blocked) return blocked;
    }
    const user = await requireStaff(request, { roles: STORE_APP_ROLES });
    if (user instanceof Response) return user;
    const params = (await ctx.params) ?? {};
    const id = params.id !== undefined ? Number(params.id) : NaN;
    if (params.id !== undefined && !Number.isInteger(id)) return Response.json({ error: "VALIDATION" }, { status: 400 });
    const raw = request.nextUrl.searchParams.get("store");
    const store = raw !== null && /^\d{1,4}$/.test(raw) ? Number(raw) : NaN;
    try {
      assertCanAccessStore(user, store);
      const body = write ? await request.json().catch(() => null) : null;
      const result = await handler({ db: getDb(), user, store, body, id, query: request.nextUrl.searchParams });
      return Response.json(result ?? { ok: true });
    } catch (err) {
      return bookingErrorResponse(err);
    }
  };
}
