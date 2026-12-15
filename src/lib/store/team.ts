import { desc, eq, inArray } from "drizzle-orm";
import { z } from "zod";
import type { Db } from "@/db/client";
import { appUser, auditLog, staffSession, trustedDevice, userStore } from "@/db/schema";
import { tempPassword } from "@/lib/admin/service";
import { hashPassword } from "@/lib/auth/password";
import { setMfaRequired } from "@/lib/auth/session";
import type { SessionUser } from "@/lib/auth/site-access";
import { BookingError, PG_UNIQUE_VIOLATION, pgErrorCode } from "@/lib/booking/errors";
import { assertCanAccessStore, assertCanManageTeam, isStoreRole } from "./access";

/**
 * The team of one store, run by its store manager (user 2026-12-02: «店长的权限可以放大一点»):
 * add staff accounts, switch them off, give a new temporary password or a new authenticator, and see
 * what the store's people did. Store managers only touch store_staff accounts that work for stores they
 * manage themselves; store manager accounts are made by the administrator. Two-step verification can be
 * switched off per account (user 2026-12-15: «可以让门店自己去选择开启两步验证»).
 */

async function audit(db: Db, user: SessionUser, action: string, target: string, details?: unknown) {
  await db.insert(auditLog).values({ userId: user.id, action, target, details: details ?? null });
}

export async function storeTeam(db: Db, user: SessionUser, code: number) {
  assertCanAccessStore(user, code);
  const ids = (await db.select({ id: userStore.userId }).from(userStore).where(eq(userStore.entityCode, code))).map((r) => r.id);
  if (!ids.length) return [];
  const rows = await db
    .select({
      id: appUser.id,
      name: appUser.name,
      email: appUser.email,
      role: appUser.role,
      isActive: appUser.isActive,
      totpSecret: appUser.totpSecret,
      mfaRequired: appUser.mfaRequired,
      createdAt: appUser.createdAt,
    })
    .from(appUser)
    .where(inArray(appUser.id, ids));
  return rows
    .filter((r) => isStoreRole(r.role))
    .map(({ totpSecret, ...r }) => ({ ...r, hasTotp: !!totpSecret }))
    .sort((a, b) => Number(b.isActive) - Number(a.isActive) || (a.role === b.role ? 0 : a.role === "store_manager" ? -1 : 1) || a.name.localeCompare(b.name));
}

/** The member, if the manager may change them: a store_staff account whose stores are all run by this manager. */
async function memberFor(db: Db, user: SessionUser, code: number, userId: number) {
  assertCanManageTeam(user, code);
  if (userId === user.id) throw new BookingError("FORBIDDEN", "Use «Account» to change your own access");
  const [m] = await db.select({ id: appUser.id, role: appUser.role, name: appUser.name }).from(appUser).where(eq(appUser.id, userId));
  const stores = (await db.select({ code: userStore.entityCode }).from(userStore).where(eq(userStore.userId, userId))).map((r) => r.code);
  if (!m || !stores.includes(code)) throw new BookingError("NOT_FOUND", "Not a member of this store");
  if (user.role !== "admin") {
    if (m.role !== "store_staff") throw new BookingError("FORBIDDEN", "Only the administrator can change a store manager");
    if (stores.some((s) => !(user.storeCodes ?? []).includes(s))) {
      throw new BookingError("FORBIDDEN", "This person also works for a store you do not manage");
    }
  }
  return m;
}

const memberSchema = z.object({
  name: z.string().trim().min(1).max(120),
  email: z.string().trim().toLowerCase().pipe(z.email()),
});

/** New store_staff account for this store; returns the one-time temporary password. */
export async function addTeamMember(db: Db, user: SessionUser, code: number, raw: unknown) {
  assertCanManageTeam(user, code);
  const parsed = memberSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", z.prettifyError(parsed.error));
  const v = parsed.data;
  const password = tempPassword();
  const passwordHash = await hashPassword(password);
  try {
    const id = await db.transaction(async (tx) => {
      const [u] = await tx
        .insert(appUser)
        .values({ email: v.email, name: v.name, role: "store_staff", passwordHash })
        .returning({ id: appUser.id });
      await tx.insert(userStore).values({ userId: u.id, entityCode: code });
      await tx.insert(auditLog).values({ userId: user.id, action: "team.add", target: `user:${u.id}`, details: { store: code, email: v.email } });
      return u.id;
    });
    return { id, password };
  } catch (e) {
    if (pgErrorCode(e) === PG_UNIQUE_VIOLATION) throw new BookingError("CONFLICT", "This e-mail already has an account");
    throw e;
  }
}

const actionSchema = z.discriminatedUnion("action", [
  z.object({ action: z.literal("deactivate") }),
  z.object({ action: z.literal("activate") }),
  z.object({ action: z.literal("reset-password") }),
  z.object({ action: z.literal("reset-2fa") }),
  z.object({ action: z.literal("mfa-on") }),
  z.object({ action: z.literal("mfa-off") }),
  /** Addetto ↔ Responsabile, administrator only (user 2026-12-15: «需要有给账号升权限的设置，不然每次都要删除重新创建»). */
  z.object({ action: z.literal("set-role"), role: z.enum(["store_staff", "store_manager"]) }),
]);

export async function teamAction(db: Db, user: SessionUser, code: number, userId: number, raw: unknown) {
  const parsed = actionSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", "Unknown action");
  await memberFor(db, user, code, userId);
  const { action } = parsed.data;
  if (parsed.data.action === "set-role") {
    if (user.role !== "admin") throw new BookingError("FORBIDDEN", "Only the administrator changes roles");
    const { role } = parsed.data;
    // Less access: signed out everywhere. More access: the next request already has it.
    await db.transaction(async (tx) => {
      await tx.update(appUser).set({ role }).where(eq(appUser.id, userId));
      if (role === "store_staff") await tx.delete(staffSession).where(eq(staffSession.userId, userId));
    });
    await audit(db, user, "team.set_role", `user:${userId}`, { store: code, role });
    return { ok: true };
  }
  // Signed out everywhere, and every browser asks for the authenticator code again.
  const signOut = async () => {
    await db.delete(staffSession).where(eq(staffSession.userId, userId));
    await db.delete(trustedDevice).where(eq(trustedDevice.userId, userId));
  };
  if (action === "deactivate" || action === "activate") {
    await db.update(appUser).set({ isActive: action === "activate" }).where(eq(appUser.id, userId));
    if (action === "deactivate") await signOut();
    await audit(db, user, `team.${action}`, `user:${userId}`, { store: code });
    return { ok: true };
  }
  if (action === "reset-password") {
    const password = tempPassword();
    await db.update(appUser).set({ passwordHash: await hashPassword(password) }).where(eq(appUser.id, userId));
    await signOut();
    await audit(db, user, "team.reset_password", `user:${userId}`, { store: code });
    return { password };
  }
  if (action === "mfa-on" || action === "mfa-off") {
    await setMfaRequired(db, userId, action === "mfa-on");
    await audit(db, user, `team.${action.replace("-", "_")}`, `user:${userId}`, { store: code });
    return { ok: true };
  }
  await db.update(appUser).set({ totpSecret: null, totpPendingSecret: null, totpLastStep: null }).where(eq(appUser.id, userId));
  await signOut();
  await audit(db, user, "team.reset_2fa", `user:${userId}`, { store: code });
  return { ok: true };
}

/** What the store's people did on the platform, newest first (store managers and the office only). */
export async function teamActivity(db: Db, user: SessionUser, code: number, limit = 100) {
  if (user.role === "buyer") assertCanAccessStore(user, code);
  else assertCanManageTeam(user, code);
  const ids = (await db.select({ id: userStore.userId }).from(userStore).where(eq(userStore.entityCode, code))).map((r) => r.id);
  if (!ids.length) return [];
  return db
    .select({ id: auditLog.id, at: auditLog.createdAt, userName: appUser.name, action: auditLog.action, target: auditLog.target })
    .from(auditLog)
    .innerJoin(appUser, eq(appUser.id, auditLog.userId))
    .where(inArray(auditLog.userId, ids))
    .orderBy(desc(auditLog.id))
    .limit(Math.min(500, Math.max(1, limit)));
}
