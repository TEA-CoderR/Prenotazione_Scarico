"use client";

import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { createContext, useCallback, useContext, useEffect, useState, type ReactNode } from "react";
import { api, errorText } from "../admin/api";

/**
 * «CASA&TE Negozio»: the stores' web app (design «门店端采购系统 · 设计方案», phase 0).
 * One shell for every page: who is signed in, which store, the navigation (left rail on a computer,
 * tabs at the bottom on a phone). Every call carries ?store=<code>; the server checks it.
 */

export type StoreRole = "store_staff" | "store_manager" | "buyer" | "admin";
export interface StoreMe {
  user: { id: number; name: string; email: string; role: StoreRole };
  stores: { code: number; name: string; manage: boolean }[];
}

export const ROLE_TEXT: Record<StoreRole, string> = {
  store_staff: "Addetto",
  store_manager: "Responsabile",
  buyer: "Ufficio acquisti",
  admin: "Amministratore",
};

interface Ctx {
  me: StoreMe;
  store: { code: number; name: string; manage: boolean };
  /** GET /api/store/<path>?store=<code> */
  get: <T>(path: string, params?: Record<string, string>) => ReturnType<typeof api<T>>;
  post: <T>(path: string, body: unknown) => ReturnType<typeof api<T>>;
  del: <T>(path: string) => ReturnType<typeof api<T>>;
}
const StoreCtx = createContext<Ctx | null>(null);
export function useStore(): Ctx {
  const c = useContext(StoreCtx);
  if (!c) throw new Error("useStore outside StoreShell");
  return c;
}

const STORE_KEY = "negozioStore";

const NAV = [
  { href: "/negozio", label: "Oggi", icon: "M3 11l9-7 9 7v9a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z" },
  { href: "/negozio/arrivi", label: "Ordini", icon: "M3 7h11v9H3zM14 10h4l3 3v3h-7M7 19a2 2 0 1 0 0-4 2 2 0 0 0 0 4M17 19a2 2 0 1 0 0-4 2 2 0 0 0 0 4" },
  { href: "/negozio/calendario", label: "Calendario", icon: "M4 6h16v14H4zM4 10h16M8 3v4M16 3v4" },
  { href: "/negozio/trasferimenti", label: "Trasferimenti", icon: "M4 8h13l-3-3M20 16H7l3 3" },
  { href: "/negozio/storico", label: "Ordini passati", icon: "M4 5h16M4 12h16M4 19h10" },
  { href: "/negozio/richieste", label: "Richieste", icon: "M4 5h16v11H8l-4 4z" },
  { href: "/negozio/personale", label: "Personale", icon: "M16 19v-1a4 4 0 0 0-8 0v1M12 11a3 3 0 1 0 0-6 3 3 0 0 0 0 6", managerOnly: true },
] as const;

function Icon({ d }: { d: string }) {
  return (
    <svg viewBox="0 0 24 24" className="h-5 w-5 shrink-0" fill="none" stroke="currentColor" strokeWidth={1.8} strokeLinecap="round" strokeLinejoin="round" aria-hidden>
      <path d={d} />
    </svg>
  );
}

/** `wide`: pages that need the whole screen (the board, the calendar). */
export function StoreShell({ children, wide = false }: { children: ReactNode; wide?: boolean }) {
  const router = useRouter();
  const path = usePathname();
  const [me, setMe] = useState<StoreMe | null>(null);
  const [code, setCode] = useState<number | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    api<StoreMe>("GET", "/api/store/me").then((r) => {
      if (!r.ok && r.status === 401) return router.replace("/negozio/login");
      if (!r.ok && r.status === 403 && r.error === "MFA_REQUIRED") return router.replace("/magazzino/2fa?next=/negozio");
      if (!r.ok && r.status === 403) return router.replace("/magazzino");
      if (!r.ok) return setError(errorText(r));
      setMe(r.data);
      let saved: number | null = null;
      try {
        saved = Number(localStorage.getItem(STORE_KEY));
      } catch {}
      const pick = r.data.stores.find((s) => s.code === saved) ?? r.data.stores[0];
      setCode(pick?.code ?? null);
    });
  }, [router]);

  const choose = (c: number) => {
    setCode(c);
    try {
      localStorage.setItem(STORE_KEY, String(c));
    } catch {}
  };

  const logout = async () => {
    await api("POST", "/api/auth/logout");
    router.replace("/negozio/login");
  };

  const store = me?.stores.find((s) => s.code === code) ?? null;
  const get = useCallback(
    <T,>(p: string, params: Record<string, string> = {}) => api<T>("GET", `/api/store/${p}?${new URLSearchParams({ ...params, store: String(code) })}`),
    [code],
  );
  const post = useCallback(<T,>(p: string, body: unknown) => api<T>("POST", `/api/store/${p}?store=${code}`, body), [code]);
  const del = useCallback(<T,>(p: string) => api<T>("DELETE", `/api/store/${p}?store=${code}`), [code]);

  if (error) return <div className="p-6 text-red-700">{error}</div>;
  if (!me) return <div className="p-6 text-slate-500">Caricamento…</div>;
  if (!store) {
    return (
      <div className="mx-auto max-w-md p-6">
        <p>Il suo account non è ancora collegato a un negozio. Chieda all&apos;amministratore.</p>
        <button onClick={logout} className="mt-4 text-blue-700 underline">
          Esci
        </button>
      </div>
    );
  }
  const nav = NAV.filter((n) => !("managerOnly" in n) || store.manage);
  const active = (href: string) => (href === "/negozio" ? path === "/negozio" : path.startsWith(href));

  const storePicker =
    me.stores.length > 1 ? (
      <select
        aria-label="Negozio"
        value={store.code}
        onChange={(e) => choose(Number(e.target.value))}
        className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-semibold dark:border-slate-700 dark:bg-slate-900"
      >
        {me.stores.map((s) => (
          <option key={s.code} value={s.code}>
            {s.name}
          </option>
        ))}
      </select>
    ) : (
      <div className="rounded-lg bg-slate-100 px-3 py-2 text-sm font-semibold dark:bg-slate-800">{store.name}</div>
    );

  return (
    <StoreCtx.Provider value={{ me, store, get, post, del }}>
      <div className="flex min-h-screen bg-slate-50 dark:bg-slate-950">
        {/* Left rail (computer / tablet) */}
        <aside className="sticky top-0 hidden h-screen w-60 shrink-0 flex-col border-r border-slate-200 bg-white px-4 py-5 md:flex dark:border-slate-800 dark:bg-slate-900">
          <div className="mb-5 px-1">
            <div className="text-lg font-bold tracking-tight">CASA&amp;TE</div>
            <div className="text-sm text-blue-700 dark:text-blue-400">Negozio</div>
          </div>
          {storePicker}
          <nav className="mt-5 flex flex-col gap-1" aria-label="Sezioni">
            {nav.map((n) => (
              <Link
                key={n.href}
                href={n.href}
                aria-current={active(n.href) ? "page" : undefined}
                className={`flex min-h-11 items-center gap-3 rounded-lg px-3 text-[15px] transition-colors ${
                  active(n.href) ? "bg-blue-50 font-semibold text-blue-800 dark:bg-blue-950 dark:text-blue-200" : "text-slate-700 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800"
                }`}
              >
                <Icon d={n.icon} />
                {n.label}
              </Link>
            ))}
          </nav>
          <div className="mt-auto border-t border-slate-200 pt-4 text-sm dark:border-slate-800">
            <div className="font-semibold">{me.user.name}</div>
            <div className="text-slate-500">{ROLE_TEXT[me.user.role]}</div>
            <div className="mt-2 flex gap-3">
              <Link href="/magazzino/account" className="text-blue-700 underline dark:text-blue-400">
                Account
              </Link>
              {me.user.role === "admin" && (
                <Link href="/magazzino" className="text-blue-700 underline dark:text-blue-400">
                  Magazzino
                </Link>
              )}
              <button onClick={logout} className="text-blue-700 underline dark:text-blue-400">
                Esci
              </button>
            </div>
          </div>
        </aside>

        <div className="flex min-w-0 flex-1 flex-col">
          {/* Top bar (phone) */}
          <header className="sticky top-0 z-10 flex items-center gap-3 border-b border-slate-200 bg-white px-4 py-2 md:hidden dark:border-slate-800 dark:bg-slate-900">
            <div className="font-bold">CASA&amp;TE</div>
            <div className="min-w-0 flex-1">{storePicker}</div>
            <button onClick={logout} className="text-sm text-blue-700 underline dark:text-blue-400">
              Esci
            </button>
          </header>
          <main className={`mx-auto w-full ${wide ? "max-w-[1500px] md:px-6 md:pt-6" : "max-w-5xl md:px-8 md:pt-8"} flex-1 px-4 pb-24 pt-5 md:pb-10`}>{children}</main>
          {/* Bottom tabs (phone) */}
          <nav className="fixed inset-x-0 bottom-0 z-10 flex border-t border-slate-200 bg-white md:hidden dark:border-slate-800 dark:bg-slate-900" aria-label="Sezioni">
            {nav.map((n) => (
              <Link
                key={n.href}
                href={n.href}
                aria-current={active(n.href) ? "page" : undefined}
                className={`flex min-h-14 flex-1 flex-col items-center justify-center gap-0.5 text-xs ${active(n.href) ? "font-semibold text-blue-700 dark:text-blue-400" : "text-slate-500"}`}
              >
                <Icon d={n.icon} />
                {n.label}
              </Link>
            ))}
          </nav>
        </div>
      </div>
    </StoreCtx.Provider>
  );
}

// ------------------------------------------------------------------ shared pieces

export function PageTitle({ title, sub }: { title: string; sub?: string }) {
  return (
    <div className="mb-6">
      <h1 className="text-2xl font-semibold tracking-tight">{title}</h1>
      {sub && <p className="mt-1 text-slate-500">{sub}</p>}
    </div>
  );
}

export function Card({ children, className = "" }: { children: ReactNode; className?: string }) {
  return <section className={`rounded-xl border border-slate-200 bg-white p-5 dark:border-slate-800 dark:bg-slate-900 ${className}`}>{children}</section>;
}

/** «12/12/2026 10:00» in Rome time. */
export function dateTime(iso: string | null | undefined): string {
  if (!iso) return "—";
  return new Intl.DateTimeFormat("it-IT", { timeZone: "Europe/Rome", day: "2-digit", month: "2-digit", year: "numeric", hour: "2-digit", minute: "2-digit" }).format(
    new Date(iso),
  );
}

/** «lun 30/11» for an ISO week start day «2026-11-30». */
export function weekText(week: string): string {
  const d = new Date(`${week}T12:00:00Z`);
  return `Settimana del ${new Intl.DateTimeFormat("it-IT", { timeZone: "Europe/Rome", day: "2-digit", month: "2-digit" }).format(d)}`;
}

export function useLoad<T>(loader: () => Promise<{ ok: true; data: T } | { ok: false; status: number; error: string; message?: string }>) {
  const [data, setData] = useState<T | null>(null);
  const [error, setError] = useState<string | null>(null);
  const reload = useCallback(async () => {
    const r = await loader();
    if (r.ok) {
      setData(r.data);
      setError(null);
    } else setError(errorText(r));
  }, [loader]);
  useEffect(() => {
    setData(null); // eslint-disable-line react-hooks/set-state-in-effect -- the store changed: show loading
    reload();
  }, [reload]);
  return { data, error, reload };
}

export function Loading({ error }: { error: string | null }) {
  return error ? <p className="text-red-700">{error}</p> : <p className="text-slate-500">Caricamento…</p>;
}
