import { teamActivity } from "@/lib/store/team";
import { storeRoute } from "../handler";

// GET /api/store/activity?store=2 → {entries} what the store's people did, newest first (manager / office)
export const GET = storeRoute(async ({ db, user, store }) => ({ entries: await teamActivity(db, user, store) }));
