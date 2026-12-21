import { ArrivalsView } from "@/components/store/arrivals";
import { StoreShell } from "@/components/store/store-app";

export default function Page() {
  return (
    <StoreShell wide>
      <ArrivalsView />
    </StoreShell>
  );
}
