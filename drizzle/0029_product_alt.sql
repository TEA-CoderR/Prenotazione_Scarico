-- The product's other barcodes in the ERP (codbarre, besides the main one prodotti.CodBarre): the code printed on the
-- pack is often one of these, and the scanner found nothing (2026-12-21, 8000187083638 → CUSCINO CUCCIA 50X80CM).
-- The product card and the search find a product by any of them; the card still shows the main barcode.
ALTER TABLE product_info ADD COLUMN alt text[] NOT NULL DEFAULT '{}';
--> statement-breakpoint
CREATE INDEX product_info_alt_idx ON product_info USING gin (alt);
