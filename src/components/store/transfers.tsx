"use client";

import { useCallback, useState } from "react";
import { buttonClass } from "../ui";
import { Card, dateTime, Loading, PageTitle, useLoad, useStore } from "./store-app";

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
interface Transfer {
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
}
interface Data {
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
          ? [`DDT ${t.ddt ?? ""}`.trim(), "bg-blue-100 text-blue-900 dark:bg-blue-950 dark:text-blue-200"]
          : t.status === "received" || t.status === "closed"
            ? ["Ricevuto", "bg-emerald-100 text-emerald-900 dark:bg-emerald-950 dark:text-emerald-200"]
            : ["Annullato", "bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-200"];
  return <span className={`shrink-0 rounded-full px-2.5 py-0.5 text-xs font-semibold ${cls}`}>{text}</span>;
}

/** The product photo (same pictures as the scanner: main one, else the backup one; none = an empty box). */
const PHOTO = ["https://img.casaete.top/prodotti/{ean}/01.webp", "https://img.casaete.top/scheda/{ean}/01.webp"];

function Thumb({ ean }: { ean: string }) {
  const [at, setAt] = useState(0);
  const [big, setBig] = useState<{ x: number; y: number } | null>(null);
  const e = ean.replace(/\D/g, "");
  const src = e && at < PHOTO.length ? PHOTO[at].replace("{ean}", e) : null;
  return (
    <div
      className="h-10 w-10 shrink-0 rounded-md border border-slate-200 bg-white dark:border-slate-700"
      onMouseEnter={(ev) => {
        const r = ev.currentTarget.getBoundingClientRect();
        // the bigger photo beside the small one, kept inside the window (the table scrolls: a fixed box is not cut)
        setBig({ x: r.right + 8, y: Math.max(8, Math.min(window.innerHeight - 232, r.top + r.height / 2 - 112)) });
      }}
      onMouseLeave={() => setBig(null)}
    >
      {src ? (
        <>
          {/* eslint-disable-next-line @next/next/no-img-element -- photos from the image server, any size */}
          <img src={src} alt="" loading="lazy" onError={() => setAt(at + 1)} className="h-full w-full rounded-md object-contain" />
          {big ? (
            // eslint-disable-next-line @next/next/no-img-element -- the same photo, bigger, while the mouse is on it
            <img
              src={src}
              alt=""
              style={{ left: big.x, top: big.y }}
              className="pointer-events-none fixed z-50 h-56 w-56 rounded-xl border border-slate-200 bg-white object-contain p-1 shadow-xl dark:border-slate-700"
            />
          ) : null}
        </>
      ) : null}
    </div>
  );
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

function TransferCard({ t, out }: { t: Transfer; out: boolean }) {
  const { store } = useStore();
  const [open, setOpen] = useState(false);
  const info = [
    `${t.lines.length} ${t.lines.length === 1 ? "articolo" : "articoli"} · ${pieces(t)} pz`,
    ship(t) || null,
    t.pickedBy ? `preparato da ${t.pickedBy} ${dateTime(t.pickedAt)}` : day(t.due) ? `entro ${day(t.due)}` : null,
    t.receivedBy ? `ricevuto da ${t.receivedBy} ${dateTime(t.receivedAt)}` : null,
    t.note,
  ]
    .filter(Boolean)
    .join(" · ");
  const canDdt = out && !!t.picked && t.ddtRows > 0;
  return (
    <Card>
      <div className="flex flex-wrap items-start gap-3">
        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center gap-2">
            <h3 className="text-lg font-semibold">{out ? `Per ${t.toName}` : `Da ${t.fromName}`}</h3>
            <Chip t={t} out={out} />
          </div>
          <p className="mt-1 text-sm text-slate-500">{info}</p>
        </div>
        <div className="flex flex-wrap gap-2">
          <button type="button" className={buttonClass("secondary")} onClick={() => setOpen(!open)} aria-expanded={open}>
            {open ? "Chiudi articoli" : "Vedi articoli"}
          </button>
          {canDdt && (
            <a
              className={buttonClass("primary")}
              href={`/api/store/transfers/${t.id}/ddt?store=${store.code}`}
              title="Importa questo file in ITO per fare il DDT, poi metti il DDT con la merce"
            >
              Scarica lista per ITO
            </a>
          )}
        </div>
      </div>
      {out && t.stale && (
        <p className="mt-3 rounded-lg bg-red-50 px-3 py-2 text-sm font-semibold text-red-800 dark:bg-red-950/50 dark:text-red-100">
          Cambiato sullo scanner dopo che hai scaricato la lista ({dateTime(t.listedAt ?? null)}): scaricala di nuovo e rifai l&apos;import in ITO.
        </p>
      )}
      {out && t.editingBy && (
        <p className="mt-3 rounded-lg bg-violet-50 px-3 py-2 text-sm text-violet-900 dark:bg-violet-950/50 dark:text-violet-100">
          {t.editingBy} lo sta modificando sullo scanner: vale così finché non tocca «Aggiorna».
        </p>
      )}
      {canDdt && !t.ddt && !t.stale && (
        <p className="mt-3 rounded-lg bg-amber-50 px-3 py-2 text-sm text-amber-900 dark:bg-amber-950/50 dark:text-amber-100">
          Importa la lista in ITO e fai il DDT da {t.fromName} a {t.toName}: il DDT va con la merce.
        </p>
      )}
      {open && (
        <div className="mt-4 border-t border-slate-200 dark:border-slate-800">
          <Lines t={t} />
        </div>
      )}
    </Card>
  );
}

function Section({ title, list, out, empty }: { title: string; list: Transfer[]; out: (t: Transfer) => boolean; empty?: string }) {
  if (!list.length && !empty) return null;
  return (
    <>
      <h2 className="mb-3 mt-8 text-base font-semibold first:mt-0">{title}</h2>
      {list.length === 0 ? (
        <Card>{empty}</Card>
      ) : (
        <div className="flex flex-col gap-3">
          {list.map((t) => (
            <TransferCard key={t.id} t={t} out={out(t)} />
          ))}
        </div>
      )}
    </>
  );
}

export function TransfersView() {
  const { store, get } = useStore();
  const { data, error } = useLoad<Data>(useCallback(() => get("transfers"), [get]));
  if (!data) return <Loading error={error} />;
  return (
    <>
      <PageTitle title="Trasferimenti" sub={`Merce tra i negozi · ${store.name}`} />
      <Section title="Da spedire" list={data.out} out={() => true} empty="Nessun trasferimento da spedire." />
      <Section title="In arrivo" list={data.in} out={() => false} />
      <Section title="Ultimi 7 giorni" list={data.done} out={(t) => t.from === data.store} />
    </>
  );
}
