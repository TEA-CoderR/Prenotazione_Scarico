"use client";

import Link from "next/link";
import { useCallback, useState } from "react";
import { Button, Field, inputClass } from "../ui";
import { Card, dateTime, Loading, PageTitle, ROLE_TEXT, useLoad, useStore, weekText, type StoreRole } from "./store-app";
import { Thumb } from "./thumb";

// ------------------------------------------------------------------ Oggi

interface Overview {
  now: string;
  arrivals: { open: number; late: number; refused: number };
  list: { week: string; deadline: string; status: string; items: number; boxes: number; submittedAt: string | null; submittedBy: string | null };
  requests: { answersToRead: number; officeAsks: number; waiting: number; latest: { id: number; name: string; status: string; answer: string | null }[] };
  lastOrder: { week: string; items: number; ordered: number | null } | null;
}

function Stat({ label, value, hint, tone = "plain", href }: { label: string; value: string | number; hint?: string; tone?: "plain" | "warn" | "ok"; href?: string }) {
  const dot = { plain: "bg-slate-300", warn: "bg-amber-500", ok: "bg-emerald-500" }[tone];
  const body = (
    <Card className="h-full transition-colors hover:border-blue-300">
      <div className="flex items-center gap-2 text-sm text-slate-500">
        <span className={`h-2 w-2 rounded-full ${dot}`} aria-hidden />
        {label}
      </div>
      <div className="mt-2 text-3xl font-semibold tabular-nums">{value}</div>
      {hint && <div className="mt-1 text-sm text-slate-500">{hint}</div>}
    </Card>
  );
  return href ? (
    <Link href={href} className="block">
      {body}
    </Link>
  ) : (
    body
  );
}

function untilText(deadline: string, now: string): { text: string; late: boolean } {
  const ms = new Date(deadline).getTime() - new Date(now).getTime();
  if (ms <= 0) return { text: "scaduta", late: true };
  const h = Math.floor(ms / 3_600_000);
  return { text: h >= 48 ? `tra ${Math.floor(h / 24)} giorni` : h >= 1 ? `tra ${h} ore` : "tra meno di un'ora", late: h < 24 };
}

export function TodayView() {
  const { store, get } = useStore();
  const { data, error } = useLoad<Overview>(useCallback(() => get<Overview>("overview"), [get]));
  if (!data) return <Loading error={error} />;
  const { list, requests, lastOrder, arrivals } = data;
  const until = untilText(list.deadline, data.now);
  const sent = list.status !== "draft";
  const toRead = requests.answersToRead + requests.officeAsks;

  return (
    <>
      <PageTitle title="Oggi" sub={`${store.name} · ${dateTime(data.now)}`} />
      <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <Stat
          label="Arrivi"
          value={arrivals.open}
          hint={
            arrivals.open === 0
              ? "Nessun ordine in arrivo"
              : [arrivals.late ? `${arrivals.late} in ritardo` : null, arrivals.refused ? `${arrivals.refused} respinti` : null].filter(Boolean).join(" · ") || "Ordini in arrivo"
          }
          tone={arrivals.late || arrivals.refused ? "warn" : "plain"}
          href="/negozio/arrivi"
        />
        <Stat
          label="Lista DETERSIVO"
          value={sent ? "Inviata" : `${list.items} articoli`}
          hint={sent ? `${dateTime(list.submittedAt)}${list.submittedBy ? ` · ${list.submittedBy}` : ""}` : `Scadenza ${dateTime(list.deadline)} · ${until.text}`}
          tone={sent ? "ok" : until.late ? "warn" : "plain"}
        />
        <Stat
          label="Risposte dall'ufficio"
          value={toRead}
          hint={
            requests.officeAsks
              ? requests.officeAsks === 1
                ? "1 chiede più informazioni"
                : `${requests.officeAsks} chiedono più informazioni`
              : requests.waiting === 1
                ? "1 richiesta in attesa"
                : `${requests.waiting} richieste in attesa`
          }
          tone={toRead ? "warn" : "plain"}
          href="/negozio/richieste"
        />
        <Stat
          label="Ultimo ordine"
          value={lastOrder ? (lastOrder.ordered === null ? "In attesa" : `${lastOrder.ordered} / ${lastOrder.items}`) : "—"}
          hint={lastOrder ? `${weekText(lastOrder.week)} · articoli ordinati / chiesti` : "Nessun ordine recente"}
          href="/negozio/storico"
        />
      </div>

      {requests.latest.length > 0 && (
        <Card className="mt-6">
          <h2 className="mb-3 text-base font-semibold">Da guardare</h2>
          <ul className="divide-y divide-slate-100 dark:divide-slate-800">
            {requests.latest.map((r) => (
              <li key={r.id}>
                <Link href="/negozio/richieste" className="flex min-h-12 items-center justify-between gap-3 py-2 hover:text-blue-700">
                  <span className="min-w-0 truncate font-medium">{r.name}</span>
                  <span className={`shrink-0 rounded-full px-2.5 py-0.5 text-xs font-semibold ${r.status === "info" ? "bg-amber-100 text-amber-900" : "bg-blue-100 text-blue-900"}`}>
                    {r.status === "info" ? "L'ufficio chiede informazioni" : "Risposta da leggere"}
                  </span>
                </Link>
              </li>
            ))}
          </ul>
        </Card>
      )}
    </>
  );
}

// ------------------------------------------------------------------ Ordini passati

interface HistoryLine {
  ean: string;
  name: string;
  boxes: number;
  kind: string;
  origName: string | null;
}
interface HistoryList {
  id: number;
  week: string;
  status: string;
  feedback: { source?: string; lines?: Record<string, { boxes?: number; note?: string; why?: string; supplier?: string; subName?: string; name?: string }> } | null;
  feedbackAt: string | null;
  lines: HistoryLine[];
}

const strip0 = (e: string) => e.replace(/^0+/, "");

export function HistoryView() {
  const { get } = useStore();
  const { data, error } = useLoad<{ week: string; lists: HistoryList[] }>(useCallback(() => get("history", { weeks: "12" }), [get]));
  const [open, setOpen] = useState<number | null>(null);
  const [q, setQ] = useState("");
  if (!data) return <Loading error={error} />;

  return (
    <>
      <PageTitle title="Ordini passati" sub="Liste DETERSIVO delle ultime 12 settimane e cosa ha ordinato l'ufficio acquisti" />
      {data.lists.length === 0 && <Card>Nessuna lista nelle ultime 12 settimane.</Card>}
      <div className="flex flex-col gap-3">
        {data.lists.map((l) => {
          const fb = l.feedback?.lines ?? {};
          const fbOf = (ean: string) => fb[ean] ?? Object.entries(fb).find(([k]) => strip0(k) === strip0(ean))?.[1];
          const ordered = l.lines.filter((x) => (fbOf(x.ean)?.boxes ?? 0) > 0).length;
          const isOpen = open === l.id;
          const needle = q.trim().toLowerCase();
          const rows = l.lines.filter((x) => !needle || x.name.toLowerCase().includes(needle) || x.ean.includes(needle));
          return (
            <Card key={l.id} className="p-0">
              <button className="flex min-h-14 w-full items-center justify-between gap-3 px-5 py-3 text-left" onClick={() => setOpen(isOpen ? null : l.id)} aria-expanded={isOpen}>
                <span className="font-semibold">{weekText(l.week)}</span>
                <span className="flex items-center gap-3 text-sm text-slate-500">
                  <span className="tabular-nums">{l.lines.length} articoli</span>
                  {l.feedback ? <span className="tabular-nums text-emerald-700">{ordered} ordinati</span> : <span>in attesa dell&apos;ufficio</span>}
                  <span aria-hidden>{isOpen ? "▴" : "▾"}</span>
                </span>
              </button>
              {isOpen && (
                <div className="border-t border-slate-100 px-5 pb-4 pt-3 dark:border-slate-800">
                  <input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Cerca nome o codice a barre" className={`${inputClass} mb-3 max-w-sm`} />
                  <div className="overflow-x-auto">
                    <table className="w-full text-sm">
                      <thead>
                        <tr className="text-left text-xs font-semibold uppercase tracking-wide text-slate-500">
                          <th className="py-2 pr-3">Articolo</th>
                          <th className="py-2 pr-3">Codice</th>
                          <th className="py-2 pr-3 text-right">Chiesti</th>
                          <th className="py-2 pr-3 text-right">Ordinati</th>
                          <th className="py-2 pr-3">Grossista</th>
                          <th className="py-2">Nota dell&apos;ufficio</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
                        {rows.map((x) => {
                          const f = fbOf(x.ean);
                          const got = f?.boxes ?? (l.feedback ? 0 : null);
                          return (
                            <tr key={x.ean}>
                              <td className="py-1.5 pr-3">
                                <div className="flex items-center gap-3">
                                  <Thumb ean={x.ean} size="sm" />
                                  <span>{x.name || "—"}</span>
                                </div>
                              </td>
                              <td className="py-2 pr-3 font-mono text-xs text-slate-500">{x.ean}</td>
                              <td className="py-2 pr-3 text-right tabular-nums">{x.boxes}</td>
                              <td className={`py-2 pr-3 text-right tabular-nums ${got === 0 ? "text-red-700" : ""}`}>{got ?? "—"}</td>
                              <td className="py-2 pr-3 text-slate-600">{f?.supplier ?? ""}</td>
                              <td className="py-2 text-slate-600">{f?.subName ? `Al suo posto: ${f.subName}` : (f?.why ?? f?.note ?? "")}</td>
                            </tr>
                          );
                        })}
                      </tbody>
                    </table>
                  </div>
                  <p className="mt-2 text-sm text-slate-500">
                    {rows.length} / {l.lines.length}
                  </p>
                </div>
              )}
            </Card>
          );
        })}
      </div>
    </>
  );
}

// ------------------------------------------------------------------ Richieste

interface Req {
  id: number;
  ean: string;
  name: string;
  status: "open" | "info" | "answered";
  boxes: number | null;
  answer: string | null;
  answerName: string | null;
  seenAt: string | null;
  messages: { by: "store" | "office"; text: string; at: string }[];
  createdAt: string;
  updatedAt: string;
}

const REQ_TABS = [
  ["look", "Da guardare"],
  ["wait", "In attesa"],
  ["done", "Risposte"],
  ["all", "Tutte"],
] as const;

export function RequestsView() {
  const { get } = useStore();
  const { data, error } = useLoad<{ requests: Req[] }>(useCallback(() => get("requests"), [get]));
  const [tab, setTab] = useState<(typeof REQ_TABS)[number][0]>("look");
  const [open, setOpen] = useState<number | null>(null);
  if (!data) return <Loading error={error} />;
  const groups = {
    look: data.requests.filter((r) => r.status === "info" || (r.status === "answered" && !r.seenAt)),
    wait: data.requests.filter((r) => r.status === "open"),
    done: data.requests.filter((r) => r.status === "answered"),
    all: data.requests,
  };
  const rows = groups[tab];

  return (
    <>
      <PageTitle title="Richieste all'ufficio" sub="Articoli chiesti dagli scanner del negozio, ultimi 90 giorni" />
      <div role="tablist" className="mb-4 inline-flex rounded-lg border border-slate-200 bg-white p-1 dark:border-slate-800 dark:bg-slate-900">
        {REQ_TABS.map(([k, label]) => (
          <button
            key={k}
            role="tab"
            aria-selected={tab === k}
            onClick={() => setTab(k)}
            className={`flex min-h-10 items-center gap-2 rounded-md px-3 text-sm ${tab === k ? "bg-blue-700 font-semibold text-white" : "text-slate-600 hover:bg-slate-100 dark:text-slate-300"}`}
          >
            {label}
            <span className={`rounded-full px-1.5 text-xs tabular-nums ${tab === k ? "bg-white/20" : "bg-slate-100 dark:bg-slate-800"}`}>{groups[k].length}</span>
          </button>
        ))}
      </div>
      <Card className="p-0">
        {rows.length === 0 && <p className="p-5 text-slate-500">Niente qui.</p>}
        <ul className="divide-y divide-slate-100 dark:divide-slate-800">
          {rows.map((r) => (
            <li key={r.id}>
              <button className="flex min-h-14 w-full items-center justify-between gap-3 px-5 py-3 text-left" onClick={() => setOpen(open === r.id ? null : r.id)} aria-expanded={open === r.id}>
                <span className="flex min-w-0 items-center gap-3">
                  <Thumb ean={r.ean} />
                  <span className="min-w-0">
                    <span className="block truncate font-medium">{r.name || r.ean}</span>
                    <span className="block truncate text-sm text-slate-500">{r.answer ?? r.messages[0]?.text ?? ""}</span>
                  </span>
                </span>
                <span className="flex shrink-0 flex-col items-end gap-1">
                  <ReqBadge r={r} />
                  <span className="text-xs text-slate-500">{dateTime(r.updatedAt)}</span>
                </span>
              </button>
              {open === r.id && (
                <ol className="flex flex-col gap-2 bg-slate-50 px-5 py-4 dark:bg-slate-950">
                  {r.messages.map((m, i) => (
                    <li key={i} className={`max-w-[85%] rounded-xl px-3 py-2 text-sm ${m.by === "office" ? "self-start bg-white shadow-sm dark:bg-slate-900" : "self-end bg-blue-700 text-white"}`}>
                      <div>{m.text || "—"}</div>
                      <div className={`mt-1 text-xs ${m.by === "office" ? "text-slate-500" : "text-blue-100"}`}>
                        {m.by === "office" ? "Ufficio acquisti" : "Negozio"} · {dateTime(m.at)}
                      </div>
                    </li>
                  ))}
                  <li className="text-xs text-slate-500">Per rispondere usi lo scanner: dal computer si potrà nella prossima versione.</li>
                </ol>
              )}
            </li>
          ))}
        </ul>
      </Card>
    </>
  );
}

function ReqBadge({ r }: { r: Req }) {
  const [text, cls] =
    r.status === "info"
      ? ["L'ufficio chiede informazioni", "bg-amber-100 text-amber-900"]
      : r.status === "open"
        ? ["In attesa di risposta", "bg-slate-100 text-slate-700"]
        : !r.seenAt
          ? ["Risposta da leggere", "bg-blue-100 text-blue-900"]
          : ["Risposto", "bg-emerald-100 text-emerald-900"];
  return <span className={`rounded-full px-2.5 py-0.5 text-xs font-semibold ${cls}`}>{text}</span>;
}

// ------------------------------------------------------------------ Personale (store manager)

interface Member {
  id: number;
  name: string;
  email: string;
  role: StoreRole;
  isActive: boolean;
  hasTotp: boolean;
  mfaRequired: boolean;
}
interface Entry {
  id: number;
  at: string;
  userName: string;
  action: string;
  target: string | null;
}

const ACTION_TEXT: Record<string, string> = {
  "team.add": "Ha aggiunto un collega",
  "team.deactivate": "Ha disattivato un account",
  "team.activate": "Ha riattivato un account",
  "team.reset_password": "Ha dato una nuova password",
  "team.reset_2fa": "Ha azzerato la verifica in 2 passaggi",
  "team.mfa_on": "Ha attivato la verifica in 2 passaggi",
  "team.mfa_off": "Ha disattivato la verifica in 2 passaggi",
  "team.set_role": "Ha cambiato il ruolo di un account",
};

export function TeamView() {
  const { me, store, get, post } = useStore();
  const team = useLoad<{ members: Member[] }>(useCallback(() => get("team"), [get]));
  const activity = useLoad<{ entries: Entry[] }>(useCallback(() => get("activity"), [get]));
  const [adding, setAdding] = useState(false);
  const [draft, setDraft] = useState({ name: "", email: "" });
  // forId: shown inside that person's row, where the button was pressed (user 2026-12-15: the new password was out of sight).
  const [notice, setNotice] = useState<{ kind: "ok" | "warn" | "error"; text: string; password?: string; forId?: number } | null>(null);
  const [confirm, setConfirm] = useState<{ id: number; action: string; text: string; role?: StoreRole } | null>(null);
  const [busy, setBusy] = useState(false);

  if (!store.manage) return <p>Solo il responsabile del negozio gestisce il personale.</p>;
  if (!team.data) return <Loading error={team.error} />;

  async function add() {
    setBusy(true);
    const r = await post<{ password: string }>("team", draft);
    setBusy(false);
    if (!r.ok) return setNotice({ kind: "error", text: r.message ?? "Operazione non riuscita" });
    setNotice({ kind: "warn", text: `Account creato per ${draft.name}. Password temporanea (visibile solo ora):`, password: r.data.password });
    setDraft({ name: "", email: "" });
    setAdding(false);
    team.reload();
    activity.reload();
  }

  async function run() {
    if (!confirm) return;
    setBusy(true);
    const r = await post<{ password?: string }>(`team/${confirm.id}`, { action: confirm.action, role: confirm.role });
    setBusy(false);
    const who = team.data!.members.find((m) => m.id === confirm.id)?.name ?? "";
    setConfirm(null);
    if (!r.ok) return setNotice({ kind: "error", text: r.message ?? "Operazione non riuscita", forId: confirm.id });
    setNotice(
      r.data.password
        ? { kind: "warn", text: `Nuova password temporanea per ${who} (visibile solo ora):`, password: r.data.password, forId: confirm.id }
        : { kind: "ok", text: "Fatto.", forId: confirm.id },
    );
    team.reload();
    activity.reload();
  }

  const canChange = (m: Member) => m.id !== me.user.id && (me.user.role === "admin" || m.role === "store_staff");
  const noticeBox = (className: string) =>
    notice && (
      <div role="status" className={`${className} rounded-xl border px-4 py-3 ${noticeStyle[notice.kind]}`}>
        {notice.text}
        {notice.password && <div className="mt-2 select-all font-mono text-xl">{notice.password}</div>}
        {notice.password && <div className="mt-1 text-sm">La comunichi di persona. Al primo accesso il collega attiverà l&apos;app di autenticazione.</div>}
      </div>
    );
  const noticeStyle = { ok: "border-emerald-200 bg-emerald-50 text-emerald-900", warn: "border-amber-200 bg-amber-50 text-amber-900", error: "border-red-200 bg-red-50 text-red-800" };

  return (
    <>
      <PageTitle title="Personale" sub={`Chi lavora con l'app per ${store.name}`} />
      {notice && notice.forId === undefined && noticeBox("mb-4")}
      <div className="mb-4 flex justify-end">
        {!adding && (
          <Button onClick={() => (setAdding(true), setNotice(null))} className="min-h-11">
            Aggiungi addetto
          </Button>
        )}
      </div>
      {adding && (
        <Card className="mb-4">
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label="Nome e cognome">{(id) => <input id={id} value={draft.name} maxLength={120} onChange={(e) => setDraft({ ...draft, name: e.target.value })} className={inputClass} />}</Field>
            <Field label="E-mail">{(id) => <input id={id} type="email" value={draft.email} onChange={(e) => setDraft({ ...draft, email: e.target.value })} className={inputClass} />}</Field>
          </div>
          <div className="mt-4 flex gap-2">
            <Button variant="secondary" onClick={() => setAdding(false)}>
              Annulla
            </Button>
            <Button onClick={add} disabled={busy || !draft.name.trim() || !draft.email.trim()}>
              Crea account
            </Button>
          </div>
        </Card>
      )}
      <Card className="p-0">
        <ul className="divide-y divide-slate-100 dark:divide-slate-800">
          {team.data.members.map((m) => (
            <li key={m.id} className={`flex flex-wrap items-center justify-between gap-3 px-5 py-3 ${m.isActive ? "" : "opacity-60"}`}>
              <div className="min-w-0">
                <div className="font-medium">
                  {m.name} {!m.isActive && <span className="text-sm font-normal text-slate-500">(disattivato)</span>}
                </div>
                <div className="text-sm text-slate-500">
                  {ROLE_TEXT[m.role]} · {m.email} · {!m.mfaRequired ? "senza verifica in 2 passaggi" : m.hasTotp ? "verifica in 2 passaggi attiva" : "2 passaggi da attivare"}
                </div>
              </div>
              {confirm?.id === m.id ? (
                <div className="flex flex-wrap items-center gap-2">
                  <span className="text-sm">{confirm.text}</span>
                  <Button variant="secondary" onClick={() => setConfirm(null)} className="min-h-10">
                    No
                  </Button>
                  <Button variant="danger" onClick={run} disabled={busy} className="min-h-10">
                    Conferma
                  </Button>
                </div>
              ) : (
                canChange(m) && (
                  <div className="flex flex-wrap gap-2">
                    <Button variant="secondary" className="min-h-10 px-3 text-sm" onClick={() => setConfirm({ id: m.id, action: "reset-password", text: "Dare una nuova password? Verrà disconnesso." })}>
                      Nuova password
                    </Button>
                    {m.mfaRequired && m.hasTotp && (
                      <Button variant="secondary" className="min-h-10 px-3 text-sm" onClick={() => setConfirm({ id: m.id, action: "reset-2fa", text: "Azzerare l'app di autenticazione (telefono perso)?" })}>
                        Azzera 2 passaggi
                      </Button>
                    )}
                    {m.mfaRequired ? (
                      <Button
                        variant="secondary"
                        className="min-h-10 px-3 text-sm"
                        onClick={() => setConfirm({ id: m.id, action: "mfa-off", text: `Disattivare la verifica in 2 passaggi per ${m.name}? Entrerà solo con la password.` })}
                      >
                        Disattiva 2 passaggi
                      </Button>
                    ) : (
                      <Button
                        variant="secondary"
                        className="min-h-10 px-3 text-sm"
                        onClick={() => setConfirm({ id: m.id, action: "mfa-on", text: `Attivare la verifica in 2 passaggi per ${m.name}? Verrà disconnesso e al prossimo accesso attiverà l'app di autenticazione.` })}
                      >
                        Attiva 2 passaggi
                      </Button>
                    )}
                    {me.user.role === "admin" && (
                      <Button
                        variant="secondary"
                        className="min-h-10 px-3 text-sm"
                        onClick={() =>
                          setConfirm(
                            m.role === "store_staff"
                              ? { id: m.id, action: "set-role", role: "store_manager", text: `Rendere ${m.name} responsabile del negozio? Potrà gestire il personale.` }
                              : { id: m.id, action: "set-role", role: "store_staff", text: `Rendere ${m.name} addetto? Non gestirà più il personale e verrà disconnesso.` },
                          )
                        }
                      >
                        {m.role === "store_staff" ? "Rendi responsabile" : "Rendi addetto"}
                      </Button>
                    )}
                    {m.isActive ? (
                      <Button variant="secondary" className="min-h-10 px-3 text-sm" onClick={() => setConfirm({ id: m.id, action: "deactivate", text: `Disattivare ${m.name}? Non potrà più entrare.` })}>
                        Disattiva account
                      </Button>
                    ) : (
                      <Button variant="secondary" className="min-h-10 px-3 text-sm" onClick={() => setConfirm({ id: m.id, action: "activate", text: `Riattivare ${m.name}?` })}>
                        Riattiva
                      </Button>
                    )}
                  </div>
                )
              )}
              {notice?.forId === m.id && noticeBox("basis-full")}
            </li>
          ))}
        </ul>
      </Card>

      <h2 className="mb-3 mt-8 text-base font-semibold">Attività del personale</h2>
      <Card className="p-0">
        {!activity.data ? (
          <div className="p-5">
            <Loading error={activity.error} />
          </div>
        ) : activity.data.entries.length === 0 ? (
          <p className="p-5 text-slate-500">Nessuna attività registrata.</p>
        ) : (
          <ul className="divide-y divide-slate-100 text-sm dark:divide-slate-800">
            {activity.data.entries.map((e) => (
              <li key={e.id} className="flex flex-wrap justify-between gap-2 px-5 py-2.5">
                <span>
                  <b>{e.userName}</b> · {ACTION_TEXT[e.action] ?? e.action}
                </span>
                <span className="text-slate-500">{dateTime(e.at)}</span>
              </li>
            ))}
          </ul>
        )}
      </Card>
    </>
  );
}
