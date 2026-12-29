import { getDb, type Db } from "@/db/client";
import type { DeviceRow } from "@/lib/scanner";
import { bookingErrorResponse } from "../errors";
import { requireDevice } from "./auth";

type Ctx = { params: Promise<Record<string, string>> };
type Handler = (args: { db: Db; device: DeviceRow; store: number; body: unknown; id: number; query: URLSearchParams }) => Promise<unknown>;

/** Wraps a scanner endpoint: the device key, the store it is paired to (none → 403), the :id, the JSON body. */
export function deviceRoute(handler: Handler) {
  return async (request: Request, ctx: Ctx) => {
    const device = await requireDevice(request);
    if (device instanceof Response) return device;
    if (device.entityCode == null) {
      const message = device.kind === "manager" ? "Scegli prima il negozio" : "Questo scanner non è collegato a un negozio";
      return Response.json({ error: "FORBIDDEN", message }, { status: 403 });
    }
    const params = (await ctx.params) ?? {};
    const id = params.id !== undefined ? Number(params.id) : NaN;
    if (params.id !== undefined && (!Number.isInteger(id) || id <= 0)) return Response.json({ error: "VALIDATION", message: "id" }, { status: 400 });
    const body = request.method === "GET" ? null : await request.json().catch(() => null);
    try {
      return Response.json((await handler({ db: getDb(), device, store: device.entityCode, body: body ?? {}, id, query: new URL(request.url).searchParams })) ?? { ok: true });
    } catch (err) {
      return bookingErrorResponse(err);
    }
  };
}
