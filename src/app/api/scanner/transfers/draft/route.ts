import { getDb } from "@/db/client";
import { clearDraft, setDraftLine, transferDraft } from "@/lib/store/transfers";
import { bookingErrorResponse } from "../../../errors";
import { requireDevice } from "../../auth";

// «Nuovo trasferimento»: the store's draft (shared by its scanners).
// GET → {store, lines: [{ean, code, name, dept, alloc: {store: pieces}, by, stock}], updatedBy, updatedAt}
export async function GET(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  try {
    return Response.json(await transferDraft(getDb(), device));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}

// PUT {ean, code, name, dept, alloc, by} → one product's pieces per store (all zero = removed)
export async function PUT(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  const body = await request.json().catch(() => null);
  try {
    return Response.json(await setDraftLine(getDb(), device, body));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}

// DELETE → the draft is thrown away
export async function DELETE(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  try {
    return Response.json(await clearDraft(getDb(), device));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
