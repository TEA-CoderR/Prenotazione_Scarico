-- Booking and receiving made quick (2026-12-20, user: «预约卸货和确认收货一定要非常简单快捷», «BOLLA 必须扫描一遍，要能识别出清晰的文字»).
-- The scanner reads the delivery note (on-device text recognition) before a delivery can be confirmed: what it read
-- (lines, the DDT number and date, whether the supplier's name is on it) is kept with the receipt, and «Bolla rovinata»
-- (three photos that could not be read: torn or faded note) is marked so the office sees it.
ALTER TABLE store_receipt ADD COLUMN bolla jsonb;
--> statement-breakpoint
-- The pages after the first of a delivery note (the first stays in store_receipt.photo).
CREATE TABLE store_receipt_page (
  receipt_id integer NOT NULL REFERENCES store_receipt(id) ON DELETE CASCADE,
  page smallint NOT NULL,
  photo bytea NOT NULL,
  PRIMARY KEY (receipt_id, page)
);
