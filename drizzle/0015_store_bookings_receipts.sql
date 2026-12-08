-- Arrivi phase 2: the store books the unloading of an order, adds orders the program does not know,
-- and registers a delivery with the photo of its delivery note, pallets / boxes, amount and who received it.
ALTER TABLE store_order ADD COLUMN order_no text;
--> statement-breakpoint
ALTER TABLE store_order ADD COLUMN booking_id bigint REFERENCES booking(id);
--> statement-breakpoint
ALTER TABLE store_order ADD COLUMN manual boolean NOT NULL DEFAULT false;
--> statement-breakpoint
ALTER TABLE store_order ADD COLUMN created_by text;
--> statement-breakpoint
ALTER TABLE store_receipt ADD COLUMN doc_type text;
--> statement-breakpoint
ALTER TABLE store_receipt ADD COLUMN pallets integer;
--> statement-breakpoint
ALTER TABLE store_receipt ADD COLUMN colli integer;
--> statement-breakpoint
ALTER TABLE store_receipt ADD COLUMN doc_amount numeric(12, 2);
--> statement-breakpoint
ALTER TABLE store_receipt ADD COLUMN photo bytea;
--> statement-breakpoint
ALTER TABLE store_receipt ADD COLUMN device text;
--> statement-breakpoint
CREATE TABLE store_receiver (
  id serial PRIMARY KEY,
  entity_code smallint NOT NULL REFERENCES entity(code),
  name text NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  last_used_at timestamptz NOT NULL DEFAULT now()
);
--> statement-breakpoint
CREATE UNIQUE INDEX store_receiver_name ON store_receiver (entity_code, lower(name));
