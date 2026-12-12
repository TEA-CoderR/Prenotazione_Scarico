-- Manager scanners (2026-12-12): one device a manager carries from store to store and switches between the stores and
-- BMS it may use. A store scanner keeps entity_code; a manager scanner has kind 'manager', the codes it may switch to
-- (stores) and the one it is on now (current_store, chosen on the device and sent with every call as X-Store).
-- Every switch is kept in scanner_switch so the office sees who worked where.
ALTER TABLE scanner_device ADD COLUMN kind text NOT NULL DEFAULT 'store' CHECK (kind IN ('store', 'manager'));
--> statement-breakpoint
ALTER TABLE scanner_device ADD COLUMN stores smallint[] NOT NULL DEFAULT '{}';
--> statement-breakpoint
ALTER TABLE scanner_device ADD COLUMN current_store smallint;
--> statement-breakpoint
ALTER TABLE scanner_device ADD COLUMN current_since timestamptz;
--> statement-breakpoint
CREATE TABLE scanner_switch (
  id serial PRIMARY KEY,
  device_id integer NOT NULL REFERENCES scanner_device(id) ON DELETE CASCADE,
  from_store smallint,
  to_store smallint NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now()
);
--> statement-breakpoint
CREATE INDEX scanner_switch_device_idx ON scanner_switch (device_id, created_at DESC);
