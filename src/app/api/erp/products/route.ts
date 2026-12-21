import type { NextRequest } from "next/server";
import { getDb } from "@/db/client";
import { putProductsPart } from "@/lib/products";
import { bookingErrorResponse } from "../../errors";
import { requireErp } from "../auth";

// POST /api/erp/products {upload, part, parts, dataDate, salesMonth?, rows: [[ean, code, name, dept, supplier, price, promo, promoEnd, {store: pieces}, {store: {m: [monthly sales], d30}}?, [supId, supCode]?, pack?, cost?, [other barcodes]?]]}
// The daily product table of the scanners' «Scheda prodotto», in parts; the last part drops products not sent.
export async function POST(request: NextRequest) {
  const denied = await requireErp(request);
  if (denied) return denied;
  const body = await request.json().catch(() => null);
  if (!body) return Response.json({ error: "VALIDATION", message: "Invalid JSON" }, { status: 400 });
  try {
    return Response.json(await putProductsPart(getDb(), body));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
