"use client";

import { useState } from "react";

/**
 * The product photo beside a product's name in every product list of the store site (Arrivi, Trasferimenti,
 * Ordini passati, Richieste). Same pictures as the scanner and the purchasing program: the main photo, else the
 * backup one; none = an empty box. Mouse on it (or a tap on a tablet) = the same photo bigger, beside it.
 */
const PHOTO = ["https://img.casaete.top/prodotti/{ean}/01.webp", "https://img.casaete.top/scheda/{ean}/01.webp"];

/**
 * The addresses to try for a barcode, in order: the main photo, then the backup one; each with the barcode as it is
 * (without leading zeros) and padded to 13 digits, the two ways the image server may name the folder (as the scanner).
 */
export function photoUrls(ean: string): string[] {
  const e = (ean ?? "").replace(/\D/g, "").replace(/^0+/, "");
  if (e.length < 6) return [];
  const names = [...new Set([e, e.padStart(13, "0")])];
  return PHOTO.flatMap((t) => names.map((n) => t.replace("{ean}", n)));
}

export function Thumb({ ean, size = "md" }: { ean: string; size?: "sm" | "md" }) {
  // which address failed last, per barcode (a filtered list reuses the box for another product: start again)
  const [miss, setMiss] = useState({ ean, at: 0 });
  const at = miss.ean === ean ? miss.at : 0;
  const [big, setBig] = useState<{ x: number; y: number } | null>(null);
  const src = photoUrls(ean)[at] ?? null;
  const box = size === "sm" ? "h-9 w-9" : "h-11 w-11";
  const show = (el: HTMLElement) => {
    const r = el.getBoundingClientRect();
    // the bigger photo beside the small one, kept inside the window (the list scrolls: a fixed box is not cut)
    const x = r.right + 8 + 232 > window.innerWidth ? Math.max(8, r.left - 240) : r.right + 8;
    setBig({ x, y: Math.max(8, Math.min(window.innerHeight - 232, r.top + r.height / 2 - 112)) });
  };
  return (
    <div
      className={`${box} shrink-0 rounded-md border border-slate-200 bg-white dark:border-slate-700`}
      onMouseEnter={(ev) => src && show(ev.currentTarget)}
      onMouseLeave={() => setBig(null)}
      onClick={(ev) => {
        if (!src) return;
        ev.stopPropagation();
        if (big) setBig(null);
        else show(ev.currentTarget);
      }}
    >
      {src ? (
        <>
          {/* eslint-disable-next-line @next/next/no-img-element -- photos from the image server, any size */}
          <img src={src} alt="" loading="lazy" onError={() => setMiss({ ean, at: at + 1 })} className="h-full w-full rounded-md object-contain" />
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
