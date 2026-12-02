import { addTeamMember, storeTeam } from "@/lib/store/team";
import { storeRoute } from "../handler";

// GET /api/store/team?store=2 → {members}
export const GET = storeRoute(async ({ db, user, store }) => ({ members: await storeTeam(db, user, store) }));

// POST /api/store/team?store=2 {name, email} → {id, password} (temporary password, shown once; store manager)
export const POST = storeRoute(({ db, user, store, body }) => addTeamMember(db, user, store, body));
