import { StoreShell } from "@/components/store/store-app";
import { TodayView } from "@/components/store/views";

export default function Page() {
  return (
    <StoreShell>
      <TodayView />
    </StoreShell>
  );
}
