"use client";

import { useCallback, useState } from "react";
import { Button, ErrorNote, Field, inputClass } from "../ui";
import { errorText } from "../admin/api";
import { Card, dateTime, Loading, PageTitle, useLoad, useStore } from "./store-app";

/**
 * «Arrivi»: the orders on their way to the store (published by the purchasing program) and the delivery
 * registration: everything arrived / something missing (counted line by line) / refused (with a reason).
 * A registration cannot be changed; a correction is registered again. The office (buyer) only reads.
 */

interface Line {
  ean: string;
  code: string;
  name: string;
  boxes: number;
  pack: number | null;
}
interface RLine {
  ean: string;
  code: string;
  name: string;
  ordered: number;
  got: number;
}
interface Receipt {
  id: number;
  result: Result;
  ddt: string | null;
  reason: string | null;
  note: string | null;
  lines: RLine[];
  byName: string;
  at: string;
}
interface Order {
  id: number;
  supplier: string;
  orderedOn: string;
  expected: string | null;
  status: string;
  isOpen: boolean;
  late: boolean;
  amount: number | null;
  boxes: number;
  note: string | null;
  lines: Line[];
  receipts: Receipt[];
}
type Result = "full" | "partial" | "refused";

export const REASON_TEXT: Record<string, string> = {
  damaged: "Imballo danneggiato",
  wrong_goods: "Merce sbagliata",
  wrong_qty: "Quantità sbagliata",
  no_ddt: "Senza documento di trasporto (DDT)",
  other: "Altro motivo",
};
const RESULT_TEXT: Record<Result, string> = { full: "Arrivato tutto", partial: "Arrivato in parte", refused: "Respinto" };

const day = (ymd: string | null) => (ymd ? `${ymd.slice(8, 10)}/${ymd.slice(5, 7)}` : "—");
const euro = (n: number | null) => (n == null ? null : new Intl.NumberFormat("it-IT", { style: "currency", currency: "EUR" }).format(n));
const num = (n: number) => new Intl.NumberFormat("it-IT", { maximumFractionDigits: 2 }).format(n);

function StatusChip({ o }: { o: Order }) {
  const [text, cls] =
    o.status === "stuck"
      ? ["Respinto · si attende nuova consegna", "bg-red-100 text-red-900 dark:bg-red-950 dark:text-red-200"]
      : o.status === "partial"
        ? ["Arrivato in parte", "bg-amber-100 text-amber-900 dark:bg-amber-950 dark:text-amber-200"]
        : o.late
          ? ["In ritardo", "bg-amber-100 text-amber-900 dark:bg-amber-950 dark:text-amber-200"]
          : o.status === "shipped"
            ? ["Spedito", "bg-blue-100 text-blue-900 dark:bg-blue-950 dark:text-blue-200"]
            : ["In arrivo", "bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-200"];
  return <span className={`shrink-0 rounded-full px-2.5 py-0.5 text-xs font-semibold ${cls}`}>{text}</span>;
}

function receiptText(r: Receipt) {
  const short = r.lines.filter((l) => l.got < l.ordered).length;
  return [
    dateTime(r.at),
    r.byName,
    RESULT_TEXT[r.result] + (r.result === "partial" && short ? ` (${short} ${short === 1 ? "articolo" : "articoli"} con meno colli)` : ""),
    r.reason ? REASON_TEXT[r.reason] ?? r.reason : null,
    r.ddt ? `DDT ${r.ddt}` : null,
    r.note,
  ]
    .filter(Boolean)
    .join(" · ");
}

function Lines({ o, got, setGot }: { o: Order; got?: number[]; setGot?: (g: number[]) => void }) {
  const edit = !!got && !!setGot;
  return (
    <div className="-mx-5 overflow-x-auto">
      <table className="w-full min-w-[34rem] text-sm">
        <thead className="text-left text-xs uppercase tracking-wide text-slate-500">
          <tr className="border-b border-slate-200 dark:border-slate-800">
            <th className="px-5 py-2 font-semibold">Articolo</th>
            <th className="px-2 py-2 font-semibold">EAN</th>
            <th className="px-2 py-2 text-right font-semibold">Ordinati</th>
            {edit && <th className="px-5 py-2 text-right font-semibold">Arrivati</th>}
          </tr>
        </thead>
        <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
          {o.lines.map((l, i) => {
            const short = edit && got![i] < l.boxes;
            return (
              <tr key={i} className={short ? "bg-amber-50 dark:bg-amber-950/40" : ""}>
                <td className="px-5 py-2">
                  <div className="font-medium">{l.name || l.code}</div>
                  {l.pack ? <div className="text-xs text-slate-500">{l.pack} pezzi per collo</div> : null}
                </td>
                <td className="px-2 py-2 font-mono text-xs text-slate-500">{l.ean || l.code}</td>
                <td className="px-2 py-2 text-right tabular-nums">{num(l.boxes)}</td>
                {edit && (
                  <td className="px-5 py-1.5">
                    <div className="flex items-center justify-end gap-1">
                      <button
                        type="button"
                        aria-label={`Un collo in meno: ${l.name}`}
                        className="h-10 w-10 rounded-lg border border-slate-300 text-lg dark:border-slate-700"
                        onClick={() => setGot!(got!.map((g, k) => (k === i ? Math.max(0, g - 1) : g)))}
                      >
                        −
                      </button>
                      <input
                        aria-label={`Colli arrivati: ${l.name}`}
                        inputMode="decimal"
                        value={got![i]}
                        onChange={(e) => {
                          const v = Number(e.target.value.replace(",", "."));
                          if (Number.isFinite(v) && v >= 0) setGot!(got!.map((g, k) => (k === i ? v : g)));
                        }}
                        className="h-10 w-16 rounded-lg border border-slate-300 bg-white text-center tabular-nums dark:border-slate-700 dark:bg-slate-900"
                      />
                      <button
                        type="button"
                        aria-label={`Un collo in più: ${l.name}`}
                        className="h-10 w-10 rounded-lg border border-slate-300 text-lg dark:border-slate-700"
                        onClick={() => setGot!(got!.map((g, k) => (k === i ? g + 1 : g)))}
                      >
                        +
                      </button>
                    </div>
                  </td>
                )}
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

function Register({ o, onDone, onCancel }: { o: Order; onDone: (text: string) => void; onCancel: () => void }) {
  const { post } = useStore();
  const [key] = useState(() => (typeof crypto !== "undefined" && "randomUUID" in crypto ? crypto.randomUUID() : `${Date.now()}-${Math.random()}`));
  const [result, setResult] = useState<Result | null>(null);
  const [got, setGot] = useState(() => o.lines.map((l) => l.boxes));
  const [ddt, setDdt] = useState("");
  const [reason, setReason] = useState("");
  const [note, setNote] = useState("");
  const [confirm, setConfirm] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const short = got.filter((g, i) => g < o.lines[i].boxes).length;
  const over = got.filter((g, i) => g > o.lines[i].boxes).length;
  const problem =
    result === "refused" && !reason
      ? "Scelga il motivo del rifiuto"
      : result === "refused" && reason === "other" && !note.trim()
        ? "Scriva il motivo del rifiuto"
        : result === "partial" && !short && !over && !note.trim()
          ? "Indichi i colli arrivati riga per riga, o scriva cosa manca"
          : null;

  const summary =
    result === "full"
      ? `Arrivato tutto: ${num(o.boxes)} colli di ${o.supplier}.`
      : result === "refused"
        ? `Respinto: ${REASON_TEXT[reason] ?? ""}. L'ufficio acquisti lo vedrà e chiederà una nuova consegna.`
        : `Arrivato in parte: ${short} ${short === 1 ? "articolo" : "articoli"} con meno colli${over ? `, ${over} con più colli` : ""}. L'ufficio acquisti lo vedrà.`;

  async function send() {
    setBusy(true);
    setError(null);
    const lines = result === "partial" ? got.map((g, i) => ({ i, got: g })).filter((x) => x.got !== o.lines[x.i].boxes) : [];
    const r = await post<{ result: Result }>(`arrivals/${o.id}`, {
      key,
      result,
      ddt: ddt.trim() || undefined,
      reason: result === "refused" ? reason : undefined,
      note: note.trim() || undefined,
      lines,
    });
    setBusy(false);
    if (!r.ok) {
      setConfirm(false);
      return setError(r.status === 0 ? "Connessione non riuscita: riprovi, non verrà registrato due volte." : errorText(r));
    }
    onDone(`${o.supplier}: ${RESULT_TEXT[r.data.result].toLowerCase()}, registrato.`);
  }

  const choice = (r: Result, label: string, hint: string) => (
    <button
      type="button"
      aria-pressed={result === r}
      onClick={() => (setResult(r), setConfirm(false), setError(null))}
      className={`flex min-h-16 flex-1 flex-col items-start justify-center rounded-xl border px-4 py-2 text-left transition-colors ${
        result === r
          ? r === "refused"
            ? "border-red-600 bg-red-50 ring-2 ring-red-600/20 dark:bg-red-950/40"
            : "border-blue-700 bg-blue-50 ring-2 ring-blue-700/20 dark:bg-blue-950/40"
          : "border-slate-300 bg-white hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-900 dark:hover:bg-slate-800"
      }`}
    >
      <span className="font-semibold">{label}</span>
      <span className="text-sm text-slate-500">{hint}</span>
    </button>
  );

  return (
    <div className="mt-4 border-t border-slate-200 pt-4 dark:border-slate-800">
      <div className="flex flex-col gap-2 sm:flex-row">
        {choice("full", "Arrivato tutto", "Colli come da ordine")}
        {choice("partial", "Manca qualcosa", "Conto i colli per articolo")}
        {choice("refused", "Respinto", "Non ho preso la merce")}
      </div>

      {result === "partial" && (
        <div className="mt-4">
          <Lines o={o} got={got} setGot={setGot} />
        </div>
      )}

      {result && (
        <div className="mt-4 grid gap-4 sm:grid-cols-2">
          {result === "refused" ? (
            <Field label="Motivo">
              {(id) => (
                <select id={id} value={reason} onChange={(e) => setReason(e.target.value)} className={inputClass}>
                  <option value="">Scelga…</option>
                  {Object.entries(REASON_TEXT).map(([k, v]) => (
                    <option key={k} value={k}>
                      {v}
                    </option>
                  ))}
                </select>
              )}
            </Field>
          ) : (
            <Field label="Numero DDT" hint="facoltativo">
              {(id) => <input id={id} value={ddt} maxLength={60} onChange={(e) => setDdt(e.target.value)} className={inputClass} />}
            </Field>
          )}
          <Field label="Nota" hint={result === "refused" && reason === "other" ? "obbligatoria" : "facoltativa"}>
            {(id) => <input id={id} value={note} maxLength={500} onChange={(e) => setNote(e.target.value)} className={inputClass} />}
          </Field>
        </div>
      )}

      {error && (
        <div className="mt-4">
          <ErrorNote>{error}</ErrorNote>
        </div>
      )}

      {confirm && result ? (
        <div role="status" className="mt-4 rounded-xl border border-blue-200 bg-blue-50 px-4 py-3 text-blue-950 dark:border-blue-900 dark:bg-blue-950/50 dark:text-blue-100">
          <p className="font-medium">{summary}</p>
          <p className="mt-1 text-sm">Dopo la conferma non si modifica: per correggere si registra di nuovo.</p>
          <div className="mt-3 flex flex-wrap gap-2">
            <Button variant="secondary" onClick={() => setConfirm(false)} disabled={busy}>
              Indietro
            </Button>
            <Button variant={result === "refused" ? "danger" : "primary"} onClick={send} disabled={busy}>
              {busy ? "Registrazione…" : "Conferma"}
            </Button>
          </div>
        </div>
      ) : (
        <div className="mt-4 flex flex-wrap items-center gap-2">
          <Button variant="secondary" onClick={onCancel}>
            Annulla
          </Button>
          <Button onClick={() => setConfirm(true)} disabled={!result || !!problem}>
            Continua
          </Button>
          {result && problem && <span className="text-sm text-slate-500">{problem}</span>}
        </div>
      )}
    </div>
  );
}

function OrderCard({ o, canRegister, onDone }: { o: Order; canRegister: boolean; onDone: (text: string) => void }) {
  const [mode, setMode] = useState<"closed" | "lines" | "register">("closed");
  const items = o.lines.length;
  return (
    <Card>
      <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center gap-2">
            <h2 className="text-lg font-semibold">{o.supplier}</h2>
            <StatusChip o={o} />
          </div>
          <p className="mt-1 text-sm text-slate-500">
            Ordinato il {day(o.orderedOn)} · previsto {day(o.expected)} · {items} {items === 1 ? "articolo" : "articoli"} · {num(o.boxes)} colli
            {o.amount != null ? ` · ${euro(o.amount)}` : ""}
          </p>
          {o.receipts.map((r) => (
            <p key={r.id} className="mt-1 text-sm">
              {receiptText(r)}
            </p>
          ))}
        </div>
        {mode !== "register" && (
          <div className="flex shrink-0 flex-wrap gap-2">
            <Button variant="secondary" className="min-h-11 px-4" onClick={() => setMode(mode === "lines" ? "closed" : "lines")} aria-expanded={mode === "lines"}>
              {mode === "lines" ? "Nascondi articoli" : "Vedi articoli"}
            </Button>
            {canRegister && o.isOpen && (
              <Button className="min-h-11 px-4" onClick={() => setMode("register")}>
                Registra arrivo
              </Button>
            )}
          </div>
        )}
      </div>
      {mode === "lines" && (
        <div className="mt-4 border-t border-slate-200 dark:border-slate-800">
          <Lines o={o} />
        </div>
      )}
      {mode === "register" && <Register o={o} onCancel={() => setMode("closed")} onDone={(t) => (setMode("closed"), onDone(t))} />}
    </Card>
  );
}

export function ArrivalsView() {
  const { me, store, get } = useStore();
  const { data, error, reload } = useLoad<{ today: string; open: Order[]; recent: Order[] }>(useCallback(() => get("arrivals"), [get]));
  const [notice, setNotice] = useState<string | null>(null);
  if (!data) return <Loading error={error} />;
  const canRegister = me.user.role !== "buyer";
  const done = (t: string) => {
    setNotice(t);
    reload();
  };
  const recent = data.recent.filter((o) => !o.isOpen);

  return (
    <>
      <PageTitle title="Arrivi" sub={`Ordini in arrivo per ${store.name} e consegne degli ultimi 14 giorni`} />
      {notice && (
        <div role="status" className="mb-4 rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-emerald-900 dark:border-emerald-900 dark:bg-emerald-950/50 dark:text-emerald-100">
          {notice}
        </div>
      )}
      {data.open.length === 0 ? (
        <Card>Nessun ordine in arrivo.</Card>
      ) : (
        <div className="flex flex-col gap-3">
          {data.open.map((o) => (
            <OrderCard key={o.id} o={o} canRegister={canRegister} onDone={done} />
          ))}
        </div>
      )}
      {recent.length > 0 && (
        <>
          <h2 className="mb-3 mt-8 text-base font-semibold">Arrivati</h2>
          <div className="flex flex-col gap-3">
            {recent.map((o) => (
              <OrderCard key={o.id} o={o} canRegister={false} onDone={done} />
            ))}
          </div>
        </>
      )}
    </>
  );
}
