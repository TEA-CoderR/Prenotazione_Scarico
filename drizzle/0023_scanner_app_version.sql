-- What each scanner runs (2026-12-13, user: «I never saw the scanners update by themselves»): every call of the app
-- reports its versionCode, the Android version and whether the night update can install without a tap
-- (ok / tap / perm / old / nojob, see Updater.autoState in the app). Shown to the office next to «last seen».
ALTER TABLE scanner_device ADD COLUMN app_version integer;
--> statement-breakpoint
ALTER TABLE scanner_device ADD COLUMN android text;
--> statement-breakpoint
ALTER TABLE scanner_device ADD COLUMN auto_update text;
