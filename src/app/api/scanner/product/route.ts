import { getDb } from "@/db/client";
import { productCard } from "@/lib/products";
import { bookingErrorResponse } from "../../errors";
import { requireDevice } from "../auth";

// GET /api/scanner/product?ean=8001090213465 → the product card (name, price, stock of every store) or 404
export async function GET(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  const ean = new URL(request.url).searchParams.get("ean") ?? "";
  try {
    const p = await productCard(getDb(), ean, device.entityCode, device.kind === "manager");
    return p ? Response.json(p) : Response.json({ error: "NOT_FOUND", message: "Prodotto non trovato" }, { status: 404 });
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
