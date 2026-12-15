import { StaffLogin } from "@/components/staff-login";

export default function StoreLoginPage() {
  return (
    <main className="flex min-h-screen flex-col items-center bg-slate-50 px-4 pt-16 dark:bg-slate-950">
      <div className="mb-6 text-center">
        <div className="text-2xl font-bold tracking-tight">CASA&amp;TE</div>
        <div className="text-blue-700 dark:text-blue-400">Negozio</div>
      </div>
      <div className="w-full max-w-sm">
        <StaffLogin title="Accedi" area="negozio" />
      </div>
    </main>
  );
}
