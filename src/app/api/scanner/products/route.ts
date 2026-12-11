import { getDb } from "@/db/client";
import { searchProducts } from "@/lib/products";
import { bookingErrorResponse } from "../../errors";
import { requireDevice } from "../auth";

// GET /api/scanner/products?q=dash 23 → [{ean, code, name, dept}] (name words or barcode / code digits; at most 30)
export async function GET(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  const q = new URL(request.url).searchParams.get("q") ?? "";
  try {
    return Response.json({ items: await searchProducts(getDb(), q) });
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
