// Store scanners (Zebra TC22 with the "CASA&TE Scanner" app) and the product catalog they look up.
// Devices are created from the purchasing program (one account per device): it gets a one-time
// pairing code, typed once on the device, which then holds its own key.
import { createHash, randomBytes, randomInt } from "node:crypto";
import { and, desc, eq, gt, lt, notInArray, sql } from "drizzle-orm";
import { z } from "zod";
import type { Db } from "@/db/client";
import { catalogPart, catalogSnapshot, scannerDevice, scannerSwitch } from "@/db/schema";
import { BookingError } from "@/lib/booking/errors";

const sha = (s: string) => createHash("sha256").update(s).digest("hex");
const CODE_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"; // no 0/O, 1/I/L
export const PAIR_DAYS = 7;
export const KEEP_SNAPSHOTS = 3;

function pairCode(): string {
  let s = "";
  for (let i = 0; i < 8; i++) s += CODE_ALPHABET[randomInt(CODE_ALPHABET.length)];
  return s;
}

/** "abcd-2345" or "ABCD 2345" → "ABCD2345" */
export function normCode(code: string): string {
  return code.toUpperCase().replace(/[^0-9A-Z]/g, "");
}

export type DeviceKind = "store" | "manager";
/** Codes a manager scanner can be given: the stores 1..5 and BMS (0). */
export const MANAGER_CODES = [1, 2, 3, 4, 5, 0] as const;

export interface DeviceRow {
  id: number;
  name: string;
  /** The store the calls count for: a store scanner's own store; a manager scanner's current store (null = not chosen). */
  entityCode: number | null;
  kind: DeviceKind;
  /** Manager scanner: the codes it may switch to (empty for a store scanner). */
  stores: number[];
  /** Manager scanner: the store it is on now and since when. */
  currentStore: number | null;
  currentSince: string | null;
  active: boolean;
  paired: boolean;
  pairExpiresAt: string | null;
  createdAt: string;
  lastSeenAt: string | null;
  /** 0023: what the scanner last reported: app versionCode, Android version, night update (ok/tap/perm/old/nojob). */
  appVersion: number | null;
  android: string | null;
  autoUpdate: string | null;
  /** 0032: the last try of the night update ("installed;184", "screen;184"…) and when it was made. */
  nightUpdate: string | null;
  nightUpdateAt: string | null;
}

/** What a scanner reports about itself with every call (headers X-App-Version, X-Android, X-Auto-Update). */
export interface DeviceInfo {
  appVersion?: number | null;
  android?: string | null;
  autoUpdate?: string | null;
  nightUpdate?: string | null;
  nightUpdateAt?: Date | null;
}

const AUTO_STATES = new Set(["ok", "tap", "perm", "old", "nojob"]);
/** Results of one try of the night update (AutoUpdate.run in the app). */
export const NIGHT_RESULTS = new Set(["installed", "installing", "failed", "tap", "screen", "offline", "uptodate", "download", "perm", "old"]);

/** Reads the headers; anything malformed is left out (an old app sends none: the last values stay). */
export function deviceInfoFrom(h: Headers): DeviceInfo {
  const out: DeviceInfo = {};
  const v = h.get("x-app-version")?.trim() ?? "";
  if (/^\d{1,9}$/.test(v) && Number(v) > 0) out.appVersion = Number(v);
  const a = h.get("x-android")?.trim() ?? "";
  if (/^[0-9A-Za-z.\- ]{1,20}$/.test(a)) out.android = a;
  const u = h.get("x-auto-update")?.trim() ?? "";
  if (AUTO_STATES.has(u)) out.autoUpdate = u;
  // X-Night-Update: "<result>;<version tried>;<unix seconds>" (the last try of the night update)
  const n = /^([a-z]{1,12});(\d{1,9});(\d{9,11})$/.exec(h.get("x-night-update")?.trim() ?? "");
  if (n && NIGHT_RESULTS.has(n[1])) {
    out.nightUpdate = `${n[1]};${n[2]}`;
    out.nightUpdateAt = new Date(Number(n[3]) * 1000);
  }
  return out;
}

const toRow = (d: typeof scannerDevice.$inferSelect): DeviceRow => ({
  id: d.id,
  name: d.name,
  entityCode: d.kind === "manager" ? d.currentStore : d.entityCode,
  kind: d.kind,
  stores: d.kind === "manager" ? [...d.stores] : [],
  currentStore: d.kind === "manager" ? d.currentStore : null,
  currentSince: d.kind === "manager" ? (d.currentSince?.toISOString() ?? null) : null,
  active: d.isActive,
  paired: !!d.tokenHash,
  pairExpiresAt: d.pairExpiresAt?.toISOString() ?? null,
  createdAt: d.createdAt.toISOString(),
  lastSeenAt: d.lastSeenAt?.toISOString() ?? null,
  appVersion: d.appVersion ?? null,
  android: d.android ?? null,
  autoUpdate: d.autoUpdate ?? null,
  nightUpdate: d.nightUpdate ?? null,
  nightUpdateAt: d.nightUpdateAt?.toISOString() ?? null,
});

const codeSchema = z.number().int().min(0).max(99);
export const deviceSchema = z.object({
  name: z.string().trim().min(1).max(60),
  entityCode: codeSchema.nullable().optional(),
  kind: z.enum(["store", "manager"]).optional(),
  /** Manager scanner: the stores (and BMS = 0) it may switch to; at least one. */
  stores: z.array(codeSchema).max(20).optional(),
});

const uniq = (a: number[]) => [...new Set(a)];

/** New device: returns the pairing code (shown once, valid PAIR_DAYS days). */
export async function createDevice(db: Db, raw: z.input<typeof deviceSchema>, now = new Date()) {
  const parsed = deviceSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", z.prettifyError(parsed.error));
  const manager = parsed.data.kind === "manager";
  const stores = manager ? uniq(parsed.data.stores ?? []) : [];
  if (manager && !stores.length) throw new BookingError("VALIDATION", "A manager scanner needs at least one store");
  const code = pairCode();
  const [d] = await db
    .insert(scannerDevice)
    .values({
      name: parsed.data.name,
      entityCode: manager ? null : (parsed.data.entityCode ?? null),
      kind: manager ? "manager" : "store",
      stores,
      pairCodeHash: sha(code),
      pairExpiresAt: new Date(now.getTime() + PAIR_DAYS * 86_400_000),
      createdAt: now,
    })
    .returning();
  return { device: toRow(d), pairCode: code };
}

export async function listDevices(db: Db): Promise<DeviceRow[]> {
  const rows = await db.select().from(scannerDevice).orderBy(scannerDevice.id);
  return rows.map(toRow);
}

/** New pairing code for a device (lost / reset scanner): the old key stops working. */
export async function renewCode(db: Db, id: number, now = new Date()) {
  const code = pairCode();
  const [d] = await db
    .update(scannerDevice)
    .set({ tokenHash: null, pairCodeHash: sha(code), pairExpiresAt: new Date(now.getTime() + PAIR_DAYS * 86_400_000), isActive: true })
    .where(eq(scannerDevice.id, id))
    .returning();
  if (!d) throw new BookingError("NOT_FOUND", "Unknown scanner");
  return { device: toRow(d), pairCode: code };
}

export async function setActive(db: Db, id: number, active: boolean) {
  const [d] = await db
    .update(scannerDevice)
    .set(active ? { isActive: true } : { isActive: false, tokenHash: null, pairCodeHash: null, pairExpiresAt: null })
    .where(eq(scannerDevice.id, id))
    .returning();
  if (!d) throw new BookingError("NOT_FOUND", "Unknown scanner");
  return toRow(d);
}

/**
 * Rename a device and/or move it to another store (the pairing stays valid). A manager scanner: change the stores it
 * may switch to (if it is on a store no longer in the list, it has to choose again).
 */
export async function updateDevice(db: Db, id: number, raw: { name?: string; entityCode?: number | null; stores?: number[] }) {
  const parsed = deviceSchema.partial().safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", z.prettifyError(parsed.error));
  const [cur] = await db.select().from(scannerDevice).where(eq(scannerDevice.id, id));
  if (!cur) throw new BookingError("NOT_FOUND", "Unknown scanner");
  const set: Partial<typeof scannerDevice.$inferInsert> = {};
  if (parsed.data.name !== undefined) set.name = parsed.data.name;
  if (cur.kind === "manager") {
    if (parsed.data.stores !== undefined) {
      const stores = uniq(parsed.data.stores);
      if (!stores.length) throw new BookingError("VALIDATION", "A manager scanner needs at least one store");
      set.stores = stores;
      if (cur.currentStore != null && !stores.includes(cur.currentStore)) {
        set.currentStore = null;
        set.currentSince = null;
      }
    }
  } else if (parsed.data.entityCode !== undefined) set.entityCode = parsed.data.entityCode;
  if (!Object.keys(set).length) throw new BookingError("VALIDATION", "Nothing to change");
  const [d] = await db.update(scannerDevice).set(set).where(eq(scannerDevice.id, id)).returning();
  if (!d) throw new BookingError("NOT_FOUND", "Unknown scanner");
  return toRow(d);
}

/** Remove a device for good. Only deactivated ones, so a scanner in use is never cut off by mistake. */
export async function deleteDevice(db: Db, id: number) {
  const [d] = await db.select().from(scannerDevice).where(eq(scannerDevice.id, id));
  if (!d) throw new BookingError("NOT_FOUND", "Unknown scanner");
  if (d.isActive) throw new BookingError("CONFLICT", "Deactivate the scanner before deleting it");
  await db.delete(scannerDevice).where(and(eq(scannerDevice.id, id), eq(scannerDevice.isActive, false)));
  return { deleted: id };
}

/** Device side: exchange the pairing code for the device key (the code works once). */
export async function pair(db: Db, code: string, now = new Date()) {
  const c = normCode(code);
  if (c.length !== 8) throw new BookingError("VALIDATION", "Codice non valido");
  const token = randomBytes(32).toString("base64url");
  const [d] = await db
    .update(scannerDevice)
    .set({ tokenHash: sha(token), pairCodeHash: null, pairExpiresAt: null, pairedAt: now, lastSeenAt: now })
    .where(
      and(eq(scannerDevice.pairCodeHash, sha(c)), eq(scannerDevice.isActive, true), gt(scannerDevice.pairExpiresAt, now)),
    )
    .returning();
  if (!d) throw new BookingError("NOT_FOUND", "Codice non valido o scaduto");
  return { token, device: toRow(d) };
}

/**
 * Device side: who is calling (null = unknown / deactivated). Records when it was last seen.
 * `store` = the store a manager scanner says it is working for (header X-Store): it must be one of its stores
 * (else FORBIDDEN); a change of store is recorded as a switch. Store scanners ignore it (they have their own store).
 */
export async function deviceFor(
  db: Db,
  token: string | null | undefined,
  now = new Date(),
  store?: number | null,
  info: DeviceInfo = {},
) {
  if (!token) return null;
  const [d] = await db
    .update(scannerDevice)
    .set({ lastSeenAt: now, ...info })
    .where(and(eq(scannerDevice.tokenHash, sha(token)), eq(scannerDevice.isActive, true)))
    .returning();
  if (!d) return null;
  if (d.kind !== "manager" || store == null || store === d.currentStore) return toRow(d);
  if (!d.stores.includes(store)) throw new BookingError("FORBIDDEN", "Questo scanner non può lavorare per questo negozio");
  return toRow(await switchStore(db, d, store, now));
}

/** A manager scanner moves to another store: kept as current store, and one row in the switch log. */
async function switchStore(db: Db, d: typeof scannerDevice.$inferSelect, store: number, now: Date) {
  return db.transaction(async (tx) => {
    // Only if nobody switched it in the meantime (two calls at once log one switch).
    const [moved] = await tx
      .update(scannerDevice)
      .set({ currentStore: store, currentSince: now })
      .where(and(eq(scannerDevice.id, d.id), sql`${scannerDevice.currentStore} is not distinct from ${d.currentStore}`))
      .returning();
    if (!moved) {
      const [again] = await tx.select().from(scannerDevice).where(eq(scannerDevice.id, d.id));
      return again ?? d;
    }
    await tx.insert(scannerSwitch).values({ deviceId: d.id, fromStore: d.currentStore, toStore: store, createdAt: now });
    return moved;
  });
}

export interface SwitchRow {
  at: string;
  from: number | null;
  to: number;
}

/**
 * The night job of a scanner reports how its try went (POST /api/scanner/night): kept with its app / Android info,
 * but «last seen» stays the last time somebody used the app. false = unknown or deactivated key.
 */
export async function nightReport(db: Db, token: string | null | undefined, info: DeviceInfo): Promise<boolean> {
  if (!token || !info.nightUpdate) return false;
  const rows = await db
    .update(scannerDevice)
    .set(info)
    .where(and(eq(scannerDevice.tokenHash, sha(token)), eq(scannerDevice.isActive, true)))
    .returning({ id: scannerDevice.id });
  return rows.length > 0;
}

/** The last switches of a manager scanner, newest first. */
export async function listSwitches(db: Db, id: number, limit = 200): Promise<SwitchRow[]> {
  const rows = await db
    .select()
    .from(scannerSwitch)
    .where(eq(scannerSwitch.deviceId, id))
    .orderBy(desc(scannerSwitch.createdAt), desc(scannerSwitch.id))
    .limit(Math.max(1, Math.min(limit, 1000)));
  return rows.map((r) => ({ at: r.createdAt.toISOString(), from: r.fromStore, to: r.toStore }));
}

// ------------------------------------------------------------------ catalog

/**
 * Catalog payload (compact, as the app reads it):
 *  { week, publishedAt, sources: [wholesaler names], directs: [direct supplier names],
 *    items: [[ean, name, griglia, wholesalerIdx[], substituteEan, substituteName, directIdx|-1]],
 *    stores: { "<entity code>": [[ean, stock, sold30, inTransitBoxes, suggestedBoxes, cost, price, promoPrice, promoEnd, pack]] } }
 * griglia: 0 = not in the DETERSIVO Griglia, 1 = in the Griglia, 2 = in the Griglia but discontinued (crossed out).
 * A scanner downloads `items` plus only its own store's rows (as `store`, see catalogFor).
 */
export const partSchema = z.object({
  upload: z.string().regex(/^[A-Za-z0-9_-]{8,64}$/),
  part: z.number().int().min(1).max(200),
  parts: z.number().int().min(1).max(200),
  meta: z.record(z.string(), z.unknown()).optional(),
  /** Set on parts that carry one store's own data (stock, sales, prices…) instead of catalog items. */
  store: z.number().int().min(0).max(99).optional(),
  // a store row has up to 18 items (new app: [16] sold 60 / 90 days, [17] same months one year earlier); room for more
  items: z.array(z.array(z.unknown()).min(2).max(24)).max(20_000),
});

/**
 * One part of a catalog upload. When the last missing part arrives the parts are joined into a new
 * snapshot (meta from part 1) and old snapshots beyond KEEP_SNAPSHOTS are dropped.
 * Returns {complete, id?, items?}.
 */
export async function putCatalogPart(db: Db, raw: z.input<typeof partSchema>, by: string, now = new Date()) {
  const parsed = partSchema.safeParse(raw);
  if (!parsed.success) throw new BookingError("VALIDATION", z.prettifyError(parsed.error));
  const p = parsed.data;
  if (p.part > p.parts) throw new BookingError("VALIDATION", "part > parts");
  return db.transaction(async (tx) => {
    // Parts of abandoned uploads older than a day.
    await tx.delete(catalogPart).where(lt(catalogPart.createdAt, new Date(now.getTime() - 86_400_000)));
    await tx
      .insert(catalogPart)
      .values({ uploadId: p.upload, part: p.part, parts: p.parts, payload: { meta: p.meta ?? null, store: p.store ?? null, items: p.items }, createdAt: now })
      .onConflictDoUpdate({
        target: [catalogPart.uploadId, catalogPart.part],
        set: { payload: { meta: p.meta ?? null, store: p.store ?? null, items: p.items } },
      });
    // Serialise the "is it complete?" check per upload.
    await tx.execute(sql`select pg_advisory_xact_lock(hashtext(${p.upload}))`);
    const got = await tx
      .select({ part: catalogPart.part, payload: catalogPart.payload })
      .from(catalogPart)
      .where(eq(catalogPart.uploadId, p.upload))
      .orderBy(catalogPart.part);
    if (got.length < p.parts) return { complete: false as const, received: got.length };
    const items: unknown[] = [];
    const stores: Record<string, unknown[]> = {};
    let meta: Record<string, unknown> = {};
    for (const g of got) {
      const pl = g.payload as { meta: Record<string, unknown> | null; store?: number | null; items: unknown[] };
      if (g.part === 1 && pl.meta) meta = pl.meta;
      if (pl.store != null) (stores[String(pl.store)] ??= []).push(...pl.items);
      else items.push(...pl.items);
    }
    const payload = { ...meta, publishedAt: now.toISOString(), items, stores };
    const [snap] = await tx
      .insert(catalogSnapshot)
      .values({ createdBy: by, itemCount: items.length, payload, createdAt: now })
      .returning({ id: catalogSnapshot.id });
    await tx.delete(catalogPart).where(eq(catalogPart.uploadId, p.upload));
    const keep = await tx
      .select({ id: catalogSnapshot.id })
      .from(catalogSnapshot)
      .orderBy(desc(catalogSnapshot.id))
      .limit(KEEP_SNAPSHOTS);
    await tx.delete(catalogSnapshot).where(notInArray(catalogSnapshot.id, keep.map((k) => k.id)));
    return { complete: true as const, id: snap.id, items: items.length };
  });
}

export async function latestCatalogInfo(db: Db) {
  const [s] = await db
    .select({ id: catalogSnapshot.id, createdAt: catalogSnapshot.createdAt, createdBy: catalogSnapshot.createdBy, itemCount: catalogSnapshot.itemCount })
    .from(catalogSnapshot)
    .orderBy(desc(catalogSnapshot.id))
    .limit(1);
  return s ?? null;
}

/** What one scanner downloads: the catalog plus only its own store's data (as `store`). */
export function catalogFor(payload: unknown, entityCode: number | null) {
  const { stores, ...rest } = (payload ?? {}) as { stores?: Record<string, unknown[]> } & Record<string, unknown>;
  return { ...rest, store: (entityCode != null && stores?.[String(entityCode)]) || [] };
}

export async function latestCatalog(db: Db) {
  const [s] = await db.select().from(catalogSnapshot).orderBy(desc(catalogSnapshot.id)).limit(1);
  return s ?? null;
}
