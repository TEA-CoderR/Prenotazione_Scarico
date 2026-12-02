import type { Metadata } from "next";
import type { ReactNode } from "react";

export const metadata: Metadata = {
  title: "Negozio · CASA&TE",
  robots: { index: false, follow: false },
};

export default function NegozioLayout({ children }: { children: ReactNode }) {
  return <>{children}</>;
}
