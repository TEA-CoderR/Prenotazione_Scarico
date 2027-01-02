#!/usr/bin/env python3
"""Fake platform for the screenshots of the TEST app (CI only, never a real store).

Serves /api/scanner/* with a made-up S.FILIPPO week (the same story as the design):
  python3 mobile/shots/server.py 8080
"""
import json
import os
import sys
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

NOW = datetime.now(timezone.utc)
TODAY = NOW.date()


def iso(dt):
    return dt.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.000Z")


def day(d):
    return (TODAY + timedelta(days=d)).isoformat()


MONDAY = TODAY - timedelta(days=TODAY.weekday())
VSTART = TODAY - timedelta(days=4)
VEND = TODAY + timedelta(days=13)
SOURCES = ["MELONI", "SAPI", "DETERGROUP"]
DIRECTS = ["HENKEL DIRETTO", "LA BRIANTINA SPA"]

# ean, name, griglia, sources, subEan, subName, direct, pack, dept | store: stock, sold30, transit, suggest, price, vol
ITEMS = [
    ("8000000000017", "DIXAN LAV. 40 MISURINI", 1, [0, 1], "", "", -1, 6, "BUCATO", 9, 20, 0, 2, 7.49, 5.99),
    ("8000000000024", "LENOR AMMORBIDENTE 52 LAV", 1, [0], "", "", -1, 8, "BUCATO", 14, 31, 0, 2, 4.29, 2.99),
    ("8000000000031", "DASH LIQUIDO 23 LAV", 1, [0, 2], "", "", -1, 6, "BUCATO", 12, 4, 0, 3, 6.99, None),
    ("8000000000048", "ACE CANDEGGINA 2 L", 1, [0, 1], "", "", -1, 6, "BUCATO", 22, 18, 0, 1, 2.19, None),
    ("8720181389917", "SVELTO PIATTI 980 ML X 3 PZ", 2, [], "8721497047805", "SVELTO PIATTI 1000 ML X 3 PZ", -1, 4, "PIATTI", 3, 6, 0, None, 5.49, None),
    ("8721497047805", "SVELTO PIATTI 1000 ML X 3 PZ", 1, [0, 1], "", "", -1, 4, "PIATTI", 0, 0, 0, 2, 5.69, None),
    ("8000000000055", "SVELTO PIATTI LIMONE 1000 ML", 1, [0], "", "", -1, 12, "PIATTI", 30, 25, 0, 3, 1.99, None),
    ("8000000000062", "FAIRY PLATINUM 22 CAPS", 1, [1], "", "", -1, 6, "PIATTI", 8, 9, 1, 1, 6.49, None),
    ("8000000000079", "PRIL GEL LAVASTOVIGLIE 32 LAV", 0, [2], "", "", 0, 6, "PIATTI", 0, 7, 0, None, 5.99, None),
    ("8000000000086", "MASTROLINDO LIMONE 1000 ML", 1, [0, 1, 2], "", "", -1, 12, "CASA", 10, 28, 0, 3, 1.89, None),
    ("8000000000093", "LYSOFORM CLASSICO 1 L", 1, [0], "", "", -1, 12, "CASA", 6, 3, 0, 1, 2.99, None),
    ("8000000000109", "COCCOLINO DILUITO 50 LAV", 1, [0], "", "", -1, 8, "CASA", 5, 22, 0, 2, 3.49, 2.49),
    ("8000000000116", "VIAKAL ANTICALCARE 700 ML", 1, [], "", "", -1, 10, "CASA", 7, 12, 0, None, 3.29, None),
    ("8000000000123", "CHANTECLAIR SGRASSATORE 600 ML", 0, [], "", "", 0, 12, "CASA", 4, 9, 0, None, 2.49, None),
    # «Fuori assortimento» (in no Griglia, no direct supplier): still in the shop · shelf empty · a wholesaler still has it
    ("8000000000222", "SOLE PIATTI LIMONE 1,1 L", 0, [], "", "", -1, 12, "PIATTI", 6, 3, 0, None, 1.79, None),
    ("8000000000345", "DIXAN GEL MARSIGLIA 25 LAV", 2, [], "", "", -1, 8, "BUCATO", 0, 0, 0, None, 6.49, None),
    # of a supplier of «Fornitori settimanali»: scanned in DETERSIVI it goes in that supplier's list
    ("8001001000009", "RUNNER ORO 30 CM X 5 M", 0, [], "", "", 1, 12, "FESTE", 20, 2, 0, None, 3.99, None),
    ("8000000000468", "AJAX VETRI SPRAY 750 ML", 0, [2], "", "", -1, 12, "CASA", 2, 5, 0, None, 2.29, None),
]

# the company's categories («group|type», 2027-01-02)
CATS = {"PIATTI": "CASA|PIATTI", "CASA": "CASA|SUPERFICI", "BUCATO": "BUCATO|DETERSIVI"}

LINES = [  # ean, boxes, kind, reason
    ("8000000000017", 2, "griglia", None),
    ("8000000000024", 2, "griglia", None),
    ("8000000000031", 3, "griglia", None),
    ("8000000000048", 1, "griglia", None),
    ("8000000000055", 40, "griglia", None),
    ("8000000000062", 1, "griglia", None),
    ("8000000000079", 1, "urgent", "Scaffale vuoto"),
    ("8000000000086", 3, "griglia", None),
    ("8000000000093", 1, "griglia", None),
    ("8000000000109", 2, "griglia", None),
]
NAMES = {i[0]: i[1] for i in ITEMS}


def arrived(pack, stock, sold):
    """Deliveries (newest first): day, pieces, 1 = transfer, from, sold until the next one."""
    d = lambda k: int((TODAY - timedelta(days=k)).strftime("%Y%m%d"))
    p = pack or 6
    return [[d(9), p, 0, "MELONI", 8], [d(37), 2 * p, 0, "MELONI", 2 * p - 3], [d(52), 5, 1, "MARLIA", 5], [d(66), p, 0, "MELONI", p],
            [d(95), 2 * p, 0, "MELONI", 2 * p], [d(130), 2 * p, 0, "MELONI"]]


def catalog():
    items, store = [], []
    for (ean, name, g, src, sub, subn, d, pack, dept, stock, sold, transit, sugg, price, vol) in ITEMS:
        items.append([ean, name, g, src, sub, subn, d, pack, round(price * 0.62, 2), src[0] if src else -1, CATS.get(dept, dept)])
        v = [vol, sold * 0.9, 0, "VOLANTINO 05/11", int(sold * 0.8), False, dept] if vol else None
        store.append([ean, stock, sold, transit, sugg, round(price * 0.62, 2), price, None, None, pack, 3 if ean == "8000000000093" else 1,
                      1 if ean == "8000000000031" else 0, arrived(pack, stock, sold),
                      [round(sold * f) for f in (0.7, 0.8, 0.9, 1.0, 0.8, 1.1, 1.2, 0.9, 1.0, 0.9, 1.0, 0.6)], [["BMS", 0 if stock > 20 else 48], ["FOIANO", 6], ["MARLIA", 14], ["S.MARCO", 0], ["S.CONCORDIO", 9]], v, [round(sold * 1.9), round(sold * 2.8)],
                      [round(sold * f) for f in (0.6, 0.7, 0.8, 0.8, 0.7, 0.9, 1.1, 0.8, 0.8, 0.7, 0.9, 1.0)],
                      # weekly sales (DETERSIVO items ordered from the wholesalers): 26 weeks, the last = this week so far
                      [MONDAY.isoformat(), [max(0, round(sold / 4.3 * (0.6 + 0.8 * ((k * 5 + len(name)) % 7) / 6))) for k in range(25)]
                       + [round(sold / 4.3 * (TODAY.weekday() + 1) / 7)]] if (g or src) else None,
                      # every item (the chart month → week → day): 53 weeks + each day from 12 weeks before this Monday to today
                      [MONDAY.isoformat(), [max(0, round(sold / 4.3 * (0.6 + 0.8 * ((k * 3 + len(name)) % 7) / 6))) for k in range(53)],
                       [((k * 7 + len(name)) % 5) // 2 for k in range(84 + TODAY.weekday() + 1)]]]
                     # the orders on their way: ordered on, supplier, boxes, pieces (transfers), the day, booked
                     + ([[[day(-3), "MELONI", transit, None, day(4), 1 if transit > 1 else 0]]] if transit else []))
    return {"id": 77, "week": MONDAY.isoformat(), "publishedAt": iso(NOW - timedelta(hours=3)), "sources": SOURCES, "directs": DIRECTS,
            "items": items, "store": store, "imageUrl": "", "advice": {"horizon": 14, "dataDate": TODAY.isoformat()},
            "volantino": {"name": "VOLANTINO " + VSTART.strftime("%d/%m"), "start": VSTART.isoformat(), "end": VEND.isoformat(), "days": 17, "items": 239},
            "phrases": ["Scaffale vuoto", "Cliente in attesa"]}


def lines_json():
    out = []
    for k, (ean, boxes, kind, reason) in enumerate(LINES):
        out.append({"ean": ean, "name": NAMES[ean], "boxes": boxes, "kind": kind, "reason": reason, "origEan": None, "origName": None,
                    "updatedBy": "Giulia", "updatedAt": iso(NOW - timedelta(minutes=10 + 7 * k))})
    return out


def list_view():
    prev_lines = [{"ean": e, "name": NAMES[e], "boxes": b, "kind": k, "reason": r, "updatedBy": "Giulia", "updatedAt": iso(NOW - timedelta(days=7))}
                  for (e, b, k, r) in LINES[:8]]
    return {
        "week": MONDAY.isoformat(), "deadline": iso(NOW + timedelta(days=1, hours=22)),
        "list": {"id": 501, "week": MONDAY.isoformat(), "status": "draft", "submittedAt": None, "submittedBy": "", "receivedAt": None,
                 "updatedAt": iso(NOW - timedelta(minutes=10)), "lines": lines_json(), "feedback": None},
        "previous": {"id": 480, "week": (MONDAY - timedelta(days=7)).isoformat(), "status": "ordered", "submittedAt": iso(NOW - timedelta(days=8)),
                     "submittedBy": "Giulia", "receivedAt": iso(NOW - timedelta(days=8)), "updatedAt": iso(NOW - timedelta(days=7)), "lines": prev_lines,
                     "feedback": {"orderedAt": iso(NOW - timedelta(days=6)), "lines": {e: {"boxes": b, "status": "ordered", "supplier": "MELONI"} for (e, b, k, r) in LINES[:7]},
                                  "deliveries": [{"supplier": "MELONI", "when": day(0)}]}},
        "reminders": [],
        "stockReports": [],
        "requests": [{"id": 31, "ean": "8000000000130", "name": "NICKY MAGIA NATALE 4 ROT.", "kind": "new", "reason": "Richiesto da un cliente",
                      "boxes": 2, "note": "Lo chiedono in tanti", "hasPhoto": False, "status": "answered", "answerKind": "ok",
                      "answer": "Lo mettiamo nella lista di questa settimana", "addedToList": False, "storeReply": "", "seenAt": None,
                      "createdAt": iso(NOW - timedelta(hours=5)), "updatedAt": iso(NOW - timedelta(hours=1)), "handledAt": iso(NOW - timedelta(hours=1)),
                      "messages": [{"by": "store", "text": "Lo chiedono in tanti", "at": iso(NOW - timedelta(hours=5))},
                                   {"by": "office", "text": "Lo mettiamo nella lista di questa settimana", "at": iso(NOW - timedelta(hours=1))}]}],
        "transfers": {"toPick": 1, "toReceive": 1},
    }


STORE = [3]   # the store of the last pairing (0 = the BMS warehouse); a manager scanner says it in X-Store


def new_draft(store=3):
    """«Nuovo trasferimento»: the draft of S.FILIPPO (3), three products for MARLIA, S.MARCO and the BMS warehouse; from BMS (0): to all five"""
    if store == 0:
        return {"store": 0, "updatedBy": "Luca", "updatedAt": TODAY.isoformat(), "lines": [
            {"ean": "8000000000017", "code": "173783", "name": "SVELTO PIATTI LIMONE 1L", "dept": "DETERSIVI", "alloc": {"1": 12, "2": 24, "5": 12}, "by": "Luca", "stock": 120},
            {"ean": "8050878947350", "code": "345052", "name": "TELECOMANDO UNIVERSALE 5 IN 1", "dept": "CASA", "alloc": {"2": 10, "3": 5, "4": 5}, "by": "Luca", "stock": 40}]}
    return {"store": 3, "bms": True, "updatedBy": "Marco", "updatedAt": TODAY.isoformat(), "lines": [
        {"ean": "8000000000017", "code": "173783", "name": "SVELTO PIATTI LIMONE 1L", "dept": "DETERSIVI", "alloc": {"2": 6, "4": 4}, "by": "Marco", "stock": 14},
        {"ean": "8000000000055", "code": "59047", "name": "DOTS C/6 BICCH.ACQUA 25 CL", "dept": "CASA", "alloc": {"2": 8, "0": 4}, "by": "Marco", "stock": 16},
        {"ean": "8000000000031", "code": "192671", "name": "STENDINO JOLLY SILVER MT.18", "dept": "CASA", "alloc": {"2": 8, "4": 10}, "by": "Marco", "stock": 15}]}


def made(store=3):
    """«I miei trasferimenti» of S.FILIPPO: Marco's draft, Anna's, a change being made; three registrations"""
    def st(i, to, step, n, pz, stale=False, ddt=None):
        return {"id": i, "to": to, "step": step, "articles": n, "pieces": pz, "ddt": ddt, "stale": stale, "listedAt": None}
    def d(i, name, owner, mine, n, pz, stores, edits=None, joined=False, deleted=None):
        return {"id": i, "name": name, "owner": owner, "mine": mine, "joined": joined, "free": False, "edits": edits, "articles": n,
                "pieces": pz, "stores": stores, "updatedBy": owner, "updatedAt": iso(NOW - timedelta(minutes=20)), "deletedAt": deleted}
    return {"store": store,
            "drafts": [d(41, "Riordino Natale", "Marco", True, 3, 40, [2, 4]), d(42, "", "Anna", False, 5, 32, [1, 5])],
            "made": [
                {"key": "APP-3-k1-", "name": "Scaffale candele", "by": "Ronaldo", "at": iso(NOW - timedelta(hours=2)), "changedAt": iso(NOW - timedelta(minutes=30)),
                 "pieces": 205, "stores": [st(51, 1, "ddt", 23, 165, stale=True), st(52, 2, "ddt", 9, 30), st(55, 0, "ddt", 2, 10)], "locked": None, "editing": None},
                {"key": "APP-3-k2-", "name": "", "by": "Marco", "at": iso(NOW - timedelta(days=1, hours=3)), "changedAt": None,
                 "pieces": 64, "stores": [st(53, 4, "shipped", 6, 30, ddt="2603/112"), st(54, 5, "received", 4, 34)],
                 "locked": "Il negozio 5 ha già il DDT o la merce: fai un trasferimento nuovo", "editing": None},
                {"key": "APP-3-k3-", "name": "Detersivi in eccesso", "by": "Anna", "at": iso(NOW - timedelta(days=3)), "changedAt": None,
                 "pieces": 18, "stores": [st(55, 2, "received", 3, 18), st(56, 4, "cancelled", 0, 0)], "locked": "Il negozio 2 ha già il DDT o la merce: fai un trasferimento nuovo", "editing": None}],
            "deleted": [d(40, "Prova", "Marco", True, 1, 2, [2], deleted=iso(NOW - timedelta(days=1)))]}


def transfers(store=3):
    def L(pairs):
        dept = {e: d for (e, _n, _g, _s, _sb, _sn, _d, _p, d, *_r) in ITEMS}
        return [{"ean": e, "code": e[-6:], "name": NAMES[e], "dept": dept.get(e, ""), "qty": q, "stock": (q * 3 + 2) if k % 4 else 0}
                for k, (e, q) in enumerate(pairs)]
    big = L([("8000000000017", 12), ("8000000000024", 8), ("8000000000048", 6), ("8000000000055", 24), ("8000000000062", 6),
             ("8000000000086", 12), ("8000000000093", 6), ("8000000000109", 8)])
    small = L([("8000000000031", 6), ("8000000000086", 12), ("8000000000048", 4)])
    inc = L([("8000000000017", 6), ("8000000000086", 12), ("8000000000048", 4), ("8000000000055", 12)])
    if store == 0:   # BMS: one transfer the office decided (BMS → MARLIA), nothing coming in
        return {"store": 0, "out": [{"id": 21, "from": 0, "to": 2, "status": "approved", "due": day(2), "note": None, "ddt": None, "lines": small,
                                     "picked": None, "colli": None}], "in": [], "done": []}
    return {"store": 3,
            "out": [{"id": 11, "from": 3, "to": 5, "status": "approved", "due": day(1), "note": None, "ddt": None, "lines": big, "picked": None, "colli": None},
                    {"id": 13, "from": 3, "to": 4, "status": "picked", "due": day(0), "note": None, "ddt": None, "lines": small,
                     "picked": [{"i": 0, "qty": 6, "reason": None}, {"i": 1, "qty": 12, "reason": None}, {"i": 2, "qty": 0, "reason": "not_found"}],
                     "colli": 2, "pallets": 1, "pickedBy": "Marco", "pickedAt": iso(NOW - timedelta(hours=3))}],
            "in": [{"id": 12, "from": 2, "to": 3, "status": "shipped", "due": day(0), "note": None, "ddt": "2602/325", "lines": inc,
                    "picked": [{"i": i, "qty": l["qty"], "reason": None} for i, l in enumerate(inc)], "colli": 1, "pickedBy": "Marco", "pickedAt": iso(NOW - timedelta(hours=20))}],
            "done": [{"id": 9, "from": 1, "to": 3, "status": "received", "due": day(-3), "note": None, "ddt": "2601/118", "lines": small,
                      "picked": [{"i": i, "qty": l["qty"], "reason": None} for i, l in enumerate(small)], "colli": 1, "pickedBy": "Anna",
                      "pickedAt": iso(NOW - timedelta(days=4)), "received": [{"i": i, "got": l["qty"], "damaged": 0} for i, l in enumerate(small)],
                      "receivedBy": "Giulia", "receivedAt": iso(NOW - timedelta(days=3))}]}


def bms():
    """«Distribuzione BMS» of the BMS warehouse scanner: two orders the office sent, the first half done."""
    def L(key, ean, name, pack, alloc, bms=0, counted=None, by=""):
        have = sum(alloc.values()) + bms
        return {"key": key, "ean": ean, "code": key[1:], "name": name, "pack": pack, "arrived": have if counted is None else have + 6,
                "counted": counted, "alloc": alloc, "bms": bms, "by": by}
    globo = [
        L("c1001", "8001234500017", "BORSETTA PRINCIPESSA", 6, {"3": 6, "4": 6, "5": 6}),
        L("c1002", "8001234500024", "ELICOTTERO SOCCORSO", 4, {"3": 4, "4": 8}),
        L("c1003", "8001234500031", "MOTO POLICE", 6, {"4": 6}),
        L("c1004", "8001234500048", "DENTISTA KIT", 4, {"3": 4, "4": 4, "5": 4}),
        L("c1005", "8001234500055", "CUCINA ROSA 32 PZ", 2, {"3": 2, "5": 2}, bms=2),
        L("c1006", "8001234500062", "ZAINO UNICORNO", 4, {"3": 4, "4": 4}, counted=8, by="Luca"),
    ]
    wolsen = [
        L("c345052", "8050878947350", "TELECOMANDO UNIVERSALE 5 IN 1", 5, {"1": 10, "2": 10, "3": 5, "4": 5, "5": 5}),
        L("c200011", "8050878949392", "SVEGLIA DIGITALE CON CONTROLLO VOCALE E PROIETTORE", 5, {"1": 5, "2": 5, "3": 5, "4": 5}),
        L("c341846", "8388777480112", "LUCE NOTTURNA A LED", 12, {"2": 12, "5": 12}),
        L("c204722", "8050878943871", "LUCE NOTTURNA A LED", 12, {"3": 12}),
        L("c341849", "8388777481881", "SVEGLIA ANALOGICA 13X9X4.5CM", 8, {"2": 8}),
        L("c341841", "8388777487777", "CAMPANELLO DIGITALE WIRELESS", 6, {"1": 120, "2": 6, "3": 6, "4": 6, "5": 6}),
    ]
    placed_w = {"c200011": ["1", "3"], "c341849": ["2"]}
    placed_g = {"c1004": ["3", "4", "5"], "c1006": ["3", "4"], "c1001": ["3"]}
    nuncas = [
        L("c2001", "8001704402284", "WOOL 2 LANA DELICATI", 12, {"1": 12, "3": 6, "5": 12}),
        L("c2002", "8001704402291", "NUNCAS SGRASSATORE", 12, {"1": 12, "2": 12, "5": 12}),
        L("c2003", "8001704402307", "BRILLANTANTE PIATTI", 6, {"2": 6, "5": 6}),
    ]

    def split(id_, ext, sup, arrived, lines, placed, stores, ready=(), ddt=()):
        st = []
        for s in stores:
            mine = [l for l in lines if l["alloc"].get(s, 0) > 0]
            st.append({"store": s, "pieces": sum(l["alloc"][s] for l in mine), "products": len(mine),
                       "todo": sum(1 for l in mine if s not in placed.get(l["key"], [])),
                       "ready": {"by": "Luca", "at": iso(NOW)} if s in ready else None, "ddt": TODAY.isoformat() if s in ddt else None})
        return {"id": id_, "extId": ext, "supplier": sup, "orderDate": day(-20), "arrivedOn": day(-arrived),
                "note": None, "state": "open", "lines": lines, "placed": placed, "stores": st, "sentBy": "采购部", "updatedAt": iso(NOW)}
    return {"names": {"0": "BMS", "1": "FOIANO", "2": "MARLIA", "3": "S.FILIPPO", "4": "S.MARCO", "5": "S.CONCORDIO"},
            "open": [split(13, "g9c1", "WOLSEN", 3, wolsen, placed_w, ["1", "2", "3", "4", "5"]),
                     split(11, "g552a0d1fa996", "GLOBO SPA", 7, globo, placed_g, ["3", "4", "5"]),
                     split(12, "g77", "NUNCAS", 1, nuncas, {"c2001": ["1"], "c2002": ["1"]}, ["1", "2", "3", "5"], ready=["1"])],
            "done": [split(9, "g40", "FHP VILEDA", 9, [L("c3001", "8001234500079", "PANNO MICROFIBRA", 10, {"2": 10, "4": 10})],
                           {"c3001": ["2", "4"]}, ["2", "4"], ready=["2", "4"], ddt=["2", "4"]) | {"state": "closed"}]}


def week_day(k):
    """Day k (0 = Monday) of next week: «Prenota scarico» opens there."""
    return TODAY - timedelta(days=TODAY.weekday()) + timedelta(days=7 + k)


# next week as it is booked: store, supplier, pallets, day, booking id (two orders on one truck = the same id)
NEXT = [(21, 3, "VILEDA", 1, 0, 61), (22, 3, "HENKEL", 4, 0, 62), (23, 0, "FACCO", 2, 0, 63), (24, 3, "MORANDO", 2, 1, 64), (25, 0, "GEKO", 1, 1, 65),
        (26, 3, "CUKI", 2, 4, 66), (27, 3, "CUKI", 2, 4, 66), (28, 0, "IDEA PIOGGIA", 1, 4, 67), (29, 0, "CENTURY", 3, 4, 68), (30, 0, "PEDRINI", 1, 3, 69)]
if os.environ.get("FULL"):
    # every day of next week with its suppliers (to look at a busy week)
    NEXT = [(200 + i, e, s, p, k, 100 + i) for i, (k, e, s, p) in enumerate([
        (0, 3, "VILEDA", 1), (0, 3, "HENKEL", 4), (0, 3, "ZAMBETTI", 2), (0, 0, "FACCO", 2), (0, 0, "GEKO", 1), (1, 3, "MORANDO", 2), (1, 3, "METALTEX", 3),
        (1, 0, "PEDRINI", 1), (1, 0, "CENTURY", 3), (1, 0, "GICOS", 2), (3, 3, "CUKI", 2), (3, 3, "LATEX", 1), (3, 3, "ELECTRALINE", 1), (3, 0, "IDEA PIOGGIA", 1),
        (4, 3, "CONFALONE", 5), (4, 3, "DOPLA", 2), (4, 0, "COLZANI", 2), (4, 0, "FAR", 1), (5, 3, "PURINA", 3), (5, 0, "LUBEX", 2), (6, 0, "ITALKALI", 4)])]


def free(d, i):
    k = (d - week_day(0)).days
    if not 0 <= k < 7:
        return 0 if i == 2 else 5 - (i * 3) % 6 % 5
    # Monday: one more booking that no order is linked to (a carrier on the site); Friday full
    return 0 if k == 4 else max(0, 5 - len({b[5] for b in NEXT if b[4] == k}) - (k == 0) - sum(b["date"] == d.isoformat() for b in BOOKED.values()))


# what the scanner booked since it was paired: order id to booking
BOOKED = {}


def calendar():
    days = []
    for i in range(61):
        d = TODAY + timedelta(days=i)
        # since 2027-01-02 the stores may book Saturday and Sunday too; only the holidays are closed
        closed = (d.month == 12 and d.day in (25, 26)) or (d.month == 1 and d.day in (1, 6))
        # one booking holds the whole day, 5 a day (2026-12-26)
        slots = [] if closed else [{"slot": "day", "time": "09:00", "endTime": "18:00", "capacity": 5, "free": free(d, i)}]
        days.append({"date": d.isoformat(), "slots": slots})
    return {"today": TODAY.isoformat(), "last": days[-1]["date"], "days": days}


def goods_in(on, invoices, state, lines):
    """What the gestionale loaded for an order (the program sends it, 2026-12-19): boxes ordered / loaded per item."""
    return {"on": on, "invoices": invoices, "state": state,
            "lines": [{"ean": e, "code": c, "name": nm, "ordered": o, "got": g} for e, c, nm, o, g in lines]}


GI_MELONI = goods_in(day(-5), ["FT 812"], "diff", [
    ("8000000000017", "100017", "DASH PODS 3IN1 ALPINE 31 PZ", 4, 4), ("8000000000079", "100079", "AJAX PAVIMENTI LIMONE 1 L", 6, 3),
    ("8000000000116", "100116", "SVELTO PIATTI LIMONE 930 ML", 2, 0), ("8000000000123", "100123", "PRIL GEL LIMONE 1 L", 6, 6)])
GI_BMS = goods_in(day(-3), ["DDT 4471", "DDT 4475"], "ok", [
    ("8000000000222", "100222", "SCOTTEX CARTA CUCINA 4 ROTOLI", 10, 10), ("8000000000345", "100345", "TENDERLY FAZZOLETTI 10 PZ", 8, 8)])
GI_FACCO = goods_in(day(-1), ["FT 2291"], "diff", [
    ("8000000000468", "100468", "SPUGNA ABRASIVA VERDE 3 PZ", 12, 0), ("8000000000017", "100017", "DASH PODS 3IN1 ALPINE 31 PZ", 2, 2)])


ARTICLES = ["PIATTI PIANI BIANCHI 22 CM 25 PZ", "BICCHIERI TRASPARENTI 200 CC 50 PZ", "TOVAGLIOLI 33X33 2 VELI 100 PZ", "SACCHETTI GELO MEDI 30 PZ",
            "CANDELE BIANCHE 6 PZ", "VASCHETTE ALLUMINIO 4 PORZIONI 10 PZ", "PELLICOLA TRASPARENTE 50 M", "CUCCHIAINI LEGNO 100 PZ"]


def order_lines(n, boxes):
    """The items of an order (2026-12-29: «Ordine» lists them with photo and barcode)."""
    left, out = boxes, []
    for k in range(n):
        b = left if k == n - 1 else min(left, max(1, boxes // n + (k % 3) - 1))
        left -= b
        out.append({"ean": "80%011d" % (12000 + 37 * k), "code": "1%05d" % k, "name": ARTICLES[k % len(ARTICLES)], "boxes": b, "pack": [6, 12, 270, None, 24][k % 5]})
    return out


def arrivals():
    def o(i, sup, exp, status, late=False, boxes=12, n=8, is_open=True, rec=None, booking=None, manual=False, no=None, gi=None, ent=3, on=-5, note=None):
        return {"id": i, "supplier": sup, "orderedOn": day(on), "expected": exp, "status": status, "isOpen": is_open, "late": late, "boxes": boxes,
                # order 1 also brings an item of the catalog (its page «Arrivi e vendite» shows this booking)
                "lines": order_lines(n, boxes)[:-1] + [dict(x, ean="8000000000079" if i == 1 else x["ean"]) for x in order_lines(n, boxes)[-1:]], "note": note, "receipts": [rec] if rec else [], "booking": BOOKED.get(i, booking), "manual": manual, "orderNo": no,
                "goodsIn": gi, "entityCode": ent, "store": "BMS" if ent == 0 else "SAN FILIPPO"}

    def missing(oid, sup, no, gi):
        ls = [dict(x, missing=x["ordered"] - x["got"]) for x in gi["lines"] if x["got"] < x["ordered"]]
        return {"id": oid, "supplier": sup, "orderedOn": day(-8), "orderNo": no, "on": gi["on"], "invoices": gi["invoices"], "lines": ls}
    bk = {"date": day(0), "slot": "day", "time": "09:00", "endTime": "18:00", "status": "confirmed", "id": 41, "code": "P-4790", "pallets": 2}
    bk2 = {"date": day(0), "slot": "day", "time": "09:00", "endTime": "18:00", "status": "confirmed", "id": 42, "code": "P-4801", "pallets": 0}
    return {"today": TODAY.isoformat(), "receivers": ["Anna Rossi", "Giulia Bianchi", "Marco Neri", "Paolo Verdi", "Sara Conti"],
            "suppliers": ["COLOMBO SRL", "Colombo", "COLZANI BIS", "DOPLA", "FACCO", "MELONI", "MELONI WALTER SPA", "Meloni promo", "NEW GREEN", "ZAMBETTI", "SAIS", "SAI ENERGIA SRL", "CASA SAINT", "MASAI"],
            "dock": [{"code": 3, "name": "SAN FILIPPO"}, {"code": 0, "name": "BMS"}],
            # one truck, two orders: BMS (same dock as SAN FILIPPO) and the store's own (2026-12-20)
            "open": [o(9, "COLZANI S.P.A", day(1), "confirmed", boxes=38, n=12, no="1612", ent=0, on=-13), o(10, "COLZANI S.P.A", day(1), "confirmed", boxes=6, n=3, no="1712", on=-12),
                     o(11, "MERCURY", day(0), "shipped", boxes=12, n=5, booking=bk2, ent=0, no="0912"),
                     o(1, "MELONI", day(0), "shipped", boxes=12, n=8, booking=bk, no="SF-0312-3F9A"), o(2, "BMS", day(0), "confirmed", boxes=30, n=21),
                     o(3, "SAPI", day(-2), "confirmed", late=True, boxes=6, n=4, on=-16, note="Consegna al mattino"), o(31, "GICOS", None, "confirmed", boxes=14, n=5, on=-15,
                       booking={"date": day(-1), "slot": "day", "time": "09:00", "endTime": "18:00", "status": "confirmed", "id": 40, "code": "P-4711", "pallets": 1}), o(4, "DETERGROUP", day(2), "ordered", boxes=9, n=6),
                     o(7, "NEW GREEN", None, "ordered", boxes=0, n=0, manual=True, no="13391", on=-1),
                     # enough rows to scroll: the search box stays, the rest goes (2026-12-29)
                     o(12, "ZAMBETTI", day(-6), "ordered", late=True, boxes=33, n=14, on=-20), o(13, "LATEX", day(3), "confirmed", boxes=18, n=9, on=-4),
                     o(14, "FACCO", day(4), "ordered", boxes=24, n=11, on=-3), o(15, "DOPLA", day(-1), "confirmed", late=True, boxes=40, n=16, ent=0, on=-11),
                     o(16, "GLOBO GIOCATTOLI", day(5), "ordered", boxes=15, n=7, on=-2), o(17, "SAIS", day(6), "ordered", boxes=8, n=5, ent=0, on=-2)]
                    + [o(i, sup, None, "confirmed", boxes=20, n=6, ent=e, on=-9, booking={"date": week_day(k).isoformat(), "slot": "day", "time": "09:00", "endTime": "18:00",
                         "status": "confirmed", "id": b, "code": "P-5%03d" % b, "pallets": p}) for i, e, sup, p, k, b in NEXT],
            "recent": [o(5, "MELONI", day(-6), "delivered", is_open=False, rec={"result": "full", "byName": "Giulia", "ddt": "812", "colli": 12, "at": iso(NOW - timedelta(days=6))},
                         no="SF-0412-8C21", gi=GI_MELONI),
                       o(6, "BMS", day(-4), "partial", is_open=False, rec={"result": "partial", "byName": "Marco", "ddt": "4471", "colli": 27, "note": "3 colli di candele", "at": iso(NOW - timedelta(days=4))},
                         gi=GI_BMS),
                       o(8, "FACCO", day(-2), "delivered", is_open=False, rec={"result": "full", "byName": "Lucas", "at": iso(NOW - timedelta(days=1))},
                         no="SF-1012-1D04", gi=GI_FACCO)],
            "notArrived": [missing(8, "FACCO", "SF-1012-1D04", GI_FACCO), missing(5, "MELONI", "SF-0412-8C21", GI_MELONI)]}


# ---- «Altri fornitori» (made-up): what the office published this morning, the store's lists, «Da contare»
SUPD = min(TODAY.isoweekday(), 5) if TODAY.isoweekday() < 6 else 1


def sup_plan():
    # ean, name, pack, box price, suggested, target, a day, stock, on the way, days since the last sale, sold in 90 days
    def items(n, rows):
        cat = lambda t: next((c for w, c in (("CANDEL", "FESTE|CANDELE"), ("PIATTI", "TAVOLA|USA E GETTA"), ("BICCHIERI", "TAVOLA|USA E GETTA")) if w in t), "")
        return [(["80010%02d%06d" % (n, k)] + list(r) + [None])[:12] + [cat(r[0])] for k, r in enumerate(rows)]
    main = items(1, [
        ("CANDELA PROFUMATA VANIGLIA 120 G", 12, 21.6, 2, 30, 1.6, 0, 0, 3, 148),
        ("TOVAGLIOLI 33X33 BIANCHI 50 PZ", 24, 26.4, 3, 90, 3.2, -4, 0, 1, 288),
        ("PIATTI PIANI CARTA 20 PZ", 20, 24.0, 3, 74, 2.9, 14, 0, 0, 262),
        ("BICCHIERI CARTA 200 ML 25 PZ", 30, 33.0, 2, 66, 2.1, 6, 0, 2, 190),
        ("CANNUCCE CARTA COLORATE 100 PZ", 1, 14.5, 1, 14, 0.4, 0, 0, 9, 34),
        ("TOVAGLIA TNT ROSSA 100X100 25 PZ CONFEZIONE GRANDE", 12, 58.8, 2, 30, 0.8, 5, 0, 40, 70),
        ("CANDELINE COMPLEANNO 24 PZ", 24, 19.2, 1, 40, 1.1, 18, 0, 0, 96),
        ("PALLONCINI ASSORTITI 20 PZ", 12, 15.6, 2, 26, 0.9, 2, 0, 4, 80),
        ("POSATE BAMBOO 12 PZ", 12, 23.4, 1, 14, 0.2, 1, 0, 6, 15),
        ("RUNNER ORO 30 CM X 5 M", 0, 21.0, 0, 6, 0.1, 7, 0, 12, 9),
        ("SEGNAPOSTO LEGNO 10 PZ", 8, 20.0, 0, 4, 0, 11, 0, None, 0),
        ("VASSOIO ARGENTO 35 CM", 10, 12.5, 0, 12, 0.3, 4, 10, 3, 28),
        # new and never sold here (column 11 = since when it is in the Griglia)
        ("CANDELA LED PILASTRO AVORIO 10 CM", 18, 27.0, 0, 0, 0, 0, 0, None, 0, day(-2)),
        ("PORTATOVAGLIOLI BAMBOO", 24, 33.6, 0, 0, 0, 0, 0, None, 0, "")])
    if SUP_STATE[0] == "prop-yes":     # what the store proposed is in the Griglia now
        main.append(["8000061065491", "COVER SCOPA MICROFIBRA LISCIA", 12, 28.8, 0, 6, 0.4, 0, 0, 3, 36])
    pet = items(2, [("CROCCHETTE GATTO POLLO 1,5 KG", 6, 32.4, 3, 20, 0.7, 2, 0, 1, 61), ("BOCCONCINI CANE MANZO 1250 G", 12, 17.4, 4, 50, 2.2, 6, 0, 0, 201),
                    ("LETTIERA BENTONITE 5 KG", 4, 9.8, 6, 30, 1.5, 7, 0, 0, 133)])
    few = items(3, [("SPUGNA ABRASIVA 3 PZ", 24, 16.8, 2, 50, 1.9, 3, 0, 1, 170), ("GUANTI LATTICE M", 12, 10.8, 1, 16, 0.6, 5, 0, 2, 52)])
    none = items(4, [("ZERBINO COCCO 40X70", 5, 27.5, 0, 4, 0.1, 6, 0, 8, 7)])
    eur = lambda v: {"unit": "eur", "value": v}
    # «sh…»: ordered together with other stores through BMS, this store has its own minimum
    bms = {"how": "bms", "share": 405, "group": [1, 2, 3, 5]} if SUP_STATE[0].startswith("sh") else {"how": "direct"}
    return {"date": day(0), "suppliers": [
        {"key": "LABRIANTINA", "name": "LA BRIANTINA", "day": SUPD, "min": eur(650), "items": main, **bms},
        {"key": "MORANDO", "name": "MORANDO", "day": SUPD, "min": {"unit": "colli", "value": 12}, "items": pet},
        {"key": "GICOS", "name": "GICOS IMPORT EXPORT", "day": SUPD, "min": eur(400), "items": few, "how": "wait"},
        {"key": "HARMONY", "name": "HARMONY", "day": SUPD, "min": None, "items": items(5, [("COLLA STICK 20 G", 24, 14.4, 2, 40, 1.4, 1, 0, 1, 120)])},
        {"key": "COLOMBO", "name": "COLOMBO", "day": SUPD, "min": eur(300), "items": none},
        {"key": "MELICONI", "name": "MELICONI", "day": SUPD % 5 + 1, "min": eur(500), "items": items(6, [("SCOPA INTERNI", 12, 30.0, 2, 26, 0.8, 1, 0, 2, 70)])},
        {"key": "SAIS", "name": "SAIS", "day": SUPD % 5 + 1, "min": None, "items": none},
        {"key": "LINDT", "name": "LINDT", "day": (SUPD + 1) % 5 + 1, "min": eur(800), "items": items(7, [("TAVOLETTA FONDENTE 100 G", 20, 38.0, 4, 90, 3.3, 12, 0, 0, 300)])},
        {"key": "MONDO", "name": "MONDO", "day": (SUPD - 2) % 5 + 1, "min": eur(250), "items": items(8, [("PALLA GOMMA 23 CM", 12, 25.2, 2, 20, 0.6, 0, 0, 2, 55)])}]}


def sup_line(ean, name, boxes, ok=True, reason=None, by="TC22 S.FILIPPO"):
    return {"ean": ean, "name": name, "boxes": boxes, "ok": ok, "reason": reason, "by": by, "at": iso(NOW - timedelta(hours=1))}


def sup_view(q):
    def l(i, sup, status, lines=(), sent=(), office=None):
        return {"id": i, "entityCode": 3, "supplier": sup, "status": status, "lines": list(lines), "sent": list(sent),
                "sentAt": iso(NOW - timedelta(hours=2)) if status != "draft" else None, "sentBy": "TC22 S.FILIPPO" if status != "draft" else None,
                "office": office, "officeAt": iso(NOW - timedelta(minutes=40)) if office else None, "updatedAt": iso(NOW)}
    hs = [sup_line("8001005000000", "COLLA STICK 20 G", 2)]
    v = {"planAt": day(0) + {"prop-yes": "T06"}.get(SUP_STATE[0], "T07" if SUP_STATE[0].startswith("sh") else "T05") + ":00:00.000Z", "lists": [l(7, "HARMONY", "sent", hs, hs)],
         "toCount": [{"ean": "8001001000005", "name": "TOVAGLIA TNT ROSSA 100X100 25 PZ CONFEZIONE GRANDE", "by": "TC22", "at": iso(NOW - timedelta(hours=3))},
                     {"ean": "8001001000001", "name": "TOVAGLIOLI 33X33 BIANCHI 50 PZ", "by": "TC22", "at": iso(NOW - timedelta(hours=4))}]}
    # find=… of the page: what became of the list of LA BRIANTINA
    st = SUP_STATE[0]
    ln = [sup_line("8001001000000", "CANDELA PROFUMATA VANIGLIA 120 G", 2), sup_line("8001001000002", "PIATTI PIANI CARTA 20 PZ", 4), sup_line("8001001000003", "BICCHIERI CARTA 200 ML 25 PZ", 2)]
    if st == "draft":
        v["lists"].append(l(8, "LABRIANTINA", "draft", ln[:2] + [sup_line("8001001000009", "RUNNER ORO 30 CM X 5 M", 1, True, "Più spazio a scaffale")]))
    elif st == "all":
        v["lists"].append(l(8, "LABRIANTINA", "draft", ln))
    elif st == "full":   # over the minimum order
        v["lists"].append(l(8, "LABRIANTINA", "draft", [dict(x, boxes=10) for x in ln]))
    elif st == "sh-ok":    # over the share, below the minimum of an order of its own
        v["lists"].append(l(8, "LABRIANTINA", "draft", [dict(x, boxes=5) for x in ln] + [sup_line("8001001000007", "PALLONCINI ASSORTITI 20 PZ", 2)]))
    elif st in ("sh", "sh-low"):
        v["lists"].append(l(8, "LABRIANTINA", "draft", ln if st == "sh-low" else []))
    elif st in ("sh-sent", "sh-later"):
        x = l(8, "LABRIANTINA", "sent", [dict(y, boxes=5) for y in ln], [dict(y, boxes=5) for y in ln])
        v["lists"].append(dict(x, via="bms", sentAt=iso(NOW - timedelta(days=8 if st == "sh-later" else 0, hours=2))))
        v["groupSent"] = {"LABRIANTINA": [2, 3, 5]}
    elif st and not st.startswith("prop"):
        office = {"ordered": {"by": "Ufficio", "lines": {"8001001000002": {"boxes": 3, "note": "Solo 3 disponibili"}}}, "bms": {"by": "Ufficio", "via": "bms"},
                  "waiting": {"by": "Ufficio", "missing": "€180"}, "refused": {"by": "Ufficio", "reason": "Il fornitore è chiuso fino al 7 gennaio"}}.get(st)
        v["lists"].append(l(8, "LABRIANTINA", "ordered" if st == "bms" else st, [] if st in ("ordered", "bms") else ln, ln, office))
    # what the scanner sent since the page was opened
    for sup, o in SUP_POSTED.items():
        x = next((y for y in v["lists"] if y["supplier"] == sup), None)
        if x is None:
            v["lists"].append(x := l(9, sup, "draft"))
        x["lines"] = [y for y in x["lines"] if y["ean"] not in o["lines"]] + [sup_line(y["ean"], y["name"], y["boxes"], y["ok"], y.get("reason")) for y in o["lines"].values() if not y.get("remove")]
        if o["action"]:
            x.update({"status": "sent" if o["action"] == "send" else "none", "via": o.get("via"), "sentAt": iso(NOW), "sentBy": "TC22 S.FILIPPO",
                      "sent": o["sent"] if o["action"] == "send" else []})
    for x in v["lists"]:
        if x.get("via") == "bms":
            v.setdefault("groupSent", {}).setdefault(x["supplier"], [3])
    v["toCount"] = [y for y in v["toCount"] + SUP_COUNT[0] if y["ean"] not in SUP_COUNT[1]]
    if q.get("have", [""])[0] != v["planAt"]:
        v["plan"] = sup_plan()
    return v


def proposals():
    """What the store proposed for an item in no Griglia: «prop-…» states of the pages, and what the scanner sent."""
    def r(i, ean, name, sup, grid=True, boxes=1, status="open", kind="", answer=""):
        return {"id": i, "ean": ean, "name": name, "kind": "off", "reason": "other", "boxes": boxes, "hasPhoto": False, "status": status, "answerKind": kind,
                "note": ("Da aggiungere in Griglia" if grid else "Da ordinare senza Griglia") + " · fornitore: " + sup, "answer": answer, "addedToList": False,
                "storeReply": "", "seenAt": iso(NOW) if i in SUP_SEEN else None, "createdAt": iso(NOW - timedelta(hours=1)), "updatedAt": iso(NOW),
                "handledAt": iso(NOW - timedelta(minutes=5)) if status == "answered" else None, "messages": []}
    cover = ("8000061065491", "COVER SCOPA MICROFIBRA LISCIA")
    st = SUP_STATE[0]
    out = {"prop-sent": [r(61, *cover, "LA BRIANTINA")], "prop-yes": [r(62, *cover, "LA BRIANTINA", status="answered", kind="direct")],
           "prop-no": [r(63, *cover, "SAIS", status="answered", kind="no", answer="Sais non ha questo articolo in listino.")],
           "prop-asked": [r(64, "8009629059132", "PIASTRINE ZINCATE 67X40", "MASIDEF", grid=False)]}.get(st, [])
    return out + [dict(r(70 + k, b["ean"], b["name"], ""), note=b.get("note", ""), boxes=b.get("boxes")) for k, b in enumerate(SUP_ASKED)]


SUP_SEEN = set()
SUP_ASKED = []
SUP_STATE = [""]
SUP_POSTED = {}
SUP_COUNT = [[], []]


def product_sales(d30s, mine, codes=(3, 1, 2, 4, 5), names=("SAN FILIPPO", "FOIANO", "MARLIA", "SAN MARCO", "SAN CONCORDIO")):
    """24 months (oldest first, the last = this month so far) per store; a store sells about d30 a month."""
    out = []
    for code, name, d, me in zip(codes, names, d30s, mine):
        months = [max(0, round(d * (0.7 + 0.5 * ((k * 7 + code) % 5) / 4) * (1.4 if k % 12 in (5, 6, 11) else 1))) for k in range(24)]
        months[-1] = round(d * TODAY.day / 30)
        out.append({"code": code, "name": name, "months": months, "d30": d, "mine": me})
    return out


def other_product():
    """Any product outside DETERSIVI (the store scans it on the home): price, stock and sales of every store."""
    return {"ean": "8003670000015", "code": "209311", "name": "TELO MICROFIBRA CUCINA 3 PZ", "dept": "CASALINGHI", "supplier": "S.N.COMMERCIALE DI NOEMI FUSCHILO E C. SAS",
            "price": 3.99, "promo": None, "promoEnd": None, "dataDate": (TODAY - timedelta(days=1)).isoformat(),
            "stock": [{"code": 3, "name": "SAN FILIPPO", "qty": 7, "mine": True}, {"code": 1, "name": "FOIANO", "qty": 12, "mine": False},
                      {"code": 2, "name": "MARLIA", "qty": 31, "mine": False}, {"code": 4, "name": "SAN MARCO", "qty": 0, "mine": False},
                      {"code": 5, "name": "SAN CONCORDIO", "qty": 4, "mine": False}],
            "sales": product_sales([11, 18, 25, 0, 3], [True, False, False, False, False]), "salesMonth": TODAY.strftime("%Y-%m")}


class H(BaseHTTPRequestHandler):
    def send(self, obj, status=200):
        b = json.dumps(obj).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(b)))
        self.end_headers()
        self.wfile.write(b)

    def store(self):
        h = self.headers.get("X-Store")
        return int(h) if h and h.strip().lstrip("-").isdigit() else STORE[0]

    def route(self):
        p = self.path.split("?")[0]
        if self.command == "DELETE" and p.startswith("/api/scanner/arrivals/"):
            BOOKED.pop(int(p.split("/")[-2]), None)
            return self.send({"ok": True})
        if self.command == "POST" and p.startswith("/api/scanner/arrivals/"):
            if p.endswith("/booking"):
                b = json.loads(getattr(self, "body", b"") or b"{}")
                if b.get("date"):
                    BOOKED[int(p.split("/")[-2])] = {"date": b["date"], "slot": "day", "time": "09:00", "endTime": "18:00", "status": "confirmed",
                                                     "id": 77, "code": "P-4821", "pallets": b.get("pallets", 0), "parcels": b.get("colli", 0)}
                return self.send({"id": 77, "code": "P-4821", "date": day(1), "slot": "day", "moved": False, "orders": [9, 10]})
            if p.endswith("/manual"):
                return self.send({"id": 99, "extId": "NEG-3-TEST"})
            return self.send({"id": 501, "result": "full", "repeated": False})
        if p == "/api/scanner/pair":
            BOOKED.clear()
            if getattr(self, "body", b"").find(b'"GESTIONE"') >= 0:
                # a manager scanner: switches between the stores and BMS, no store chosen yet
                STORE[0] = 3
                return self.send({"token": "test-token", "device": {"name": "Gestione · Luca", "entityCode": None, "kind": "manager",
                                                                     "stores": [1, 2, 3, 4, 5, 0], "currentStore": None}})
            if getattr(self, "body", b"").find(b'"BMS"') >= 0:
                STORE[0] = 0
                return self.send({"token": "test-token", "device": {"name": "TC22 BMS", "entityCode": 0}})
            STORE[0] = 3
            return self.send({"token": "test-token", "device": {"name": "TC22 S.FILIPPO", "entityCode": 3}})
        if p == "/api/scanner/bms":
            return self.send(bms())
        if p == "/api/scanner/stores":
            def st(code, status="draft", items=0, at=None, pick=0, recv=0):
                return {"store": code, "list": {"status": status, "items": items, "boxes": items * 2, "submittedAt": at},
                        "transfers": {"toPick": pick, "toReceive": recv}}
            return self.send({"current": None, "stores": [
                st(1, items=12, recv=1), st(2, items=31, pick=2), st(3), st(4, "submitted", 18, iso(NOW - timedelta(days=1))),
                st(5, items=4), {"store": 0, "bms": {"open": 3, "todo": 41}}]})
        if p.startswith("/api/scanner/bms/"):
            return self.send({"id": 1, "repeated": False, "split": bms()["open"][0]})
        if p == "/api/scanner/catalog":
            return self.send(catalog())
        if p.startswith("/api/scanner/list"):
            v = list_view()
            v["requests"] += proposals()
            return self.send(v)
        if p == "/api/scanner/requests" and self.command == "POST":
            SUP_ASKED.append(json.loads(self.body))
            return self.send(proposals()[-1])
        if p.startswith("/api/scanner/requests/"):
            SUP_SEEN.add(int(p.split("/")[4]))
            return self.send((proposals() or list_view()["requests"])[0])
        if p == "/api/scanner/history":
            v = list_view()
            return self.send({"lists": [v["previous"]]})
        if p == "/api/scanner/transfers/made":
            return self.send(made(self.store()) if self.command == "GET" else {"id": 41})
        if p.startswith("/api/scanner/transfers/made/"):
            return self.send({"id": 43, "ok": True})
        if p == "/api/scanner/transfers/draft":
            d = new_draft(self.store())
            if "id=43" in self.path:      # a «Modifica» of «Scaffale candele»
                d.update({"id": 43, "name": "Scaffale candele", "mine": True, "owner": "Marco",
                          "editing": {"at": iso(NOW - timedelta(hours=2)), "by": "Ronaldo", "stores": [2, 4], "pieces": 205, "locked": None, "listed": True}})
            else:
                d.update({"id": 41, "name": "Riordino Natale", "mine": True, "owner": "Marco", "editing": None})
            return self.send(d)
        if p == "/api/scanner/transfers/draft/submit":
            return self.send({"transfers": [{"id": 31, "to": 2}, {"id": 32, "to": 4}], "repeated": False})
        if p == "/api/scanner/transfers":
            return self.send(transfers(self.store()))
        if p == "/api/scanner/arrivals":
            return self.send(arrivals())
        if p == "/api/scanner/product":
            if "ean=8003670000015" in self.path:
                return self.send(other_product())
            if "ean=8001234567890" in self.path:
                return self.send({"error": "NOT_FOUND"}, 404)
            if "ean=8000061065491" in self.path:
                return self.send(other_product() | {"ean": "8000061065491", "code": "300812", "name": "COVER SCOPA MICROFIBRA LISCIA", "supplier": "LA BRIANTINA S.R.L.", "pack": 12})
            if "ean=8001999000017" in self.path:      # in no list, of a supplier of the head office
                return self.send(other_product() | {"ean": "8001999000017", "code": "300955", "name": "GEL DOCCIA MENTA 250 ML", "supplier": "HENKEL DIRETTO S.R.L.", "pack": 6})
            if "ean=8009629059132" in self.path:
                return self.send(other_product() | {"ean": "8009629059132", "code": "300901", "name": "PIASTRINE ZINCATE 67X40", "supplier": "MASIDEF S.R.L."})
            return self.send({"salesMonth": TODAY.strftime("%Y-%m"), "sales": product_sales([14, 30, 9, 6, 2], [True, False, False, False, False]),
                              "ean": "8000000000017", "code": "173783", "name": "SVELTO PIATTI LIMONE 1L", "dept": "DETERSIVI", "supplier": "SACAR DISTRIBUZIONE S.A.S.DI CARDUCCI DANIELE, ANDREA & C.", "pack": 12,
                              # purchase price: the platform sends it only to a manager scanner (it says its store in X-Store)
                              "cost": 1.125 if self.headers.get("X-Store") else None,
                              "price": 2.49, "promo": 1.99, "promoEnd": (TODAY + timedelta(days=6)).isoformat(), "dataDate": (TODAY - timedelta(days=1)).isoformat(),
                              "stock": [{"code": 3, "name": "SAN FILIPPO", "qty": 14, "mine": self.store() == 3}, {"code": 0, "name": "BMS", "qty": 120, "mine": self.store() == 0},
                                        {"code": 1, "name": "FOIANO", "qty": 6, "mine": False}, {"code": 2, "name": "MARLIA", "qty": 0, "mine": False},
                                        {"code": 4, "name": "SAN MARCO", "qty": 22, "mine": False}, {"code": 5, "name": "SAN CONCORDIO", "qty": 3, "mine": False}]})
        if p == "/api/scanner/products":
            q = parse_qs(urlparse(self.path).query).get("q", [""])[0]
            found = [{"ean": "8001090213465", "code": "198486", "name": "DASH LIQUIDO 23 LAV", "dept": "DETERSIVI"},
                     {"ean": "8001090000011", "code": "198490", "name": "DASH POLVERE 50 MIS", "dept": "DETERSIVI"},
                     {"ean": "8001090000028", "code": "198491", "name": "DASH PODS 3IN1 30 PZ", "dept": "DETERSIVI"}]
            return self.send({"items": [x for x in found if q in x["ean"]] if q.isdigit() else found})
        if p.startswith("/api/scanner/suppliers"):
            q = parse_qs(urlparse(self.path).query, keep_blank_values=True)
            if "test" in q:
                SUP_STATE[0] = q["test"][0]
                SUP_POSTED.clear()
                SUP_SEEN.clear()
                SUP_ASKED.clear()
                SUP_COUNT[:] = [[], []]
            if self.command == "POST":
                b = json.loads(self.body or b"{}")
                if p.endswith("/count"):
                    if max(len(b["add"]), len(b["remove"])) > 200 or not all(e.isdigit() and len(e) <= 20 for e in [x["ean"] for x in b["add"]] + b["remove"]):
                        return self.send({"error": {"code": "VALIDATION", "message": "Dati non validi"}}, 400)   # like the platform
                    SUP_COUNT[0] += [{"ean": x["ean"], "name": x["name"], "by": "TC22", "at": iso(NOW)} for x in b["add"]]
                    SUP_COUNT[1] += b["remove"]
                else:
                    o = SUP_POSTED.setdefault(b["supplier"], {"lines": {}, "action": None, "sent": []})
                    for x in b["lines"]:
                        o["lines"][x["ean"]] = x
                    if b.get("action"):
                        o["action"] = b["action"]
                        o["via"] = b.get("via")
                        x = next((y for y in sup_view({})["lists"] if y["supplier"] == b["supplier"]), {"lines": []})
                        o["sent"] = [dict(y) for y in x["lines"] if y["ok"] and y["boxes"] > 0]
                q = {"have": [b.get("have", "")]}
            return self.send(sup_view(q))
        if p == "/api/scanner/arrivals/calendar":
            return self.send(calendar())
        return self.send({"error": "NOT_FOUND"}, 404)

    do_GET = route
    do_PUT = route
    do_DELETE = route

    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0)
        self.body = self.rfile.read(n) if n else b""
        self.route()

    def log_message(self, *a):
        sys.stderr.write("fake-server " + (a[0] % a[1:]) + "\n")


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1]) if len(sys.argv) > 1 else 8080), H).serve_forever()
