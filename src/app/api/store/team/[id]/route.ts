import { teamAction } from "@/lib/store/team";
import { storeRoute } from "../../handler";

// POST /api/store/team/:id?store=2 {action: deactivate | activate | reset-password | reset-2fa | mfa-on | mfa-off | set-role (+ role, admin)} (store manager)
export const POST = storeRoute(({ db, user, store, id, body }) => teamAction(db, user, store, id, body));
