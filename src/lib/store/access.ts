import { asc, eq } from "drizzle-orm";
import type { Db } from "@/db/client";
import { entity, type UserRole } from "@/db/schema";
import type { SessionUser } from "@/lib/auth/site-access";
import { BookingError } from "@/lib/booking/errors";

/**
 * Who may use the store web app «CASA&TE Negozio» (/negozio) and for which stores.
 *
 * A store is an entity (code 0 BMS … 5 SAN CONCORDIO). store_staff and store_manager work for the stores
 * listed in user_store; buyer (purchasing office) and admin see every store. Every store query of the
 * web app goes through assertCanAccessStore, so one store can never read another store's data.
 */
export const STORE_ROLES = ["store_staff", "store_manager"] as const satisfies readonly UserRole[];
export const STORE_APP_ROLES: UserRole[] = ["store_staff", "store_manager", "buyer", "admin"];

export function isStoreRole(role: UserRole): role is (typeof STORE_ROLES)[number] {
  return (STORE_ROLES as readonly UserRole[]).includes(role);
}

/** Where a user lands after signing in. */
/**
 * Where the user lands after signing in. `area` is the login page used: the administrator, who can
 * use both, stays in the store app when signing in from /negozio/login (user 2026-12-15).
 */
export function homeFor(role: UserRole, area?: "negozio" | "magazzino"): "/negozio" | "/magazzino" {
  if (role === "admin") return area === "negozio" ? "/negozio" : "/magazzino";
  return isStoreRole(role) || role === "buyer" ? "/negozio" : "/magazzino";
}

function seesAllStores(user: SessionUser) {
  return user.role === "admin" || user.role === "buyer";
}

export function canAccessStore(user: SessionUser, code: number): boolean {
  if (seesAllStores(user)) return true;
  return isStoreRole(user.role) && (user.storeCodes ?? []).includes(code);
}

export function assertCanAccessStore(user: SessionUser, code: number): void {
  if (!Number.isInteger(code) || !canAccessStore(user, code)) throw new BookingError("FORBIDDEN", "No access to this store");
}

/** Store managers run their own store's team; admins every store's. */
export function canManageTeam(user: SessionUser, code: number): boolean {
  if (user.role === "admin") return true;
  return user.role === "store_manager" && canAccessStore(user, code);
}

export function assertCanManageTeam(user: SessionUser, code: number): void {
  if (!canManageTeam(user, code)) throw new BookingError("FORBIDDEN", "Only the store manager can do this");
}

export interface StoreRef {
  code: number;
  name: string;
}

/** The stores the user can open, in store order. */
export async function storesFor(db: Db, user: SessionUser): Promise<StoreRef[]> {
  const all = await db
    .select({ code: entity.code, name: entity.name })
    .from(entity)
    .where(eq(entity.isActive, true))
    .orderBy(asc(entity.code));
  return all.filter((s) => canAccessStore(user, s.code));
}
