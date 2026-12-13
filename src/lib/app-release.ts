// The latest store scanner app published by the CI: version.json next to the APK in the GitHub release
// "scanner-latest" (.github/workflows/scanner.yml). Used by GET /app/version (the scanners update themselves)
// and by the office's scanner list (which scanners are behind).
const SRC = "https://github.com/TEA-CoderR/Prenotazione_Scarico/releases/download/scanner-latest/version.json";
const MAX_AGE = 5 * 60_000;

let cache: { at: number; body: Record<string, unknown> | null } | null = null;

/** version.json ({versionCode, versionName, sha256, size, notes, signed}); null = no release (or GitHub never reached). */
export async function latestAppRelease(): Promise<Record<string, unknown> | null> {
  if (!cache || Date.now() - cache.at > MAX_AGE) {
    try {
      const r = await fetch(SRC, { cache: "no-store", redirect: "follow", signal: AbortSignal.timeout(10_000) });
      if (r.ok) cache = { at: Date.now(), body: (await r.json()) as Record<string, unknown> };
      else if (r.status === 404) cache = { at: Date.now(), body: null };
    } catch {
      // GitHub not reachable: keep the last answer (if any)
    }
  }
  return cache?.body ?? null;
}
