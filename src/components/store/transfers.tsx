"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { Card, dateTime, Loading, PageTitle, useLoad, useStore } from "./store-app";
import { Thumb } from "./thumb";

/**
 * «Trasferimenti»: goods between the stores. The scanner prepares and receives; here the sending store
 * downloads the DDT list (the Excel the ERP imports, same file as the purchasing program's «导出 DDT»),
 * imports it into the ERP to make the DDT, and puts the DDT with the goods.
 */

interface Line {
  ean: string;
  code: string;
  name: string;
  dept: string;
  qty: number;
}
export interface Transfer {
  id: number;
  from: number;
  to: number;
  fromName: string;
  toName: string;
  status: "approved" | "picked" | "shipped" | "received" | "closed" | "cancelled";
  due: string | null;
  note: string | null;
  ddt: string | null;
  lines: Line[];
  picked: { i: number; qty: number; reason: string | null }[] | null;
  colli: number | null;
  pallets: number | null;
  pickedBy: string | null;
  pickedAt: string | null;
  received: { i: number; got: number; damaged: number }[] | null;
  receivedBy: string | null;
  receivedAt: string | null;
  ddtRows: number;
  /** the store changed it on the scanner after the list was downloaded */
  stale?: boolean;
  listedAt?: string | null;
  /** someone is changing it on the scanner («Modifica»): valid as it is until «Aggiorna» */
  editingBy?: string | null;
  /** registered together on the scanner = same group */
  group?: string | null;
  canCancel?: boolean;
}
export interface Data {
  store: number;
  out: Transfer[];
  in: Transfer[];
  done: Transfer[];
}

const SHORT: Record<string, string> = { not_found: "Non c'era sullo scaffale", damaged: "Rotto / non vendibile" };
const day = (ymd: string | null) => (ymd ? `${ymd.slice(8, 10)}/${ymd.slice(5, 7)}` : null);
const pieces = (t: Transfer) => (t.picked ? t.picked.reduce((s, l) => s + l.qty, 0) : t.lines.reduce((s, l) => s + l.qty, 0));
const ship = (t: Transfer) =>
  [t.colli ? `${t.colli} ${t.colli === 1 ? "collo" : "colli"}` : null, t.pallets ? `${t.pallets} ${t.pallets === 1 ? "bancale" : "bancali"}` : null]
    .filter(Boolean)
    .join(" · ");

function Chip({ t, out }: { t: Transfer; out: boolean }) {
  const [text, cls] =
    t.status === "approved"
      ? [out ? "Da preparare con lo scanner" : `In preparazione a ${t.fromName}`, "bg-violet-100 text-violet-900 dark:bg-violet-950 dark:text-violet-200"]
      : t.status === "picked"
        ? [out ? "Pronto · fare il DDT" : "Pronto a partire", "bg-amber-100 text-amber-900 dark:bg-amber-950 dark:text-amber-200"]
        : t.status === "shipped"
          ? // with the DDT it is done (2026-12-18): the receiving store has nothing to confirm
            [`${out ? "" : "Arrivato · "}DDT ${t.ddt ?? ""}`.trim(), "bg-blue-100 text-blue-900 dark:bg-blue-950 dark:text-blue-200"]
          : t.status === "received" || t.status === "closed"
            ? ["Ricevuto", "bg-emerald-100 text-emerald-900 dark:bg-emerald-950 dark:text-emerald-200"]
            : ["Annullato", "bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-200"];
  return <span className={`shrink-0 rounded-full px-2.5 py-0.5 text-xs font-semibold ${cls}`}>{text}</span>;
}

function Lines({ t }: { t: Transfer }) {
  return (
    <div className="-mx-5 overflow-x-auto">
      <table className="w-full min-w-[34rem] text-sm">
        <thead className="text-left text-xs uppercase tracking-wide text-slate-500">
          <tr className="border-b border-slate-200 dark:border-slate-800">
            <th className="px-5 py-2 font-semibold">Articolo</th>
            <th className="px-2 py-2 font-semibold">Codice a barre</th>
            <th className="px-2 py-2 text-right font-semibold">Richiesti</th>
            <th className="px-5 py-2 text-right font-semibold">Nel DDT</th>
          </tr>
        </thead>
        <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
          {t.lines.map((l, i) => {
            const p = t.picked?.find((x) => x.i === i);
            const short = p && p.qty < l.qty;
            return (
              <tr key={i} className={short ? "bg-amber-50 dark:bg-amber-950/40" : ""}>
                <td className="px-5 py-1.5">
                  <div className="flex items-center gap-3">
                    <Thumb ean={l.ean} />
                    <div>
                      <div className="font-medium">{l.name || l.ean}</div>
                      {short && p?.reason ? <div className="text-xs text-amber-800 dark:text-amber-300">{SHORT[p.reason] ?? p.reason}</div> : null}
                    </div>
                  </div>
                </td>
                <td className="px-2 py-2 font-mono text-xs text-slate-500">{l.ean || l.code}</td>
                <td className="px-2 py-2 text-right tabular-nums">{l.qty}</td>
                <td className="px-5 py-2 text-right font-semibold tabular-nums">{p ? p.qty : "—"}</td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

type Tab = "out" | "sent" | "in" | "done";
const TABS: { k: Tab; label: string; empty: string }[] = [
  { k: "out", label: "Da spedire", empty: "Nessun trasferimento da spedire." },
  { k: "sent", label: "Spediti", empty: "Nessun trasferimento spedito agli altri negozi." },
  { k: "in", label: "In arrivo", empty: "Niente in arrivo dagli altri negozi." },
  { k: "done", label: "Ultimi 7 giorni", empty: "Nessun trasferimento negli ultimi 7 giorni." },
];

/** When it happened: prepared, else received (newest first in every list). */
const when = (t: Transfer) => t.pickedAt ?? t.receivedAt ?? "";
/** Newest on top; the ones still to prepare (no date yet) first of all, they are the next job. */
export const newestFirst = (list: Transfer[]) =>
  [...list].sort((a, b) => (when(a) ? 1 : 0) - (when(b) ? 1 : 0) || when(b).localeCompare(when(a)) || b.id - a.id);

const small = (variant: "primary" | "secondary") =>
  `inline-flex min-h-9 items-center justify-center whitespace-nowrap rounded-lg px-3 text-sm font-semibold transition-colors ${
    variant === "primary"
      ? "bg-blue-700 text-white hover:bg-blue-800"
      : "border border-slate-300 bg-white text-slate-900 hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-900 dark:text-white dark:hover:bg-slate-800"
  }`;

/** Computer: one line with columns; phone: the same things stacked in a small card. */
const GRID = "md:grid md:grid-cols-[1.25rem_6.5rem_10rem_11rem_7.5rem_minmax(0,1fr)_auto] md:items-center md:gap-3";

/** At most this many lists in one merged file (the same limit as the server: MERGE_MAX). */
const MERGE_MAX = 12;
/** A list that can go into the ERP: sent from this store, prepared on the scanner, with pieces. */
const canDdt = (t: Transfer, out: boolean) => out && t.status !== "cancelled" && !!t.picked && t.ddtRows > 0;
const BOX = "h-4 w-4 cursor-pointer accent-blue-700 disabled:cursor-not-allowed disabled:opacity-30";

/** Pick: null = this row has no list for ITO (no box). */
interface Pick {
  on: boolean;
  why: string | null;
  toggle: () => void;
}

function Row({ t, out, storeCode, pick, onCancel }: { t: Transfer; out: boolean; storeCode: number; pick: Pick | null; onCancel: (() => void) | null }) {
  const [open, setOpen] = useState(false);
  const ddt = canDdt(t, out);
  const who = t.receivedBy ? `ricevuto da ${t.receivedBy}` : t.pickedBy ? t.pickedBy : day(t.due) ? `entro ${day(t.due)}` : "";
  return (
    <div
      className={`border-t border-slate-100 first:border-t-0 dark:border-slate-800 ${
        pick?.on ? "bg-blue-50/70 dark:bg-blue-950/30" : open ? "bg-slate-50 dark:bg-slate-800/40" : ""
      }`}
    >
      <div className={`flex flex-wrap items-center gap-x-3 gap-y-1.5 px-4 py-2.5 text-sm ${GRID}`}>
        <div className="order-1 flex items-center md:order-none">
          {pick ? (
            <input
              type="checkbox"
              className={BOX}
              checked={pick.on}
              disabled={!!pick.why}
              title={pick.why ?? "Metti nella lista unica per ITO"}
              aria-label={`Scegli la lista per ${t.toName}`}
              onChange={pick.toggle}
            />
          ) : null}
        </div>
        <div className="order-2 w-full tabular-nums text-slate-500 md:order-none md:w-auto">{when(t) ? dateTime(when(t)).replace(/\/\d{4},?/, "") : "—"}</div>
        <div className="order-1 font-semibold md:order-none">{out ? `Per ${t.toName}` : `Da ${t.fromName}`}</div>
        <div className="order-1 md:order-none">
          <Chip t={t} out={out} />
        </div>
        <div className="order-2 tabular-nums md:order-none md:text-right">
          {pieces(t)} pz <span className="text-slate-500">· {t.lines.length} art.</span>
        </div>
        <div className="order-2 min-w-0 text-slate-600 md:order-none dark:text-slate-300">
          {who}
          {ship(t) ? <span className="text-slate-500"> · {ship(t)}</span> : null}
          {t.note ? <div className="truncate text-xs text-slate-500">{t.note}</div> : null}
        </div>
        <div className="order-3 flex w-full gap-2 md:order-none md:w-auto md:justify-end">
          <button type="button" className={small("secondary")} onClick={() => setOpen(!open)} aria-expanded={open}>
            {open ? "Chiudi" : "Articoli"}
          </button>
          {onCancel && (
            <button
              type="button"
              className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-lg border border-slate-300 bg-white text-red-700 transition-colors hover:border-red-300 hover:bg-red-50 dark:border-slate-700 dark:bg-slate-900 dark:text-red-300 dark:hover:bg-red-950/50"
              onClick={onCancel}
              title="Annulla il trasferimento (registrato per errore)"
              aria-label={`Annulla il trasferimento per ${t.toName}`}
            >
              <svg viewBox="0 0 24 24" className="h-4 w-4" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                <path d="M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3" />
              </svg>
            </button>
          )}
          {ddt && (
            <a
              className={small("primary")}
              href={`/api/store/transfers/${t.id}/ddt?store=${storeCode}`}
              title="Importa questo file in ITO per fare il DDT, poi metti il DDT con la merce"
            >
              Lista per ITO
            </a>
          )}
        </div>
      </div>
      {out && t.stale ? (
        <p className="mx-4 mb-2.5 rounded-lg bg-red-50 px-3 py-1.5 text-sm font-semibold text-red-800 dark:bg-red-950/50 dark:text-red-100">
          Cambiato sullo scanner dopo che hai scaricato la lista ({dateTime(t.listedAt ?? null)}): scaricala di nuovo e rifai l&apos;import in ITO.
        </p>
      ) : out && t.editingBy ? (
        <p className="mx-4 mb-2.5 rounded-lg bg-violet-50 px-3 py-1.5 text-sm text-violet-900 dark:bg-violet-950/50 dark:text-violet-100">
          {t.editingBy} lo sta modificando sullo scanner: vale così finché non tocca «Aggiorna».
        </p>
      ) : null}
      {open ? (
        <div className="px-5 pb-3">
          <Lines t={t} />
        </div>
      ) : null}
    </div>
  );
}

type CancelResult = { ok: true } | { ok: false; error: string; message?: string };

/** «Annulla»: which ones (the others registered together can be ticked too), then the store confirms. */
function CancelDialog({ t, group, onClose, onConfirm }: { t: Transfer; group: Transfer[]; onClose: () => void; onConfirm: (ids: number[]) => Promise<CancelResult> }) {
  const ref = useRef<HTMLDialogElement>(null);
  const [ids, setIds] = useState<number[]>([t.id]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    if (!ref.current?.open) ref.current?.showModal();
  }, []);
  const listed = group.some((x) => ids.includes(x.id) && x.listedAt);
  const go = async () => {
    setBusy(true);
    setError(null);
    const r = await onConfirm(ids);
    if (r.ok) return;
    setBusy(false);
    setError(r.message ?? "Non annullato, riprova.");
  };
  return (
    <dialog
      ref={ref}
      aria-labelledby="cancel-title"
      onCancel={(e) => {
        e.preventDefault();
        if (!busy) onClose();
      }}
      className="m-auto w-[min(30rem,calc(100vw-2rem))] rounded-2xl bg-white p-6 text-slate-900 shadow-xl backdrop:bg-slate-900/40 dark:bg-slate-900 dark:text-white"
    >
      <h2 id="cancel-title" className="text-lg font-bold">
        Annullare {group.length > 1 ? "questi trasferimenti" : "il trasferimento"}?
      </h2>
      <div className="mt-4 divide-y divide-slate-100 rounded-xl border border-slate-200 dark:divide-slate-800 dark:border-slate-700">
        {group.map((x) => (
          <label key={x.id} className="flex cursor-pointer items-center gap-3 px-4 py-3 text-sm">
            <input
              type="checkbox"
              className={BOX}
              checked={ids.includes(x.id)}
              disabled={busy}
              onChange={() => setIds((s) => (s.includes(x.id) ? s.filter((i) => i !== x.id) : [...s, x.id]))}
            />
            <span className="flex-1 font-semibold">Per {x.toName}</span>
            <span className="tabular-nums text-slate-600 dark:text-slate-300">
              {pieces(x)} pz · {x.lines.length} art.
            </span>
          </label>
        ))}
      </div>
      <p className="mt-4 text-sm text-slate-600 dark:text-slate-300">Non si può ripristinare. Rimetti la merce al suo posto.</p>
      {listed && (
        <p className="mt-3 rounded-lg bg-red-50 px-3 py-2 text-sm font-semibold text-red-800 dark:bg-red-950/50 dark:text-red-100">
          La lista per ITO è già stata scaricata: se l&apos;hai importata, toglila anche da ITO.
        </p>
      )}
      {error && (
        <p role="alert" className="mt-3 text-sm font-semibold text-red-700 dark:text-red-300">
          {error}
        </p>
      )}
      <div className="mt-6 flex justify-end gap-2">
        <button type="button" className={small("secondary")} disabled={busy} onClick={onClose}>
          Indietro
        </button>
        <button
          type="button"
          className="inline-flex min-h-9 items-center justify-center rounded-lg bg-red-700 px-3 text-sm font-semibold text-white hover:bg-red-800 disabled:opacity-40"
          disabled={busy || !ids.length}
          onClick={go}
        >
          {busy ? "Annullo…" : ids.length > 1 ? `Annulla ${ids.length} trasferimenti` : "Annulla trasferimento"}
        </button>
      </div>
    </dialog>
  );
}

/** The list as it is shown (the page and the tests use the same function). */
export function TransfersList({
  data,
  storeCode,
  storeName,
  onCancel,
}: {
  data: Data;
  storeCode: number;
  storeName: string;
  onCancel?: (ids: number[]) => Promise<CancelResult>;
}) {
  const [cancelling, setCancelling] = useState<Transfer | null>(null);
  // sent with its DDT: done, nothing left to do here (own tab, «Da spedire» = only the work to do)
  const lists: Record<Tab, Transfer[]> = {
    out: newestFirst(data.out.filter((t) => t.status !== "shipped")),
    sent: newestFirst(data.out.filter((t) => t.status === "shipped")),
    in: newestFirst(data.in),
    done: newestFirst(data.done),
  };
  const [tab, setTab] = useState<Tab>(() => (TABS.find((x) => lists[x.k].length) ?? TABS[0]).k);
  const [shop, setShop] = useState<string | null>(null);
  const isOut = (t: Transfer) => (tab === "out" || tab === "sent" ? true : tab === "in" ? false : t.from === data.store);
  const other = (t: Transfer) => (isOut(t) ? t.toName : t.fromName);
  const all = lists[tab];
  const shops = [...new Map(all.map((t) => [other(t), 0])).keys()].sort();
  const list = shop && shops.includes(shop) ? all.filter((t) => other(t) === shop) : all;
  const toDdt = tab === "out" && all.some((t) => t.picked && !t.ddt && t.ddtRows > 0);
  // the lists ticked for one merged file (2026-12-17): only lists for ITO, all for the same store (a DDT goes to one place)
  const [sel, setSel] = useState<number[]>([]);
  const ddtOk = (t: Transfer) => canDdt(t, isOut(t));
  const picked = list.filter((t) => sel.includes(t.id) && ddtOk(t));
  const dest = picked[0]?.to ?? null;
  const pickable = list.filter((t) => ddtOk(t) && (dest === null || t.to === dest));
  const oneShop = new Set(list.filter(ddtOk).map((t) => t.to)).size === 1;
  const allOn = pickable.length > 0 && pickable.every((t) => sel.includes(t.id));
  const pickOf = (t: Transfer): Pick | null =>
    !ddtOk(t)
      ? null
      : {
          on: sel.includes(t.id),
          why:
            dest !== null && t.to !== dest
              ? `Un DDT va a un solo negozio: hai già scelto liste per ${picked[0].toName}`
              : !sel.includes(t.id) && picked.length >= MERGE_MAX
                ? `Al massimo ${MERGE_MAX} liste insieme`
                : null,
          toggle: () => setSel((s) => (s.includes(t.id) ? s.filter((x) => x !== t.id) : [...s, t.id])),
        };
  const mergeHref = `/api/store/transfers/ddt?store=${storeCode}&ids=${picked.map((t) => t.id).join(",")}`;
  return (
    <>
      <PageTitle title="Trasferimenti" sub={`Merce tra i negozi · ${storeName}`} />
      <div role="tablist" className="mb-4 flex flex-wrap gap-1 border-b border-slate-200 dark:border-slate-800">
        {TABS.map((x) => (
          <button
            key={x.k}
            type="button"
            role="tab"
            aria-selected={tab === x.k}
            onClick={() => {
              setTab(x.k);
              setShop(null);
              setSel([]);
            }}
            className={`-mb-px border-b-2 px-4 py-2.5 text-sm font-semibold ${
              tab === x.k ? "border-blue-700 text-blue-700 dark:border-blue-400 dark:text-blue-300" : "border-transparent text-slate-500 hover:text-slate-900 dark:hover:text-white"
            }`}
          >
            {x.label}
            <span className={`ml-2 rounded-full px-2 py-0.5 text-xs tabular-nums ${tab === x.k ? "bg-blue-100 dark:bg-blue-950" : "bg-slate-100 dark:bg-slate-800"}`}>
              {lists[x.k].length}
            </span>
          </button>
        ))}
      </div>
      {toDdt && (
        <p className="mb-4 rounded-lg bg-amber-50 px-3 py-2 text-sm text-amber-900 dark:bg-amber-950/50 dark:text-amber-100">
          Per quelli «Pronto · fare il DDT»: scarica la lista per ITO, importala in ITO e fai il DDT. Il DDT va con la merce.
        </p>
      )}
      {shops.length > 1 && (
        <div className="mb-3 flex flex-wrap gap-2">
          {[null, ...shops].map((s) => {
            const n = s ? all.filter((t) => other(t) === s).length : all.length;
            const on = (shop ?? null) === s;
            return (
              <button
                key={s ?? "*"}
                type="button"
                onClick={() => {
                  setShop(s);
                  setSel([]);
                }}
                className={`rounded-full border px-3 py-1 text-sm ${
                  on ? "border-blue-700 bg-blue-50 font-semibold text-blue-800 dark:border-blue-400 dark:bg-blue-950 dark:text-blue-200" : "border-slate-300 text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
                }`}
              >
                {s ?? "Tutti"} <span className="tabular-nums text-slate-500">{n}</span>
              </button>
            );
          })}
        </div>
      )}
      {list.length === 0 ? (
        <Card>{TABS.find((x) => x.k === tab)!.empty}</Card>
      ) : (
        <div className="rounded-xl border border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
          {picked.length > 0 && (
            <div className="flex flex-wrap items-center gap-x-3 gap-y-2 rounded-t-xl border-b border-blue-200 bg-blue-50 px-4 py-2.5 text-sm dark:border-blue-900 dark:bg-blue-950/50">
              <div className="min-w-0 flex-1">
                <span className="font-semibold">
                  {picked.length} {picked.length === 1 ? "lista" : "liste"} per {picked[0].toName}
                </span>
                <span className="text-slate-600 dark:text-slate-300"> · {picked.reduce((n, t) => n + pieces(t), 0)} pz</span>
              </div>
              <button type="button" className={small("secondary")} onClick={() => setSel([])}>
                Annulla scelta
              </button>
              <a
                className={small("primary")}
                href={mergeHref}
                title="Un solo file con tutte le liste scelte (lo stesso articolo in più liste diventa una riga con i pezzi sommati): importalo in ITO e fai un DDT"
              >
                {picked.length === 1 ? "Lista per ITO" : "Scarica lista unica per ITO"}
              </a>
            </div>
          )}
          <div className={`hidden px-4 py-2.5 text-xs font-semibold uppercase tracking-wide text-slate-500 md:grid ${GRID}`}>
            <div className="flex items-center">
              {list.some(ddtOk) ? (
                <input
                  type="checkbox"
                  className={BOX}
                  checked={allOn}
                  disabled={dest === null && !oneShop}
                  title={
                    dest === null && !oneShop
                      ? "Liste per più negozi: scegli un negozio qui sopra, oppure spunta le liste una per una"
                      : allOn
                        ? "Togli tutte"
                        : "Scegli tutte"
                  }
                  aria-label="Scegli tutte le liste"
                  onChange={() => setSel(allOn ? [] : pickable.slice(0, MERGE_MAX).map((t) => t.id))}
                />
              ) : null}
            </div>
            <div>{tab === "done" ? "Data" : "Preparato"}</div>
            <div>Negozio</div>
            <div>Stato</div>
            <div className="text-right">Merce</div>
            <div>Chi</div>
            <div />
          </div>
          {list.map((t) => (
            <Row key={t.id} t={t} out={isOut(t)} storeCode={storeCode} pick={pickOf(t)} onCancel={onCancel && tab === "out" && t.canCancel ? () => setCancelling(t) : null} />
          ))}
        </div>
      )}
      {cancelling && onCancel && (
        <CancelDialog
          t={cancelling}
          group={lists.out.filter((x) => x.id === cancelling.id || (x.canCancel && !!x.group && x.group === cancelling.group))}
          onClose={() => setCancelling(null)}
          onConfirm={async (ids) => {
            const r = await onCancel(ids);
            if (r.ok) {
              setCancelling(null);
              setSel((s) => s.filter((i) => !ids.includes(i)));
            }
            return r;
          }}
        />
      )}
    </>
  );
}

export function TransfersView() {
  const { store, get, post } = useStore();
  const { data, error, reload } = useLoad<Data>(useCallback(() => get("transfers"), [get]));
  if (!data) return <Loading error={error} />;
  const cancel = async (ids: number[]): Promise<CancelResult> => {
    const r = await post("transfers/cancel", { ids });
    if (r.ok) await reload();
    return r;
  };
  return <TransfersList data={data} storeCode={store.code} storeName={store.name} onCancel={cancel} />;
}
