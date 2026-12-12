import { getDb } from "@/db/client";
import { clearDraft, setDraftLine, transferDraft } from "@/lib/store/transfers";
import { bookingErrorResponse } from "../../../errors";
import { requireDevice } from "../../auth";

// «Nuovo trasferimento»: the store's draft (shared by its scanners).
// GET ?id= → {store, id, name, owner, mine, lines: [{ean, code, name, dept, alloc: {store: pieces}, by, stock}], editing, …}
// (no id: this scanner's newest draft — scanners before 2026-12-13)
const idOf = (request: Request) => {
  const v = Number(new URL(request.url).searchParams.get("id"));
  return Number.isInteger(v) && v > 0 ? v : undefined;
};

export async function GET(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  try {
    return Response.json(await transferDraft(getDb(), device, idOf(request)));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}

// PUT {draft?, ean, code, name, dept, alloc, by, at?} → one product's pieces per store (all zero = removed)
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

// DELETE ?id= → the draft is thrown away (kept 7 days); another scanner's draft: this scanner stops working on it
export async function DELETE(request: Request) {
  const device = await requireDevice(request);
  if (device instanceof Response) return device;
  try {
    return Response.json(await clearDraft(getDb(), device, idOf(request)));
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
