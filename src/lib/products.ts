import { and, asc, eq, ilike, inArray, ne, or, sql } from "drizzle-orm";
import { z } from "zod";
import type { Db } from "@/db/client";
import { auditLog, entity, productInfo } from "@/db/schema";
import { BookingError } from "@/lib/booking/errors";
import { normEan } from "@/lib/store-lists";

/**
 * «Scheda prodotto» of the scanner's home: any product the store scans outside DETERSIVI (name, department,
 * supplier, price, promo and the stock of every store). The purchasing program publishes the whole table once a
 * day in parts (POST /api/erp/products); the last part removes the products that were not in this upload.
 * The scanner asks for one barcode at a time (GET /api/scanner/product?ean=…): nothing big to download.
 */

export const MAX_ROWS_PER_PART = 5000;
const num = z.number().finite().min(0).max(100_000).nullable();
const qty = z.number().finite().min(-100_000).max(1_000_000);
/** {store: {m: monthly quantities, oldest first; d30: the last 30 days}} (2026-12-10); null / missing = nothing sold */
const sales = z
  .record(z.string().regex(/^\d{1,2}$/), z.object({ m: z.array(qty).min(1).max(36), d30: qty }))
  .nullable()
  .optional();
export const MAX_ALT = 50;
/** [ean, code, name, dept, supplier, price, promo, promoEnd, {store: pieces}, {store: {m, d30}}?, [supId, supCode]?, pack?, cost?, [alt]?] */
const row = z.tuple([
  z.string().trim().regex(/^\d{1,20}$/),
  z.string().trim().max(40),
  z.string().trim().max(200),
  z.string().trim().max(80),
  z.string().trim().max(120),
  num,
  num,
  z.string().regex(/^\d{4}-\d{2}-\d{2}$/).nullable(),
  z.record(z.string().regex(/^\d{1,2}$/), qty),
  sales,
  /** ERP supplier id / supplier's article code (2026-12-12: DDT lists of store-made transfers) */
  z.tuple([z.string().trim().max(20), z.string().trim().max(60)]).nullable().optional(),
  /** pieces per box in the ERP (qtasmallbox; 2026-12-12: the scanner shows it); 0 / null = not known */
  z.number().nonnegative().max(100000).nullable().optional(),
  /** purchase price per piece in the ERP (PrezzoForn; 2026-12-18: only manager scanners see it); 0 / null = not known */
  z.number().finite().nonnegative().max(100_000).nullable().optional(),
  /** the product's other barcodes in the ERP (codbarre; 2026-12-21: the code on the pack is often one of these) */
  z.array(z.string().trim().regex(/^\d{1,20}$/)).max(MAX_ALT).nullable().optional(),
]);
const partSchema = z.object({
  upload: z.string().trim().min(6).max(60),
  part: z.number().int().min(0),
  parts: z.number().int().min(1).max(200),
  dataDate: z.string().regex(/^\d{4}-\d{2}-\d{2}$/).nullable().default(null),
  /** the last month of the rows' sales ("YYYY-MM"); without it the sales are not kept */
  salesMonth: z.string().regex(/^\d{4}-(0[1-9]|1[0-2])$/).nullable().default(null),
  rows: z.array(row).max(MAX_ROWS_PER_PART),
});

/** One part of the daily upload. The last part (part = parts − 1) drops what this upload did not send. */
export async function putProductsPart(db: Db, raw: unknown, now = new Date()) {
  const parsed = partSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", z.prettifyError(parsed.error));
  const p = parsed.data;
  if (p.part >= p.parts) throw new BookingError("VALIDATION", "part must be < parts");
  const seen = new Map<string, z.infer<typeof row>>();
  for (const r of p.rows) seen.set(normEan(r[0]), r); // the same barcode twice: the last one
  return db.transaction(async (tx) => {
    const values = [...seen].map(([ean, r]) => ({
      ean,
      code: r[1],
      name: r[2],
      dept: r[3],
      supplier: r[4],
      price: r[5],
      promo: r[6],
      promoEnd: r[7],
      stock: r[8],
      supId: r[10]?.[0] ?? "",
      supCode: r[10]?.[1] ?? "",
      pack: r[11] && r[11] > 0 ? r[11] : null,
      cost: r[12] && r[12] > 0 ? r[12] : null,
      alt: [...new Set((r[13] ?? []).map(normEan))].filter((a) => a !== ean),
      sales: p.salesMonth && r[9] && Object.keys(r[9]).length ? r[9] : null,
      salesMonth: p.salesMonth,
      upload: p.upload,
      dataDate: p.dataDate,
      updatedAt: now,
    }));
    for (let k = 0; k < values.length; k += 1000) {
      await tx
        .insert(productInfo)
        .values(values.slice(k, k + 1000))
        .onConflictDoUpdate({
          target: productInfo.ean,
          set: {
            code: sql`excluded.code`,
            name: sql`excluded.name`,
            dept: sql`excluded.dept`,
            supplier: sql`excluded.supplier`,
            price: sql`excluded.price`,
            promo: sql`excluded.promo`,
            promoEnd: sql`excluded.promo_end`,
            stock: sql`excluded.stock`,
            supId: sql`excluded.sup_id`,
            supCode: sql`excluded.sup_code`,
            pack: sql`excluded.pack`,
            cost: sql`excluded.cost`,
            alt: sql`excluded.alt`,
            sales: sql`excluded.sales`,
            salesMonth: sql`excluded.sales_month`,
            upload: sql`excluded.upload`,
            dataDate: sql`excluded.data_date`,
            updatedAt: sql`excluded.updated_at`,
          },
        });
    }
    let removed = 0;
    const last = p.part === p.parts - 1;
    if (last) {
      // Safety: an upload must have come in full (every part) before the old rows go.
      const [{ n }] = await tx.select({ n: sql<number>`count(*)::int` }).from(productInfo).where(eq(productInfo.upload, p.upload));
      if (n > 0) {
        const gone = await tx.delete(productInfo).where(ne(productInfo.upload, p.upload)).returning({ ean: productInfo.ean });
        removed = gone.length;
      }
      await tx.insert(auditLog).values({ action: "products.publish", target: `upload:${p.upload}`, details: { rows: n, removed, dataDate: p.dataDate } });
    }
    return { written: values.length, done: last, removed };
  });
}

/**
 * The product with this barcode (leading zeros ignored): its main barcode, else one of its other barcodes in the ERP
 * (2026-12-21: 8000187083638 is on the pack of CUSCINO CUCCIA 50X80CM, main 8052464020225). The same other barcode on
 * more than one product (rare, an ERP mistake): the first by main barcode, always the same one.
 */
export async function productByEan(db: Db, rawEan: string) {
  const ean = normEan(rawEan);
  if (!ean) return null;
  const [p] = await db.select().from(productInfo).where(eq(productInfo.ean, ean));
  if (p) return p;
  const [a] = await db
    .select()
    .from(productInfo)
    .where(sql`${productInfo.alt} @> ARRAY[${ean}]::text[]`)
    .orderBy(asc(productInfo.ean))
    .limit(1);
  return a ?? null;
}

/**
 * One product by barcode (leading zeros ignored; also by one of its other barcodes), with the stock of every store by name; null = not known.
 * `withCost`: the purchase price too (manager scanners only, 2026-12-18); a store scanner never receives it.
 */
export async function productCard(db: Db, rawEan: string, storeCode: number | null, withCost = false) {
  if (!/^\d{1,20}$/.test(rawEan.trim())) throw new BookingError("VALIDATION", "Codice a barre non valido");
  const p = await productByEan(db, rawEan);
  if (!p) return null;
  const codes = [...new Set([...Object.keys(p.stock), ...Object.keys(p.sales ?? {})])].map(Number);
  const names = codes.length
    ? await db
        .select({ code: entity.code, name: entity.name })
        .from(entity)
        .where(and(inArray(entity.code, codes), eq(entity.isActive, true)))
    : [];
  const nameOf = (c: number) => names.find((n) => n.code === c)?.name ?? (c === 0 ? "Magazzino" : `Negozio ${c}`);
  const order = (a: { code: number; mine: boolean }, b: { code: number; mine: boolean }) => Number(b.mine) - Number(a.mine) || a.code - b.code;
  const stock = Object.keys(p.stock)
    .map(Number)
    .map((c) => ({ code: c, name: nameOf(c), qty: p.stock[String(c)], mine: c === storeCode }))
    .sort(order);
  // Monthly sales of every store (oldest first, the last = salesMonth); empty when the program did not send them.
  const sales = Object.entries(p.sales ?? {})
    .map(([k, v]) => ({ code: Number(k), name: nameOf(Number(k)), months: v.m, d30: v.d30, mine: Number(k) === storeCode }))
    .sort(order);
  return {
    ean: p.ean,
    code: p.code,
    name: p.name,
    dept: p.dept,
    supplier: p.supplier,
    price: p.price,
    promo: p.promo,
    promoEnd: p.promoEnd,
    /** pieces per box (null = not published) */
    pack: p.pack,
    /** purchase price per piece (manager scanners only; null = not published / not allowed) */
    cost: withCost ? p.cost : null,
    stock,
    sales,
    salesMonth: sales.length ? p.salesMonth : null,
    dataDate: p.dataDate,
    updatedAt: p.updatedAt,
  };
}

/**
 * Search by name or code (2026-12-10, the store: a search on the home, «Scansiona» page): digits = barcode / item
 * code containing them; words = every word in the name. At most `limit` rows, by name.
 */
export async function searchProducts(db: Db, rawQ: string, limit = 30) {
  const q = rawQ.trim().replace(/\s+/g, " ").slice(0, 60);
  if (q.length < 2) return [];
  const like = (v: string) => `%${v.replace(/[\\%_]/g, (c) => "\\" + c)}%`;
  const where = /^\d+$/.test(q)
    ? or(ilike(productInfo.ean, like(normEan(q))), eq(productInfo.code, q), sql`${productInfo.alt} @> ARRAY[${normEan(q)}]::text[]`)
    : and(...q.toUpperCase().split(" ").map((w) => ilike(productInfo.name, like(w))));
  const rows = await db
    .select({ ean: productInfo.ean, code: productInfo.code, name: productInfo.name, dept: productInfo.dept })
    .from(productInfo)
    .where(where)
    .orderBy(asc(productInfo.name))
    .limit(Math.min(Math.max(limit, 1), 50));
  return rows;
}
