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
--> statement-breakpoint
-- The product card of the scanner's home (any product, not only DETERSIVI): name, price and the stock of every store,
-- published by the purchasing program once a day in parts (upload id: the last part drops rows not in this upload).
CREATE TABLE product_info (
  ean text PRIMARY KEY,
  code text NOT NULL DEFAULT '',
  name text NOT NULL DEFAULT '',
  dept text NOT NULL DEFAULT '',
  supplier text NOT NULL DEFAULT '',
  price numeric(10, 2),
  promo numeric(10, 2),
  promo_end text,
  stock jsonb NOT NULL DEFAULT '{}',
  upload text NOT NULL,
  data_date text,
  updated_at timestamptz NOT NULL DEFAULT now()
);
