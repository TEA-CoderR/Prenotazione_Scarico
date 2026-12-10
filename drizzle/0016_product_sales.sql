-- Scanner «Scheda prodotto» (2026-12-10): monthly sales of every store for any product, from the purchasing program.
-- sales = {"store": {"m": [24 monthly quantities, oldest first], "d30": sold in the last 30 days}}; sales_month = the last month of the 24 ("YYYY-MM").
ALTER TABLE product_info ADD COLUMN sales jsonb;
--> statement-breakpoint
ALTER TABLE product_info ADD COLUMN sales_month text;
