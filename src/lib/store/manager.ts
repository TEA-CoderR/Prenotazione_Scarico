// Manager scanners (2026-12-12): the «In quale negozio sei?» / «Cambia negozio» screens show, for every store the
// device may switch to, one line of what is going on there, so the manager sees where work is waiting.
import type { Db } from "@/db/client";
import type { DeviceRow } from "@/lib/scanner";
import { currentList } from "@/lib/store-lists";
import { bmsSplitsCount } from "./bms-splits";
import { transfersCount } from "./transfers";

export interface StoreSummary {
  store: number;
  /** Store: this week's list. */
  list?: { status: string; items: number; boxes: number; submittedAt: string | null };
  /** Store: transfers to pick / to receive. */
  transfers?: { toPick: number; toReceive: number };
  /** BMS: open splits and products still to put. */
  bms?: { open: number; todo: number };
}

export async function managerStores(db: Db, device: DeviceRow, now = new Date()): Promise<{ current: number | null; stores: StoreSummary[] }> {
  const stores = await Promise.all(
    device.stores.map(async (code): Promise<StoreSummary> => {
      if (code === 0) return { store: 0, bms: await bmsSplitsCount(db) };
      const [cur, transfers] = await Promise.all([currentList(db, code, now), transfersCount(db, code)]);
      const l = cur.list;
      return {
        store: code,
        list: {
          status: l?.status ?? "draft",
          items: l?.lines.filter((x) => x.boxes > 0).length ?? 0,
          boxes: l?.lines.reduce((s, x) => s + Math.max(0, x.boxes), 0) ?? 0,
          submittedAt: l?.submittedAt ?? null,
        },
        transfers,
      };
    }),
  );
  return { current: device.currentStore, stores };
}
