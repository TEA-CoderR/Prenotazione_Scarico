import type { NextRequest } from "next/server";
import { z } from "zod";
import { getDb } from "@/db/client";
import { vehicleType } from "@/db/schema";
import { getAvailability, slotJson } from "@/lib/booking/service";
import { bookingErrorResponse } from "../../errors";
import { requireErp } from "../auth";

const query = z.object({
  entity: z.coerce.number().int().min(0),
  date: z.string().regex(/^\d{4}-\d{2}-\d{2}$/),
  vehicle: z.enum(vehicleType.enumValues),
  pallets: z.coerce.number().int().min(0).default(0),
  parcels: z.coerce.number().int().min(0).default(0),
});

// GET /api/erp/availability?entity=1&date=2026-11-23&vehicle=van&pallets=2
// Morning / afternoon with the places still free, for the purchasing office: today is allowed too (half days not over yet).
export async function GET(request: NextRequest) {
  const denied = await requireErp(request);
  if (denied) return denied;
  const parsed = query.safeParse(Object.fromEntries(request.nextUrl.searchParams));
  if (!parsed.success) return Response.json({ error: "VALIDATION", message: z.prettifyError(parsed.error) }, { status: 400 });
  const q = parsed.data;
  try {
    const r = await getAvailability(
      getDb(),
      { entityCode: q.entity, date: q.date, vehicleType: q.vehicle, pallets: q.pallets, parcels: q.parcels },
      new Date(),
      { staff: true },
    );
    return Response.json({
      date: r.date,
      durationMin: r.durationMin,
      slots: r.slots.map(slotJson),
    });
  } catch (err) {
    return bookingErrorResponse(err);
  }
}
