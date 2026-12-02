import { StoreShell } from "@/components/store/store-app";
import { HistoryView } from "@/components/store/views";

export default function Page() {
  return (
    <StoreShell>
      <HistoryView />
    </StoreShell>
  );
}
