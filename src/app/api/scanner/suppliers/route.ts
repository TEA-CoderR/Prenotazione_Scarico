import { changeSupplierList, scannerSuppliers } from "@/lib/store/supplier-lists";
import { deviceRoute } from "../handler";

// GET /api/scanner/suppliers → {plan, lists, toCount}   («Altri fornitori» of the scanner's store)
export const GET = deviceRoute(({ db, device }) => scannerSuppliers(db, device));

// POST /api/scanner/suppliers {supplier, lines: [{ean, name, boxes, ok, reason?, remove?}], action?: "send" | "none"} → the same view
export const POST = deviceRoute(({ db, device, body }) => changeSupplierList(db, device, body));
