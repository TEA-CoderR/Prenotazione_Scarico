import { getDb } from "@/db/client";
import { madeTransfers, newDraft } from "@/lib/store/transfers";
import { bookingErrorResponse } from "../../../errors";
import { requireDevice } from "../../auth";

// «I miei trasferimenti» (made on this store's scanners).
// GET → {store, drafts: [...], made: [{key, name, by, at, stores: [{to, step, stale…}], locked, editing}], deleted: [...]}
export async function GET(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  try {
    return Response.json(await madeTransfers(getDb(), device));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}

// POST {by, name?} → {id}: «Nuovo trasferimento», a new draft of this scanner
export async function POST(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  const body = await request.json().catch(() => null);
  try {
    return Response.json(await newDraft(getDb(), device, body));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
