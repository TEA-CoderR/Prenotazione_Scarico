// «Altri fornitori» (2026-12-29): the stores order from the suppliers they buy from themselves, on the scanner.
//
// Who owns what:
//  - the purchasing program publishes what it suggests to each store (supplier_plan: suppliers by weekday, minimum order,
//    items with the suggested boxes), one snapshot per store, and reads the stores' lists back (erpSupplierLists);
//  - the store owns its list: one open list per supplier, shared by all its scanners. Only the lines it checked (ok) are
//    sent; it can change and send again until the office has ordered, then the list is closed and the next one starts;
//  - the office answers: waiting for the minimum, ordered (with the boxes it changed), not ordered (with the reason).
//
// The server never refuses a list below the minimum (the scanner asks for it, the office decides). A store sees of the
// others only how many of them sent, and only when it orders together with them through BMS (2027-01-02).
import { and, desc, eq, gte, inArray, lt, ne, or } from "drizzle-orm";
import { z } from "zod";
import type { Db } from "@/db/client";
import { countItem, supplierList, supplierListLine, supplierPlan, type SupplierListStatus, type SupplierSentLine } from "@/db/schema";
import { BookingError } from "@/lib/booking/errors";
import { normEan } from "@/lib/store-lists";

export const MAX_BOXES = 999;
const DAY_MS = 86_400_000;
/** Ordered lists stay on the scanner this long. */
export const SHOW_DAYS = 14;
const KEEP_DAYS = 183;
/** What the store sent and the office has not closed: a draft was never sent. */
const LIVE: SupplierListStatus[] = ["sent", "none", "waiting", "refused"];

type Device = { name: string; entityCode: number | null };
type Tx = Parameters<Parameters<Db["transaction"]>[0]>[0];
type ListRow = typeof supplierList.$inferSelect;
type LineRow = typeof supplierListLine.$inferSelect;

function parse<T extends z.ZodType>(schema: T, raw: unknown): z.output<T> {
  const p = schema.safeParse(raw);
  if (!p.success) throw new BookingError("VALIDATION", z.prettifyError(p.error));
  return p.data;
}
function needStore(entityCode: number | null): number {
  if (entityCode == null) throw new BookingError("FORBIDDEN", "Questo scanner non è collegato a un negozio");
  return entityCode;
}

const ean = z.string().trim().regex(/^\d{1,20}$/).transform(normEan);
const key = z.string().trim().min(1).max(80);

// ------------------------------------------------------------------ the plan
/**
 * items (compact, as the app reads them): [ean, name, pieces per box, price of a box, suggested boxes, stock the store
 * should have (pieces), pieces sold a day, stock in the system (may be below zero), boxes on their way, days since the
 * last sale | null, pieces sold in 90 days].
 */
export const planSchema = z.object({
  entityCode: z.number().int().min(1).max(99),
  by: z.string().max(80).optional(),
  payload: z.object({
    date: z.iso.date(),
    suppliers: z
      .array(
        z.object({
          key,
          name: z.string().trim().min(1).max(120),
          day: z.number().int().min(1).max(5),
          /** minimum order: € or boxes; null = none */
          min: z.object({ unit: z.enum(["eur", "colli"]), value: z.number().positive().max(1_000_000) }).nullable(),
          /** 2027-01-02, worked out the day before the order day: an order of its own · with other stores through BMS · not enough this time */
          how: z.enum(["direct", "bms", "wait"]).optional(),
          /** bms: what this store has to reach (in the unit of min) and the stores that order together */
          share: z.number().positive().max(1_000_000).optional(),
          group: z.array(z.number().int().min(1).max(99)).max(20).optional(),
          items: z.array(z.array(z.union([z.string().max(200), z.number(), z.null()])).min(11).max(16)).max(3000),
        }),
      )
      .max(200),
  }),
});

export async function putPlan(db: Db, raw: unknown, now = new Date()) {
  const p = parse(planSchema, raw);
  const keys = p.payload.suppliers.map((s) => s.key);
  if (new Set(keys).size !== keys.length) throw new BookingError("VALIDATION", "The same supplier twice");
  const v = { payload: p.payload, createdBy: p.by ?? null, updatedAt: now };
  await db.insert(supplierPlan).values({ entityCode: p.entityCode, ...v }).onConflictDoUpdate({ target: supplierPlan.entityCode, set: v });
  return { entityCode: p.entityCode, suppliers: keys.length, items: p.payload.suppliers.reduce((n, s) => n + s.items.length, 0) };
}

// ------------------------------------------------------------------ views
const lineView = (l: LineRow) => ({
  ean: l.ean,
  name: l.name,
  boxes: l.boxes,
  ok: l.ok,
  reason: l.reason,
  by: l.updatedBy,
  at: l.updatedAt.toISOString(),
});
const listView = (s: ListRow, lines: LineRow[]) => ({
  id: s.id,
  entityCode: s.entityCode,
  supplier: s.supplier,
  status: s.status,
  sent: s.sent ?? null,
  sentAt: s.sentAt?.toISOString() ?? null,
  sentBy: s.sentBy,
  via: s.via,
  office: s.office ?? null,
  officeAt: s.officeAt?.toISOString() ?? null,
  updatedAt: s.updatedAt.toISOString(),
  lines: lines.map(lineView),
});
export type SupplierListView = ReturnType<typeof listView>;

async function withLines(db: Db | Tx, rows: ListRow[]): Promise<SupplierListView[]> {
  if (!rows.length) return [];
  const ls = await db.select().from(supplierListLine).where(inArray(supplierListLine.listId, rows.map((r) => r.id))).orderBy(supplierListLine.updatedAt, supplierListLine.ean);
  return rows.map((r) => listView(r, ls.filter((l) => l.listId === r.id)));
}

/**
 * What the scanner shows: the plan of its store (left out when the scanner already has it: `have` = its planAt), its open lists and the ones ordered in the last days, «Da contare».
 */
export async function scannerSuppliers(db: Db, device: Device, have: string | null | undefined = null, now = new Date()) {
  const store = needStore(device.entityCode);
  const [head] = await db.select({ at: supplierPlan.updatedAt }).from(supplierPlan).where(eq(supplierPlan.entityCode, store));
  const planAt = head?.at.toISOString() ?? null;
  const [plan] = planAt && planAt !== have ? await db.select().from(supplierPlan).where(eq(supplierPlan.entityCode, store)) : [];
  const rows = await db
    .select()
    .from(supplierList)
    .where(and(eq(supplierList.entityCode, store), or(ne(supplierList.status, "ordered"), gte(supplierList.updatedAt, new Date(now.getTime() - SHOW_DAYS * DAY_MS)))))
    .orderBy(desc(supplierList.id));
  const together = rows.filter((r) => r.via === "bms" && (r.status === "sent" || r.status === "waiting")).map((r) => r.supplier);
  const others = together.length
    ? await db
        .selectDistinct({ supplier: supplierList.supplier, store: supplierList.entityCode })
        .from(supplierList)
        .where(and(inArray(supplierList.supplier, together), eq(supplierList.via, "bms"), inArray(supplierList.status, ["sent", "waiting"])))
    : [];
  const count = await db.select().from(countItem).where(eq(countItem.entityCode, store)).orderBy(countItem.createdAt, countItem.ean);
  return {
    planAt: plan ? plan.updatedAt.toISOString() : planAt,
    ...(plan ? { plan: plan.payload as object } : {}),
    lists: await withLines(db, rows),
    /** supplier → the stores whose list for BMS is with the office (this one too) */
    groupSent: Object.fromEntries(together.map((k) => [k, others.filter((o) => o.supplier === k).map((o) => o.store).sort((a, b) => a - b)])),
    toCount: count.map((c) => ({ ean: c.ean, name: c.name, by: c.addedBy, at: c.createdAt.toISOString() })),
  };
}

// ------------------------------------------------------------------ the store's list
const scannerLine = z.object({
  ean,
  name: z.string().trim().max(200).default(""),
  /** 0 = the store does not want it (kept: it is not suggested again in this list) */
  boxes: z.number().int().min(0).max(MAX_BOXES),
  ok: z.boolean(),
  reason: z.string().trim().max(160).nullable().optional(),
  /** take the line out of the list: back to what the program suggests */
  remove: z.boolean().optional(),
});
export const changeSchema = z.object({
  supplier: key,
  lines: z.array(scannerLine).max(500).default([]),
  /** send = the checked lines go to the office · none = «Non serve niente» */
  action: z.enum(["send", "none"]).optional(),
  /** with send: through BMS with other stores, or an order of its own */
  via: z.enum(["direct", "bms"]).nullish(),
  have: z.string().max(40).nullish(),
});

/** The open list of a supplier, locked for this transaction (made when there is none). */
async function openList(tx: Tx, store: number, supplier: string, now: Date): Promise<ListRow> {
  await tx.insert(supplierList).values({ entityCode: store, supplier, createdAt: now, updatedAt: now }).onConflictDoNothing();
  const [s] = await tx
    .select()
    .from(supplierList)
    .where(and(eq(supplierList.entityCode, store), eq(supplierList.supplier, supplier), ne(supplierList.status, "ordered")))
    .for("update");
  // the office closed it between the two statements
  if (!s) throw new BookingError("CONFLICT", "L'ordine è appena stato fatto: riprova");
  return s;
}

/** Scanner: changes of lines and, in the same call, the sending (so a list saved without Wi-Fi arrives in one piece). */
export async function changeSupplierList(db: Db, device: Device, raw: unknown, now = new Date()) {
  const store = needStore(device.entityCode);
  const p = parse(changeSchema, raw);
  if (!p.lines.length && !p.action) throw new BookingError("VALIDATION", "Niente da salvare");
  await db.transaction(async (tx) => {
    const s = await openList(tx, store, p.supplier, now);
    for (const l of p.lines) {
      if (l.remove) {
        await tx.delete(supplierListLine).where(and(eq(supplierListLine.listId, s.id), eq(supplierListLine.ean, l.ean)));
        continue;
      }
      const v = { name: l.name, boxes: l.boxes, ok: l.ok, reason: l.reason || null, updatedBy: device.name, updatedAt: now };
      await tx
        .insert(supplierListLine)
        .values({ listId: s.id, ean: l.ean, ...v })
        .onConflictDoUpdate({ target: [supplierListLine.listId, supplierListLine.ean], set: v });
    }
    const set: Partial<typeof supplierList.$inferInsert> = { updatedAt: now };
    if (p.action === "none") Object.assign(set, { status: "none", sent: [], sentAt: now, sentBy: device.name, via: null, office: null, officeAt: null });
    if (p.action === "send") {
      const rows = await tx.select().from(supplierListLine).where(and(eq(supplierListLine.listId, s.id), eq(supplierListLine.ok, true))).orderBy(supplierListLine.ean);
      const sent: SupplierSentLine[] = rows.filter((r) => r.boxes > 0).map((r) => ({ ean: r.ean, name: r.name, boxes: r.boxes, reason: r.reason }));
      if (!sent.length) throw new BookingError("VALIDATION", "Nessun articolo controllato da inviare");
      Object.assign(set, { status: "sent", sent, sentAt: now, sentBy: device.name, via: p.via ?? null, office: null, officeAt: null });
    }
    await tx.update(supplierList).set(set).where(eq(supplierList.id, s.id));
  });
  return scannerSuppliers(db, device, p.have, now);
}

// ------------------------------------------------------------------ «Da contare», shared by the store's scanners
export const countSchema = z.object({
  add: z.array(z.object({ ean, name: z.string().trim().max(200).default("") })).max(200).default([]),
  remove: z.array(ean).max(200).default([]),
  have: z.string().max(40).nullish(),
});
export async function changeToCount(db: Db, device: Device, raw: unknown, now = new Date()) {
  const store = needStore(device.entityCode);
  const p = parse(countSchema, raw);
  if (p.remove.length) await db.delete(countItem).where(and(eq(countItem.entityCode, store), inArray(countItem.ean, p.remove)));
  if (p.add.length) await db.insert(countItem).values(p.add.map((a) => ({ entityCode: store, ...a, addedBy: device.name, createdAt: now }))).onConflictDoNothing();
  return scannerSuppliers(db, device, p.have, now);
}

// ------------------------------------------------------------------ purchasing program
/** What the stores sent (and what the office answered), newest first. Drafts are the store's own business. */
export async function erpSupplierLists(db: Db, days = 14, now = new Date()) {
  await db.delete(supplierList).where(and(eq(supplierList.status, "ordered"), lt(supplierList.updatedAt, new Date(now.getTime() - KEEP_DAYS * DAY_MS))));
  const rows = await db
    .select()
    .from(supplierList)
    .where(or(inArray(supplierList.status, LIVE), and(eq(supplierList.status, "ordered"), gte(supplierList.updatedAt, new Date(now.getTime() - days * DAY_MS)))))
    .orderBy(desc(supplierList.sentAt), desc(supplierList.id));
  const plans = await db.select({ entityCode: supplierPlan.entityCode, updatedAt: supplierPlan.updatedAt }).from(supplierPlan).orderBy(supplierPlan.entityCode);
  return { lists: await withLines(db, rows), plans: plans.map((p) => ({ entityCode: p.entityCode, at: p.updatedAt.toISOString() })) };
}

export const answerSchema = z.object({
  action: z.enum(["waiting", "ordered", "refused", "reopen"]),
  /** sentAt of the list the office looked at: the store may have sent it again since */
  sentAt: z.string().max(40),
  by: z.string().trim().max(80).optional(),
  reason: z.string().trim().max(200).optional(),
  via: z.enum(["direct", "bms"]).optional(),
  missing: z.string().trim().max(40).optional(),
  lines: z.record(z.string().regex(/^\d{1,20}$/), z.object({ boxes: z.number().int().min(0).max(MAX_BOXES), note: z.string().trim().max(160).optional() })).optional(),
});

export async function answerSupplierList(db: Db, id: number, raw: unknown, now = new Date()) {
  const p = parse(answerSchema, raw);
  if (p.action === "refused" && !p.reason) throw new BookingError("VALIDATION", "Not ordering needs a reason");
  return db.transaction(async (tx) => {
    const [s] = await tx.select().from(supplierList).where(eq(supplierList.id, id)).for("update");
    if (!s) throw new BookingError("NOT_FOUND", "Unknown list");
    if (s.status === "draft" || !s.sentAt) throw new BookingError("CONFLICT", "The store has not sent this list");
    if (s.status === "ordered") throw new BookingError("CONFLICT", "Already ordered");
    if (s.sentAt.toISOString() !== p.sentAt) throw new BookingError("CONFLICT", "The store sent the list again: read it before answering");
    if (p.action === "ordered" && !s.sent?.length) throw new BookingError("CONFLICT", "The store does not need anything");
    const { action, by, reason, via, missing, lines } = p;
    const status: SupplierListStatus = action === "reopen" ? (s.sent?.length ? "sent" : "none") : action;
    const office = action === "reopen" ? null : { by, reason, via, missing, lines };
    const [r] = await tx.update(supplierList).set({ status, office, officeAt: action === "reopen" ? null : now, updatedAt: now }).where(eq(supplierList.id, id)).returning();
    if (action === "ordered") {
      // what the store had not sent goes on in its next list
      const sent = new Set(s.sent!.map((l) => l.ean));
      const ls = await tx.select().from(supplierListLine).where(eq(supplierListLine.listId, id));
      const left = ls.filter((l) => l.boxes > 0 && !sent.has(l.ean));
      if (left.length) {
        const [n] = await tx.insert(supplierList).values({ entityCode: s.entityCode, supplier: s.supplier, createdAt: now, updatedAt: now }).returning();
        await tx.update(supplierListLine).set({ listId: n.id }).where(and(eq(supplierListLine.listId, id), inArray(supplierListLine.ean, left.map((l) => l.ean))));
      }
    }
    return (await withLines(tx, [r]))[0];
  });
}
