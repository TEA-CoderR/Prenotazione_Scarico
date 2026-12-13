-- Transfers made on a store's scanner («Nuovo trasferimento», 2026-12-12): the store scans its own goods and
-- divides them among the other stores. The draft lives on the server (any scanner of the store continues it);
-- on «Registra» one transfer per receiving store is written, already picked (the goods are set aside), so the
-- store web / the purchasing program give the DDT list for the ERP.
-- origin = who owns the transfer: the purchasing program's snapshot never closes or cancels a 'scanner' one.
ALTER TABLE store_transfer ADD COLUMN origin text NOT NULL DEFAULT 'program' CHECK (origin IN ('program', 'scanner'));
--> statement-breakpoint
ALTER TABLE store_transfer ADD COLUMN created_by text;
--> statement-breakpoint
CREATE TABLE store_transfer_draft (
  entity_code smallint PRIMARY KEY REFERENCES entity(code),
  lines jsonb NOT NULL DEFAULT '[]'::jsonb,
  updated_by text,
  updated_at timestamptz NOT NULL DEFAULT now()
);
--> statement-breakpoint
-- The ERP supplier id / supplier's article code of each product (for the DDT list of a store-made transfer).
ALTER TABLE product_info ADD COLUMN sup_id text NOT NULL DEFAULT '';
--> statement-breakpoint
ALTER TABLE product_info ADD COLUMN sup_code text NOT NULL DEFAULT '';
