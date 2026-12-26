-- Bookings by day (2026-12-26, purchasing office: «不用分上午和下午，就每天最多五个卸货位置»): a booking holds the whole
-- day (slot = 'day', start_at..end_at = the day's opening hours); each day of a site takes at most slot_capacity
-- bookings. Older 'am' / 'pm' bookings stay as they are and count in their day.
ALTER TABLE booking DROP CONSTRAINT IF EXISTS booking_slot_check;
--> statement-breakpoint
ALTER TABLE booking ADD CONSTRAINT booking_slot_check CHECK (slot IN ('am', 'pm', 'day'));
