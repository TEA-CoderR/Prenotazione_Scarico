import { StoreShell } from "@/components/store/store-app";
import { RequestsView } from "@/components/store/views";

export default function Page() {
  return (
    <StoreShell>
      <RequestsView />
    </StoreShell>
  );
}
