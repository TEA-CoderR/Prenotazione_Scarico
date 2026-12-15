import { eq, sql } from "drizzle-orm";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { createDb, type Db } from "@/db/client";
import { runMigrations } from "@/db/migrate";
import { appUser, auditLog } from "@/db/schema";
import { seed } from "@/db/seed";
import { createUser, listUsers, setUserMfa, updateUser } from "@/lib/admin/service";
import { authenticate, checkCredentials, createSession, getSessionUser, setMfaRequired } from "@/lib/auth/session";
import type { SessionUser } from "@/lib/auth/site-access";
import { BookingError } from "@/lib/booking/errors";
import { assertCanAccessStore, canAccessStore, canManageTeam, homeFor, storesFor } from "@/lib/store/access";
import { storeOverview } from "@/lib/store/overview";
import { addTeamMember, storeTeam, teamAction, teamActivity } from "@/lib/store/team";
import { putLines } from "@/lib/store-lists";
import { zonedToUtc } from "@/lib/time";

const url = process.env.TEST_DATABASE_URL;
const NOW = zonedToUtc("2026-12-02", "10:00", "Europe/Rome");

async function expectCode(p: Promise<unknown>, code: string) {
  await expect(p).rejects.toSatisfy((e: unknown) => e instanceof BookingError && e.code === code);
}

describe("store access rules", () => {
  const staffMarlia: SessionUser = { id: 1, role: "store_staff", siteIds: [], storeCodes: [2] };
  const managerMarlia: SessionUser = { id: 2, role: "store_manager", siteIds: [], storeCodes: [2] };
  const buyer: SessionUser = { id: 3, role: "buyer", siteIds: [] };
  const clerk: SessionUser = { id: 4, role: "warehouse_clerk", siteIds: [1], storeCodes: [2] };

  it("a store account opens only its own stores; the office opens every store", () => {
    expect(canAccessStore(staffMarlia, 2)).toBe(true);
    expect(canAccessStore(staffMarlia, 1)).toBe(false);
    expect(canAccessStore(buyer, 1)).toBe(true);
    // A warehouse account is not a store account, even with a stray user_store row.
    expect(canAccessStore(clerk, 2)).toBe(false);
    expect(() => assertCanAccessStore(staffMarlia, 1)).toThrow(BookingError);
    expect(() => assertCanAccessStore(staffMarlia, Number.NaN)).toThrow(BookingError);
  });

  it("only the store manager (and the admin) runs the team", () => {
    expect(canManageTeam(managerMarlia, 2)).toBe(true);
    expect(canManageTeam(managerMarlia, 1)).toBe(false);
    expect(canManageTeam(staffMarlia, 2)).toBe(false);
    expect(canManageTeam(buyer, 2)).toBe(false);
  });

  it("lands store accounts and the office in /negozio", () => {
    expect(homeFor("store_staff")).toBe("/negozio");
    expect(homeFor("buyer")).toBe("/negozio");
    expect(homeFor("warehouse_manager")).toBe("/magazzino");
    expect(homeFor("admin")).toBe("/magazzino");
    // The administrator signing in from /negozio/login stays in the store app; others go home.
    expect(homeFor("admin", "negozio")).toBe("/negozio");
    expect(homeFor("warehouse_clerk", "negozio")).toBe("/magazzino");
    expect(homeFor("store_staff", "magazzino")).toBe("/negozio");
  });
});

describe.skipIf(!url)("store web app (PostgreSQL)", () => {
  let db: Db;
  let close: () => Promise<void>;
  let admin: SessionUser;
  let managerMarlia: SessionUser;
  let staffMarliaId: number;

  beforeAll(async () => {
    const c = createDb(url!);
    db = c.db;
    close = () => c.pool.end();
    await db.execute(sql`drop schema if exists public cascade`);
    await db.execute(sql`drop schema if exists drizzle cascade`);
    await db.execute(sql`create schema public`);
    await runMigrations(db);
    await seed(db, { holidayYears: [2026] });
    const [a] = await db.insert(appUser).values({ email: "admin@casa-te.com", name: "Admin", role: "admin" }).returning();
    admin = { id: a.id, role: "admin", siteIds: [] };
  });
  afterAll(async () => {
    await close?.();
  });

  it("the admin creates store accounts tied to stores, and they need a store", async () => {
    await expectCode(createUser(db, admin, { email: "x@casa-te.com", name: "X", role: "store_manager", siteIds: [], storeCodes: [] }), "VALIDATION");
    await expectCode(createUser(db, admin, { email: "x@casa-te.com", name: "X", role: "store_manager", siteIds: [], storeCodes: [42] }), "VALIDATION");
    const m = await createUser(db, admin, { email: "resp.marlia@casa-te.com", name: "Giulia", role: "store_manager", siteIds: [], storeCodes: [2] });
    const b = await createUser(db, admin, { email: "acquisti@casa-te.com", name: "Ufficio", role: "buyer", siteIds: [], storeCodes: [] });
    const users = await listUsers(db, admin);
    expect(users.find((u) => u.id === m.id)).toMatchObject({ role: "store_manager", storeCodes: [2], siteIds: [] });
    expect(users.find((u) => u.id === b.id)).toMatchObject({ role: "buyer", storeCodes: [], siteIds: [] });

    // The session carries the stores.
    const userId = await checkCredentials(db, "resp.marlia@casa-te.com", m.password);
    const { token } = await createSession(db, userId!, NOW, true);
    const me = await getSessionUser(db, token, NOW);
    expect(me).toMatchObject({ role: "store_manager", storeCodes: [2] });
    managerMarlia = me!;
    expect((await storesFor(db, managerMarlia)).map((s) => s.name)).toEqual(["MARLIA"]);
    const buyer = { id: b.id, role: "buyer" as const, siteIds: [] };
    expect((await storesFor(db, buyer)).length).toBe(6);
  });

  it("the store manager adds staff to the store, and only to the store", async () => {
    const r = await addTeamMember(db, managerMarlia, 2, { name: "Marco", email: "marco@casa-te.com" });
    staffMarliaId = r.id;
    expect(r.password).toHaveLength(16);
    expect(await checkCredentials(db, "marco@casa-te.com", r.password)).toBe(r.id);
    await expectCode(addTeamMember(db, managerMarlia, 1, { name: "Y", email: "y@casa-te.com" }), "FORBIDDEN");
    await expectCode(addTeamMember(db, managerMarlia, 2, { name: "Marco 2", email: "marco@casa-te.com" }), "CONFLICT");
    const team = await storeTeam(db, managerMarlia, 2);
    expect(team.map((m) => [m.name, m.role])).toEqual([
      ["Giulia", "store_manager"],
      ["Marco", "store_staff"],
    ]);
  });

  it("the store manager switches staff off, but not a manager, and not staff of another store", async () => {
    await teamAction(db, managerMarlia, 2, staffMarliaId, { action: "deactivate" });
    expect((await storeTeam(db, managerMarlia, 2)).find((m) => m.id === staffMarliaId)?.isActive).toBe(false);
    await teamAction(db, managerMarlia, 2, staffMarliaId, { action: "activate" });
    const { password } = (await teamAction(db, managerMarlia, 2, staffMarliaId, { action: "reset-password" })) as { password: string };
    expect(await checkCredentials(db, "marco@casa-te.com", password)).toBe(staffMarliaId);

    // Own account and other managers: only the admin.
    await expectCode(teamAction(db, managerMarlia, 2, managerMarlia.id, { action: "deactivate" }), "FORBIDDEN");
    const other = await createUser(db, admin, { email: "vice.marlia@casa-te.com", name: "Vice", role: "store_manager", siteIds: [], storeCodes: [2] });
    await expectCode(teamAction(db, managerMarlia, 2, other.id, { action: "deactivate" }), "FORBIDDEN");
    // Staff who also works in Foiano: the Marlia manager cannot lock them out of Foiano.
    const both = await createUser(db, admin, { email: "jolly@casa-te.com", name: "Jolly", role: "store_staff", siteIds: [], storeCodes: [1, 2] });
    await expectCode(teamAction(db, managerMarlia, 2, both.id, { action: "deactivate" }), "FORBIDDEN");
    // Foiano staff is not in the Marlia team.
    const foiano = await createUser(db, admin, { email: "foiano@casa-te.com", name: "F", role: "store_staff", siteIds: [], storeCodes: [1] });
    await expectCode(teamAction(db, managerMarlia, 2, foiano.id, { action: "deactivate" }), "NOT_FOUND");
    await expectCode(storeTeam(db, managerMarlia, 1), "FORBIDDEN");

    const log = await teamActivity(db, managerMarlia, 2);
    expect(log.map((e) => e.action)).toEqual(["team.reset_password", "team.activate", "team.deactivate", "team.add"]);
    const staff: SessionUser = { id: staffMarliaId, role: "store_staff", siteIds: [], storeCodes: [2] };
    await expectCode(teamActivity(db, staff, 2), "FORBIDDEN");
  });

  it("the store manager switches two-step verification off and on for staff", async () => {
    const { password } = (await teamAction(db, managerMarlia, 2, staffMarliaId, { action: "reset-password" })) as { password: string };
    // Default on: without an authenticator the session can only set one up.
    expect(await authenticate(db, "marco@casa-te.com", password, undefined, NOW)).toMatchObject({ status: "ok", mfaVerified: false });
    await setMfaRequired(db, staffMarliaId, true);
    const secret = "JBSWY3DPEHPK3PXP";
    await db.update(appUser).set({ totpSecret: secret }).where(eq(appUser.id, staffMarliaId));
    expect(await authenticate(db, "marco@casa-te.com", password, undefined, NOW)).toEqual({ status: "totp_required" });
    const { token } = await createSession(db, staffMarliaId, NOW, false);

    await teamAction(db, managerMarlia, 2, staffMarliaId, { action: "mfa-off" });
    expect(await authenticate(db, "marco@casa-te.com", password, undefined, NOW)).toMatchObject({ status: "ok", mfaVerified: true });
    expect((await getSessionUser(db, token, NOW))?.mfaVerified).toBe(true); // the open session works now
    let m = (await storeTeam(db, managerMarlia, 2)).find((x) => x.id === staffMarliaId)!;
    expect(m).toMatchObject({ mfaRequired: false, hasTotp: false });

    await teamAction(db, managerMarlia, 2, staffMarliaId, { action: "mfa-on" });
    expect(await getSessionUser(db, token, NOW)).toBeNull(); // signed out
    expect(await authenticate(db, "marco@casa-te.com", password, undefined, NOW)).toMatchObject({ status: "ok", mfaVerified: false });
    m = (await storeTeam(db, managerMarlia, 2)).find((x) => x.id === staffMarliaId)!;
    expect(m.mfaRequired).toBe(true);
    expect((await teamActivity(db, managerMarlia, 2)).slice(0, 2).map((e) => e.action)).toEqual(["team.mfa_on", "team.mfa_off"]);
    // Not for the own account, nor for another manager.
    await expectCode(teamAction(db, managerMarlia, 2, managerMarlia.id, { action: "mfa-off" }), "FORBIDDEN");

    // The admin switches it for anyone, also the own account.
    await setUserMfa(db, admin, managerMarlia.id, false);
    expect((await listUsers(db, admin)).find((u) => u.id === managerMarlia.id)?.mfaRequired).toBe(false);
    await setUserMfa(db, admin, managerMarlia.id, true);
    await expectCode(setUserMfa(db, managerMarlia, staffMarliaId, false), "FORBIDDEN");
  });

  it("only the administrator promotes staff to store manager and back, without a new account", async () => {
    await expectCode(teamAction(db, managerMarlia, 2, staffMarliaId, { action: "set-role", role: "store_manager" }), "FORBIDDEN");
    await expectCode(teamAction(db, admin, 2, staffMarliaId, { action: "set-role", role: "admin" }), "VALIDATION");
    await teamAction(db, admin, 2, staffMarliaId, { action: "set-role", role: "store_manager" });
    expect((await storeTeam(db, admin, 2)).find((m) => m.id === staffMarliaId)?.role).toBe("store_manager");
    const { token } = await createSession(db, staffMarliaId, NOW, true);
    await teamAction(db, admin, 2, staffMarliaId, { action: "set-role", role: "store_staff" });
    expect(await getSessionUser(db, token, NOW)).toBeNull(); // less access: signed out
    expect((await storeTeam(db, admin, 2)).find((m) => m.id === staffMarliaId)?.role).toBe("store_staff");
  });

  it("changing an account to a warehouse role drops its stores", async () => {
    const u = await createUser(db, admin, { email: "move@casa-te.com", name: "Move", role: "store_staff", siteIds: [], storeCodes: [3] });
    const [s] = await db.execute<{ id: number }>(sql`select id from site where code = 'BMS-SFILIPPO'`).then((r) => r.rows);
    await updateUser(db, admin, u.id, { name: "Move", role: "warehouse_clerk", siteIds: [s.id], storeCodes: [3] });
    expect((await listUsers(db, admin)).find((x) => x.id === u.id)).toMatchObject({ storeCodes: [], siteIds: [s.id] });
    const audits = await db.select().from(auditLog);
    expect(audits.some((a) => a.action === "user.update")).toBe(true);
  });

  it("«Oggi» shows this week's list and the office's answers of the store", async () => {
    const empty = await storeOverview(db, 2, NOW);
    expect(empty.list).toMatchObject({ status: "draft", items: 0, boxes: 0 });
    expect(empty.requests).toMatchObject({ answersToRead: 0, officeAsks: 0, waiting: 0 });
    expect(empty.lastOrder).toBeNull();

    await putLines(db, { name: "Scanner 1", entityCode: 2 }, { lines: [{ ean: "8001", name: "DASH", boxes: 3 }, { ean: "8002", name: "SVELTO", boxes: 2 }] }, NOW);
    const after = await storeOverview(db, 2, NOW);
    expect(after.list).toMatchObject({ items: 2, boxes: 5 });
    // Another store's list does not show.
    expect((await storeOverview(db, 1, NOW)).list.items).toBe(0);
  });
});
