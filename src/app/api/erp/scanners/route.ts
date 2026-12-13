import type { NextRequest } from "next/server";
import { getDb } from "@/db/client";
import { latestAppRelease } from "@/lib/app-release";
import { createDevice, latestCatalogInfo, listDevices } from "@/lib/scanner";
import { bookingErrorResponse } from "../../errors";
import { requireErp } from "../auth";

// GET /api/erp/scanners → {devices, catalog, app}   (catalog = latest published snapshot info;
// app = latest published scanner app {versionCode, versionName} or null, to see which scanners are behind)
export async function GET(request: NextRequest) {
  const denied = await requireErp(request);
  if (denied) return denied;
  const db = getDb();
  const [devices, catalog, rel] = await Promise.all([listDevices(db), latestCatalogInfo(db), latestAppRelease()]);
  const code = Number(rel?.versionCode);
  const app = code > 0 ? { versionCode: code, versionName: String(rel?.versionName ?? `1.0.${code}`) } : null;
  return Response.json({ devices, catalog, app });
}

// POST /api/erp/scanners {name, entityCode?, kind?: "store" | "manager", stores?: [codes]} → {device, pairCode}
// (pairing code shown once; a manager scanner switches between `stores`, BMS = 0)
export async function POST(request: NextRequest) {
  const denied = await requireErp(request);
  if (denied) return denied;
  const body = await request.json().catch(() => null);
  try {
    return Response.json(await createDevice(getDb(), body ?? {}), { status: 201 });
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
