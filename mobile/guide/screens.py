"""
Pictures of the scanner's «Novità e guida» (what changed in the update and how to use it).

Each picture is a faithful mock-up of the real screen (same colours, sizes and words as the app) with numbered
markers; the app shows it with the numbered explanations (Guide.kt). Redraw after a change of the screens:

    python mobile/guide/screens.py        → mobile/app/src/main/res/drawable-nodpi/guide_*.webp

Needs Python playwright (Chromium) and Pillow.
"""
import io
import os
import sys

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "app", "src", "main", "res", "drawable-nodpi")

CSS = """
*{box-sizing:border-box;margin:0;padding:0}
body{width:360px;height:700px;overflow:hidden;background:#F3F5F9;font-family:Roboto,'Noto Sans',Arial,sans-serif;color:#0B1220;font-size:13px;line-height:1.3;position:relative}
.nav{background:#0B1220;color:#fff;padding:12px 14px;display:flex;align-items:center;gap:10px}
.back{width:34px;height:34px;border-radius:10px;background:#16213A;display:grid;place-items:center;font-size:20px;color:#fff;flex:none}
.t{font-weight:700;font-size:17px}.s{font-size:12px;color:#9AA6BF}
.grow{flex:1;min-width:0}
.pill{font-size:12px;font-weight:700;padding:5px 10px;border-radius:999px;background:#4A3A10;color:#FFC857;white-space:nowrap}
.sec{display:flex;justify-content:space-between;padding:9px 16px 6px;font-size:12px;letter-spacing:.06em;font-weight:700;color:#5B6478}
.sec.am{color:#7A5300;background:#FFF8E6}
.ln{display:flex;gap:10px;align-items:center;padding:8px 10px 8px 14px;background:#fff;border-bottom:1px solid #E1E6EF}
.ph{width:42px;height:42px;border-radius:9px;background:#EEF2F8;border:1px solid #E1E6EF;flex:none;display:grid;place-items:center;font-weight:700;font-size:11px;color:#5B6478}
.ph.g{box-shadow:inset 3px 0 0 #0E9F6E}.ph.o{box-shadow:inset 3px 0 0 #C2410C}.ph.b{box-shadow:inset 3px 0 0 #2F6BFF}
.mid{flex:1;min-width:0}
.nm{font-weight:600;font-size:14px;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden}
.sb{font-size:12px;color:#5B6478;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;margin-top:2px}
.am{color:#7A5300;font-weight:600}.gr{color:#0B6B4B;font-weight:700}.bl{color:#1D4FD8;font-weight:700}.or{color:#C2410C;font-weight:700}
.mono{font-family:'Roboto Mono',monospace}
.step{display:flex;align-items:center;border:1px solid #D5DBE6;border-radius:10px;height:32px;flex:none;background:#fff;width:108px;justify-content:space-between}
.step span{width:30px;text-align:center;color:#2F6BFF;font-weight:700;font-size:17px}.step b{font-family:'Roboto Mono',monospace;font-size:14px}
.foot{position:absolute;left:0;right:0;bottom:0;background:#fff;padding:10px 14px 12px;border-top:1px solid #E1E6EF}
.btn{border-radius:14px;height:48px;display:flex;align-items:center;justify-content:center;gap:8px;font-weight:700;font-size:15px;color:#fff;background:#2F6BFF}
.btn.green{background:#0E9F6E}
.card{background:#fff;border:1px solid #E1E6EF;border-radius:16px;margin:10px 14px;padding:12px 14px}
.cap{font-size:11px;letter-spacing:.06em;font-weight:700;color:#5B6478;display:flex;justify-content:space-between;margin-bottom:8px}
.big{font-family:'Roboto Mono',monospace;font-weight:700;font-size:30px}
.kv{display:flex;gap:6px;margin-top:10px}.kv>div{flex:1;background:#F3F5F9;border-radius:10px;padding:6px 8px}
.kv .l{font-size:11px;color:#5B6478}.kv .v{font-family:'Roboto Mono',monospace;font-weight:700;font-size:15px}
.row{display:flex;justify-content:space-between;padding:4px 0;font-size:14px}
.tl{display:flex;gap:10px;padding:8px 0;border-bottom:1px solid #E1E6EF;align-items:center}.tl:last-child{border:0}
.bars{display:flex;align-items:flex-end;gap:4px;height:70px}.bars i{flex:1;background:#C9D7FF;border-radius:3px 3px 0 0;display:block}.bars i.cur{background:#2F6BFF}
.mon{display:flex;gap:4px;font-size:10px;color:#8A93A6;margin-top:3px}.mon span{flex:1;text-align:center}
.bub{max-width:80%;border-radius:16px;padding:8px 12px;font-size:14px;margin:6px 12px}
.me{margin-left:auto;background:#2F6BFF;color:#fff}.of{background:#fff;border:1px solid #E1E6EF}
.bub .w{font-size:11px;opacity:.75;margin-top:3px}
.chips{display:flex;gap:6px;overflow:hidden;padding:0 14px}
.chip{border:1px solid #D5DBE6;background:#fff;border-radius:999px;padding:7px 12px;font-weight:600;font-size:13px;white-space:nowrap}
.field{border:2px solid #2F6BFF;border-radius:14px;padding:10px 12px;min-height:58px;font-size:15px;margin:8px 14px 0}
.tools{display:flex;gap:8px;align-items:center;padding:10px 14px}
.tool{border:1px solid #D5DBE6;border-radius:12px;height:42px;padding:0 12px;display:flex;align-items:center;gap:6px;font-weight:700;font-size:13px;background:#fff}
.send{margin-left:auto;background:#2F6BFF;color:#fff;border-radius:14px;height:42px;padding:0 18px;display:flex;align-items:center;font-weight:700;font-size:15px}
.seg{display:flex;background:#fff;border-bottom:1px solid #E1E6EF}
.seg div{flex:1;text-align:center;padding:10px 2px 8px;font-weight:600;color:#5B6478;font-size:13px;border-bottom:3px solid transparent}
.seg .on{color:#0B1220;border-color:#2F6BFF;font-weight:700}
.addb{background:#2F6BFF;color:#fff;border-radius:9px;padding:7px 10px;font-weight:700;font-size:12px}
.kbd{position:absolute;left:0;right:0;bottom:0;height:210px;background:#D3D8E0;display:grid;place-items:center;color:#7A8394;font-size:12px}
.hero{padding:16px;color:#fff}
.mk{position:absolute;width:30px;height:30px;border-radius:50%;background:#F5A524;color:#0B1220;font-weight:800;font-size:16px;
    display:grid;place-items:center;border:3px solid #fff;box-shadow:0 2px 8px rgba(11,18,32,.35);z-index:9}
.ring{position:absolute;border:3px solid #F5A524;border-radius:14px;z-index:8;box-shadow:0 0 0 4px rgba(245,165,36,.18)}
"""


def mk(n, x, y):
    return f'<div class="mk" style="left:{x}px;top:{y}px">{n}</div>'


def ring(x, y, w, h, r=14):
    return f'<div class="ring" style="left:{x}px;top:{y}px;width:{w}px;height:{h}px;border-radius:{r}px"></div>'


def ln(ph, cls, name, sub, sub_cls="", right="", mk_=None):
    at = f' data-mk="{mk_}"' if mk_ else ""
    return (f'<div class="ln"{at}><div class="ph {cls}">{ph}</div><div class="mid"><div class="nm">{name}</div>'
            f'<div class="sb {sub_cls}">{sub}</div></div>{right}</div>')


STEP = lambda n: f'<div class="step"><span>−</span><b>{n}</b><span>+</span></div>'

SCREENS = {}

# 1 · search by name
SCREENS["guide_search"] = (
    '<div class="nav" style="padding:10px 12px"><div data-mk="1" style="flex:1;display:flex;align-items:center;gap:8px;background:#fff;'
    'border-radius:12px;height:44px;padding:0 6px 0 12px;color:#0B1220"><span style="color:#8A93A6;font-size:18px">⌕</span>'
    '<span style="flex:1;font-weight:600;font-size:15px">svelto</span><span style="color:#8A93A6">✕</span>'
    '<span class="addb" style="padding:9px 14px;font-size:14px">Cerca</span></div></div>'
    '<div class="sec">7 ARTICOLI</div><div style="margin:0 14px;border:1px solid #E1E6EF;border-radius:14px;overflow:hidden">'
    + ln("SV", "g", "SVELTO PIATTI LIMONE 1000 ML", "● Ordinabile", "gr", mk_=2)
    + ln("SV", "g", "SVELTO PIATTI ACETO 1000 ML X 3 PZ", "● Ordinabile", "gr")
    + ln("SV", "b", "SVELTO PIATTI 980 ML X 3 PZ", "● Sostituito da SVELTO 1000 ML x 3", "bl")
    + ln("SV", "o", "SVELTO GEL LAVASTOVIGLIE 30 LAV", "● Non in Griglia · solo urgenze", "or")
    + '</div>'
)

# 2 · list in sections
SCREENS["guide_list"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">Lista sett. 48</div>'
    '<div class="s">38 articoli · 74 colli · chiude dom</div></div><span class="pill">2 da contare</span></div>'
    '<div class="sec am" data-mk="1"><span>DA CONTROLLARE · 2</span><span>⌄</span></div>'
    + ln("SV", "g", "SVELTO PIATTI LIMONE 1000 ML", "Consigliati 4 · ne metti 40", "am", STEP(40))
    + ln("DX", "g", "DIXAN LAV. 40 MISURINI", "Già in arrivo 2 colli", "am", STEP(2))
    + '<div class="sec" data-mk="2"><span>GRIGLIA · 30</span><span>74 colli ⌄</span></div>'
    + ln("CC", "g", "COCCOLINO DILUITO 50 LAV", "4 pz/collo · 8 pz", "", STEP(2))
    + ln("LY", "g", "LYSOFORM CLASSICO 40 LAV", "6 pz/collo · 6 pz", "", STEP(1))
    + ln("ML", "g", "MASTROLINDO LIMONE 1000 ML", "12 pz/collo · 36 pz", "", STEP(3))
    + '<div class="sec"><span>NON IN GRIGLIA · 3</span><span>›</span></div>'
    + '<div class="sec"><span>SOSTITUTI · 2</span><span>›</span></div>'
    + '<div class="foot"><div class="btn" data-mk="3">➤ Invia la lista · 74 colli</div></div>'
)

# 3 · ask the office
SCREENS["guide_ask"] = (
    '<div style="position:absolute;inset:0;background:rgba(11,18,32,.45)"></div>'
    '<div style="position:absolute;left:8px;right:8px;bottom:8px;background:#fff;border-radius:24px;overflow:hidden">'
    '<div style="display:flex;gap:10px;align-items:center;padding:14px 12px 10px 16px;border-bottom:1px solid #E1E6EF">'
    '<div class="ph">NI</div><div class="mid"><div class="nm">NICKY MAGIA NATALE 4 ROT.</div>'
    '<div class="sb" style="font-weight:700">Chiedi all\'ufficio acquisti</div></div><div style="font-size:18px;color:#5B6478">✕</div></div>'
    '<div style="padding:10px 0 0"><div class="chips" data-mk="1"><div class="chip" style="white-space:normal;border-radius:14px">C\'è un articolo che lo sostituisce o tolgo questo prodotto dallo scaffale?</div>'
    '</div></div>'
    '<div class="field" data-mk="2">C\'è un articolo che lo sostituisce o tolgo questo prodotto dallo scaffale?<span style="color:#2F6BFF">|</span></div>'
    '<div class="tools" data-mk="3"><div class="tool">▣ 2 colli</div><div class="tool">◉ Foto</div><div class="send">Invia ➤</div></div></div>'
)

# 4 · requests list + conversation
SCREENS["guide_requests"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">NICKY MAGIA NATALE 4 ROT.</div>'
    '<div class="s" style="color:#FFC857">L\'ufficio ti ha chiesto qualcosa</div></div></div>'
    '<div style="padding:8px 0" data-mk="1">'
    '<div class="bub me">Finito da 2 settimane, i clienti lo chiedono<div class="w">Tu · 25/11 10:12 · 2 colli</div></div>'
    '<div class="bub of" style="background:#FFF4DB;border-color:#F5D78E">È il formato nuovo da 6 rotoli? Mandaci una foto dell\'etichetta.<div class="w">Ufficio acquisti · 25/11 15:40</div></div>'
    '<div class="bub me">📷 Foto · sì, da 6<div class="w">Tu · 26/11 09:02</div></div>'
    '<div class="bub of" style="background:#DCF7EC;border-color:#DCF7EC">Sì, in lista: 2 colli da MELONI.<div class="w">Ufficio acquisti · 26/11 11:15</div></div>'
    '</div>'
    '<div style="position:absolute;left:0;right:0;bottom:0;background:#fff;border-top:1px solid #E1E6EF;padding:10px 14px">'
    '<div class="sec" style="padding:0 0 8px">DALLA HOME</div>'
    '<div data-mk="2" style="display:flex;gap:10px;align-items:center;border:1px solid #F5D78E;background:#FFF4DB;border-radius:16px;padding:10px 12px">'
    '<div style="width:34px;height:34px;border-radius:10px;background:#F5A524;display:grid;place-items:center;color:#fff;font-weight:800">?</div>'
    '<div class="mid"><div style="font-weight:700;font-size:14px">Richieste all\'ufficio</div>'
    '<div class="sb am">1 risposta da leggere · 2 in attesa</div></div><span style="color:#8A93A6">›</span></div></div>'
)

# 5 · In negozio
SCREENS["guide_instore"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">In negozio · FOIANO</div>'
    '<div class="s">DIXAN LAV. 40 MISURINI</div></div></div>'
    '<div class="card" data-mk="1"><div class="cap"><span>GIACENZA</span><span style="font-weight:500">dati del 28/11</span></div>'
    '<div><span class="big">6</span> <span style="color:#5B6478">pz · bastano 9 giorni</span></div>'
    '<div class="kv"><div><div class="l">Venduti 30 gg</div><div class="v">20</div></div><div><div class="l">Ultima vendita</div>'
    '<div class="v">ieri</div></div><div><div class="l">In arrivo</div><div class="v" style="color:#2F6BFF">2 colli</div></div></div></div>'
    '<div class="card" data-mk="2"><div class="cap"><span>CONTROLLA LA GIACENZA</span></div>'
    '<div class="row"><span style="color:#5B6478">Arrivati il 12/11/26 · MELONI</span><b class="gr">+24</b></div>'
    '<div class="row"><span style="color:#5B6478">Venduti da allora</span><b>−18</b></div>'
    '<div class="row" style="border-top:1px solid #E1E6EF;margin-top:4px;padding-top:6px"><b>A sistema adesso</b><b>6 pz</b></div>'
    '<div style="border:1px solid #C6D5FF;color:#1D4FD8;border-radius:12px;text-align:center;padding:10px;font-weight:700;margin-top:8px">Conta e segnala la giacenza</div></div>'
    '<div class="card" data-mk="3"><div class="cap"><span>ARRIVI</span><span style="font-weight:500">ultimi 12 mesi</span></div>'
    '<div class="tl"><span class="mono" style="width:70px">12/11/26</span><span class="grow">MELONI<br><small style="color:#5B6478">Fornitore</small></span><b class="gr">+24 pz</b></div>'
    '<div class="tl"><span class="mono" style="width:70px">15/10/26</span><span class="grow">S.MARCO<br><small style="color:#5B6478">Trasferimento</small></span><b class="gr">+6 pz</b></div></div>'
    '<div class="card" data-mk="4"><div class="cap"><span>VENDUTI AL MESE</span><span style="font-weight:500">media 21 pz</span></div>'
    '<div class="bars"><i style="height:40%"></i><i style="height:52%"></i><i style="height:38%"></i><i style="height:61%"></i>'
    '<i style="height:48%"></i><i style="height:70%"></i><i style="height:95%"></i><i style="height:55%"></i><i style="height:44%"></i>'
    '<i style="height:58%"></i><i style="height:63%"></i><i class="cur" style="height:50%"></i></div>'
    '<div class="mon"><span>D</span><span>G</span><span>F</span><span>M</span><span>A</span><span>M</span><span>G</span><span>L</span>'
    '<span>A</span><span>S</span><span>O</span><span>N</span></div></div>'
)

# 6 · substitute: numbers of the old item too
SCREENS["guide_substitute"] = (
    '<div class="nav"><div class="back">‹</div><div class="t" style="font-size:15px">FOIANO <span style="color:#9AA6BF;font-weight:400">· sett. 48</span></div></div>'
    '<div class="hero" style="background:#2F6BFF"><div style="font-size:26px;font-weight:800;letter-spacing:.02em">SOSTITUITO</div>'
    '<div style="opacity:.9;font-size:13px">Questo codice non c\'è più · ordina il nuovo</div></div>'
    '<div style="padding:14px 18px">'
    '<div data-mk="1" style="border:1.5px dashed #C4CCDA;background:#EEF1F6;border-radius:16px;padding:10px 12px;display:flex;gap:12px;align-items:center">'
    '<div class="ph" style="opacity:.6">SV</div><div class="mid"><div style="font-size:10px;font-weight:700;color:#5B6478">HAI SCANSIONATO · NON PIÙ IN VENDITA</div>'
    '<div style="text-decoration:line-through;color:#5B6478;font-weight:600;margin-top:3px">SVELTO PIATTI 980 ML X 3 PZ</div>'
    '<div class="sb mono" style="margin-top:2px">8720181389917 · 4 pz/collo</div>'
    '<div style="font-size:12px;font-weight:600;margin-top:4px">In negozio 9 pz · venduti 30g 14 · ultima vendita ieri</div></div><span style="color:#5B6478">›</span></div>'
    '<div style="text-align:center;color:#2F6BFF;font-size:18px;margin:6px 0">↓</div>'
    '<div data-mk="2" style="display:flex;gap:12px;align-items:center"><div class="ph b" style="width:64px;height:64px">SV</div><div class="mid">'
    '<div style="font-size:10px;font-weight:700;color:#2F6BFF">ORDINA QUESTO AL SUO POSTO</div>'
    '<div style="font-weight:700;font-size:16px">SVELTO PIATTI 1000 ML X 3 PZ</div><div class="sb mono">8721497047805 · 4 pz/collo</div></div></div>'
    '<div class="kv" style="margin-top:14px"><div><div class="l">In negozio</div><div class="v">0</div></div><div><div class="l">Venduti 30g</div>'
    '<div class="v">0</div></div><div><div class="l">In arrivo</div><div class="v">0</div></div><div><div class="l">Basta per</div><div class="v">–</div></div></div>'
    '</div><div class="foot"><div class="btn">Ordina il sostituto · 2 colli</div></div>'
)

# 7 · VOLANTINO
SCREENS["guide_volantino"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">VOLANTINO 03/12 – 20/12</div>'
    '<div class="s" style="color:#FFC857">239 articoli · 18 giorni · inizia tra 6 gg</div></div></div>'
    '<div class="seg"><div class="on" data-mk="1">Da preparare 41</div><div>Coperti 186</div><div>In lista 12</div></div>'
    + ln("DX", "g", "DIXAN LAV. 40 MISURINI", "Offerta €5,99 · OTT 26: 48 pz venduti", "",
         '<div style="text-align:right" data-mk="2"><div class="mono bl">+2 colli</div><div class="addb" style="margin-top:4px">Aggiungi</div></div>')
    + ln("SV", "g", "SVELTO PIATTI LIMONE 1000 ML", "Offerta €1,49 · OTT 26: 70 pz venduti", "",
         '<div style="text-align:right"><div class="mono bl">+4 colli</div><div class="addb" style="margin-top:4px">Aggiungi</div></div>')
    + ln("LE", "o", "LENOR UNSTOPPABLES 210 G", "Mai in volantino · stima", "or",
         '<div style="text-align:right"><div class="mono gr">2 colli</div><div class="gr" style="font-size:11px">✓ In lista</div></div>')
    + ln("AC", "g", "ACE CANDEGGINA 2 L", "Offerta €1,29 · OTT 26: 22 pz venduti", "",
         '<div style="text-align:right"><div class="mono bl">+1 collo</div><div class="addb" style="margin-top:4px">Aggiungi</div></div>')
    + '<div style="padding:12px 16px;color:#8A93A6;font-size:11px;text-align:center">Solo gli articoli che si ordinano nella lista DETERSIVI · stima dai volantini passati</div>'
    + '<div class="foot"><div class="btn" data-mk="3">＋ Aggiungi i 38 consigliati · 92 colli</div></div>'
)


# a ring around every [data-mk] element and its number on the top-right corner (kept inside the screen)
MARK_JS = """() => {
  for (const el of document.querySelectorAll('[data-mk]')) {
    const b = el.getBoundingClientRect(), pad = 4;
    const x = Math.max(2, b.left - pad), y = Math.max(2, b.top - pad);
    const w = Math.min(356 - x, b.width + 2 * pad), h = Math.min(696 - y, b.height + 2 * pad);
    const ring = document.createElement('div'); ring.className = 'ring';
    Object.assign(ring.style, {left: x + 'px', top: y + 'px', width: w + 'px', height: h + 'px'});
    const m = document.createElement('div'); m.className = 'mk'; m.textContent = el.dataset.mk;
    Object.assign(m.style, {left: Math.min(326, x + w - 22) + 'px', top: Math.max(2, y - 12) + 'px'});
    document.body.append(ring, m);
  }
}"""


# 8 · past orders (Ordini passati): one week, what was ordered, substituted, not ordered and why
def _hrow(ph, cls, name, sub, sub_cls, qty, unit="colli", qty_cls="", mk_=None):
    at = f' data-mk="{mk_}"' if mk_ else ""
    return (f'<div style="display:flex;gap:12px;align-items:flex-start;padding:11px 10px 11px 12px;border-top:1px solid #E9EDF3"{at}>'
            f'<div class="ph {cls}" style="width:40px;height:40px">{ph}</div><div class="mid"><div class="nm" style="font-weight:500;-webkit-line-clamp:1">{name}</div>'
            f'<div class="sb {sub_cls}" style="white-space:normal">{sub}</div></div>'
            f'<div style="text-align:right;flex:none"><div class="mono {qty_cls}" style="font-weight:700;font-size:15px">{qty}</div>'
            f'<div style="font-size:11px;color:#5B6478">{unit}</div></div></div>')


def _hnums(a, b, c, d):
    def one(n, lbl, col):
        return (f'<div style="flex:1"><div class="mono" style="font-weight:700;font-size:20px;color:{col if n else "#8A93A6"}">{n}</div>'
                f'<div style="font-size:11px;color:#5B6478">{lbl}</div></div>')
    return ('<div style="display:flex;gap:6px;margin-top:10px">' + one(a, "ordinati", "#0B6B4B") + one(b, "sostituiti", "#1D4FD8")
            + one(c, "ridotti", "#7A5300") + one(d, "non ordinati", "#B42318") + '</div>')


def _hbar(a, b, c, d):
    parts = [(a, "#0E9F6E"), (c, "#F5A524"), (b, "#2F6BFF"), (d, "#D92D20")]
    return ('<div style="display:flex;height:6px;border-radius:999px;overflow:hidden;background:#E8ECF3;margin-top:10px">'
            + "".join(f'<i style="flex:{n};background:{col}"></i>' for n, col in parts if n) + '</div>')


def _hseg(on, counts):
    cells = []
    for i, (lbl, n, col) in enumerate(zip(("Tutti", "Ordinati", "Sostituiti", "Non ordinati"), counts,
                                          ("#0B1220", "#0B1220", "#1D4FD8", "#B42318"))):
        sel = i == on
        cells.append(f'<div style="flex:1;text-align:center;padding:6px 2px;border-radius:11px;{"background:#fff;" if sel else ""}">'
                     f'<div class="mono" style="font-weight:700;font-size:16px;color:{col}">{n}</div>'
                     f'<div style="font-size:11px;color:{"#0B1220" if sel else "#5B6478"};font-weight:{700 if sel else 500}">{lbl}</div></div>')
    return '<div style="display:flex;background:#E8ECF3;border-radius:14px;padding:3px;margin:12px 14px 0">' + "".join(cells) + '</div>'


SCREENS["guide_history"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">Ordini · Sett. 47</div>'
    '<div class="s">16–22 nov · ordinato 23/11</div></div></div>'
    '<div class="card" style="margin:12px 14px 0;border-radius:18px" data-mk="1">'
    '<div class="cap" style="margin:0">48 ARTICOLI CHIESTI</div>' + _hnums(38, 3, 3, 4) + _hbar(38, 3, 3, 4)
    + '<div style="display:flex;gap:8px;align-items:center;border-top:1px solid #E9EDF3;margin-top:12px;padding-top:10px;font-size:12px;font-weight:600">'
      '<span style="color:#5B6478">🚚</span>MELONI 20&nbsp;&nbsp; PETRILLO 14&nbsp;&nbsp; NEW GRIECO 7</div></div>'
    + '<div data-mk="2">' + _hseg(3, (48, 41, 3, 4)) + '</div>'
    + '<div style="margin:12px 14px 0;background:#fff;border:1px solid #E1E6EF;border-radius:18px;overflow:hidden">'
    + _hrow("PR", "o", "PRIL GEL LAVASTOVIGLIE 30 LAV", "Nessun grossista lo aveva questa settimana", "or", "2 → 0", mk_=3)
    + _hrow("SV", "o", "SVELTO PIATTI ACETO 1000 ML", "Non ordinato: scorta per ~95 giorni", "or", "1 → 0")
    + _hrow("DX", "o", "DIXAN PULITO 40 MISURINI", "Lo aveva solo un grossista che questa settimana non usiamo", "or", "3 → 0")
    + _hrow("CC", "o", "COCCOLINO CREATIONS 37 LAV", "Nessun grossista lo aveva questa settimana", "or", "1 → 0")
    + '</div>'
    + '<div style="text-align:center;font-size:12px;color:#8A93A6;margin-top:10px">Tocca un articolo per la scheda</div>'
)

SCREENS["guide_history_sub"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">Ordini · Sett. 47</div>'
    '<div class="s">16–22 nov · ordinato 23/11</div></div></div>'
    + _hseg(0, (48, 41, 3, 4))
    + '<div style="margin:12px 14px 0;background:#fff;border:1px solid #E1E6EF;border-radius:18px;overflow:hidden">'
    + _hrow("NI", "b", "NICKY MAGIA NATALE 4 ROT.", "Al suo posto: NICKY ELITE 6 ROTOLI · da MELONI · 24 pz", "bl", "2", mk_=1)
    + _hrow("LY", "b", "LYSOFORM NUOVO 750 ML", "Al posto di LYSOFORM CLASSICO 750 ML · da PETRILLO", "bl", "1")
    + _hrow("AC", "o", "ACE GENTILE 2 LT", "Ridotto da 4 a 2: già in arrivo 2 colli", "am", "4 → 2", qty_cls="am", mk_=2)
    + _hrow("ML", "g", "MASTROLINDO LIMONE 1000 ML", "Ordinato da MELONI · 36 pz", "", "3", mk_=3)
    + _hrow("CO", "g", "COCCOLINO DILUITO 50 LAV", "Ordinato da NEW GRIECO · 8 pz", "", "2")
    + _hrow("FX", "g", "FAIRY PLATINUM 22 CAPS", "Arriva da MARLIA (trasferimento tra negozi)", "", "1")
    + '</div>'
)

SCREENS["guide_history_weeks"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">Ordini passati</div>'
    '<div class="s">Ultime 6 settimane · tocca una settimana</div></div></div>'
    + "".join(
        f'<div class="card" style="border-radius:18px;margin:12px 14px 0"{(" data-mk=" + chr(34) + mk_ + chr(34)) if mk_ else ""}>'
        f'<div style="display:flex;align-items:center;gap:8px"><div class="grow"><div style="font-weight:700;font-size:17px">{wk}</div>'
        f'<div style="font-size:12px;color:#5B6478">{sub}</div></div>'
        f'<span style="font-size:12px;font-weight:700;padding:5px 12px 5px 10px;border-radius:999px;background:{fill};color:{fg};letter-spacing:.04em">● {st}</span>'
        f'<span style="color:#8A93A6">›</span></div>'
        + (_hnums(*n) + _hbar(*n) if n else '<div style="font-size:13px;color:#5B6478;margin-top:10px">L\'ufficio acquisti la sta ordinando</div>')
        + '</div>'
        for wk, sub, st, fg, fill, n, mk_ in (
            ("Sett. 48", "23–29 nov · 52 articoli · inviata 28/11", "IN LAVORAZIONE", "#1D4FD8", "#EAF0FF", None, "1"),
            ("Sett. 47", "16–22 nov · 48 articoli · ordinato 23/11", "ORDINATO", "#0B6B4B", "#DCF7EC", (38, 3, 3, 4), "2"),
            ("Sett. 46", "9–15 nov · 44 articoli · ordinato 16/11", "ORDINATO", "#0B6B4B", "#DCF7EC", (40, 1, 2, 1), None),
            ("Sett. 45", "2–8 nov · 39 articoli · ordinato 9/11", "ORDINATO", "#0B6B4B", "#DCF7EC", (35, 0, 1, 3), None)))
)

# 9 · VOLANTINO by department (chips under the tabs + one titled group each)
def _vchip(lbl, n, on=False, mk_=None):
    at = f' data-mk="{mk_}"' if mk_ else ""
    st = "background:#0B1220;color:#fff;border-color:#0B1220" if on else ""
    return (f'<div class="chip"{at} style="display:flex;gap:6px;align-items:center;{st}">{lbl}'
            f'<span class="mono" style="font-size:12px;color:{"#C9D3E8" if on else "#8A93A6"}">{n}</span></div>')


def _vsec(lbl, n, mk_=None):
    at = f' data-mk="{mk_}"' if mk_ else ""
    return f'<div class="sec"{at} style="padding:14px 16px 6px"><span>{lbl}</span><span>{n}</span></div>'


_ADD = lambda n: (f'<div style="text-align:right"><div class="mono bl">+{n} {"collo" if n == 1 else "colli"}</div>'
                  '<div class="addb" style="margin-top:4px">Aggiungi</div></div>')

SCREENS["guide_volantino_reparti"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">VOLANTINO 03/12 – 20/12</div>'
    '<div class="s" style="color:#FFC857">239 articoli · 18 giorni · inizia tra 3 gg</div></div></div>'
    '<div class="seg"><div class="on">Da preparare 41</div><div>Coperti 186</div><div>In lista 12</div></div>'
    '<div class="chips" style="padding:10px 14px" data-mk="1">' + _vchip("Tutti", 41, True) + _vchip("Bucato", 12)
    + _vchip("Capelli", 7) + _vchip("Deo ambiente e insetticidi", 5) + '</div>'
    + _vsec("BUCATO", 12, mk_="2")
    + ln("DX", "g", "DIXAN LAV. 40 MISURINI", "Offerta € 5,99 · OTT 26: 48 pz venduti", "", _ADD(2))
    + ln("LE", "g", "LENOR AMMORBIDENTE 52 LAV", "Offerta € 2,99 · OTT 26: 31 pz venduti", "", _ADD(2))
    + ln("AC", "g", "ACE CANDEGGINA 2 L", "Offerta € 1,29 · OTT 26: 22 pz venduti", "", _ADD(1))
    + _vsec("CAPELLI", 7)
    + ln("PA", "g", "PANTENE SHAMPOO RIGENERA 225 ML", "Offerta € 1,99 · SET 26: 26 pz venduti", "", _ADD(1))
    + ln("SY", "o", "SYOSS SHAMPOO DEEP CARE 440 ML", "Mai in volantino · stima", "or", _ADD(1))
    + '<div class="foot"><div class="btn" data-mk="3">＋ Aggiungi i 38 consigliati · 92 colli</div></div>'
)

SCREENS["guide_volantino_reparto"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">VOLANTINO 03/12 – 20/12</div>'
    '<div class="s" style="color:#FFC857">239 articoli · 18 giorni · inizia tra 3 gg</div></div></div>'
    '<div class="seg"><div class="on">Da preparare 41</div><div>Coperti 186</div><div>In lista 12</div></div>'
    '<div class="chips" style="padding:10px 14px">' + _vchip("Tutti", 41) + _vchip("Bucato", 12, True, mk_="1")
    + _vchip("Capelli", 7) + _vchip("Deo ambiente e insetticidi", 5) + '</div>'
    + ln("DX", "g", "DIXAN LAV. 40 MISURINI", "Offerta € 5,99 · OTT 26: 48 pz venduti", "", _ADD(2))
    + ln("LE", "g", "LENOR AMMORBIDENTE 52 LAV", "Offerta € 2,99 · OTT 26: 31 pz venduti", "", _ADD(2))
    + ln("AC", "g", "ACE CANDEGGINA 2 L", "Offerta € 1,29 · OTT 26: 22 pz venduti", "", _ADD(1))
    + ln("CO", "g", "COCCOLINO DILUITO 50 LAV", "Offerta € 2,49 · OTT 26: 40 pz venduti", "", _ADD(2))
    + ln("SM", "g", "SMACCHIATORE ACE OXI 1 L", "Offerta € 2,19 · SET 26: 12 pz venduti", "", _ADD(1))
    + '<div class="foot"><div class="btn" data-mk="2">＋ Aggiungi i 11 consigliati · 19 colli</div></div>'
)

# 10 · item card: the offer now (red) and the next VOLANTINO (violet)
def _price(sale, chips, mk_=None):
    at = f' data-mk="{mk_}"' if mk_ else ""
    return (f'<div{at} style="margin:10px 18px 0;background:#fff;border:1px solid #E1E6EF;border-radius:12px;padding:9px 12px">{sale}{chips}</div>')


_VCHIP = lambda t, col: (f'<span style="background:{col};color:#fff;font-weight:700;font-size:12px;border-radius:7px;padding:4px 8px;'
                         f'white-space:nowrap">{t}</span>')

SCREENS["guide_card_volantino"] = (
    '<div class="nav"><div class="back">‹</div><div class="t" style="font-size:15px">S.FILIPPO <span style="color:#9AA6BF;font-weight:400">· sett. 49</span></div></div>'
    '<div class="hero" style="background:#0E9F6E"><div style="font-size:26px;font-weight:800;letter-spacing:.02em">ORDINABILE</div>'
    '<div style="opacity:.9;font-size:13px">In Griglia · 2 grossisti lo hanno</div></div>'
    '<div style="padding:12px 18px 0;display:flex;gap:12px;align-items:center"><div class="ph g" style="width:56px;height:56px">DX</div>'
    '<div class="mid"><div style="font-weight:700;font-size:16px">DIXAN LAV. 40 MISURINI</div><div class="sb mono">8000000000000 · 6 pz/collo</div></div></div>'
    + _price('<div style="display:flex;align-items:center;gap:8px"><span style="color:#5B6478">🏷</span>'
             '<span style="font-size:12px;color:#5B6478">Prezzo</span><span class="mono" style="white-space:nowrap;font-weight:700;font-size:15px">€ 7,49</span>'
             '<span class="grow"></span>' + _VCHIP("VOLANTINO € 5,99 · dal 03/12", "#6D28D9") + '</div>', "", mk_="1")
    + '<div class="sec" style="padding:16px 18px 4px">SE C&#39;È GIÀ UN&#39;OFFERTA</div>'
    + _price('<div style="display:flex;align-items:center;gap:8px"><span style="color:#5B6478">🏷</span>'
             '<span style="font-size:12px;color:#5B6478">Prezzo</span><span class="mono" style="white-space:nowrap;font-weight:700;font-size:15px;color:#8A93A6;text-decoration:line-through">€ 3,89</span>'
             '<span class="grow"></span>' + _VCHIP("OFFERTA € 2,99 · fino 29/11", "#D92D20") + '</div>',
             '<div style="display:flex;align-items:center;gap:8px;margin-top:6px"><span class="grow" style="white-space:nowrap;font-size:12px;color:#5B6478;padding-left:24px">Prossimo volantino</span>'
             + _VCHIP("VOLANTINO € 2,49 · dal 03/12", "#6D28D9") + '</div>', mk_="2")
    + '<div class="sec" style="padding:16px 18px 4px">DURANTE IL VOLANTINO</div>'
    + _price('<div style="display:flex;align-items:center;gap:8px"><span style="color:#5B6478">🏷</span>'
             '<span style="font-size:12px;color:#5B6478">Prezzo</span><span class="mono" style="white-space:nowrap;font-weight:700;font-size:15px;color:#8A93A6;text-decoration:line-through">€ 7,49</span>'
             '<span class="grow"></span>' + _VCHIP("OFFERTA € 5,99 · fino 20/12", "#D92D20") + '</div>', "", mk_="3")
)

# 11 · past orders: tap a wholesaler
SCREENS["guide_history_supplier"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">Ordini · Sett. 48</div>'
    '<div class="s">23–29 nov · ordinato 30/11</div></div></div>'
    '<div class="card" style="margin:12px 14px 0;border-radius:18px">'
    '<div class="cap" style="margin:0">11 ARTICOLI CHIESTI</div>' + _hnums(9, 1, 0, 1) + _hbar(9, 1, 0, 1)
    + '<div style="border-top:1px solid #E9EDF3;margin-top:12px;padding-top:12px;display:flex;align-items:center;gap:6px;overflow:hidden" data-mk="1">'
      '<span style="color:#5B6478;flex:none">🚚</span>'
    + "".join(f'<div style="flex:none;display:flex;align-items:center;gap:5px;border-radius:999px;height:30px;padding:0 5px 0 11px;font-weight:700;font-size:12px;white-space:nowrap;'
              f'{"background:#0B1220;color:#fff" if on else "background:#fff;border:1px solid #D5DBE6"}">{nm}'
              f'<span class="mono" style="font-size:11px;border-radius:999px;padding:1px 6px;min-width:22px;text-align:center;'
              f'{"background:#fff;color:#0B1220" if on else "background:#F1F4F8;color:#5B6478"}">{n}</span></div>'
              for nm, n, on in (("Tutti", 11, False), ("MEGA CASH", 5, True), ("MELONI", 3, False), ("F.LLI PETRILLO", 2, False)))
    + '</div></div>'
    + _hseg(0, (5, 5, 1, 0))
    + '<div style="margin:14px 14px 0;font-weight:700;font-size:13px" data-mk="2">Ordinati da MEGA CASH · 5 articoli</div>'
    + '<div style="margin:8px 14px 0;background:#fff;border:1px solid #E1E6EF;border-radius:18px;overflow:hidden">'
    + _hrow("SV", "g", "SVELTO PIATTI LIMONE 1000 ML", "Ordinato da MEGA CASH · 12 pz", "", "1")
    + _hrow("NI", "b", "NICKY MAGIA NATALE 4 ROT.", "Al suo posto: NICKY ELITE 6 ROTOLI · da MEGA CASH", "bl", "2")
    + _hrow("AI", "g", "AIRWICK FRESHMATIC RICARICA 250", "Ordinato da MEGA CASH · 6 pz", "", "1")
    + _hrow("DX", "g", "DIXAN LAV. 40 MISURINI", "Ordinato da MEGA CASH · 12 pz", "", "2")
    + '</div>'
)


# 11 · search in the lists: the round button floating on the list, stretched into a field
_FAB = ('<div data-mk="{mk}" style="position:absolute;right:16px;bottom:{b}px;height:48px;width:{w};border-radius:999px;'
        'background:#fff;border:1px solid #D5DBE6;box-shadow:0 6px 16px rgba(11,18,32,.18);display:flex;align-items:center;'
        'padding:0 6px 0 14px;gap:10px;z-index:5">'
        '<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="#0B1220" stroke-width="2.2" stroke-linecap="round">'
        '<circle cx="11" cy="11" r="7"/><path d="M20 20l-3.5-3.5"/></svg>{inner}</div>')

SCREENS["guide_list_search"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">VOLANTINO 03/12 – 20/12</div>'
    '<div class="s" style="color:#FFC857">146 articoli · 18 giorni · inizia tra 2 gg</div></div></div>'
    '<div class="seg"><div>Da preparare 3</div><div class="on">Coperti 143</div><div>In lista 0</div></div>'
    '<div class="chips" style="padding:10px 14px">' + _vchip("Tutti", 143, True) + _vchip("Bucato", 31)
    + _vchip("Capelli", 18) + _vchip("Carta", 12) + '</div>'
    + _vsec("BUCATO", 31)
    + ln("DA", "g", "DASH LIQ.23 LAV x3 PZ CLASSICO", "Offerta € 11,99 · Servono ~20 · hai 32", "", '<div class="gr">Basta così</div>')
    + ln("LE", "g", "LENOR AMMORBIDENTE 52 LAV", "Offerta € 2,99 · Servono ~18 · hai 40", "", '<div class="gr">Basta così</div>')
    + _vsec("CARTA", 12)
    + ln("RE", "g", "REGINA TOV.CINQUESTELLE 38x38 2 VL 43 PZ", "Offerta € 1,09 · Servono ~50 · hai 87", "", '<div class="gr">Basta così</div>')
    + ln("VI", "g", "VIT BOBINA MISTER 500 STRAPPI", "Offerta € 2,09 · Servono ~44 · hai 188", "", '<div class="gr">Basta così</div>')
    + ln("VI", "o", "VIT C.IG. 10 ROT. PETALOSA 2V.", "Mai in volantino · stima", "or", '<div class="gr">Basta così</div>')
    + _FAB.format(mk="1", b=24, w="48px", inner="")
)

SCREENS["guide_list_search_open"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">VOLANTINO 03/12 – 20/12</div>'
    '<div class="s" style="color:#FFC857">146 articoli · 18 giorni · inizia tra 2 gg</div></div></div>'
    '<div class="seg"><div>Da preparare 3</div><div class="on">Coperti 143</div><div>In lista 0</div></div>'
    '<div class="chips" style="padding:10px 14px">' + _vchip("Tutti", 143, True) + _vchip("Bucato", 31)
    + _vchip("Capelli", 18) + _vchip("Carta", 12) + '</div>'
    + _vsec("CURA PERSONE", 22, mk_="2")
    + ln("CH", "g", "CHILLY INTIMO 200 ML.CON ANTIBATTER.pH5", "Offerta € 2,49 · Servono ~24 · hai 19", "", '<div class="gr">Basta così</div>')
    + ln("CH", "g", "CHILLY INTIMO 200 ML.GELpH5 FRESCH.NATUR", "Offerta € 2,49 · Servono ~23 · hai 38", "", '<div class="gr">Basta così</div>')
    + '<div class="kbd" style="height:200px">tastiera</div>'
    + _FAB.format(mk="1", b=216, w="calc(100% - 32px)", inner='<div style="flex:1;font-size:15px">CHILLY</div>'
                  '<div style="width:36px;height:36px;display:grid;place-items:center;color:#5B6478;font-size:18px">✕</div>')
)

# transfers between stores (2026-12-05)
def _tcap(lbl, n="", color="#5B6478"):
    return f'<div class="sec" style="color:{color}"><span>{lbl}</span><span class="mono">{n}</span></div>'


def _tbtn(lbl, color):
    return (f'<div style="border:1px solid #D5DBE6;border-radius:12px;padding:8px 12px;font-weight:700;font-size:13px;'
            f'color:{color};flex:none">{lbl}</div>')


_TBOX = '<div style="margin:0 14px;border:1px solid #E1E6EF;border-radius:16px;overflow:hidden">'

SCREENS["guide_transfers"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">Trasferimenti</div>'
    '<div class="s">Tra negozi · S.FILIPPO</div></div></div>'
    + _tcap("DA PREPARARE", "1", "#1D4FD8")
    + _TBOX + ln("▣", "b", "Per S.CONCORDIO", "24 articoli · 310 pz · entro gio 10/12", "", _tbtn("Prepara", "#1D4FD8"), mk_="1") + '</div>'
    + _tcap("PRONTI · FAI IL DDT", "1", "#7A5300")
    + _TBOX + ln("≡", "o", "Per S.MARCO", "8 articoli · 2 colli · DDT non ancora visto dall'ufficio", "am", '<div style="color:#8A93A6">›</div>', mk_="2") + '</div>'
    + _tcap("IN ARRIVO", "1", "#0B6B4B")
    + _TBOX + ln("⛟", "g", "Da MARLIA", "6 articoli · 1 collo · DDT 2602/325", "", _tbtn("Ricevi", "#0B6B4B"), mk_="3") + '</div>'
)

SCREENS["guide_transfer_pick"] = (
    '<div class="nav" style="flex-direction:column;align-items:stretch"><div style="display:flex;gap:10px;align-items:center">'
    '<div class="back">‹</div><div class="grow"><div class="t">Per S.CONCORDIO</div>'
    '<div class="s">2 / 4 articoli · 30 / 46 pz</div></div></div>'
    '<div style="height:6px;border-radius:3px;background:#16213A;margin-top:10px"><div style="width:50%;height:6px;border-radius:3px;background:#0E9F6E"></div></div></div>'
    '<div style="padding:8px 14px;color:#5B6478;font-size:13px">Premi il tasto giallo su ogni articolo: ogni lettura è un pezzo nel collo</div>'
    + _tcap("CARTA")
    + _TBOX + ln("VI", "g", "✓ VIT BOBINA DOPPIA CASA LAVORO", "Completo", "gr", '<div class="mono gr">24 / 24</div>')
    + ln("VI", "b", "VIT VERA SOFT 12ROT.", "343059 · 8001090213465", "", '<div class="mono bl">6 / 12</div>', mk_="1") + '</div>'
    + _tcap("CASA")
    + _TBOX + ln("DO", "o", "DOTS C/6 BICCH.ACQUA 25 CL", "Non c'è sullo scaffale · trovati 2", "am", '<div class="mono am">2 / 6</div>', mk_="2")
    + ln("ST", "", "STENDINO JOLLY SILVER MT.18", "192671", "", '<div class="mono" style="color:#5B6478">0 / 4</div>') + '</div>'
    + '<div class="foot" data-mk="3"><div class="btn" style="background:#E4E8EF;color:#8A93A6">Ancora 2 articoli</div></div>'
)

SCREENS["guide_transfer_receive"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">Da S.FILIPPO</div>'
    '<div class="s">3 articoli · 2 colli · DDT 2603/548</div></div></div>'
    '<div style="padding:8px 14px;color:#5B6478;font-size:13px">Se è tutto a posto basta un tocco. Se qualcosa manca o è rotto, tocca (o leggi) quell\'articolo.</div>'
    + _TBOX + ln("VI", "", "VIT BOBINA DOPPIA CASA LAVORO", "198486 · 8001090213465", "", '<div class="mono">24</div>')
    + ln("DO", "o", "DOTS C/6 BICCH.ACQUA 25 CL", "Arrivati 2 su 2 · 1 rotti", "am", '<div class="mono am">2</div>', mk_="1")
    + ln("VI", "", "VIT VERA SOFT 12ROT.", "343059", "", '<div class="mono">6</div>') + '</div>'
    + '<div class="foot" data-mk="2"><div class="btn" style="background:#7A5300">✓ Conferma · 1 differenze</div></div>'
)


# 2026-12-18: with the DDT the transfer is done; the receiving store only reports what is missing or broken
SCREENS["guide_transfers_arrived"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">Trasferimenti</div>'
    '<div class="s">Tra negozi · S.CONCORDIO</div></div></div>'
    + _tcap("IN ARRIVO", "1", "#0B6B4B")
    + _TBOX + ln("FI", "g", "Da S.FILIPPO", "12 articoli · aspetta il DDT", "", _tbtn("Segnala", "#0B1220"), mk_="1") + '</div>'
    + _tcap("ARRIVATI", "2", "#0B6B4B")
    + '<div data-mk="2" style="padding:0 16px 18px;color:#5B6478;font-size:13px">Tutto a posto? Non serve fare niente. ⓘ</div>'
    + _TBOX + ln("FI", "g", "Da S.FILIPPO", "31 articoli · DDT 2603/599", "", _tbtn("Segnala", "#0B1220"), mk_="3")
    + ln("FO", "g", "Da FOIANO", "30 articoli · DDT 2601/95", "", _tbtn("Segnala", "#0B1220")) + '</div>'
)

SCREENS["guide_transfer_report"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">Segnala · da S.FILIPPO</div>'
    '<div class="s">DDT 2603/599 · 3 articoli · 2 colli</div></div></div>'
    '<div style="padding:8px 14px;color:#5B6478;font-size:13px">Non è obbligatorio. Se qualcosa manca o è rotto, tocca o leggi l\'articolo e invia.</div>'
    + _TBOX + ln("VI", "", "VIT BOBINA DOPPIA CASA LAVORO", "198486 · 8001090213465", "", '<div class="mono">24</div>')
    + ln("DO", "o", "DOTS C/6 BICCH.ACQUA 25 CL", "Mancano 2", "am", '<div class="mono am">4 / 6</div>', mk_="1")
    + ln("VI", "", "VIT VERA SOFT 12ROT.", "343059", "", '<div class="mono">6</div>') + '</div>'
    + '<div class="foot" data-mk="2"><div class="btn" style="background:#7A5300">✓ Segnala · 1 differenza</div></div>'
)

# «Nuovo trasferimento» made on the scanner (2026-12-12)
_NT = {1: ("#2F6BFF", "#EAF0FF"), 2: ("#C2410C", "#FFF1E8"), 4: ("#6D3FD1", "#F1ECFF")}


def _ntchip(s, n):
    fg, bg = _NT[s]
    return f'<span style="background:{bg};color:{fg};border-radius:999px;padding:3px 8px;font-weight:700;font-size:12px">{ {1: "FO", 2: "MA", 4: "SM"}[s]} {n}</span>'


SCREENS["guide_newtr_main"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">Nuovo trasferimento</div>'
    '<div class="s">Da S.FILIPPO · scansiona un articolo</div></div></div>'
    '<div data-mk="1" style="display:flex;gap:8px;padding:12px 14px">'
    + "".join(f'<div style="flex:1;background:{bg};border-radius:14px;padding:8px 10px"><div style="color:{fg};font-weight:700;font-size:12px">'
              f'{nm}</div><div class="mono" style="font-weight:700;font-size:18px;color:{fg}">{pz} pz</div><div style="font-size:11px;color:#5B6478">{a} articoli</div></div>'
              for (fg, bg), nm, pz, a in [(_NT[2], "MARLIA", 30, 3), (_NT[4], "S.MARCO", 20, 2)])
    + '</div>' + _tcap("ARTICOLI", "3")
    + _TBOX + ln("VI", "", "VIT BOBINA DOPPIA CASA LAVORO", _ntchip(2, 10) + " " + _ntchip(4, 10), "", '<div class="mono" style="color:#5B6478;font-size:12px">resta 16</div>', mk_="2")
    + ln("DO", "", "DOTS C/6 BICCH.ACQUA 25 CL", _ntchip(2, 12), "", '<div class="mono" style="color:#5B6478;font-size:12px">resta 4</div>')
    + ln("ST", "", "STENDINO JOLLY SILVER MT.18", _ntchip(2, 8) + " " + _ntchip(4, 10), "", '<div class="mono" style="color:#5B6478;font-size:12px">resta 2</div>') + '</div>'
    + '<div class="foot" data-mk="3"><div class="btn" style="background:#6D3FD1">✓ Registra · 2 negozi</div></div>'
)

SCREENS["guide_newtr_continue"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">Trasferimenti</div>'
    '<div class="s">Tra negozi · S.FILIPPO</div></div></div>'
    '<div style="padding:12px 14px 0" data-mk="1"><div class="btn" style="background:#6D3FD1">＋ Nuovo trasferimento</div></div>'
    '<div style="margin:10px 14px 0;border:1.5px solid #F2C14E;border-radius:18px;padding:12px;display:flex;gap:12px;align-items:center">'
    '<div class="ph" style="width:46px;height:46px;background:#FFF4DB;color:#7A5300">▣</div><div class="grow">'
    '<div class="nm">Riordino Natale</div><div class="sb">3 articoli · 40 pz · MA SM</div></div></div>'
    '<div data-mk="2" style="margin:10px 14px 0;border:1px solid #E1E6EF;border-radius:18px;padding:12px;display:flex;gap:12px;align-items:center">'
    '<div class="ph" style="width:46px;height:46px;background:#FFF4DB;color:#7A5300">▣</div><div class="grow">'
    '<div class="nm">In corso</div><div class="sb">di Anna · 5 articoli · 32 pz · FO SC</div></div></div>'
    '<div data-mk="3" style="margin:10px 14px 0;border:1px solid #E1E6EF;border-radius:18px;padding:12px;display:flex;gap:12px;align-items:center">'
    '<div class="ph" style="width:40px;height:40px">≡</div><div class="grow"><div class="nm">I miei trasferimenti</div>'
    '<div class="sb" style="color:#B42318">1 lista da riscaricare per ITO</div></div><div style="color:#8A93A6;font-size:22px">›</div></div>'
)

def _mstore(s, nm, pz, lbl, fg, bg):
    c = _NT.get(s, ("#0F766E", "#DDF4F1"))
    return (f'<div style="display:flex;align-items:center;gap:8px;margin-top:8px"><span style="background:{c[1]};color:{c[0]};border-radius:999px;'
            f'padding:2px 8px;font-weight:700;font-size:12px;width:28px;text-align:center">{ {1: 'FO', 2: 'MA', 4: 'SM', 5: 'SC'}[s] }</span><span class="grow" style="font-size:13px">{nm} · {pz} pz</span>'
            f'<span style="background:{bg};color:{fg};border-radius:999px;padding:3px 9px;font-weight:700;font-size:12px">{lbl}</span></div>')


SCREENS["guide_newtr_edit"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">I miei trasferimenti</div>'
    '<div class="s">Da S.FILIPPO · ultimi 30 giorni</div></div></div>'
    + _tcap("REGISTRATI", "2")
    + '<div data-mk="1" style="margin:0 14px;border:1px solid #E1E6EF;border-radius:18px;padding:12px">'
    '<div class="nm">Scaffale candele</div><div class="sb">12/12 17:04 · Ronaldo · 205 pz · modificato 12/12 18:10</div>'
    + _mstore(1, "FOIANO", 165, "Lista da riscaricare", "#B42318", "#FEE4E2") + _mstore(2, "MARLIA", 40, "Da fare DDT", "#7A5300", "#FFF4DB") + '</div>'
    '<div data-mk="2" style="margin:10px 14px 0;border:1px solid #E1E6EF;border-radius:18px;padding:12px">'
    '<div class="nm">Trasferimento del 11/12 14:20</div><div class="sb">Marco · 64 pz</div>'
    + _mstore(4, "S.MARCO", 30, "Partito", "#1D4FD8", "#E3E9FF") + _mstore(5, "S.CONCORDIO", 34, "Ricevuto", "#0B6B4B", "#DCF7EC")
    + '<div class="sb" style="margin-top:8px">Non si può più modificare: il negozio 5 ha già la merce</div></div>'
    '<div data-mk="3" style="margin:14px 14px 0;padding:10px 12px;border-radius:14px;background:#F1ECFF;color:#4C2A9E;font-size:13px">'
    'Tocca un trasferimento → «Modifica» → in basso «Aggiorna · 2 negozi»</div>'
)

SCREENS["guide_newtr_alloc"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">Nuovo trasferimento</div>'
    '<div class="s">Da S.FILIPPO · leggi il prossimo articolo</div></div></div>'
    '<div style="padding:10px 14px 70px">'
    '<div style="background:#fff;border:1px solid #E1E6EF;border-radius:18px;padding:12px">'
    '<div style="display:flex;gap:12px;align-items:center"><div class="ph" style="width:64px;height:64px">VI</div><div class="grow">'
    '<div style="font-size:10px;font-weight:700;color:#1D4FD8;letter-spacing:.06em">CARTA · MEGA CASH</div><div class="nm">VIT BOBINA DOPPIA CASA LAVORO</div>'
    '<div class="sb mono">8001090213465</div></div></div>'
    '<div style="display:flex;justify-content:space-between;align-items:flex-end;margin-top:8px"><b class="mono" style="font-size:20px">€ 3,49</b>'
    '<div data-mk="4" style="text-align:right"><div style="font-size:10px;font-weight:700;color:#5B6478">COLLO</div><b class="mono">12 pz</b></div></div></div>'
    '<div data-mk="1" style="margin-top:12px;background:#F3F5F9;border-radius:14px;padding:10px 12px;display:flex;justify-content:space-between;align-items:center">'
    '<span style="font-weight:600">Resta a S.FILIPPO</span><span class="mono" style="font-weight:700;font-size:22px">16 <span style="font-size:12px;color:#8A93A6">di 36</span></span></div>'
    + "".join(f'<div style="display:flex;align-items:center;gap:10px;padding:9px 10px;margin-top:6px;border-radius:12px;background:{bg if n else "#fff"};border:1px solid #E1E6EF"'
              f'{mk}><div class="grow"><div style="font-weight:700;color:{fg if n else "#0B1220"}">{nm}</div>'
              f'<div class="sb">ha {st} · venduti {v}</div></div>{STEP(n)}</div>'
              for (fg, bg), mk, nm, st, v, n in [(_NT[1], "", "FOIANO", 14, 9, 0), (_NT[2], ' data-mk="2"', "MARLIA", 0, 11, 10), (_NT[4], "", "S.MARCO", 1, 7, 10)])
    + '<div style="text-align:center;font-size:12px;color:#5B6478;margin-top:8px" data-mk="3">✓ Salvato</div></div>'
    '<div class="foot"><div class="btn" style="background:#6D3FD1">✓ Fatto</div></div>'
)


def _wk_bars(vals, weeks, months, cur_last=True):
    """weekly bars with the number on top of each bar and the week number (and month) under it"""
    mx = max(vals) or 1
    cols = []
    for i, (v, w, m) in enumerate(zip(vals, weeks, months)):
        cur = cur_last and i == len(vals) - 1
        col = "#2F6BFF" if cur else "#C9D7FF"
        ink = "#2F6BFF" if cur else ("#0B1220" if v else "#8A93A6")
        cols.append(f'<div style="flex:1;display:flex;flex-direction:column;align-items:center;justify-content:flex-end;height:104px">'
                    f'<b style="font-size:11px;color:{ink}">{v}</b><i style="display:block;width:16px;margin-top:2px;border-radius:3px 3px 0 0;'
                    f'background:{col};height:{max(2, round(v / mx * 62))}px"></i>'
                    f'<span style="font-size:10px;color:{"#2F6BFF" if cur else "#8A93A6"};margin-top:3px;line-height:1.1;text-align:center">{w}<br>{m or "&nbsp;"}</span></div>')
    return '<div style="display:flex;gap:2px">' + "".join(cols) + '</div>'


def _pair_bars(now, prev, letters):
    """monthly bars: last year grey on the left, this year blue on the right, each with its own number"""
    mx = max(now + prev) or 1
    cols = []
    for i, (a, b, l) in enumerate(zip(prev, now, letters)):
        cur = i == len(now) - 1
        def half(v, color, ink, w):
            return (f'<div style="flex:1;display:flex;flex-direction:column;align-items:center;justify-content:flex-end">'
                    f'<b style="font-size:9px;color:{ink};font-weight:{w}">{v}</b><i style="display:block;width:100%;margin-top:2px;'
                    f'border-radius:3px 3px 0 0;background:{color};height:{max(1, round(v / mx * 56))}px"></i></div>')
        cols.append('<div style="flex:1;display:flex;flex-direction:column;justify-content:flex-end;height:92px">'
                    '<div style="display:flex;gap:1px;align-items:flex-end">'
                    + half(a, "#D5DAE3", "#5B6478", 500) + half(b, "#2F6BFF" if cur else "#C9D7FF", "#2F6BFF" if cur else "#0B1220", 700)
                    + f'</div><span style="font-size:10px;color:#8A93A6;text-align:center;margin-top:3px">{l}</span></div>')
    return '<div style="display:flex;gap:3px">' + "".join(cols) + '</div>'


SCREENS["guide_sales_weeks"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">CHANT.VERT PIATTI 500 ML</div>'
    '<div class="s">DETERSIVI · 12 pz/collo</div></div></div>'
    '<div class="card" data-mk="1" style="position:relative"><div class="cap"><span>VENDITE ALLA SETTIMANA</span>'
    '<span style="font-weight:500">media 1,1 pz</span></div>'
    + _wk_bars([2, 0, 1, 0, 0, 1, 0, 2, 1, 1], [41, 42, 43, 44, 45, 46, 47, 48, 49, 50], ["", "", "", "", "nov", "", "", "", "", "dic"])
    + '<div data-mk="2" style="position:absolute;left:10px;top:40px;width:70px;height:112px"></div>'
    + '<div style="border-top:1px solid #E1E6EF;margin-top:8px;padding-top:8px;display:flex;gap:8px;font-size:12px">'
      '<span style="color:#5B6478">Ultimo arrivo</span><b>02/12 · 12 pz · MELONI</b></div></div>'
    '<div class="card" data-mk="3"><div class="cap"><span>VENDITE AL MESE · altri fornitori</span><span style="font-weight:500">media 6 pz</span></div>'
    '<div style="display:flex;gap:12px;font-size:11px;color:#5B6478;margin-bottom:6px"><span><i style="display:inline-block;width:10px;height:10px;'
    'border-radius:2px;background:#D5DAE3;margin-right:5px"></i>Un anno prima</span><span><i style="display:inline-block;width:10px;height:10px;'
    'border-radius:2px;background:#8FA8F0;margin-right:5px"></i>Ultimi 12 mesi</span></div>'
    + _pair_bars([13, 8, 1, 7, 3, 5, 8, 12, 6, 3, 1, 2], [0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 10], list("GFMAMGLASOND"))
    + '</div>'
)


def _switch(on, mk_=None):
    """the switch Mese · Sett. · Giorno in the chart's header (the white pill = where the chart is)"""
    at = f' data-mk="{mk_}"' if mk_ else ""
    bs = "".join(f'<b style="padding:4px 9px;border-radius:999px;font-size:11px;{"background:#fff;color:#1E3FCC;box-shadow:0 1px 3px rgba(11,18,32,.16)" if k == on else "color:#5B6478"}">{t}</b>'
                 for k, t in enumerate(["Mese", "Sett.", "Giorno"]))
    return f'<span{at} style="display:flex;background:#EEF1F6;border-radius:999px;padding:2px;letter-spacing:0">{bs}</span>'


def _zoom_card(title, on, sub_l, sub_r, bars, mk_switch=None, mk_bars=None, band=None):
    """one sales card of the chart month → week → day"""
    bd = (f'<div style="position:absolute;left:{band[0]}px;width:{band[1]}px;top:0;bottom:0;background:#EEF2FF;border-radius:8px"></div>' if band else "")
    at = f' data-mk="{mk_bars}"' if mk_bars else ""
    return (f'<div class="card" style="position:relative;margin:8px 14px;padding:10px 12px"><div class="cap" style="align-items:center;margin-bottom:4px">'
            f'<span>{title}</span>{_switch(on, mk_switch)}</div>'
            f'<div style="display:flex;justify-content:space-between;font-size:11px;color:#5B6478;margin-bottom:4px"><span>{sub_l}</span><span>{sub_r}</span></div>'
            f'<div{at} style="position:relative">{bd}<div style="position:relative">{bars}</div></div></div>')


_KEY = ('<i style="display:inline-block;width:9px;height:9px;border-radius:2px;background:{};margin-right:5px"></i>')
SCREENS["guide_sales_zoom"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">DIXAN LAV. 40 MISURINI</div>'
    '<div class="s">DETERSIVI · 6 pz/collo</div></div></div>'
    + _zoom_card("VENDITE", 0, _KEY.format("#D5DAE3") + "Un anno prima · 16 &nbsp; " + _KEY.format("#C9D7FF") + "Ultimi 12 mesi",
                 "media 19 pz", _pair_bars([14, 16, 18, 20, 16, 22, 24, 18, 20, 18, 20, 12], [12, 14, 16, 16, 14, 18, 22, 16, 16, 14, 18, 20],
                                           list("GFMAMGLASOND")), mk_bars=1)
    + _zoom_card("VENDITE", 1, "ott – dic 2026 · tocca una settimana", "media 4,6 pz",
                 _wk_bars([5, 6, 4, 5, 3, 5, 6, 4, 5, 3], [41, 42, 43, 44, 45, 46, 47, 48, 49, 50], ["ott", "", "", "", "nov", "", "", "", "", "dic"]),
                 mk_switch=2, band=(124, 120))
    + _zoom_card("VENDITE", 2, "Sett. 46 · 9–15 nov 2026", "totale 5 pz",
                 _wk_bars([0, 1, 0, 1, 0, 2, 1], list("LMMGVSD"), ["9", "10", "11", "12", "13", "14", "15"], cur_last=False), mk_bars=3)
)

# «Fuori assortimento» (2026-12-17): the scan card of an item in no Griglia, the shelf label to take away, asking to take it back
_OUT_ICON = ('<svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="#57534E" stroke-width="2.6" stroke-linecap="round" '
             'stroke-linejoin="round"><path d="M3 4h18v4H3zM5 8v12h14V8M10 12h4"/></svg>')
SCREENS["guide_out"] = (
    '<div style="background:#57534E;color:#fff;padding:16px 14px 40px"><div data-mk="1" style="display:flex;align-items:center;gap:10px">'
    '<div style="width:32px;height:32px;border-radius:50%;background:rgba(255,255,255,.2);display:grid;place-items:center">✕</div>'
    f'<div style="width:30px;height:30px;border-radius:50%;background:#fff;display:grid;place-items:center">{_OUT_ICON}</div>'
    '<div style="font-size:21px;font-weight:700;flex:1">Fuori assortimento</div></div>'
    '<div style="font-size:13px;color:#E7E5E4;margin:6px 0 0 44px">Né in Griglia DETERSIVI né dai fornitori diretti</div></div>'
    '<div style="position:relative;margin:-30px 12px 0;background:#fff;border:1px solid #E1E6EF;border-radius:18px;padding:12px;display:flex;gap:12px">'
    '<div class="ph" style="width:64px;height:64px;color:#57534E;font-size:15px">SG</div><div class="mid">'
    '<div style="font-weight:700;font-size:15px">SOLE PIATTI LIMONE 1,1 L</div><div class="sb mono">8000000000222 · 12 pz/collo</div>'
    '<div style="font-weight:700;font-size:16px;margin-top:6px">€ 1,79</div></div></div>'
    '<div style="margin:8px 12px 0;background:#fff;border:1px solid #E1E6EF;border-radius:18px;display:flex">'
    + "".join(f'<div style="flex:1;padding:9px 9px 8px;border-left:{"0" if i == 0 else "1px solid #E1E6EF"}"><div style="font-size:11px;font-weight:700;color:#5B6478">{l}</div>'
              f'<div style="font-size:20px;font-weight:700">{v}<span style="font-size:11px;color:#5B6478"> {u}</span></div></div>'
              for i, (l, v, u) in enumerate([("In negozio", "6", "pz"), ("Venduti 30g", "3", "pz"), ("In arrivo", "0", "colli"), ("Basta per", "60", "gg")]))
    + '</div>'
    '<div data-mk="2" style="margin:8px 12px 0;background:#F5F5F4;border:1px solid #D6D3D1;border-radius:18px;padding:11px 14px">'
    f'<div style="display:flex;gap:8px;align-items:center;font-weight:700;font-size:15px;color:#44403C">{_OUT_ICON} Non si riordina più</div>'
    '<div style="font-size:13px;margin-top:4px">Vendi i 6 pz che hai. Quando finiscono, togli il cartellino dallo scaffale.</div>'
    '<div style="border-top:1px solid #E1DDDA;margin-top:8px;padding-top:6px;font-size:12px;color:#44403C;display:flex;justify-content:space-between">'
    '<span>Ultimo acquisto</span><b>14/06/26 · 24 pz · MELONI</b></div></div>'
    '<div data-mk="3" style="margin:8px 12px 0;background:#FFF6F5;border:1px solid #F7C6C0;border-radius:18px;padding:11px 14px">'
    '<div style="font-weight:700;font-size:15px;color:#B42318">🏷 Togli il cartellino dallo scaffale</div>'
    '<div style="font-size:13px;margin-top:4px">Quando in negozio è a 0 pz: libera il posto per gli articoli in Griglia.</div></div>'
    '<div class="foot" style="display:flex;gap:10px"><div class="btn" style="width:90px;background:#fff;color:#0B1220;border:1px solid #D5DBE6">OK</div>'
    '<div class="btn" data-mk="4" style="flex:1">➤ Chiedi di riprenderlo</div></div>'
)

# «Scheda prodotto»: the supplier next to the department, in blue, without «S.R.L.» (2026-12-19; under the barcode
# on 2026-12-18) and the purchase price under the barcode (manager scanners)
def _pcard(facts, manager=False, supplier="GD PETSHOP"):
    rows = "".join(
        f'<div data-mk="{m}" style="display:flex;align-items:center;gap:6px;margin-top:{6 if k == 0 else 2}px;white-space:nowrap">'
        f'<span style="width:62px;flex:none;font-weight:700;font-size:9.5px;letter-spacing:.07em;color:{col}">{lbl}</span>'
        f'<span style="font-weight:600;font-size:13px;overflow:hidden;text-overflow:ellipsis">{val}</span></div>'
        for k, (lbl, val, col, m) in enumerate(facts))
    badge = ('<span style="margin-left:auto;font-weight:700;font-size:10px;color:#5B21B6;background:#EEE6FD;border-radius:8px;'
             'padding:3px 7px">⇄ GESTIONE</span>') if manager else ""
    st = "".join(
        f'<div style="display:flex;align-items:center;min-height:46px;{"border-top:1px solid #E6E8EE" if k else ""}">'
        f'<div style="width:112px;font-weight:600;font-size:14px">{n}<div style="font-weight:500;font-size:11px;color:#5B6478">{sub}</div></div>'
        f'<div style="flex:1;height:10px;background:#F3F4F7;border-radius:6px;margin:0 8px"><div style="height:10px;width:{w}%;background:#9DB7E8;border-radius:6px"></div></div>'
        f'<div style="width:56px;text-align:right;font-weight:600;font-size:14px">{q} pz</div></div>'
        for k, (n, sub, q, w) in enumerate([("SAN FILIPPO", '<span style="color:#1E3FCC;font-weight:700">Questo negozio</span>', 4, 10),
                                           ("BMS", "venduti 30 gg: 0", 38, 100), ("FOIANO", "venduti 30 gg: 3", 2, 6),
                                           ("MARLIA", "venduti 30 gg: 1", 5, 13), ("SAN MARCO", "venduti 30 gg: 2", 7, 18)]))
    return (
        '<div style="background:#F3F4F7;height:700px">'
        '<div style="display:flex;align-items:center;gap:12px;padding:18px 16px 10px"><div style="width:38px;height:38px;border-radius:19px;'
        'background:#fff;display:grid;place-items:center;font-size:20px">‹</div><div><div style="font-weight:800;font-size:21px">Scheda prodotto</div>'
        f'<div style="font-size:13px;color:#5B6478">S.FILIPPO</div></div>{badge}</div>'
        '<div style="margin:4px 14px 0;background:#fff;border:1px solid #E6E8EE;border-radius:22px;padding:14px">'
        '<div style="display:flex;gap:12px;align-items:flex-start"><div style="width:88px;height:88px;flex:none;border:1px solid #E6E8EE;'
        'border-radius:14px;display:grid;place-items:center;font-weight:700;font-size:20px;color:#5B6478">CP</div><div style="flex:1;min-width:0">'
        f'<div data-mk="1" style="font-weight:700;font-size:11px;color:#1E3FCC;letter-spacing:.06em">ANIMALI · {supplier}</div>'
        '<div style="font-weight:700;font-size:17px;margin-top:2px">CUCCIA ANIMALI 45 CM</div>'
        '<div style="font-size:13px;color:#5B6478;letter-spacing:.08em;margin-top:3px">8000619026530</div>' + rows + '</div></div>'
        '<div style="display:flex;align-items:flex-end;margin-top:12px"><span style="font-weight:700;font-size:25px">€ 9,99</span>'
        '<span class="grow"></span><div style="text-align:right"><div style="font-weight:700;font-size:10px;color:#5B6478;letter-spacing:.06em">COLLO</div>'
        '<div style="font-weight:600;font-size:16px">2 pz</div></div></div></div>'
        '<div style="display:flex;justify-content:space-between;margin:16px 16px 8px;font-weight:700;font-size:12px;color:#5B6478;letter-spacing:.08em">'
        'GIACENZA NEI NEGOZI<span style="font-weight:400;color:#8A93A6;letter-spacing:0">dati del 17/12</span></div>'
        '<div style="margin:0 14px;background:#fff;border:1px solid #E6E8EE;border-radius:20px;padding:2px 14px">' + st + '</div></div>'
    )


SCREENS["guide_product_supplier"] = _pcard([])
SCREENS["guide_product_cost"] = _pcard([("ACQUISTO", "€ 5,00", "#6D28D9", "2")], manager=True)


# 2026-12-19 · «Nuovo trasferimento» by the box: the switch Pezzi | Colli (or the COLLO tag), + = one box
def _seg2(on):
    a = lambda l, k: (f'<span style="padding:4px 11px;border-radius:7px;font-weight:700;font-size:12px;'
                      + ('background:#fff;color:#0B1220;box-shadow:0 1px 2px rgba(0,0,0,.15)' if k == on else 'color:#5B6478') + f'">{l}</span>')
    return f'<div data-mk="1" style="display:flex;background:#E6E8EE;border-radius:9px;padding:3px">{a("Pezzi", 0)}{a("Colli", 1)}</div>'


def _cstep(boxes, unit):
    return (f'<div class="step" style="width:120px;height:40px"><span>−</span><b style="text-align:center;line-height:1">{boxes}'
            f'<br><small style="font-size:9px;color:#5B6478;font-family:Roboto">{unit}</small></b><span>+</span></div>')


SCREENS["guide_newtr_colli"] = (
    '<div class="nav"><div class="back">‹</div><div class="grow"><div class="t">Nuovo trasferimento</div>'
    '<div class="s">Da S.FILIPPO · leggi il prossimo articolo</div></div></div>'
    '<div style="padding:10px 14px 70px">'
    '<div style="background:#fff;border:1px solid #E1E6EF;border-radius:18px;padding:12px">'
    '<div style="display:flex;gap:12px;align-items:center"><div class="ph" style="width:56px;height:56px">SV</div><div class="grow">'
    '<div style="font-size:10px;font-weight:700;color:#1D4FD8;letter-spacing:.06em">DETERSIVI · MEGA CASH</div><div class="nm">SVELTO PIATTI LIMONE 1L</div>'
    '<div class="sb mono">8000000000017</div></div></div>'
    '<div style="display:flex;justify-content:space-between;align-items:flex-end;margin-top:8px"><b class="mono" style="font-size:20px">€ 1,99</b>'
    '<div data-mk="4" style="text-align:right;background:#6D28D9;color:#fff;border-radius:9px;padding:3px 8px"><div style="font-size:10px;font-weight:700">COLLO ✓</div><b class="mono">12 pz</b></div></div></div>'
    '<div style="margin-top:10px;background:#fff;border:1px solid #E1E6EF;border-radius:14px;padding:8px 12px;display:flex;justify-content:space-between;align-items:center">'
    '<span style="font-weight:600">Resta a S.FILIPPO</span><span class="mono" style="font-weight:700;font-size:20px">96 pz</span></div>'
    '<div style="display:flex;justify-content:space-between;align-items:center;margin-top:12px"><span style="font-size:12px;font-weight:700;letter-spacing:.06em;color:#5B6478">DAI AI NEGOZI</span>'
    + _seg2(1) + '</div>'
    + "".join(f'<div style="display:flex;align-items:center;gap:10px;padding:7px 10px;margin-top:6px;border-radius:12px;background:{bg if n else "#fff"};border:1px solid #E1E6EF"'
              f'{mk}><div class="grow"><div style="font-weight:700;color:{fg if n else "#0B1220"}">{nm}</div>'
              f'<div class="sb">ha {st} · venduti {v}</div>' + (f'<div {mk3} style="font-size:11px;font-weight:700;color:{fg}">= {n * 12} pz</div>' if n else '')
              + f'</div>{_cstep(n, "collo" if n == 1 else "colli")}</div>'
              for (fg, bg), mk, mk3, nm, st, v, n in [(_NT[1], "", "", "FOIANO", 6, 30, 0), (_NT[2], ' data-mk="2"', 'data-mk="3"', "MARLIA", 0, 9, 2),
                                                     (_NT[4], "", "", "S.MARCO", 22, 6, 1), (_NT[5] if 5 in _NT else _NT[4], "", "", "S.CONCORDIO", 3, 2, 0)])
    + '</div><div class="foot"><div class="btn" style="background:#6D3FD1">✓ Fatto</div></div>'
)


# 2026-12-19 · BMS: «Trasferimenti dal BMS» on Oggi; the order's list with the five stores and its search
SCREENS["guide_bms_transfers"] = (
    '<div style="padding:14px 16px">'
    '<div style="display:flex;gap:12px;align-items:center"><div style="width:44px;height:44px;border-radius:13px;background:#E3E9FF;color:#1E3FCC;font-weight:700;display:grid;place-items:center">BMS</div>'
    '<div><div style="font-size:20px;font-weight:700">BMS · Magazzino</div><div class="sb">Sabato 19 dicembre</div></div></div>'
    '<div style="display:flex;gap:10px;margin-top:14px">'
    '<div style="flex:1;background:#fff;border:1px solid #E1E6EF;border-radius:16px;padding:10px"><div style="font-size:10px;font-weight:700;color:#1E3FCC">DA DISTRIBUIRE</div><b style="font-size:22px">2</b> ordini</div>'
    '<div style="flex:1;background:#fff;border:1px solid #E1E6EF;border-radius:16px;padding:10px"><div style="font-size:10px;font-weight:700;color:#0B6B4B">PRONTI PER DDT</div><b style="font-size:22px">1</b> negozi</div></div>'
    '<div data-mk="1" style="margin-top:12px;display:flex;gap:10px;align-items:center;background:#E3E9FF;border:1px solid #C6D5FF;border-radius:14px;padding:9px 10px 9px 12px">'
    '<div style="width:32px;height:32px;border-radius:50%;background:#fff;color:#1E3FCC;display:grid;place-items:center">⇄</div>'
    '<div class="grow"><div style="font-weight:700">Trasferimenti dal BMS</div><div style="font-size:12px;color:#1E3FCC">Nuovo trasferimento · 1 da preparare</div></div>'
    '<b class="mono" style="color:#1E3FCC">1</b><span style="color:#8A93A6">›</span></div>'
    '<div style="margin-top:22px;font-size:17px;font-weight:700">Trasferimenti · BMS</div>'
    '<div data-mk="2" class="btn" style="background:#6D3FD1;margin-top:10px">＋ Nuovo trasferimento</div>'
    '<div data-mk="3" style="margin-top:10px;background:#fff;border:1px solid #E1E6EF;border-radius:16px;padding:10px 12px">'
    '<div style="font-size:11px;font-weight:700;color:#5B21B6;letter-spacing:.06em">DA PREPARARE · 1</div><div style="font-weight:700;font-size:15px;margin-top:4px">Per MARLIA</div>'
    '<div class="sb">3 articoli · 22 pz · entro lun 21/12</div></div>'
    '</div>'
)

_CELL = '<span style="flex:1;height:22px;border-radius:7px;display:grid;place-items:center;font-weight:700;font-size:11px;{}" class="mono">{}</span>'


def _cells(vals, done=()):
    out = []
    for k, s in enumerate(["FO", "MA", "FI", "SM", "SC"]):
        n = vals[k]
        if not n:
            out.append('<span style="flex:1"></span>')
        elif s in done:
            out.append(_CELL.format("background:#DCF7EC;color:#0B6B4B", f"✓{s} {n}"))
        else:
            out.append(_CELL.format("background:#EEF1F6;color:#0B1220", f"{s} {n}"))
    return '<div style="display:flex;gap:5px;margin-top:7px">' + "".join(out) + '</div>'


def _bline(ph, name, ean, cnt, vals, done=(), hl="", mk_=None):
    at = f' data-mk="{mk_}"' if mk_ else ""
    code = ean[:-len(hl)] + f'<b style="background:#FFF4DB;color:#0B1220">{hl}</b>' if hl else ean
    return (f'<div{at} style="background:#fff;border:1px solid #E1E6EF;border-radius:14px;padding:8px 10px;margin-top:8px">'
            f'<div style="display:flex;gap:10px"><div class="ph">{ph}</div><div class="grow"><div class="nm">{name}</div><div class="sb mono">{code}</div></div>'
            f'<b style="color:#5B6478">{cnt}</b></div>{_cells(vals, done)}</div>')


SCREENS["guide_bms_search"] = (
    '<div style="background:#fff;padding:12px 14px;border-bottom:1px solid #E1E6EF;display:flex;gap:10px;align-items:center">'
    '<div class="back" style="background:#F3F5F9;color:#0B1220">‹</div><div><div class="t">WOLSEN</div><div class="sb">Arrivato 16/12 · per FO · MA · FI · SM · SC</div></div></div>'
    '<div style="padding:10px 14px 0"><div data-mk="2" style="height:44px;background:#fff;border:2px solid #2F6BFF;border-radius:13px;display:flex;align-items:center;gap:10px;padding:0 10px 0 12px">'
    '<span style="color:#5B6478">⌕</span><b class="mono grow" style="font-size:16px">7350</b><span style="background:#F3F5F9;border-radius:7px;padding:3px 7px;font-size:11px;font-weight:700;color:#5B6478">ABC</span><span style="color:#5B6478">✕</span></div></div>'
    '<div style="padding:0 14px"><div class="sb" style="margin-top:10px">1 articolo · il codice finisce con <b class="mono">7350</b></div>'
    + _bline("TU", "TELECOMANDO UNIVERSALE 5 IN 1", "8050878947350", "0/35", [10, 10, 5, 5, 5], hl="7350", mk_="3")
    + '<div style="font-size:12px;font-weight:700;letter-spacing:.06em;color:#5B6478;margin-top:18px">SENZA RICERCA: TUTTO L\'ORDINE</div>'
    + _bline("SD", "SVEGLIA DIGITALE CON CONTROLLO VOCALE E PROIETTORE", "8050878949392", "10/20", [5, 5, 5, 5, 0], done=("FO", "FI"), mk_="1")
    + _bline("LN", "LUCE NOTTURNA A LED", "8388777480112", "0/24", [0, 12, 0, 0, 12])
    + '</div>'
)


# 2026-12-23 · «Nuovo trasferimento»: the search button (a label that does not read) and its page
SCREENS["guide_newtr_search"] = (
    '<div style="background:#fff;padding:12px 14px;border-bottom:1px solid #E1E6EF;display:flex;gap:10px;align-items:center">'
    '<div class="back" style="background:#F3F5F9;color:#0B1220">‹</div><div><div class="t">Nuovo trasferimento</div><div class="sb">Da S.FILIPPO · 2 articoli · 32 pz</div></div></div>'
    + _tcap("ARTICOLI", "2")
    + _TBOX + ln("VI", "", "VIT BOBINA DOPPIA CASA LAVORO", _ntchip(2, 10) + " " + _ntchip(4, 10), "", '<div class="mono" style="font-weight:700">16 pz</div>')
    + ln("DO", "", "DOTS C/6 BICCH.ACQUA 25 CL", _ntchip(2, 12), "", '<div class="mono" style="font-weight:700">4 pz</div>') + '</div>'
    '<div style="display:flex;justify-content:flex-end;padding:14px 16px 12px"><div data-mk="1" style="width:48px;height:48px;border-radius:50%;background:#fff;border:1px solid #D5DBE6;'
    'box-shadow:0 3px 8px rgba(11,18,32,.18);display:grid;place-items:center"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="#0B1220" stroke-width="2.2" stroke-linecap="round"><circle cx="11" cy="11" r="7"/><path d="M20 20l-4-4"/></svg></div></div>'
    '<div style="background:#fff;border-top:1px solid #E1E6EF;border-bottom:1px solid #E1E6EF;padding:10px 14px"><div class="btn" style="background:#6D3FD1">Registra · 2 negozi</div></div>'
    '<div style="padding:22px 14px 0;display:flex;gap:10px;align-items:center"><div class="back" style="background:#fff;color:#0B1220">‹</div>'
    '<div data-mk="2" class="grow" style="height:46px;background:#fff;border:2px solid #2F6BFF;border-radius:14px;display:flex;align-items:center;padding:0 12px"><b class="mono grow" style="font-size:16px">3465</b><span style="color:#5B6478">✕</span></div></div>'
    '<div class="sec" style="padding-top:14px">1 ARTICOLO</div>'
    '<div data-mk="3" style="margin:0 14px;border:1px solid #E1E6EF;border-radius:16px;overflow:hidden">'
    + ln("DA", "", "DASH LIQUIDO 23 LAV", "8001090213465 · Detersivi", "", '<div style="color:#8A93A6;font-size:20px">›</div>') + '</div>'
)

_BMS_DARK = ("#0B1220", "#E4E8F0")


# 2026-12-27 · «Nuovo trasferimento»: the BMS warehouse as the last place to send to (goods kept there)
SCREENS["guide_newtr_bms"] = (
    '<div style="background:#fff;padding:12px 14px;border-bottom:1px solid #E1E6EF;display:flex;gap:10px;align-items:center">'
    '<div class="back" style="background:#F3F5F9;color:#0B1220">‹</div><div><div class="t">Nuovo trasferimento</div><div class="sb">Da S.FILIPPO · leggi il prossimo articolo</div></div></div>'
    '<div style="padding:12px 14px">'
    '<div style="background:#fff;border:1px solid #E1E6EF;border-radius:16px;padding:10px 12px;display:flex;justify-content:space-between;align-items:center">'
    '<span style="font-weight:600">Resta a S.FILIPPO</span><span class="mono" style="font-weight:700;font-size:20px">72 pz</span></div>'
    '<div style="display:flex;justify-content:space-between;align-items:center;margin-top:12px"><span style="font-size:12px;font-weight:700;letter-spacing:.06em;color:#5B6478">DAI AI NEGOZI</span>'
    + _seg2(1).replace(' data-mk="1"', "") + '</div>'
    + "".join(f'<div style="display:flex;align-items:center;gap:10px;padding:6px 10px;margin-top:6px;border-radius:12px;background:{bg if n else "#fff"};border:1px solid {fg if n else "#E1E6EF"}"{mk}>'
              f'<div class="grow"><div style="font-weight:700;color:{fg}">{nm}</div><div class="sb">{sub}</div></div>{_cstep(n, "collo" if n == 1 else "colli")}</div>'
              for (fg, bg), mk, nm, sub, n in [(_NT[1], "", "FOIANO", "ha 6 · venduti 30", 0), (_NT[2], "", "MARLIA", "ha 0 · venduti 9", 2),
                                               (_NT[4], "", "S.MARCO", "ha 22 · venduti 6", 0), (_NT[5] if 5 in _NT else _NT[4], "", "S.CONCORDIO", "ha 3 · venduti 2", 0),
                                               (_BMS_DARK, ' data-mk="1"', "BMS", "magazzino · ha 120", 4)])
    + '</div><div class="foot"><div data-mk="2" class="btn" style="background:#6D3FD1">Registra · 1 negozio + BMS</div></div>'
)


def render(names=None):
    from playwright.sync_api import sync_playwright
    os.makedirs(OUT, exist_ok=True)
    with sync_playwright() as p:
        b = p.chromium.launch(executable_path=os.environ.get("CHROME") or None)
        pg = b.new_page(viewport={"width": 360, "height": 700}, device_scale_factor=2)
        for name, html in SCREENS.items():
            if names and name not in names:
                continue
            pg.set_content(f"<html><head><meta charset='utf-8'><style>{CSS}</style></head><body>{html}</body></html>")
            pg.evaluate(MARK_JS)
            png = pg.screenshot()
            im = Image.open(io.BytesIO(png)).convert("RGB")
            path = os.path.join(OUT, name + ".webp")
            im.save(path, "WEBP", quality=82, method=6)
            print(name, im.size, os.path.getsize(path) // 1024, "KB")
        b.close()


if __name__ == "__main__":
    render(sys.argv[1:] or None)
