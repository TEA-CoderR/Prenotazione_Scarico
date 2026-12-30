import { connection, NextResponse } from "next/server";
import { getDb } from "@/db/client";
import { deviceInfoFrom, nightReport } from "@/lib/scanner";

// POST /api/scanner/night (Authorization: Bearer <device key>, header X-Night-Update) → {ok: true}
// The night update job of the scanner app says how its try went; «last seen» is not touched (nobody used the scanner).
export async function POST(request: Request) {
  await connection();
  const token = /^Bearer\s+(.+)$/i.exec(request.headers.get("authorization") ?? "")?.[1]?.trim();
  const info = deviceInfoFrom(request.headers);
  if (!info.nightUpdate) return NextResponse.json({ error: "VALIDATION" }, { status: 400 });
  if (!(await nightReport(getDb(), token, info))) return NextResponse.json({ error: "UNAUTHENTICATED" }, { status: 401 });
  return NextResponse.json({ ok: true });
}
