import { storeOverview } from "@/lib/store/overview";
import { storeRoute } from "../handler";

// GET /api/store/overview?store=2 → «Oggi»: this week's list, the office's answers, the last order
export const GET = storeRoute(({ db, store }) => storeOverview(db, store));
