// Typed mirror of drizzle/0000_init.sql. The SQL migrations are the source of truth
// (they carry the exclusion constraint Drizzle cannot express); keep this file in sync.
import {
  bigserial,
  customType,
  bigint,
  boolean,
  date,
  integer,
  jsonb,
  numeric,
  pgEnum,
  pgTable,
  primaryKey,
  serial,
  smallint,
  text,
  time,
  timestamp,
  unique,
} from "drizzle-orm/pg-core";

export const bookingStatus = pgEnum("booking_status", [
  "requested",
  "confirmed",
  "rejected",
  "cancelled",
  "arrived",
  "unloading",
  "completed",
  "no_show",
  "refused",
]);
export const vehicleType = pgEnum("vehicle_type", ["parcel", "van", "truck", "semi"]);
export const userRole = pgEnum("user_role", [
  "warehouse_clerk",
  "warehouse_manager",
  "admin",
  "store_staff",
  "store_manager",
  "buyer",
]);
export const carrierStatus = pgEnum("carrier_status", ["active", "whitelisted", "blocked"]);
export const actorType = pgEnum("actor_type", ["carrier", "user", "system"]);

export type BookingStatus = (typeof bookingStatus.enumValues)[number];
export type VehicleType = (typeof vehicleType.enumValues)[number];
export type UserRole = (typeof userRole.enumValues)[number];
export type ActorType = (typeof actorType.enumValues)[number];

const tstz = (name: string) => timestamp(name, { withTimezone: true, mode: "date" });

export const site = pgTable("site", {
  id: serial("id").primaryKey(),
  code: text("code").notNull().unique(),
  name: text("name").notNull(),
  address: text("address"),
  latitude: numeric("latitude", { precision: 9, scale: 6 }),
  longitude: numeric("longitude", { precision: 9, scale: 6 }),
  timezone: text("timezone").notNull().default("Europe/Rome"),
  isActive: boolean("is_active").notNull().default(true),
  createdAt: tstz("created_at").notNull().defaultNow(),
});

export const entity = pgTable("entity", {
  id: serial("id").primaryKey(),
  code: smallint("code").notNull().unique(),
  name: text("name").notNull(),
  legalName: text("legal_name"),
  siteId: integer("site_id")
    .notNull()
    .references(() => site.id),
  isActive: boolean("is_active").notNull().default(true),
});

export const dock = pgTable("dock", {
  id: serial("id").primaryKey(),
  siteId: integer("site_id")
    .notNull()
    .references(() => site.id),
  name: text("name").notNull(),
  isActive: boolean("is_active").notNull().default(true),
});

export const openingHours = pgTable("opening_hours", {
  id: serial("id").primaryKey(),
  siteId: integer("site_id")
    .notNull()
    .references(() => site.id),
  weekday: smallint("weekday").notNull(),
  opens: time("opens").notNull(),
  closes: time("closes").notNull(),
});

export const closure = pgTable("closure", {
  id: serial("id").primaryKey(),
  siteId: integer("site_id").references(() => site.id),
  date: date("date", { mode: "string" }).notNull(),
  reason: text("reason").notNull(),
});

export const slotRule = pgTable("slot_rule", {
  id: serial("id").primaryKey(),
  siteId: integer("site_id").references(() => site.id),
  vehicleType: vehicleType("vehicle_type").notNull(),
  maxPallets: integer("max_pallets").notNull(),
  maxParcels: integer("max_parcels"),
  durationMin: integer("duration_min").notNull(),
});

export const bookingPolicy = pgTable("booking_policy", {
  siteId: integer("site_id")
    .primaryKey()
    .references(() => site.id),
  maxDaysAhead: integer("max_days_ahead").notNull().default(14),
  bookingCutoffTime: time("booking_cutoff_time").notNull().default("16:00"),
  cancelCutoffHours: integer("cancel_cutoff_hours").notNull().default(12),
  lateToleranceMin: integer("late_tolerance_min").notNull().default(15),
  noShowAfterMin: integer("no_show_after_min").notNull().default(30),
  confirmSlaHours: integer("confirm_sla_hours").notNull().default(4),
  dailyPalletCap: integer("daily_pallet_cap"),
  /** Most bookings per half day (morning / afternoon). */
  slotCapacity: integer("slot_capacity").notNull().default(5),
});

export const carrier = pgTable("carrier", {
  id: serial("id").primaryKey(),
  name: text("name").notNull(),
  vatNumber: text("vat_number").unique(),
  email: text("email").notNull(),
  phone: text("phone"),
  status: carrierStatus("status").notNull().default("active"),
  createdAt: tstz("created_at").notNull().defaultNow(),
});

// `period` (generated tstzrange) is intentionally not mapped: the database computes it.
export const booking = pgTable("booking", {
  id: bigserial("id", { mode: "number" }).primaryKey(),
  code: text("code").notNull().unique(),
  entityId: integer("entity_id")
    .notNull()
    .references(() => entity.id),
  siteId: integer("site_id")
    .notNull()
    .references(() => site.id),
  dockId: integer("dock_id")
    .notNull()
    .references(() => dock.id),
  startAt: tstz("start_at").notNull(),
  endAt: tstz("end_at").notNull(),
  /** What it holds: 'day' (the whole day, since 2026-12-26), older 'am' / 'pm' (a half day); start_at..end_at is the window. NULL = older booking at an exact time. */
  slot: text("slot", { enum: ["am", "pm", "day"] }),
  status: bookingStatus("status").notNull().default("requested"),
  carrierId: integer("carrier_id").references(() => carrier.id),
  carrierName: text("carrier_name").notNull(),
  contactEmail: text("contact_email").notNull(),
  driverName: text("driver_name"),
  driverPhone: text("driver_phone"),
  plate: text("plate"),
  vehicleType: vehicleType("vehicle_type").notNull(),
  pallets: integer("pallets").notNull().default(0),
  parcels: integer("parcels").notNull().default(0),
  supplier: text("supplier"),
  orderNo: text("order_no"),
  ddtNo: text("ddt_no"),
  notes: text("notes"),
  manageTokenHash: text("manage_token_hash").notNull(),
  lang: text("lang", { enum: ["it", "en"] }).notNull().default("it"),
  anonymizedAt: tstz("anonymized_at"),
  createdAt: tstz("created_at").notNull().defaultNow(),
  updatedAt: tstz("updated_at").notNull().defaultNow(),
});

export const appUser = pgTable("app_user", {
  id: serial("id").primaryKey(),
  email: text("email").notNull().unique(),
  name: text("name").notNull(),
  role: userRole("role").notNull(),
  passwordHash: text("password_hash"),
  totpSecret: text("totp_secret"),
  totpPendingSecret: text("totp_pending_secret"),
  totpLastStep: bigint("totp_last_step", { mode: "number" }),
  /** false = signs in with the password only (migration 0025, chosen per account by the store manager / admin). */
  mfaRequired: boolean("mfa_required").notNull().default(true),
  isActive: boolean("is_active").notNull().default(true),
  createdAt: tstz("created_at").notNull().defaultNow(),
});

export const userSite = pgTable(
  "user_site",
  {
    userId: integer("user_id")
      .notNull()
      .references(() => appUser.id),
    siteId: integer("site_id")
      .notNull()
      .references(() => site.id),
  },
  (t) => [primaryKey({ columns: [t.userId, t.siteId] })],
);

/** Stores (entity codes) a store_staff / store_manager account works for (migration 0011). */
export const userStore = pgTable(
  "user_store",
  {
    userId: integer("user_id")
      .notNull()
      .references(() => appUser.id),
    entityCode: smallint("entity_code")
      .notNull()
      .references(() => entity.code),
  },
  (t) => [primaryKey({ columns: [t.userId, t.entityCode] })],
);

export const bookingEvent = pgTable("booking_event", {
  id: bigserial("id", { mode: "number" }).primaryKey(),
  bookingId: bigint("booking_id", { mode: "number" })
    .notNull()
    .references(() => booking.id),
  fromStatus: bookingStatus("from_status"),
  toStatus: bookingStatus("to_status").notNull(),
  actorType: actorType("actor_type").notNull(),
  actorUserId: integer("actor_user_id").references(() => appUser.id),
  note: text("note"),
  createdAt: tstz("created_at").notNull().defaultNow(),
});

export const incident = pgTable("incident", {
  id: bigserial("id", { mode: "number" }).primaryKey(),
  bookingId: bigint("booking_id", { mode: "number" })
    .notNull()
    .references(() => booking.id),
  type: text("type").notNull(),
  note: text("note"),
  createdBy: integer("created_by").references(() => appUser.id),
  createdAt: tstz("created_at").notNull().defaultNow(),
});

export const notificationLog = pgTable("notification_log", {
  id: bigserial("id", { mode: "number" }).primaryKey(),
  bookingId: bigint("booking_id", { mode: "number" }).references(() => booking.id),
  channel: text("channel").notNull(),
  template: text("template").notNull(),
  recipient: text("recipient").notNull(),
  ok: boolean("ok").notNull(),
  error: text("error"),
  sentAt: tstz("sent_at").notNull().defaultNow(),
});

export const staffSession = pgTable("staff_session", {
  tokenHash: text("token_hash").primaryKey(),
  userId: integer("user_id")
    .notNull()
    .references(() => appUser.id),
  createdAt: tstz("created_at").notNull().defaultNow(),
  expiresAt: tstz("expires_at").notNull(),
  mfaVerified: boolean("mfa_verified").notNull().default(false),
});

/** Browsers where the authenticator code was given with «Ricorda questo dispositivo»: password only there until expiresAt. */
export const trustedDevice = pgTable("trusted_device", {
  tokenHash: text("token_hash").primaryKey(),
  userId: integer("user_id")
    .notNull()
    .references(() => appUser.id, { onDelete: "cascade" }),
  createdAt: tstz("created_at").notNull().defaultNow(),
  expiresAt: tstz("expires_at").notNull(),
});

export const auditLog = pgTable("audit_log", {
  id: bigserial("id", { mode: "number" }).primaryKey(),
  userId: integer("user_id").references(() => appUser.id),
  action: text("action").notNull(),
  target: text("target"),
  details: jsonb("details"),
  createdAt: tstz("created_at").notNull().defaultNow(),
});

export const scannerDevice = pgTable("scanner_device", {
  id: serial("id").primaryKey(),
  name: text("name").notNull(),
  entityCode: smallint("entity_code"),
  tokenHash: text("token_hash").unique(),
  pairCodeHash: text("pair_code_hash").unique(),
  pairExpiresAt: tstz("pair_expires_at"),
  isActive: boolean("is_active").notNull().default(true),
  createdAt: tstz("created_at").notNull().defaultNow(),
  pairedAt: tstz("paired_at"),
  lastSeenAt: tstz("last_seen_at"),
  /** 0022: 'store' = one store (entityCode); 'manager' = switches between `stores`, now on `currentStore`. */
  kind: text("kind").$type<"store" | "manager">().notNull().default("store"),
  stores: smallint("stores").array().notNull().default([]),
  currentStore: smallint("current_store"),
  currentSince: tstz("current_since"),
  /** 0023: what the scanner last reported (every call): app versionCode, Android version, night update state. */
  appVersion: integer("app_version"),
  android: text("android"),
  autoUpdate: text("auto_update"),
  /** 0032: the last try of the night update: "<result>;<version>" and when the scanner made it. */
  nightUpdate: text("night_update"),
  nightUpdateAt: tstz("night_update_at"),
});

/** 0022: every store switch of a manager scanner. */
export const scannerSwitch = pgTable("scanner_switch", {
  id: serial("id").primaryKey(),
  deviceId: integer("device_id")
    .notNull()
    .references(() => scannerDevice.id, { onDelete: "cascade" }),
  fromStore: smallint("from_store"),
  toStore: smallint("to_store").notNull(),
  createdAt: tstz("created_at").notNull().defaultNow(),
});

export const catalogSnapshot = pgTable("catalog_snapshot", {
  id: serial("id").primaryKey(),
  createdAt: tstz("created_at").notNull().defaultNow(),
  createdBy: text("created_by").notNull(),
  itemCount: integer("item_count").notNull(),
  payload: jsonb("payload").notNull(),
});

export const catalogPart = pgTable(
  "catalog_part",
  {
    uploadId: text("upload_id").notNull(),
    part: integer("part").notNull(),
    parts: integer("parts").notNull(),
    payload: jsonb("payload").notNull(),
    createdAt: tstz("created_at").notNull().defaultNow(),
  },
  (t) => [primaryKey({ columns: [t.uploadId, t.part] })],
);

export const appSetting = pgTable("app_setting", {
  key: text("key").primaryKey(),
  value: jsonb("value").notNull(),
  updatedAt: tstz("updated_at").notNull().defaultNow(),
});

export const storeList = pgTable(
  "store_list",
  {
    id: serial("id").primaryKey(),
    entityCode: smallint("entity_code").notNull(),
    week: date("week", { mode: "string" }).notNull(),
    deadline: tstz("deadline").notNull(),
    status: text("status").notNull().default("draft"),
    submittedAt: tstz("submitted_at"),
    submittedBy: text("submitted_by"),
    receivedAt: tstz("received_at"),
    feedback: jsonb("feedback"),
    feedbackAt: tstz("feedback_at"),
    createdAt: tstz("created_at").notNull().defaultNow(),
    updatedAt: tstz("updated_at").notNull().defaultNow(),
  },
  (t) => [unique().on(t.entityCode, t.week)],
);

export const storeListLine = pgTable(
  "store_list_line",
  {
    listId: integer("list_id")
      .notNull()
      .references(() => storeList.id, { onDelete: "cascade" }),
    ean: text("ean").notNull(),
    name: text("name").notNull().default(""),
    boxes: integer("boxes").notNull().default(0),
    kind: text("kind").notNull().default("griglia"),
    reason: text("reason"),
    origEan: text("orig_ean"),
    origName: text("orig_name"),
    updatedBy: text("updated_by"),
    updatedAt: tstz("updated_at").notNull().defaultNow(),
  },
  (t) => [primaryKey({ columns: [t.listId, t.ean] })],
);

export const stockReport = pgTable("stock_report", {
  id: serial("id").primaryKey(),
  entityCode: smallint("entity_code").notNull(),
  ean: text("ean").notNull(),
  name: text("name").notNull().default(""),
  systemQty: numeric("system_qty", { mode: "number" }),
  countedQty: integer("counted_qty").notNull(),
  countedBy: text("counted_by").notNull(),
  device: text("device"),
  status: text("status").notNull().default("open"),
  answer: text("answer"),
  handledBy: text("handled_by"),
  handledAt: tstz("handled_at"),
  createdAt: tstz("created_at").notNull().defaultNow(),
  updatedAt: tstz("updated_at").notNull().defaultNow(),
});

const bytea = customType<{ data: Buffer; driverData: Buffer }>({ dataType: () => "bytea" });

export type RequestMessage = { by: "store" | "office"; text: string; at: string; boxes?: number; photo?: boolean; kind?: string };

export const productRequest = pgTable("product_request", {
  id: serial("id").primaryKey(),
  entityCode: smallint("entity_code").notNull(),
  ean: text("ean").notNull(),
  name: text("name").notNull().default(""),
  kind: text("kind").notNull().default("unknown"),
  reason: text("reason").notNull(),
  boxes: integer("boxes"),
  note: text("note"),
  photo: bytea("photo"),
  device: text("device"),
  status: text("status").notNull().default("open"),
  answerKind: text("answer_kind"),
  answer: text("answer"),
  answerEan: text("answer_ean"),
  answerName: text("answer_name"),
  answerBoxes: integer("answer_boxes"),
  addedListId: integer("added_list_id"),
  addedBefore: integer("added_before"),
  handledBy: text("handled_by"),
  handledAt: tstz("handled_at"),
  storeReply: text("store_reply"),
  seenAt: tstz("seen_at"),
  /** The whole conversation, oldest first (see drizzle/0009_request_messages.sql). */
  messages: jsonb("messages").$type<RequestMessage[]>().notNull().default([]),
  createdAt: tstz("created_at").notNull().defaultNow(),
  updatedAt: tstz("updated_at").notNull().defaultNow(),
});

// ------------------------------------------------------------------ deliveries to the stores (drizzle/0012_store_arrivals.sql)

/** One line of an order to a store, as the purchasing program wrote it in the order file. */
export type StoreOrderLine = { ean: string; code: string; name: string; boxes: number; pack: number | null };
/** One line of a store receipt: what the order said and what the store counted. */
export type StoreReceiptLine = { ean: string; code: string; name: string; ordered: number; got: number };
/**
 * What the ERP goods-in (the purchasing program reads the receipts in the ERP database, 2026-12-19) says arrived for an
 * order: the first goods-in day, the invoice / delivery note numbers, and per line the boxes ordered and loaded.
 */
export type GoodsInLine = { ean: string; code: string; name: string; ordered: number; got: number };
export type GoodsIn = { on: string | null; invoices: string[]; state: "ok" | "diff" | "not_in" | "waiting"; lines: GoodsInLine[]; at: string };
export type StoreOrderStatus = "ordered" | "confirmed" | "shipped" | "partial" | "stuck" | "arrived" | "closed";
export type ReceiptResult = "full" | "partial" | "refused";
/**
 * 0028: what the scanner read on the delivery note before the delivery could be confirmed (on-device text
 * recognition): readable or not, «Bolla rovinata» (torn / faded: three photos that could not be read), how many photos
 * were taken, the lines and characters read, the DDT number and date found, whether the supplier's name is on it,
 * how many pages, and the text read (for the office's search).
 */
export type BollaCheck = {
  readable: boolean;
  damaged: boolean;
  tries: number;
  lines: number;
  chars: number;
  ddtNo: string | null;
  ddtDate: string | null;
  supplierMatch: boolean | null;
  pages: number;
  text: string;
};

export const storeOrder = pgTable("store_order", {
  id: serial("id").primaryKey(),
  extId: text("ext_id").notNull().unique(),
  entityCode: smallint("entity_code")
    .notNull()
    .references(() => entity.code),
  supplier: text("supplier").notNull(),
  orderedOn: date("ordered_on", { mode: "string" }).notNull(),
  expected: date("expected", { mode: "string" }),
  status: text("status").$type<StoreOrderStatus>().notNull().default("ordered"),
  isOpen: boolean("is_open").notNull().default(true),
  amount: numeric("amount", { precision: 12, scale: 2, mode: "number" }),
  boxes: numeric("boxes", { precision: 10, scale: 2, mode: "number" }).notNull().default(0),
  lines: jsonb("lines").$type<StoreOrderLine[]>().notNull().default([]),
  note: text("note"),
  /** The order number the supplier got (FO-2111-3F9A): the booking carries it, so the program finds it. */
  orderNo: text("order_no"),
  /** The unloading booking the store made for this order (0015). */
  bookingId: bigint("booking_id", { mode: "number" }).references(() => booking.id),
  /** Added by the store (an order the program does not know): a snapshot never closes it. */
  manual: boolean("manual").notNull().default(false),
  /** The ERP goods-in of this order (0027): «Arrivati x/y · Mancano z» on the scanner, page «Non arrivati». */
  goodsIn: jsonb("goods_in").$type<GoodsIn>(),
  createdBy: text("created_by"),
  publishedAt: tstz("published_at").notNull().defaultNow(),
  createdAt: tstz("created_at").notNull().defaultNow(),
  updatedAt: tstz("updated_at").notNull().defaultNow(),
});

export const storeReceipt = pgTable("store_receipt", {
  id: serial("id").primaryKey(),
  orderId: integer("order_id")
    .notNull()
    .references(() => storeOrder.id),
  entityCode: smallint("entity_code")
    .notNull()
    .references(() => entity.code),
  result: text("result").$type<ReceiptResult>().notNull(),
  ddt: text("ddt"),
  reason: text("reason"),
  note: text("note"),
  lines: jsonb("lines").$type<StoreReceiptLine[]>().notNull().default([]),
  byUserId: integer("by_user_id").references(() => appUser.id),
  byName: text("by_name").notNull(),
  idemKey: text("idem_key").notNull().unique(),
  /** 0015: the delivery note — kind (ddt / fattura), photo (JPEG), pallets and boxes, amount; which scanner. */
  docType: text("doc_type"),
  pallets: integer("pallets"),
  colli: integer("colli"),
  docAmount: numeric("doc_amount", { precision: 12, scale: 2, mode: "number" }),
  photo: bytea("photo"),
  device: text("device"),
  createdAt: tstz("created_at").notNull().defaultNow(),
  bolla: jsonb("bolla").$type<BollaCheck>(),
});

/** 0028: the pages after the first of a delivery note (page 2, 3, …; page 1 is store_receipt.photo). */
export const storeReceiptPage = pgTable(
  "store_receipt_page",
  {
    receiptId: integer("receipt_id")
      .notNull()
      .references(() => storeReceipt.id, { onDelete: "cascade" }),
    page: smallint("page").notNull(),
    photo: bytea("photo").notNull(),
  },
  (t) => [primaryKey({ columns: [t.receiptId, t.page] })],
);

/** Who receives goods in a store: names the store typed once, offered again next time. */
export const storeReceiver = pgTable("store_receiver", {
  id: serial("id").primaryKey(),
  entityCode: smallint("entity_code")
    .notNull()
    .references(() => entity.code),
  name: text("name").notNull(),
  createdAt: tstz("created_at").notNull().defaultNow(),
  lastUsedAt: tstz("last_used_at").notNull().defaultNow(),
});

// ------------------------------------------------------------------ transfers between stores (0013)
/**
 * A line the program asks to move, in pieces. `dept` (department name) orders the picking route on the scanner.
 * `sup` / `supCode` / `stock` (supplier id and code, stock of the sending store) only fill the DDT list the
 * store downloads for the ERP import.
 */
export type TransferLine = {
  ean: string;
  code: string;
  name: string;
  dept: string;
  qty: number;
  sup?: string;
  supCode?: string;
  stock?: number | null;
};
/** What the sending store picked: `qty` pieces of line `i`; less than asked carries a reason. */
export type TransferPickLine = { i: number; qty: number; reason: TransferShortReason | null };
export type TransferShortReason = "not_found" | "damaged";
/** What the receiving store got of line `i` (`damaged` of them broken). */
export type TransferGotLine = { i: number; got: number; damaged: number };
export type TransferState = "open" | "closed" | "cancelled";
export type TransferStatus = "approved" | "picked" | "shipped" | "received" | "closed" | "cancelled";

export const storeTransfer = pgTable("store_transfer", {
  id: serial("id").primaryKey(),
  extId: text("ext_id").notNull().unique(),
  fromCode: smallint("from_code")
    .notNull()
    .references(() => entity.code),
  toCode: smallint("to_code")
    .notNull()
    .references(() => entity.code),
  due: date("due", { mode: "string" }),
  note: text("note"),
  lines: jsonb("lines").$type<TransferLine[]>().notNull().default([]),
  ddt: text("ddt"),
  ddtOn: date("ddt_on", { mode: "string" }),
  state: text("state").$type<TransferState>().notNull().default("open"),
  status: text("status").$type<TransferStatus>().notNull().default("approved"),
  picked: jsonb("picked").$type<TransferPickLine[] | null>(),
  colli: integer("colli"),
  pallets: integer("pallets"),
  pickedBy: text("picked_by"),
  pickedAt: tstz("picked_at"),
  received: jsonb("received").$type<TransferGotLine[] | null>(),
  receivedBy: text("received_by"),
  receivedAt: tstz("received_at"),
  /** 'program' = sent by the purchasing program; 'scanner' = made on the sending store's scanner (0018). */
  origin: text("origin").$type<"program" | "scanner">().notNull().default("program"),
  createdBy: text("created_by"),
  /** the DDT list downloaded last (0021); changedAt = the store rewrote the transfer («Aggiorna») */
  listedAt: tstz("listed_at"),
  changedAt: tstz("changed_at"),
  publishedAt: tstz("published_at").notNull().defaultNow(),
  createdAt: tstz("created_at").notNull().defaultNow(),
  updatedAt: tstz("updated_at").notNull().defaultNow(),
});

/** One product of a store's «Nuovo trasferimento» draft: pieces per receiving store ("1".."5"). */
export type TransferDraftLine = { ean: string; code: string; name: string; dept: string; alloc: Record<string, number>; by?: string; at?: number };

/**
 * A draft of a store-made transfer (0018; 0021: several per store). Its owner's scanner (deviceId; null = made before
 * 0021, the first scanner opening it takes it) and the scanners that joined (members) work on it; `edits` = the
 * ext_id prefix of the registration it changes («Continua»); deleted drafts are kept 7 days.
 */
export const storeTransferDraft = pgTable("store_transfer_draft", {
  id: serial("id").primaryKey(),
  entityCode: smallint("entity_code")
    .notNull()
    .references(() => entity.code),
  lines: jsonb("lines").$type<TransferDraftLine[]>().notNull().default([]),
  owner: text("owner").notNull().default(""),
  deviceId: integer("device_id"),
  members: jsonb("members").$type<number[]>().notNull().default([]),
  edits: text("edits"),
  name: text("name").notNull().default(""),
  updatedBy: text("updated_by"),
  updatedAt: tstz("updated_at").notNull().defaultNow(),
  createdAt: tstz("created_at").notNull().defaultNow(),
  deletedAt: tstz("deleted_at"),
});

export const storeTransferEvent = pgTable("store_transfer_event", {
  id: serial("id").primaryKey(),
  transferId: integer("transfer_id")
    .notNull()
    .references(() => storeTransfer.id),
  kind: text("kind").$type<"picked" | "received">().notNull(),
  entityCode: smallint("entity_code")
    .notNull()
    .references(() => entity.code),
  lines: jsonb("lines").$type<TransferPickLine[] | TransferGotLine[]>().notNull().default([]),
  colli: integer("colli"),
  pallets: integer("pallets"),
  byName: text("by_name").notNull(),
  device: text("device"),
  idemKey: text("idem_key").notNull().unique(),
  createdAt: tstz("created_at").notNull().defaultNow(),
});

// ------------------------------------------------------------------ BMS split (0017)
/**
 * One arrived product of a BMS order and where its pieces go: `alloc` pieces per store ("1".."5"), `bms` stay in the
 * warehouse. `arrived` is what the goods-in said; `counted` is set once the warehouse counted a different number.
 * `sup` / `supCode` / `stock` only fill the store lists the office imports in the ERP for the DDT.
 */
export type BmsLine = {
  key: string;
  ean: string;
  code: string;
  name: string;
  dept?: string;
  pack: number;
  arrived: number;
  counted?: number | null;
  alloc: Record<string, number>;
  bms: number;
  sup?: string;
  supCode?: string;
  /** Who changed the quantities on the scanner (empty: as the office sent them). */
  by?: string;
};
export type BmsReady = { by: string; at: string };
export type BmsSplitState = "open" | "closed" | "cancelled";
export type BmsEventKind = "placed" | "unplaced" | "qty" | "ready" | "unready" | "note";

export const bmsSplit = pgTable("bms_split", {
  id: serial("id").primaryKey(),
  extId: text("ext_id").notNull().unique(),
  supplier: text("supplier").notNull().default(""),
  orderDate: date("order_date", { mode: "string" }),
  arrivedOn: date("arrived_on", { mode: "string" }),
  note: text("note"),
  stores: jsonb("stores").$type<string[]>().notNull().default([]),
  lines: jsonb("lines").$type<BmsLine[]>().notNull().default([]),
  /** line key → stores whose pieces were put in their place. */
  placed: jsonb("placed").$type<Record<string, string[]>>().notNull().default({}),
  /** store → who said it is complete. */
  ready: jsonb("ready").$type<Record<string, BmsReady>>().notNull().default({}),
  /** store → the day the office made its DDT (from the program). */
  ddt: jsonb("ddt").$type<Record<string, string>>().notNull().default({}),
  state: text("state").$type<BmsSplitState>().notNull().default("open"),
  sentBy: text("sent_by"),
  publishedAt: tstz("published_at").notNull().defaultNow(),
  createdAt: tstz("created_at").notNull().defaultNow(),
  updatedAt: tstz("updated_at").notNull().defaultNow(),
});

export const bmsSplitEvent = pgTable("bms_split_event", {
  id: serial("id").primaryKey(),
  splitId: integer("split_id")
    .notNull()
    .references(() => bmsSplit.id),
  kind: text("kind").$type<BmsEventKind>().notNull(),
  lineKey: text("line_key"),
  stores: jsonb("stores").$type<string[]>().notNull().default([]),
  alloc: jsonb("alloc").$type<Record<string, number> | null>(),
  bms: integer("bms"),
  counted: integer("counted"),
  text: text("text"),
  byName: text("by_name").notNull(),
  device: text("device"),
  idemKey: text("idem_key").notNull().unique(),
  createdAt: tstz("created_at").notNull().defaultNow(),
});

// ------------------------------------------------------------------ product card of the scanner (0015)
/** Stock by store code ("0".."5") in pieces. */
export type ProductStock = Record<string, number>;
/** {store: {m: monthly quantities, oldest first (the last = product_info.sales_month), d30: sold in the last 30 days}} */
export type ProductSales = Record<string, { m: number[]; d30: number }>;

export const productInfo = pgTable("product_info", {
  ean: text("ean").primaryKey(),
  code: text("code").notNull().default(""),
  name: text("name").notNull().default(""),
  dept: text("dept").notNull().default(""),
  supplier: text("supplier").notNull().default(""),
  price: numeric("price", { precision: 10, scale: 2, mode: "number" }),
  promo: numeric("promo", { precision: 10, scale: 2, mode: "number" }),
  promoEnd: text("promo_end"),
  stock: jsonb("stock").$type<ProductStock>().notNull().default({}),
  upload: text("upload").notNull(),
  dataDate: text("data_date"),
  sales: jsonb("sales").$type<ProductSales>(),
  /** ERP supplier id (IDFornitore) and the supplier's article code (ArticoloForn), for DDT lists (0018). */
  supId: text("sup_id").notNull().default(""),
  supCode: text("sup_code").notNull().default(""),
  /** pieces per box in the ERP (qtasmallbox), shown on the scanner (0019); null = not published */
  pack: numeric("pack", { precision: 10, scale: 2, mode: "number" }),
  /** purchase price per piece in the ERP (PrezzoForn), shown only on manager scanners (0026); null = not published */
  cost: numeric("cost", { precision: 12, scale: 3, mode: "number" }),
  /** the product's other barcodes in the ERP (codbarre), without leading zeros (0029); the card is found by them too */
  alt: text("alt").array().notNull().default([]),
  salesMonth: text("sales_month"),
  updatedAt: tstz("updated_at").notNull().defaultNow(),
});

// ------------------------------------------------------------------ «Altri fornitori» (0031)
export const supplierPlan = pgTable("supplier_plan", {
  entityCode: smallint("entity_code").primaryKey(),
  payload: jsonb("payload").notNull(),
  createdBy: text("created_by"),
  updatedAt: tstz("updated_at").notNull().defaultNow(),
});

/** draft (never sent) · sent · none («Non serve niente») · waiting (for the minimum) · refused · ordered (closed). */
export type SupplierListStatus = "draft" | "sent" | "none" | "waiting" | "refused" | "ordered";
export type SupplierSentLine = { ean: string; name: string; boxes: number; reason: string | null };
export type SupplierOffice = {
  by?: string;
  reason?: string;
  /** direct = the supplier delivers to the store · bms = it comes through the BMS warehouse */
  via?: "direct" | "bms";
  /** waiting: how much is missing to reach the minimum */
  missing?: string;
  /** ordered: boxes that are not the ones the store sent, and why */
  lines?: Record<string, { boxes: number; note?: string }>;
};

export const supplierList = pgTable("supplier_list", {
  id: serial("id").primaryKey(),
  entityCode: smallint("entity_code").notNull(),
  supplier: text("supplier").notNull(),
  status: text("status").$type<SupplierListStatus>().notNull().default("draft"),
  sent: jsonb("sent").$type<SupplierSentLine[]>(),
  sentAt: tstz("sent_at"),
  sentBy: text("sent_by"),
  office: jsonb("office").$type<SupplierOffice>(),
  officeAt: tstz("office_at"),
  createdAt: tstz("created_at").notNull().defaultNow(),
  updatedAt: tstz("updated_at").notNull().defaultNow(),
});

export const supplierListLine = pgTable(
  "supplier_list_line",
  {
    listId: integer("list_id")
      .notNull()
      .references(() => supplierList.id, { onDelete: "cascade" }),
    ean: text("ean").notNull(),
    name: text("name").notNull().default(""),
    boxes: integer("boxes").notNull().default(0),
    ok: boolean("ok").notNull().default(false),
    reason: text("reason"),
    updatedBy: text("updated_by"),
    updatedAt: tstz("updated_at").notNull().defaultNow(),
  },
  (t) => [primaryKey({ columns: [t.listId, t.ean] })],
);

export const countItem = pgTable(
  "count_item",
  {
    entityCode: smallint("entity_code").notNull(),
    ean: text("ean").notNull(),
    name: text("name").notNull().default(""),
    addedBy: text("added_by"),
    createdAt: tstz("created_at").notNull().defaultNow(),
  },
  (t) => [primaryKey({ columns: [t.entityCode, t.ean] })],
);
