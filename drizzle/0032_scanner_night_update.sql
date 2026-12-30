-- The night update tells the platform how each try went (2026-12-30, user: «check that the automatic update works»):
-- night_update = "<result>;<version it tried>" (installed / installing / failed / tap / screen / offline / uptodate /
-- download / perm / old, see AutoUpdate in the app), night_update_at = when the scanner tried. Reported by the night job
-- itself (POST /api/scanner/night, «last seen» untouched) and with every call of the app.
ALTER TABLE scanner_device ADD COLUMN night_update text;
--> statement-breakpoint
ALTER TABLE scanner_device ADD COLUMN night_update_at timestamptz;
