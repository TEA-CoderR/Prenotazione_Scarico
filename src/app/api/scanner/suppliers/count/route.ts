import { changeToCount } from "@/lib/store/supplier-lists";
import { deviceRoute } from "../../handler";

// POST /api/scanner/suppliers/count {add?: [{ean, name}], remove?: [ean]} → {plan, lists, toCount}
export const POST = deviceRoute(({ db, device, body }) => changeToCount(db, device, body));
