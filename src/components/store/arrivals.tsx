"use client";

import { useCallback, useState } from "react";
import { ARRIVAL_TABS, findInOrder, groupArrivals, lineMatches, type ArrivalTab } from "@/lib/store/arrivals-find";
import { Button, ErrorNote, Field, inputClass } from "../ui";
import { errorText } from "../admin/api";
import { BookingCalendar, HALF_TEXT, longDay, type CalDay } from "./calendar";
import { Combobox, Counter, Dialog, Section } from "./dialog";
import { OrderBoard, Steps } from "./order-board";
import { Card, dateTime, Loading, PageTitle, useLoad, useStore } from "./store-app";
import { Thumb } from "./thumb";

/**
 * «Arrivi»: the orders on their way to the store (published by the purchasing program) and the delivery
 * registration: everything arrived / something missing (counted line by line) / refused (with a reason).
 * A registration cannot be changed; a correction is registered again. The office (buyer) only reads.
 *
 * Phase 2: «Prenota scarico» (calendar, two months: the supplier phones, the store picks day and half day),
 * «Aggiungi ordine» for a delivery the program does not know, and the registration takes the photo of the
 * delivery note (bolla), pallets / boxes, the amount (optional) and who received the goods (names kept). It
 * replaces the paper «registro arrivi».
 *
 * Finding things (2026-12-15): a search box (supplier, order number, article name, barcode) and filters with counts
 * (In arrivo · Da prenotare · Prenotati · In ritardo · Arrivati); every article has its photo, and a long article
 * list has its own search box.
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
  docType: string | null;
  pallets: number | null;
  colli: number | null;
  amount: number | null;
  hasPhoto: boolean;
}
export interface Booked {
  id: number;
  code: string;
  status: string;
  date: string;
  slot: "am" | "pm" | "day" | null;
  time: string;
  endTime: string;
  pallets?: number;
  parcels?: number;
}
export interface Order {
  id: number;
  /** the store the order is for (at SAN FILIPPO also BMS: same dock) */
  entityCode: number;
  store: string;
  supplier: string;
  orderedOn: string;
  expected: string | null;
  status: string;
  isOpen: boolean;
  late: boolean;
  amount: number | null;
  boxes: number;
  note: string | null;
  orderNo: string | null;
  manual: boolean;
  booking: Booked | null;
  lines: Line[];
  receipts: Receipt[];
}
export interface View {
  today: string;
  dock: { code: number; name: string }[];
  receivers: string[];
  suppliers: string[];
  open: Order[];
  recent: Order[];
}
type Result = "full" | "partial" | "refused";

export const REASON_TEXT: Record<string, string> = {
  damaged: "Imballo danneggiato",
  wrong_goods: "Merce sbagliata",
  wrong_qty: "Quantità sbagliata",
  no_ddt: "Senza documento di trasporto (DDT)",
  other: "Altro motivo",
};
const RESULT_TEXT: Record<Result, string> = {
  full: "Arrivato tutto",
  partial: "Arrivato in parte",
  refused: "Respinto",
};

const day = (ymd: string | null) => (ymd ? `${ymd.slice(8, 10)}/${ymd.slice(5, 7)}` : "—");
const euro = (n: number | null) =>
  n == null
    ? null
    : new Intl.NumberFormat("it-IT", {
        style: "currency",
        currency: "EUR",
      }).format(n);
const num = (n: number) => new Intl.NumberFormat("it-IT", { maximumFractionDigits: 2 }).format(n);

function StatusChip({ o }: { o: Order }) {
  const last = o.receipts[0]?.result;
  const [text, cls] = !o.isOpen
    ? last === "partial"
      ? ["Arrivato in parte", "bg-amber-100 text-amber-900 dark:bg-amber-950 dark:text-amber-200"]
      : last
        ? ["Arrivato", "bg-emerald-100 text-emerald-900 dark:bg-emerald-950 dark:text-emerald-200"]
        : ["Chiuso", "bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-200"]
    : o.status === "stuck"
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
    r.reason ? (REASON_TEXT[r.reason] ?? r.reason) : null,
    r.ddt || r.docType ? `${r.docType === "fattura" ? "Fattura" : "DDT"} ${r.ddt ?? ""}`.trim() : null,
    r.pallets ? `${r.pallets} ${r.pallets === 1 ? "bancale" : "bancali"}` : null,
    r.colli ? `${r.colli} colli` : null,
    r.amount != null ? euro(r.amount) : null,
    r.note,
  ]
    .filter(Boolean)
    .join(" · ");
}

/** Over this many articles the list gets its own search box. */
const LINES_FIND = 8;

function Lines({ o, got, setGot, initialQ = "" }: { o: Order; got?: number[]; setGot?: (g: number[]) => void; initialQ?: string }) {
  const edit = !!got && !!setGot;
  const [q, setQ] = useState(initialQ);
  const [onlyDiff, setOnlyDiff] = useState(false);
  const many = o.lines.length > LINES_FIND;
  const diff = edit ? o.lines.filter((l, i) => got![i] !== l.boxes).length : 0;
  const rows = o.lines.flatMap((l, i) => ((!q.trim() || lineMatches(l, q)) && (!onlyDiff || got![i] !== l.boxes) ? [i] : []));
  return (
    <div>
      {(many || edit) && (
        <div className="flex flex-wrap items-center gap-2 pt-3">
          {many && (
            <input type="search" value={q} onChange={(e) => setQ(e.target.value)} placeholder="Cerca articolo o codice a barre" aria-label={`Cerca negli articoli di ${o.supplier}`} className={`${inputClass} max-w-xs`} />
          )}
          {edit && (
            <button
              type="button"
              aria-pressed={onlyDiff}
              onClick={() => setOnlyDiff(!onlyDiff)}
              className={`min-h-11 rounded-full border px-4 text-sm font-medium ${onlyDiff ? "border-blue-700 bg-blue-700 text-white" : "border-slate-300 bg-white hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-900"}`}
            >
              Solo con differenze
              <span className={`ml-2 rounded-full px-1.5 text-xs tabular-nums ${onlyDiff ? "bg-white/20" : "bg-slate-100 dark:bg-slate-800"}`}>{diff}</span>
            </button>
          )}
          <span className="text-sm tabular-nums text-slate-500">
            {rows.length} / {o.lines.length}
          </span>
        </div>
      )}
      {/* a long order scrolls inside its own box (header stays visible) instead of making the page endless */}
      <div className={`-mx-5 overflow-x-auto ${many ? "max-h-[60vh] overflow-y-auto" : ""}`}>
        <table className="w-full min-w-[34rem] text-sm">
          <thead className="sticky top-0 z-[1] bg-white text-left text-xs uppercase tracking-wide text-slate-500 dark:bg-slate-900">
            <tr className="border-b border-slate-200 dark:border-slate-800">
              <th className="px-5 py-2 font-semibold">Articolo</th>
              <th className="px-2 py-2 font-semibold">EAN</th>
              <th className={`${edit ? "px-2" : "px-5"} py-2 text-right font-semibold`}>Ordinati</th>
              {edit && <th className="px-5 py-2 text-right font-semibold">Arrivati</th>}
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
            {rows.length === 0 && (
              <tr>
                <td colSpan={edit ? 4 : 3} className="px-5 py-4 text-slate-500">
                  Nessun articolo trovato.
                </td>
              </tr>
            )}
            {rows.map((i) => {
              const l = o.lines[i];
              const short = edit && got![i] < l.boxes;
              return (
                <tr key={i} className={short ? "bg-amber-50 dark:bg-amber-950/40" : ""}>
                  <td className="px-5 py-1.5">
                    <div className="flex items-center gap-3">
                      <Thumb ean={l.ean} />
                      <div className="min-w-0">
                        <div className="font-medium">{l.name || l.code}</div>
                        {l.pack ? <div className="text-xs text-slate-500">{l.pack} pezzi per collo</div> : null}
                      </div>
                    </div>
                  </td>
                  <td className="px-2 py-2 font-mono text-xs text-slate-500">{l.ean || l.code}</td>
                  <td className={`${edit ? "px-2" : "px-5"} py-2 text-right tabular-nums`}>{num(l.boxes)}</td>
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
    </div>
  );
}

/** A photo from the phone camera / a file → JPEG base64, longest side ≤ 1600 px (a delivery note stays readable). */
async function photoJpeg(file: File): Promise<{ b64: string; url: string }> {
  const img = await new Promise<HTMLImageElement>((ok, ko) => {
    const im = new Image();
    im.onload = () => ok(im);
    im.onerror = () => ko(new Error("foto"));
    im.src = URL.createObjectURL(file);
  });
  const k = Math.min(1, 1600 / Math.max(img.naturalWidth, img.naturalHeight));
  const c = document.createElement("canvas");
  c.width = Math.round(img.naturalWidth * k);
  c.height = Math.round(img.naturalHeight * k);
  c.getContext("2d")!.drawImage(img, 0, 0, c.width, c.height);
  URL.revokeObjectURL(img.src);
  for (const q of [0.8, 0.65, 0.5]) {
    const url = c.toDataURL("image/jpeg", q);
    const b64 = url.slice(url.indexOf(",") + 1);
    if (b64.length * 0.75 < 1_400_000 || q === 0.5) return { b64, url };
  }
  throw new Error("foto");
}

const newKey = () => (typeof crypto !== "undefined" && "randomUUID" in crypto ? crypto.randomUUID() : `${Date.now()}-${Math.random()}`);

function Register({ o, receivers, onDone, onCancel }: { o: Order; receivers: string[]; onDone: (text: string) => void; onCancel: () => void }) {
  const { post } = useStore();
  const [key] = useState(newKey);
  const [result, setResult] = useState<Result | null>(null);
  const [got, setGot] = useState(() => o.lines.map((l) => l.boxes));
  const [photo, setPhoto] = useState<{ b64: string; url: string } | null>(null);
  const [docType, setDocType] = useState<"ddt" | "fattura">("ddt");
  const [ddt, setDdt] = useState("");
  const [pallets, setPallets] = useState(0);
  const [colli, setColli] = useState(0);
  const [amount, setAmount] = useState("");
  const [receiver, setReceiver] = useState("");
  const [reason, setReason] = useState("");
  const [note, setNote] = useState("");
  const [confirm, setConfirm] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const short = got.filter((g, i) => g < o.lines[i].boxes).length;
  const over = got.filter((g, i) => g > o.lines[i].boxes).length;
  const refused = result === "refused";
  const amt = amount.trim() ? Number(amount.replace(/\./g, "").replace(",", ".")) : null;
  const problem = !result
    ? null
    : !refused && !photo
      ? "Fai la foto della bolla"
      : !(refused && reason === "no_ddt") && !ddt.trim()
        ? "Scrivi il numero della bolla"
        : amt != null && !(Number.isFinite(amt) && amt >= 0)
          ? "Controlla l'importo"
          : receiver.trim().length < 2
            ? "Scegli chi ha ricevuto la merce"
            : refused && !reason
              ? "Scegli il motivo del rifiuto"
              : refused && reason === "other" && !note.trim()
                ? "Scrivi il motivo del rifiuto"
                : result === "partial" && o.lines.length > 0 && !short && !over && !note.trim()
                  ? "Indica i colli arrivati riga per riga, o scrivi cosa manca"
                  : result === "partial" && o.lines.length === 0 && !note.trim()
                    ? "Scrivi nella nota cosa manca"
                    : null;

  const what = [pallets ? `${pallets} ${pallets === 1 ? "bancale" : "bancali"}` : null, colli ? `${colli} colli` : null].filter(Boolean).join(" e ");
  const summary =
    result === "full"
      ? `Arrivato tutto: ${what} di ${o.supplier}, ricevuto da ${receiver.trim()}.`
      : refused
        ? `Respinto: ${REASON_TEXT[reason] ?? ""}. L'ufficio acquisti lo vedrà e chiederà una nuova consegna.`
        : `Arrivato in parte: ${what}${short ? `, ${short} ${short === 1 ? "articolo" : "articoli"} con meno colli` : ""}${over ? `, ${over} con più colli` : ""}. L'ufficio acquisti lo vedrà.`;

  async function send() {
    setBusy(true);
    setError(null);
    const lines = result === "partial" ? got.map((g, i) => ({ i, got: g })).filter((x) => x.got !== o.lines[x.i].boxes) : [];
    const r = await post<{ result: Result }>(`arrivals/${o.id}`, {
      key,
      result,
      receiver: receiver.trim(),
      photo: photo?.b64,
      docType,
      ddt: ddt.trim() || undefined,
      pallets,
      colli,
      amount: amt ?? undefined,
      reason: refused ? reason : undefined,
      note: note.trim() || undefined,
      lines,
    });
    setBusy(false);
    if (!r.ok) {
      setConfirm(false);
      return setError(r.status === 0 ? "Connessione non riuscita: riprova, non verrà registrato due volte." : errorText(r));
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
  const footer =
    confirm && result ? (
      <div role="status" className="flex w-full flex-wrap items-center gap-3">
        <div className="min-w-0 flex-1 text-sm">
          <p className="font-semibold">{summary}</p>
          <p className="text-slate-500">Dopo la conferma non si modifica: per correggere si registra di nuovo.</p>
        </div>
        <Button variant="secondary" onClick={() => setConfirm(false)} disabled={busy}>
          Indietro
        </Button>
        <Button variant={refused ? "danger" : "primary"} onClick={send} disabled={busy}>
          {busy ? "Registrazione…" : "Conferma"}
        </Button>
      </div>
    ) : (
      <>
        {result && problem && <span className="mr-auto text-sm text-slate-500">{problem}</span>}
        <Button variant="secondary" onClick={onCancel}>
          Annulla
        </Button>
        <Button onClick={() => setConfirm(true)} disabled={!result || !!problem}>
          Continua
        </Button>
      </>
    );

  return (
    <Dialog
      size="lg"
      title={`Registra arrivo · ${o.supplier}`}
      sub={[o.orderNo ? `Ordine ${o.orderNo}` : null, o.boxes ? `${num(o.boxes)} colli ordinati` : null, o.booking ? `prenotato ${bookingText(o.booking)}` : null].filter(Boolean).join(" · ")}
      onClose={onCancel}
      footer={footer}
    >
      <Section label="1 · Com'è arrivato">
        <div className="flex flex-col gap-2 sm:flex-row">
          {choice("full", "Arrivato tutto", "Colli come da ordine")}
          {choice("partial", "Manca qualcosa", o.lines.length ? "Conto i colli per articolo" : "Scrivo cosa manca")}
          {choice("refused", "Respinto", "Non ho preso la merce")}
        </div>
      </Section>

      {result === "partial" && o.lines.length > 0 && (
        <div className="mt-4">
          <Lines o={o} got={got} setGot={setGot} />
        </div>
      )}

      {result && (
        <div className="mt-6 grid gap-6 md:grid-cols-[minmax(0,1fr)_minmax(0,1fr)]">
          {/* Bolla: photo + kind + number */}
          <Section label={<>2 · Bolla {refused ? <span className="font-normal">· facoltativa</span> : null}</>}>
            <label
              className={`relative flex min-h-48 cursor-pointer flex-col items-center justify-center overflow-hidden rounded-xl border-2 border-dashed text-center transition-colors ${
                photo ? "border-emerald-500 bg-emerald-50/40" : "border-slate-300 bg-slate-50 hover:border-blue-700 dark:border-slate-700 dark:bg-slate-900"
              }`}
            >
              {photo ? (
                // eslint-disable-next-line @next/next/no-img-element -- a local preview (data URL), not a page image
                <img src={photo.url} alt="Foto della bolla" className="max-h-64 w-full object-contain" />
              ) : (
                <>
                  <span className="flex h-12 w-12 items-center justify-center rounded-full bg-emerald-100 text-emerald-700 dark:bg-emerald-950 dark:text-emerald-300">
                    <svg viewBox="0 0 24 24" className="h-6 w-6" fill="none" stroke="currentColor" strokeWidth={2} aria-hidden>
                      <path d="M4 8h3l2-3h6l2 3h3v11H4z" />
                      <circle cx="12" cy="13" r="3.5" />
                    </svg>
                  </span>
                  <span className="mt-2 font-semibold">Foto o scansione della bolla</span>
                  <span className="text-sm text-slate-500">Clicca per scegliere il file</span>
                </>
              )}
              <input
                type="file"
                accept="image/*"
                capture="environment"
                className="sr-only"
                onChange={async (e) => {
                  const f = e.target.files?.[0];
                  if (!f) return;
                  try {
                    setPhoto(await photoJpeg(f));
                  } catch {
                    setError("Questa immagine non si apre: rifai la foto.");
                  }
                }}
              />
              {photo && <span className="absolute bottom-2 right-2 rounded-full bg-white/90 px-3 py-1 text-xs font-semibold shadow dark:bg-slate-900/90">Cambia</span>}
            </label>
            <div className="mt-3 flex gap-2">
              <div className="inline-flex shrink-0 rounded-xl bg-slate-100 p-1 dark:bg-slate-800">
                {(["ddt", "fattura"] as const).map((k) => (
                  <button
                    key={k}
                    type="button"
                    aria-pressed={docType === k}
                    onClick={() => setDocType(k)}
                    className={`min-h-10 rounded-lg px-3 text-sm font-semibold ${docType === k ? "bg-white shadow-sm dark:bg-slate-900" : "text-slate-500"}`}
                  >
                    {k === "ddt" ? "DDT" : "Fattura"}
                  </button>
                ))}
              </div>
              <input aria-label="Numero documento" placeholder="Numero (obbligatorio)" value={ddt} maxLength={60} onChange={(e) => setDdt(e.target.value)} className={`${inputClass} min-w-0 flex-1`} />
            </div>
          </Section>

          {/* What came + who received */}
          <Section label="3 · Merce e firma">
            <div className="flex flex-col gap-3">
              {!refused && (
                <>
                  <div className="flex gap-3">
                    <Counter label="Colli" value={colli} onChange={setColli} max={5000} />
                    <Counter label="Bancali" value={pallets} onChange={setPallets} max={60} />
                  </div>
                  <Field label="Importo" hint="facoltativo">
                    {(id) => (
                      <div className="relative">
                        <span className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-slate-500">€</span>
                        <input id={id} inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} className={`${inputClass} pl-7`} />
                      </div>
                    )}
                  </Field>
                </>
              )}
              <div>
                <div className="mb-1 text-sm font-medium">Ricevuto da</div>
                {/* a drop-down list of the store's names (2026-12-26: «RONA» → RONALDO) */}
                <Combobox
                  label="Ricevuto da"
                  value={receiver}
                  onChange={setReceiver}
                  options={receivers.map((n) => ({ value: n }))}
                  placeholder="Nome di chi ha ricevuto"
                  showEmpty
                  addLabel={(t) => `Usa «${t}»`}
                  icon={
                    <svg viewBox="0 0 24 24" className="h-5 w-5" fill="none" stroke="currentColor" strokeWidth={2} aria-hidden>
                      <circle cx="12" cy="8" r="3.6" />
                      <path d="M5 20c1.2-3.6 4-5 7-5s5.8 1.4 7 5" strokeLinecap="round" />
                    </svg>
                  }
                />
              </div>
              {refused && (
                <Field label="Motivo">
                  {(id) => (
                    <select id={id} value={reason} onChange={(e) => setReason(e.target.value)} className={inputClass}>
                      <option value="">Scegli…</option>
                      {Object.entries(REASON_TEXT).map(([k, v]) => (
                        <option key={k} value={k}>
                          {v}
                        </option>
                      ))}
                    </select>
                  )}
                </Field>
              )}
              <Field label="Nota" hint={(refused && reason === "other") || (result === "partial" && !o.lines.length) ? "obbligatoria" : "facoltativa"}>
                {(id) => <input id={id} value={note} maxLength={500} onChange={(e) => setNote(e.target.value)} className={inputClass} />}
              </Field>
            </div>
          </Section>
        </div>
      )}

      {error && (
        <div className="mt-4">
          <ErrorNote>{error}</ErrorNote>
        </div>
      )}
    </Dialog>
  );
}

/** «giovedì 3 dicembre» (older half-day bookings: «· Mattina 09:00–13:00») */
export function bookingText(b: Booked) {
  if (b.slot === "am" || b.slot === "pm") return `${longDay(b.date)} · ${HALF_TEXT[b.slot]} ${b.time}–${b.endTime}`;
  return b.slot === "day" ? longDay(b.date) : `${longDay(b.date)} · ${b.time}`;
}

/**
 * «Prenota scarico» in a window in the middle of the screen (2026-12-26): the days with the places left (one click =
 * the day; no morning / afternoon any more), colli and bancali starting at 0, «Annulla prenotazione» when booked.
 */
function BookPanel({ o, onDone, onCancel }: { o: Order; onDone: (text: string) => void; onCancel: () => void }) {
  const { get, post, del } = useStore();
  const { data, error: loadError } = useLoad<{ today: string; days: CalDay[] }>(useCallback(() => get("arrivals/calendar"), [get]));
  const [pick, setPick] = useState<string | null>(null);
  const [pallets, setPallets] = useState(o.booking?.pallets ?? 0);
  const [colli, setColli] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [asking, setAsking] = useState(false);

  async function book() {
    if (!pick) return;
    setBusy(true);
    setError(null);
    const r = await post<{ moved: boolean }>(`arrivals/${o.id}/booking`, {
      date: pick,
      slot: "day",
      pallets,
      colli,
    });
    setBusy(false);
    if (!r.ok) return setError(errorText(r));
    onDone(`${o.supplier}: scarico ${r.data.moved ? "spostato a" : "prenotato per"} ${longDay(pick)}.`);
  }
  async function cancel() {
    setBusy(true);
    const r = await del<{ removed?: boolean }>(`arrivals/${o.id}/booking`);
    setBusy(false);
    if (!r.ok) return (setAsking(false), setError(errorText(r)));
    onDone(`${o.supplier}: prenotazione annullata${r.data.removed ? " e ordine tolto dall'elenco" : ""}.`);
  }

  const footer = asking ? (
    <div className="flex w-full flex-wrap items-center gap-3">
      <p className="min-w-0 flex-1 text-sm">
        <b>Annullare la prenotazione di {longDay(o.booking!.date)}?</b>
        <span className="block text-slate-500">{bookingOnly(o) ? "Il posto torna libero e l'ordine, aggiunto solo per prenotare, sparisce dall'elenco." : "Il posto torna libero; l'ordine resta in elenco."}</span>
      </p>
      <Button variant="secondary" onClick={() => setAsking(false)} disabled={busy}>
        Indietro
      </Button>
      <Button variant="danger" onClick={cancel} disabled={busy}>
        {busy ? "Annullamento…" : "Annulla prenotazione"}
      </Button>
    </div>
  ) : (
    <>
      {o.booking && (
        <button type="button" onClick={() => setAsking(true)} disabled={busy} className="mr-auto min-h-11 rounded-xl px-3 text-sm font-semibold text-red-700 hover:bg-red-50 dark:text-red-400 dark:hover:bg-red-950/40">
          Annulla prenotazione
        </button>
      )}
      <Button variant="secondary" onClick={onCancel} disabled={busy}>
        Chiudi
      </Button>
      <Button onClick={book} disabled={!pick || busy || pick === o.booking?.date}>
        {busy ? "Prenotazione…" : pick ? `${o.booking ? "Sposta a" : "Prenota"} ${longDay(pick)}` : o.booking ? "Scegli il nuovo giorno" : "Scegli il giorno"}
      </Button>
    </>
  );

  return (
    <Dialog
      size="lg"
      title={`${o.booking ? "Sposta scarico" : "Prenota scarico"} · ${o.supplier}`}
      sub={[o.orderNo ? `Ordine ${o.orderNo}` : null, o.store && o.entityCode >= 0 ? o.store : null, o.boxes ? `${num(o.boxes)} colli ordinati` : null, o.expected ? `previsto ${day(o.expected)}` : null]
        .filter(Boolean)
        .join(" · ")}
      onClose={onCancel}
      footer={footer}
    >
      <div className="grid gap-6 md:grid-cols-[minmax(0,1fr)_260px]">
        <Section label="Giorno" right="5 posti al giorno">
          {!data ? <Loading error={loadError} /> : <BookingCalendar days={data.days} today={data.today} value={pick} current={o.booking?.date} onChange={setPick} />}
        </Section>
        <div className="flex flex-col gap-6">
          {o.booking && (
            <Section label="Prenotato ora">
              <div className="rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-3 dark:border-emerald-900 dark:bg-emerald-950/40">
                <div className="font-semibold text-emerald-900 first-letter:uppercase dark:text-emerald-100">{bookingText(o.booking)}</div>
                <div className="mt-0.5 font-mono text-sm tracking-wider text-emerald-800 dark:text-emerald-300">{o.booking.code}</div>
              </div>
            </Section>
          )}
          <Section label="Se il fornitore lo dice">
            <div className="flex flex-col gap-3">
              <Counter label="Colli" value={colli} onChange={setColli} max={999} />
              <Counter label="Bancali" value={pallets} onChange={setPallets} max={33} />
            </div>
          </Section>
        </div>
      </div>
      {error && (
        <div className="mt-4">
          <ErrorNote>{error}</ErrorNote>
        </div>
      )}
    </Dialog>
  );
}

/** Added by the store with only the supplier's name: cancelling its booking takes it off the list (same rule as the server). */
const bookingOnly = (o: Order) =>
  o.manual && !o.orderNo && o.amount == null && !o.boxes && !o.receipts.length && (!o.note || ["Prenotato dal calendario", "Prenotato al telefono"].includes(o.note));

/** «Annulla ordine» for an order the store added itself: asks first, then it leaves the list. */
function CancelOrder({ o, onDone, onCancel }: { o: Order; onDone: (text: string) => void; onCancel: () => void }) {
  const { del } = useStore();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  async function cancel() {
    setBusy(true);
    setError(null);
    const r = await del(`arrivals/${o.id}`);
    setBusy(false);
    if (!r.ok) return setError(errorText(r));
    onDone(`${o.supplier}: ordine annullato.`);
  }
  return (
    <Dialog
      title="Annullare l'ordine?"
      sub={[o.supplier, o.orderNo ? `ordine ${o.orderNo}` : null, `aggiunto il ${day(o.orderedOn)}`].filter(Boolean).join(" · ")}
      onClose={onCancel}
      footer={
        <>
          <Button variant="secondary" onClick={onCancel} disabled={busy}>
            Indietro
          </Button>
          <Button variant="danger" onClick={cancel} disabled={busy}>
            {busy ? "Annullamento…" : "Annulla ordine"}
          </Button>
        </>
      }
    >
      <p className="text-sm">L&apos;ordine sparisce dall&apos;elenco{o.booking ? " e lo scarico prenotato viene annullato" : ""}. Il fornitore non riceve nessun avviso.</p>
      {error && (
        <div className="mt-4">
          <ErrorNote>{error}</ErrorNote>
        </div>
      )}
    </Dialog>
  );
}

function BookingLine({ o }: { o: Order }) {
  if (!o.isOpen) return null;
  if (!o.booking)
    return (
      <p className="mt-2 inline-flex items-center gap-2 rounded-lg bg-amber-50 px-3 py-1.5 text-sm text-amber-900 dark:bg-amber-950/50 dark:text-amber-200">
        <span aria-hidden>●</span> Scarico da prenotare
      </p>
    );
  return (
    <p className="mt-2 inline-flex items-center gap-2 rounded-lg bg-emerald-50 px-3 py-1.5 text-sm font-medium text-emerald-900 dark:bg-emerald-950/50 dark:text-emerald-200">
      <svg viewBox="0 0 24 24" className="h-4 w-4" fill="none" stroke="currentColor" strokeWidth={2} aria-hidden>
        <rect x="3" y="5" width="18" height="16" rx="2" />
        <path d="M3 10h18M8 3v4M16 3v4" />
      </svg>
      <span className="first-letter:uppercase">{bookingText(o.booking)}</span>
    </p>
  );
}

export function OrderCard({
  o,
  q = "",
  canRegister,
  receivers,
  onDone,
  inPanel = false,
}: {
  o: Order;
  q?: string;
  canRegister: boolean;
  receivers: string[];
  onDone: (text: string) => void;
  /** in the board's / calendar's detail: the supplier is already the panel's title */
  inPanel?: boolean;
}) {
  const { store } = useStore();
  // "hidden" = closed by hand (stays closed even when the search found its articles)
  const [mode, setMode] = useState<"closed" | "hidden" | "lines" | "register" | "book" | "cancel">("closed");
  const items = o.lines.length;
  const found = q.trim() ? findInOrder(o, q) : null;
  // found only by its articles: the article list opens by itself, showing those articles
  const byLines = !!found && !found.order && found.lines.length > 0;
  const showLines = mode === "lines" || (mode === "closed" && byLines);
  return (
    <Card>
      <div className={`flex flex-col gap-3 ${inPanel ? "" : "sm:flex-row sm:items-start sm:justify-between"}`}>
        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center gap-2">
            {!inPanel && <h2 className="text-lg font-semibold">{o.supplier}</h2>}
            <StatusChip o={o} />
            {o.manual && <span className="rounded-full bg-violet-100 px-2.5 py-0.5 text-xs font-semibold text-violet-900 dark:bg-violet-950 dark:text-violet-200">Aggiunto dal negozio</span>}
            {byLines && (
              <span className="rounded-full bg-blue-100 px-2.5 py-0.5 text-xs font-semibold text-blue-900 dark:bg-blue-950 dark:text-blue-200">
                {found!.lines.length} {found!.lines.length === 1 ? "articolo trovato" : "articoli trovati"}
              </span>
            )}
          </div>
          <p className="mt-1 text-sm text-slate-500">
            {o.manual ? `Aggiunto il ${day(o.orderedOn)}` : `Ordinato il ${day(o.orderedOn)} · previsto ${day(o.expected)}`}
            {o.orderNo ? ` · ordine ${o.orderNo}` : ""}
            {items ? ` · ${items} ${items === 1 ? "articolo" : "articoli"}` : ""}
            {o.boxes ? ` · ${num(o.boxes)} colli` : ""}
            {o.amount != null ? ` · ${euro(o.amount)}` : ""}
          </p>
          {o.note && <p className="mt-1 text-sm text-slate-500">{o.note}</p>}
          <BookingLine o={o} />
          {o.receipts.map((r) => (
            <p key={r.id} className="mt-1 text-sm">
              {receiptText(r)}
              {r.hasPhoto && (
                <>
                  {" · "}
                  <a href={`/api/store/receipts/${r.id}/photo?store=${store.code}`} target="_blank" rel="noreferrer" className="text-blue-700 underline dark:text-blue-400">
                    foto bolla
                  </a>
                </>
              )}
            </p>
          ))}
        </div>
        {
          <div className="flex shrink-0 flex-wrap gap-2">
            {items > 0 && (
              <Button variant="secondary" className="min-h-11 px-4" onClick={() => setMode(showLines ? "hidden" : "lines")} aria-expanded={showLines}>
                {showLines ? "Nascondi articoli" : "Vedi articoli"}
              </Button>
            )}
            {canRegister && o.isOpen && (
              <Button variant="secondary" className="min-h-11 px-4" onClick={() => setMode("book")}>
                {o.booking ? "Sposta scarico" : "Prenota scarico"}
              </Button>
            )}
            {canRegister && o.isOpen && (
              <Button className="min-h-11 px-4" onClick={() => setMode("register")}>
                Registra arrivo
              </Button>
            )}
            {canRegister && o.isOpen && o.manual && !o.receipts.length && (
              <button type="button" onClick={() => setMode("cancel")} className="min-h-11 rounded-xl px-3 text-sm font-semibold text-red-700 hover:bg-red-50 dark:text-red-400 dark:hover:bg-red-950/40">
                Annulla ordine
              </button>
            )}
          </div>
        }
      </div>
      {showLines && (
        <div className="mt-4 border-t border-slate-200 dark:border-slate-800">
          <Lines key={byLines ? q : ""} o={o} initialQ={byLines ? q : ""} />
        </div>
      )}
      {mode === "book" && <BookPanel o={o} onCancel={() => setMode("closed")} onDone={(t) => (setMode("closed"), onDone(t))} />}
      {mode === "cancel" && <CancelOrder o={o} onCancel={() => setMode("closed")} onDone={(t) => (setMode("closed"), onDone(t))} />}
      {mode === "register" && <Register o={o} receivers={receivers} onCancel={() => setMode("closed")} onDone={(t) => (setMode("closed"), onDone(t))} />}
    </Card>
  );
}

function AddOrder({ suppliers, onDone, onCancel }: { suppliers: string[]; onDone: (text: string) => void; onCancel: () => void }) {
  const { post } = useStore();
  const [supplier, setSupplier] = useState("");
  const [orderNo, setOrderNo] = useState("");
  const [note, setNote] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  async function save() {
    setBusy(true);
    setError(null);
    const r = await post("arrivals/manual", {
      supplier: supplier.trim(),
      orderNo: orderNo.trim() || undefined,
      note: note.trim() || undefined,
    });
    setBusy(false);
    if (!r.ok) return setError(errorText(r));
    onDone(`${supplier.trim()}: ordine aggiunto. Ora puoi prenotare lo scarico o registrare l'arrivo.`);
  }
  return (
    <Card className="mb-4 border-blue-200 dark:border-blue-900">
      <h2 className="text-lg font-semibold">Aggiungi un ordine</h2>
      <div className="mt-3 grid gap-4 sm:grid-cols-2">
        <div className="flex flex-col gap-1">
          <span className="text-sm font-medium">Fornitore</span>
          <Combobox
            label="Fornitore"
            value={supplier}
            onChange={(v) => setSupplier(v.slice(0, 120))}
            options={suppliers.map((s) => ({ value: s }))}
            placeholder="Scrivi le prime lettere"
            addLabel={(t) => `Nuovo fornitore «${t.toUpperCase()}»`}
            autoFocus
          />
        </div>
        <Field label="Numero ordine" hint="facoltativo">
          {(id) => <input id={id} value={orderNo} maxLength={60} onChange={(e) => setOrderNo(e.target.value)} className={inputClass} />}
        </Field>
        <div className="sm:col-span-2">
          <Field label="Nota" hint="facoltativa">
            {(id) => <input id={id} value={note} maxLength={300} onChange={(e) => setNote(e.target.value)} className={inputClass} />}
          </Field>
        </div>
      </div>
      {error && (
        <div className="mt-4">
          <ErrorNote>{error}</ErrorNote>
        </div>
      )}
      <div className="mt-4 flex gap-2">
        <Button variant="secondary" onClick={onCancel} disabled={busy}>
          Annulla
        </Button>
        <Button onClick={save} disabled={busy || supplier.trim().length < 2}>
          {busy ? "Salvataggio…" : "Aggiungi"}
        </Button>
      </div>
    </Card>
  );
}

const VIEW_KEY = "negozio.ordini.vista";

export function ArrivalsView() {
  const { me, store, get } = useStore();
  const { data, error, reload } = useLoad<View>(useCallback(() => get("arrivals"), [get]));
  const [notice, setNotice] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);
  const [tab, setTab] = useState<ArrivalTab>("open");
  const [q, setQ] = useState("");
  // «Bacheca» (the board, like the program's) or «Lista» (the list with the filters): the choice is kept
  const [mode, setMode] = useState<"board" | "list">(() => {
    try {
      return localStorage.getItem(VIEW_KEY) === "list" ? "list" : "board";
    } catch {
      return "board";
    }
  });
  const [whoPicked, setWho] = useState<number | null>(null);
  const [picked, setPicked] = useState<number | null>(null);
  if (!data) return <Loading error={error} />;
  const canRegister = me.user.role !== "buyer";
  const done = (t: string) => {
    setNotice(t);
    setAdding(false);
    reload();
  };
  const chooseMode = (m: "board" | "list") => {
    setMode(m);
    try {
      localStorage.setItem(VIEW_KEY, m);
    } catch {}
  };
  const dock = data.dock ?? [];
  // the filter belongs to the dock it was chosen on: after changing store it must not hide everything (2027-01-02)
  const who = dock.some((d) => d.code === whoPicked) ? whoPicked : null;
  const mine = (o: Order) => who == null || o.entityCode === who;
  const all = groupArrivals(data.open.filter(mine), data.recent.filter(mine));
  const hit = (o: Order) => {
    const f = findInOrder(o, q);
    return f.order || f.lines.length > 0;
  };
  const groups = Object.fromEntries(ARRIVAL_TABS.map(([k]) => [k, q.trim() ? all[k].filter(hit) : all[k]])) as Record<ArrivalTab, Order[]>;
  const rows = groups[tab];
  const elsewhere = q.trim() && rows.length === 0 ? ARRIVAL_TABS.filter(([k]) => k !== tab && groups[k].length > 0) : [];
  const toBook = all.tobook.length;
  const empty: Record<ArrivalTab, string> = {
    open: "Nessun ordine in arrivo.",
    tobook: "Tutti gli ordini in arrivo hanno lo scarico prenotato.",
    booked: "Nessuno scarico prenotato.",
    late: "Nessun ordine in ritardo.",
    done: "Nessun ordine arrivato di recente.",
  };
  const boardOpen = data.open.filter((o) => mine(o) && (!q.trim() || hit(o)));
  const boardRecent = data.recent.filter((o) => mine(o) && (!q.trim() || hit(o)));
  const sel = picked == null ? null : ([...data.open, ...data.recent].find((o) => o.id === picked) ?? null);
  const arrivingToday = data.open.filter((o) => mine(o) && o.booking?.date === data.today).length;
  const seg = (on: boolean) => `min-h-9 rounded-md px-3 text-sm font-semibold ${on ? "bg-white shadow-sm dark:bg-slate-800" : "text-slate-600 dark:text-slate-400"}`;

  return (
    <>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <PageTitle
          title="Ordini fornitori"
          sub={`${store.name}${
            dock.length > 1
              ? ` · anche ${dock
                  .filter((d) => d.code !== store.code)
                  .map((d) => d.name)
                  .join(", ")} (stesso scarico)`
              : ""
          }`}
        />
        {canRegister && !adding && (
          <Button variant="secondary" className="min-h-11 px-4" onClick={() => setAdding(true)}>
            + Aggiungi ordine
          </Button>
        )}
      </div>
      {notice && (
        <div role="status" className="mb-4 rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-3 text-emerald-900 dark:border-emerald-900 dark:bg-emerald-950/50 dark:text-emerald-100">
          {notice}
        </div>
      )}
      {adding && <AddOrder suppliers={data.suppliers ?? []} onCancel={() => setAdding(false)} onDone={done} />}

      <div className="z-10 -mx-1 mb-4 md:sticky md:top-0 flex flex-col gap-3 bg-slate-50/95 px-1 py-2 backdrop-blur lg:flex-row lg:flex-wrap lg:items-center dark:bg-slate-950/95">
        <div role="tablist" aria-label="Vista" className="inline-flex self-start rounded-lg bg-slate-200 p-1 dark:bg-slate-900">
          <button role="tab" aria-selected={mode === "board"} className={seg(mode === "board")} onClick={() => chooseMode("board")}>
            Bacheca
          </button>
          <button role="tab" aria-selected={mode === "list"} className={seg(mode === "list")} onClick={() => chooseMode("list")}>
            Lista
          </button>
        </div>
        <input type="search" value={q} onChange={(e) => setQ(e.target.value)} placeholder="Cerca fornitore, ordine, articolo, EAN" aria-label="Cerca negli ordini" className={`${inputClass} lg:w-72 lg:flex-none`} />
        {dock.length > 1 && (
          <div role="tablist" aria-label="Negozio" className="inline-flex self-start rounded-lg bg-slate-200 p-1 dark:bg-slate-900">
            <button role="tab" aria-selected={who == null} className={seg(who == null)} onClick={() => setWho(null)}>
              Tutti
            </button>
            {dock.map((d) => (
              <button key={d.code} role="tab" aria-selected={who === d.code} className={seg(who === d.code)} onClick={() => setWho(d.code)}>
                {d.name}
              </button>
            ))}
          </div>
        )}
        {mode === "list" && (
          <div role="tablist" aria-label="Filtra gli ordini" className="inline-flex max-w-full flex-wrap gap-1 self-start rounded-lg border border-slate-200 bg-white p-1 dark:border-slate-800 dark:bg-slate-900">
            {ARRIVAL_TABS.map(([k, label]) => (
              <button
                key={k}
                role="tab"
                aria-selected={tab === k}
                onClick={() => setTab(k)}
                className={`flex min-h-10 items-center gap-1.5 whitespace-nowrap rounded-md px-2.5 text-sm ${tab === k ? "bg-blue-700 font-semibold text-white" : "text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800"}`}
              >
                {label}
                <span
                  className={`rounded-full px-1.5 text-xs tabular-nums ${
                    tab === k ? "bg-white/20" : k === "late" && groups[k].length ? "bg-amber-100 text-amber-900 dark:bg-amber-950 dark:text-amber-200" : "bg-slate-100 dark:bg-slate-800"
                  }`}
                >
                  {groups[k].length}
                </span>
              </button>
            ))}
          </div>
        )}
      </div>

      {mode === "board" ? (
        <>
          <div className="mb-3 flex flex-wrap gap-2 text-sm">
            {(
              [
                ["In ritardo", all.late.length, "bg-red-600"],
                ["Da prenotare", toBook, "bg-amber-500"],
                ["Arrivano oggi", arrivingToday, "bg-blue-700"],
                ["Arrivati (14 giorni)", all.done.length, "bg-emerald-600"],
              ] as const
            ).map(([label, n, dot]) => (
              <span key={label} className="inline-flex items-center gap-2 rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-slate-600 dark:border-slate-800 dark:bg-slate-900 dark:text-slate-300">
                <span className={`h-2 w-2 rounded-full ${dot}`} aria-hidden />
                {label}
                <b className="text-base tabular-nums text-slate-900 dark:text-slate-100">{n}</b>
              </span>
            ))}
          </div>
          <OrderBoard
            open={boardOpen}
            recent={boardRecent}
            today={data.today}
            home={store.code}
            showStore={dock.length > 1}
            selected={sel?.id ?? null}
            onPick={setPicked}
            detail={
              sel && (
                <div className="flex flex-col gap-3">
                  <Card className="p-4">
                    <div className="flex items-start justify-between gap-2">
                      <div className="min-w-0">
                        <h2 className="truncate text-lg font-bold">{sel.supplier}</h2>
                        <p className="text-sm text-slate-500">
                          {[sel.orderNo && `Ordine ${sel.orderNo}`, dock.length > 1 && sel.store, sel.amount != null && euro(sel.amount), sel.boxes ? `${num(sel.boxes)} colli` : null].filter(Boolean).join(" · ")}
                        </p>
                      </div>
                      <button type="button" onClick={() => setPicked(null)} aria-label="Chiudi" className="min-h-9 rounded-md px-2 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800">
                        ✕
                      </button>
                    </div>
                    <div className="mt-3">
                      <Steps o={sel} today={data.today} />
                    </div>
                  </Card>
                  <OrderCard key={sel.id} o={sel} inPanel canRegister={canRegister && sel.isOpen} receivers={data.receivers ?? []} onDone={done} />
                </div>
              )
            }
          />
        </>
      ) : rows.length === 0 ? (
        <Card>
          {q.trim() ? `Nessun ordine trovato per «${q.trim()}» in «${ARRIVAL_TABS.find(([k]) => k === tab)![1]}».` : empty[tab]}
          {elsewhere.length > 0 && (
            <div className="mt-3 flex flex-wrap items-center gap-2 text-sm">
              <span className="text-slate-500">Trovati in:</span>
              {elsewhere.map(([k, label]) => (
                <button key={k} type="button" onClick={() => setTab(k)} className="min-h-10 rounded-full border border-slate-300 px-3 font-medium hover:bg-slate-50 dark:border-slate-700 dark:hover:bg-slate-800">
                  {label} ({groups[k].length})
                </button>
              ))}
            </div>
          )}
        </Card>
      ) : (
        <div className="flex flex-col gap-3">
          {rows.map((o) => (
            <OrderCard key={o.id} o={o} q={q} canRegister={canRegister && o.isOpen} receivers={data.receivers ?? []} onDone={done} />
          ))}
        </div>
      )}
    </>
  );
}
