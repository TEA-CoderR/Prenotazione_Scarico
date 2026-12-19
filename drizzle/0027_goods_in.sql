-- What the ERP goods-in says arrived for each store order (2026-12-19, user: «桌面端和扫码枪上是看不到任何没到货反馈»):
-- the purchasing program sends it (PUT /api/erp/goods-in); the scanner shows «Arrivati x/y · Mancano z» and «Non arrivati».
ALTER TABLE store_order ADD COLUMN goods_in jsonb;
