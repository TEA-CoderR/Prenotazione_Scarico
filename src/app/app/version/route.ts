import { connection } from "next/server";
import { latestAppRelease } from "@/lib/app-release";

// GET /app/version → the latest store scanner app: { versionCode, versionName, sha256, size, notes, url }.
// The scanner app asks this to update itself (download <site>/app, check the sha256, install).
// version.json is published next to the APK in the GitHub release "scanner-latest" (.github/workflows/scanner.yml).
export async function GET() {
  await connection();
  const body = await latestAppRelease();
  if (!body) return Response.json({ error: "NO_RELEASE" }, { status: 404, headers: { "Cache-Control": "no-cache" } });
  return Response.json({ ...body, url: "/app" }, { headers: { "Cache-Control": "no-cache" } });
}
