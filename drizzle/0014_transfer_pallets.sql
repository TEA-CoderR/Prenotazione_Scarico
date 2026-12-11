-- Transfers: the sending store can ship on pallets too (not only boxes).
ALTER TABLE store_transfer ADD COLUMN pallets integer;
--> statement-breakpoint
ALTER TABLE store_transfer_event ADD COLUMN pallets integer;
