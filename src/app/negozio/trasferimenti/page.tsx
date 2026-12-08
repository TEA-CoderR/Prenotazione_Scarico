import { TransfersView } from "@/components/store/transfers";
import { StoreShell } from "@/components/store/store-app";

export default function Page() {
  return (
    <StoreShell>
      <TransfersView />
    </StoreShell>
  );
}
