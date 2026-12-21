import { CalendarView } from "@/components/store/dock-calendar";
import { StoreShell } from "@/components/store/store-app";

export default function Page() {
  return (
    <StoreShell wide>
      <CalendarView />
    </StoreShell>
  );
}
