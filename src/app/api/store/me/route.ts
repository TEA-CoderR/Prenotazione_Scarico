import type { NextRequest } from "next/server";
import { getDb } from "@/db/client";
import { canManageTeam, STORE_APP_ROLES, storesFor } from "@/lib/store/access";
import { requireStaff } from "../../staff/auth";

// GET /api/store/me → {user, stores: [{code, name, manage}]} the signed-in person and the stores they can open
export async function GET(request: NextRequest) {
  const user = await requireStaff(request, { roles: STORE_APP_ROLES });
  if (user instanceof Response) return user;
  const stores = await storesFor(getDb(), user);
  return Response.json({
    user: { id: user.id, name: user.name, email: user.email, role: user.role },
    stores: stores.map((s) => ({ ...s, manage: canManageTeam(user, s.code) })),
  });
}
