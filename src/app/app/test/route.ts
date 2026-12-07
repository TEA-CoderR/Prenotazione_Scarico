// GET /app/test → the TEST build of the store scanner app («CASA&TE Test», it.casate.scanner.test).
// It installs next to the real app and never updates itself; the real app keeps using /app and /app/version.
// casate-scanner-test.apk is published in the GitHub pre-release "scanner-test" by .github/workflows/scanner.yml
// (pull requests with the label "scanner-test").
export function GET() {
  return Response.redirect("https://github.com/TEA-CoderR/Prenotazione_Scarico/releases/download/scanner-test/casate-scanner-test.apk", 302);
}
