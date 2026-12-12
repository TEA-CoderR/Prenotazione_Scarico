-- Pieces per box of each product (the scanner shows it on the product card and in «Nuovo trasferimento»).
ALTER TABLE product_info ADD COLUMN pack numeric(10, 2);
