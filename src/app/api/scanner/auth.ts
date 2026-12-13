import { connection, NextResponse } from "next/server";
import { getDb } from "@/db/client";
import { BookingError } from "@/lib/booking/errors";
import { deviceFor, deviceInfoFrom, type DeviceRow } from "@/lib/scanner";

/** X-Store: the store a manager scanner is working for ("0" = BMS); missing or not a number = none. */
export function storeHeader(request: Request): number | null {
  const v = request.headers.get("x-store")?.trim() ?? "";
  return /^\d{1,2}$/.test(v) ? Number(v) : null;
}

/**
 * The calling scanner (Authorization: Bearer <device key>), or a 401 / 403 to return as is.
 * A manager scanner works for the store in X-Store (one of its stores; a new one is logged as a switch):
 * `entityCode` of the returned row is that store, so every endpoint counts the call for it.
 */
export async function requireDevice(request: Request): Promise<DeviceRow | Response> {
  await connection();
  const token = /^Bearer\s+(.+)$/i.exec(request.headers.get("authorization") ?? "")?.[1]?.trim();
  try {
    const d = await deviceFor(getDb(), token, new Date(), storeHeader(request), deviceInfoFrom(request.headers));
    return d ?? NextResponse.json({ error: "UNAUTHENTICATED" }, { status: 401 });
  } catch (err) {
    if (err instanceof BookingError && err.code === "FORBIDDEN") return NextResponse.json({ error: "FORBIDDEN", message: err.message }, { status: 403 });
    throw err;
  }
}
