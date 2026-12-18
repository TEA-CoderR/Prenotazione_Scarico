-- Purchase price per piece of each product (ERP PrezzoForn): the product card of a manager scanner shows it (2026-12-18,
-- user: «如果是管理设备，还可以再显示进价»). Store scanners never receive it.
ALTER TABLE product_info ADD COLUMN cost numeric(12, 3);
