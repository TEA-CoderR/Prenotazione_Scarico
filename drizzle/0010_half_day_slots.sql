-- Bookings by half day (2026-12-01, purchasing office): carriers no longer pick an exact time,
-- they pick «mattina» or «pomeriggio»; each half day of a site takes at most slot_capacity bookings (default 5).
-- A slot booking stores the whole half-day window in start_at / end_at and slot = 'am' | 'pm'.
-- Older bookings keep their exact time (slot NULL) and count towards the half day they start in.
ALTER TABLE booking DROP CONSTRAINT IF EXISTS booking_no_overlap;
--> statement-breakpoint
ALTER TABLE booking ADD COLUMN slot text CHECK (slot IN ('am', 'pm'));
--> statement-breakpoint
ALTER TABLE booking_policy ADD COLUMN slot_capacity integer NOT NULL DEFAULT 5 CHECK (slot_capacity BETWEEN 1 AND 50);
