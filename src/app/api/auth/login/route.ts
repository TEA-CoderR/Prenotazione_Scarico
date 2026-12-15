import { NextResponse, type NextRequest } from "next/server";
import { z } from "zod";
import { eq } from "drizzle-orm";
import { getDb } from "@/db/client";
import { appUser } from "@/db/schema";
import { homeFor } from "@/lib/store/access";
import {
  authenticate,
  createSession,
  SESSION_COOKIE,
  SESSION_COOKIE_DAYS,
  TRUSTED_DEVICE_COOKIE,
  trustDevice,
} from "@/lib/auth/session";
import { clientIp, rateLimit } from "@/lib/rate-limit";
import { tooManyRequests } from "../../errors";
import { rejectCrossSite, sessionCookieOptions } from "../../staff/auth";

const body = z.object({
  email: z.string().trim().toLowerCase().max(200),
  password: z.string().max(200),
  code: z.string().trim().max(10).optional(),
  /** «Ricorda questo dispositivo»: no code on this browser for 90 days. */
  remember: z.boolean().optional(),
  /** The login page used (/negozio/login or /magazzino/login): decides where the administrator lands. */
  area: z.enum(["negozio", "magazzino"]).optional(),
});

const ERRORS = {
  bad_credentials: ["BAD_CREDENTIALS", 401],
  totp_required: ["TOTP_REQUIRED", 401],
  bad_totp: ["BAD_TOTP", 401],
} as const;

// POST /api/auth/login {email, password, code?, remember?}
// The code is not asked on a browser remembered with «remember» (cookie tdev, 90 days).
// → 200 {mfaSetupRequired, home} (home = /negozio for store accounts, and for the admin signing in from /negozio/login; else /magazzino); 401 BAD_CREDENTIALS | TOTP_REQUIRED (ask for the code) | BAD_TOTP
export async function POST(request: NextRequest) {
  const blocked = rejectCrossSite(request);
  if (blocked) return blocked;
  const parsed = body.safeParse(await request.json().catch(() => null));
  if (!parsed.success) return NextResponse.json({ error: "VALIDATION" }, { status: 400 });
  const { email, password, code, remember, area } = parsed.data;

  // Slow down guessing of passwords and codes, per address and per IP.
  const ip = clientIp(request.headers);
  if (!rateLimit(`login-ip:${ip}`, 30, 15 * 60_000) || !rateLimit(`login:${email}`, 8, 15 * 60_000)) {
    return tooManyRequests();
  }

  const db = getDb();
  const now = new Date();
  const result = await authenticate(db, email, password, code || undefined, now, request.cookies.get(TRUSTED_DEVICE_COOKIE)?.value);
  if (result.status !== "ok") {
    const [error, status] = ERRORS[result.status];
    return NextResponse.json({ error }, { status });
  }
  const { token } = await createSession(db, result.userId, now, result.mfaVerified);
  const [u] = await db.select({ role: appUser.role }).from(appUser).where(eq(appUser.id, result.userId));
  const res = NextResponse.json({ ok: true, mfaSetupRequired: !result.mfaVerified, home: homeFor(u.role, area) });
  res.cookies.set(SESSION_COOKIE, token, sessionCookieOptions(new Date(now.getTime() + SESSION_COOKIE_DAYS * 86_400_000)));
  if (result.usedCode && remember) {
    const device = await trustDevice(db, result.userId, now);
    res.cookies.set(TRUSTED_DEVICE_COOKIE, device.token, sessionCookieOptions(device.expiresAt));
  }
  return res;
}
