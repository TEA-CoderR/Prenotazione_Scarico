#!/usr/bin/env bash
# Screenshots of the TEST app on the emulator, with the fake platform (server.py). CI only (scanner.yml «shots»).
#   bash mobile/shots/run.sh casate-scanner-test.apk out/
set -u
APK=$1; OUT=$2; PKG=it.casate.scanner.test
mkdir -p "$OUT"
python3 "$(dirname "$0")/server.py" 8080 > /dev/null 2> "$OUT/server.log" < /dev/null &
SRV=$!
trap 'kill $SRV 2>/dev/null' EXIT
sleep 1
adb reverse tcp:8080 tcp:8080
timeout 120 adb install -r -g "$APK"
adb shell settings put global window_animation_scale 0
adb shell settings put global hide_error_dialogs 1
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
start() { timeout 40 adb shell am start -S -W -n $PKG/it.casate.scanner.MainActivity --es pairUrl http://127.0.0.1:8080 "$@" > /dev/null; }
shot() { sleep "${2:-5}"; adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null 2>&1; sleep 1; timeout 20 adb exec-out screencap -p > "$OUT/$1.png"; echo "shot $1"; }
start --es page home; sleep 8            # first start: pairs, downloads the catalog
start --es page home;       shot 01-oggi
# press and hold the first tile and drop it on the last place (2026-12-29); then the app is opened again: the order stays
start --es page home; sleep 4; adb shell input draganddrop 280 560 800 1300 1500; shot 01j-oggi-spostato 2
start --es page home;       shot 01k-oggi-ordine-salvato 4
adb shell run-as it.casate.scanner.test rm -f shared_prefs/scanner_ui.xml > /dev/null 2>&1
start --es page orders;     shot 02-ordini
# «Ordini e arrivi» with the goods-in of the gestionale (2026-12-19; only the TEST app shows the module for now)
start --es page orders --es open arrived;    shot 02b-ordini-arrivati 6
start --es page orders --es open notarrived; shot 02c-ordini-non-arrivati 6
start --es page orders --es open detail --es find SAPI; shot 02d-ordine 5
start --es page orders --es open new;       shot 02e-nuovo-ordine 4
start --es page orders --es open suppliers; shot 02f-fornitore 4
# «Prenota scarico» / «Merce arrivata» (2026-12-29, the user's design): list · scrolled (the search stays) · one supplier ·
# the month · already booked · booked · the page of the delivery with a note drawn on the emulator and read by the real
# recognition (sharp, blurred, three bad ones) · the three results · the last question · registered
start --es page dockbook;   shot 20a-prenota-elenco 4
start --es page dockbook;   sleep 4; adb shell input swipe 540 1600 540 900 300; shot 20b-prenota-elenco-sotto 2
start --es page dockbook --es find ZAM; shot 20f-prenota-cerca 4
start --es page dockday;    shot 20c-prenota-mese 6
start --es page dockday --es find MERCURY; shot 20g-prenota-sposta 6
start --es page dockbooked; shot 20d-prenotato 5
start --es page dockreceive; shot 21a-merce-arrivata 5
# the same as a week (2026-12-31)
start --es page dockweek; shot 21o-settimana 5
start --es page dockweek --es open bms; shot 21p-settimana-bms 5
start --es page dockweek --es find 1; shot 21q-settimana-dopo 5
start --es page dockbolla --es find MELONI; shot 21h-arrivo-vuoto 4
start --es page dockbolla --es find MELONI --es open ok;      shot 21b-arrivo-tutto 16
start --es page dockbolla --es find MELONI --es open part;    shot 21i-arrivo-manca 16
start --es page dockbolla --es find MELONI --es open refused; shot 21j-arrivo-respinta 16
start --es page dockbolla --es find MELONI --es open ask;     shot 21k-arrivo-conferma 17
start --es page dockbolla --es find MELONI --es open names;   shot 21f-ricevuto-da 5
start --es page dockbolla --es find MELONI --es open bad;     shot 21c-bolla-non-leggibile 14
start --es page dockbolla --es find MELONI --es open bad3;    shot 21d-tre-foto-dal-sito 32
start --es page dockbolla --es find MELONI --es open donepart;    shot 21l-registrato-manca 4
start --es page dockbolla --es find MELONI --es open donerefused; shot 21m-respinta 4
adb shell wm size 1080x2160; adb shell wm density 480
start --es page home;       shot 20a-oggi-tc22 6
start --es page dockday;    shot 20e-prenota-giorni-tc22 6
start --es page dockbolla --es open ok;   shot 21e-bolla-leggibile-tc22 14
adb shell wm size reset; adb shell wm density reset
# a newer app on the platform (2026-12-19): the banner is on Oggi, no longer on DETERSIVI
start --es page home --es update 1.0.999;  shot 01i-oggi-nuova-versione
start --es page det --es update 1.0.999;   shot 03c-detersivi-nuova-versione
start --es page scanpage;   shot 01b-pagina-scansione 3
start --es page scansearch; sleep 3; adb shell input text DASH; shot 01d-cerca-prodotto 4
start --es page searchrecent; shot 01e-cerca-recenti 3
start --es page home --es scan 8000000000017; shot 01c-scheda-prodotto 6
start --es page home --es scan 8003670000015; shot 01f-scheda-altro-prodotto 6
start --es page home --es scan 8003670000015; sleep 6; adb shell input swipe 540 1600 540 600 300; shot 01g-scheda-altro-sotto 2
start --es page prodsales --es scan 8003670000015; shot 01h-vendite-altro-prodotto 6
start --es page det;        shot 03-detersivi
start --es page detsearch;  sleep 3; adb shell input text DASH; shot 03b-detersivi-cerca 4
start --es page det --es scan 8000000000017; shot 04-scan-ordinabile 6
start --es page det --es scan 8720181389917; shot 05-scan-sostituito 6
start --es page det --es scan 8000000000116; shot 06-scan-non-disponibile 6
start --es page det --es scan 8000000000079; shot 07-scan-solo-urgenze 6
start --es page det --es scan 8000000000123; shot 08-scan-non-in-griglia 6
start --es page det --es scan 8051234567890; shot 09-scan-sconosciuto 6
# «Fuori assortimento» (2026-12-17): still in the shop · shelf empty · a wholesaler still has it · in the search
start --es page det --es scan 8000000000222; shot 18-scan-fuori-assortimento 6
start --es page det --es scan 8000000000345; shot 18b-fuori-assortimento-finito 6
start --es page det --es scan 8000000000468; shot 18c-fuori-assortimento-grossista 6
start --es page detsearch;  sleep 3; adb shell input text AJAX; shot 18d-cerca-fuori-assortimento 4
start --es page instore --es scan 8000000000017; shot 04b-in-negozio 4
# sales chart month → week → day (2026-12-12): taps found by the views' descriptions (uiautomator), animations off
ui_bounds() {   # "x1 y1 x2 y2" of the first view with content-desc = $1
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep "content-desc=\"$1\"" | head -1 \
    | sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/'
}
tap_at() {      # tap the view $1 at $2 of its width, in the middle of its height
  set -- $(ui_bounds "$1") "$2"
  [ -n "${4:-}" ] && adb shell input tap $(awk -v a="$1" -v c="$3" -v f="$5" 'BEGIN{printf "%d", a + (c - a) * f}') $(( ($2 + $4) / 2 ))
}
swipe_on() {    # swipe sideways on the view $1: $2 = left (later) or right (earlier)
  set -- $(ui_bounds "$1") "$2"
  [ -n "${4:-}" ] || return 0
  y=$(( ($2 + $4) / 2 )); l=$(( $1 + ($3 - $1) / 5 )); r=$(( $3 - ($3 - $1) / 5 ))
  if [ "$5" = left ]; then adb shell input swipe $r $y $l $y 250; else adb shell input swipe $l $y $r $y 250; fi
}
start --es page det --es scan 8000000000123; shot 04c-vendite-mese 6
tap_at Vendite 0.875;              shot 04d-vendite-nov-settimane 2      # November → its weeks (band under them)
tap_at Vendite 0.45;               shot 04e-vendite-giorni 2             # a week → its 7 days
swipe_on Vendite right;            shot 04f-vendite-giorni-prima 2       # the week before
tap_at "Vendite al mese" 0.5;      shot 04h-pulsante-mese 2              # the switch: straight to the months
adb shell input keyevent KEYCODE_BACK; shot 04g-indietro-chiude 2        # back key: closes the card (not a chart step)
start --es page det --es scan 8000000000017; shot 04i-detersivo-settimane 6   # DETERSIVO opens on the weeks
tap_at "Vendite al giorno" 0.5;    shot 04j-detersivo-giorni 2           # weeks → this week's days
tap_at Vendite 0.3;                shot 04k-tocca-giorno-niente 2        # a day: nothing happens
start --es page instore --es scan 8000000000017; sleep 4; adb shell input swipe 540 1700 540 500 300; shot 04l-in-negozio-vendite 2
# the same with animations on, as a video (how smooth it is; the emulator draws slower than a real scanner)
adb shell settings put global animator_duration_scale 1
start --es page det --es scan 8000000000123; sleep 6
adb shell screenrecord --time-limit 30 /sdcard/vendite.mp4 & REC=$!
sleep 1; tap_at Vendite 0.875; sleep 1.5; tap_at Vendite 0.45; sleep 1.5; swipe_on Vendite right; sleep 1.5
tap_at "Vendite al mese" 0.5; sleep 1.5; tap_at Vendite 0.375; sleep 1.5; adb shell input keyevent KEYCODE_BACK; sleep 2
wait $REC 2>/dev/null; sleep 1
adb pull /sdcard/vendite.mp4 "$OUT/04m-vendite-animazione.mp4" > /dev/null 2>&1 || echo "no video"
adb shell settings put global animator_duration_scale 0
start --es page list;       shot 10-lista
start --es page listsearch; sleep 3; adb shell input text DIXAN; shot 10f-lista-cerca 3
start --es page listclosing; shot 10g-lista-chiude-presto 4
start --es page list; sleep 4; adb shell input swipe 540 1700 540 300 300; adb shell input swipe 540 1700 540 300 300; adb shell input swipe 540 1700 540 300 300; shot 10h-lista-fine 2
start --es page list; sleep 4; adb shell input swipe 540 1500 540 900 400; shot 10i-lista-scorre 2
start --es page listchanged; shot 10j-lista-invia-modifiche 4
start --es page listchanged; sleep 4; adb shell input tap 70 1940; shot 10k-lista-modifiche-cerca 3
# scrolling that starts on the «−» of a line with 1 box: the list scrolls, nothing is removed (2026-12-11)
start --es page list; sleep 4; adb shell input swipe 751 1143 751 450 350; shot 10l-lista-scorri-sul-meno 2
# smoothness: frames of 6 flings up and down the list (emulator numbers: compare runs, not real devices)
start --es page list; sleep 4; adb shell dumpsys gfxinfo $PKG reset > /dev/null
for i in 1 2 3; do adb shell input swipe 540 1700 540 500 150; sleep 1; adb shell input swipe 540 600 540 1800 150; sleep 1; done
adb shell dumpsys gfxinfo $PKG > "$OUT/gfx-lista.txt" 2>&1 || true
start --es page send;       shot 10b-invia
start --es page sendconfirm; shot 10b2-invia-conferma 5
start --es page sent;       shot 10c-inviata
start --es page tasks;      shot 11-da-fare
start --es page requests;   shot 12-ufficio
start --es page thread;     shot 12b-richiesta
start --es page transfers;  shot 13-trasferimenti
start --es page newtr;      shot 13i-nuovo-trasferimento 5
start --es page newtr --es scan 8000000000017; shot 13j-nuovo-dividi 7
start --es page newtr --es scan 8003670000015; shot 13l-nuovo-senza-collo 7
# three products one after the other on the product page: every scan opens the next one
start --es page newtr --es scan 8000000000017,8003670000015,8000000000017; shot 13m-nuovo-tre-letture 12
# the same page on the scanner's shorter screen (TC22: 1080×2160, three-button bar): every store above «Fatto»
adb shell wm size 1080x2160; adb shell wm density 480
start --es page newtr --es scan 8003670000015; shot 13n-nuovo-schermo-tc22 7
start --es page newtr --es scan 8000000000017; shot 13o-nuovo-schermo-tc22-collo 7
# pages fitted to the shorter screen (2026-12-19): the item card of DETERSIVI and the product card, the same layout a bit smaller
start --es page det --es scan 8000000000017; shot 04n-ordinabile-schermo-tc22 6
start --es page home --es scan 8000000000017; shot 01j-scheda-schermo-tc22 6
# «Colli» (2026-12-19): by the box, also on the short screen
start --es page newtr --es box 1 --es scan 8000000000017; shot 13u-nuovo-a-colli-tc22 7
adb shell wm size reset; adb shell wm density reset
# typing a number in «Nuovo trasferimento» (2026-12-17, the store: after typing a quantity the keyboard kept coming back):
# the window «Pezzi per …», then the page under it; what the keyboard does is in 13t-*.txt (mInputShown = on screen)
adb shell settings put secure show_ime_with_hard_keyboard 1
ime() { adb shell dumpsys input_method > "$OUT/$1.txt" 2>&1; grep -E "mInputShown|mServedView=|mCurFocusedWindowName|mFocusedWindow=" "$OUT/$1.txt" | head -6 | sed "s/^/$1: /"; }
tap_text() {    # tap the middle of the first view with text = $1
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  set -- $(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep "text=\"$1\"" | head -1 \
    | sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/')
  [ -n "${4:-}" ] && adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
}
tap_field() {   # tap the number of the window (its text field), as the store does to type it
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  set -- $(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep 'class="android.widget.EditText"' | tail -1 \
    | sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/')
  [ -n "${4:-}" ] && adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
}
snap() { timeout 20 adb exec-out screencap -p > "$OUT/$1.png"; echo "shot $1"; }   # as it is (the keyboard stays)
start --es page newtr --es scan 8000000000017; sleep 7
tap_at "Scrivi il numero" 0.5;  sleep 2; tap_field; sleep 2; ime 13t1-ime; snap 13t1-numero-finestra
adb shell input text 3; tap_text OK; sleep 2; ime 13t2-ime; snap 13t2-dopo-ok
sleep 3;                        ime 13t3-ime; snap 13t3-dopo-ok-3s
tap_at "Scrivi il numero" 0.5;  sleep 2; tap_field; sleep 2; adb shell input text 4; adb shell input keyevent KEYCODE_ENTER
sleep 2; ime 13t4-ime; snap 13t4-dopo-invio
adb shell settings put secure show_ime_with_hard_keyboard 0
# by the box: + twice on FOIANO (2 boxes = 24 pz) · the number typed in boxes · back to pieces (24, «2 colli»)
start --es page newtr --es box 1 --es scan 8000000000017; sleep 7
tap_at Aggiungi 0.5; sleep 1; tap_at Aggiungi 0.5; shot 13v-colli-piu-due 2
tap_at "Scrivi il numero" 0.5; shot 13w-colli-scrivi 3
adb shell input keyevent KEYCODE_BACK; sleep 1
tap_at Pezzi 0.5; shot 13x-colli-torna-a-pezzi 2
# a label that does not read (2026-12-23): the search button · the last digits · the product opened · back to the transfer
start --es page newtr; sleep 5; tap_at "Cerca un articolo da trasferire" 0.5; sleep 2; adb shell input text 3465; shot 13y-nuovo-cerca 4
adb shell input keyevent KEYCODE_ENTER; shot 13z-nuovo-cerca-aperto 4
start --es page newtr --es open register; shot 13k-nuovo-registra 6
start --es page transfers;  shot 13p-trasferimenti-in-corso 6
start --es page made;       shot 13q-miei-trasferimenti 6
start --es page made;       sleep 6; adb shell input swipe 540 1700 540 500 300; shot 13r-miei-trasferimenti-sotto 2
start --es page newtr --es draft 43; shot 13s-modifica 6
start --es page pick --es scan 8000000000017,8000000000017,8000000000055;  shot 13b-prepara 6
start --es page pick --es open menu; shot 13e-scelta 6
start --es page pick --es open short; shot 13f-ne-mancano 6
start --es page treceive --es open got; shot 13g-ricevi-riga 6
start --es page device;     shot 17-menu-scanner 5
start --es page ready;      shot 13h-pronto 6
start --es page tddt;       shot 13c-ddt 5
start --es page treceive;   shot 13d-ricevi 5
# «Altri fornitori» and «Da contare» (2026-12-29): state = what became of the list of LA BRIANTINA on the fake platform
start --es page supday;     shot 14-altri-fornitori 5
start --es page supday --es open pick; shot 14b-fornitori-cambia-giorno 5
start --es page supday --es open all;  shot 14c-fornitori-tutti 5
start --es page supplier;   shot 14d-fornitore 5
start --es page supplier --es state draft; shot 14e-fornitore-in-corso 5
start --es page supplier --es state full --es open confirm; shot 14f-fornitore-invia 5
start --es page supplier --es state draft --es open confirm; shot 14f2-fornitore-sotto-minimo 5
start --es page supplier --es open nothing; shot 14g-fornitore-non-serve 5
start --es page supplier --es open best;  shot 14h-fornitore-piu-venduti 5
start --es page supplier --es open every; shot 14i-fornitore-tutti 5
start --es page supplier --es scan 8001001000002; shot 14j-fornitore-articolo 6
start --es page supplier --es scan 8001001000009; shot 14k-fornitore-non-consigliato 6
start --es page supplier --es scan 8001005000000; shot 14k2-fornitore-senza-logo 6
start --es page supplier --es state sent;     shot 14l-stato-inviato 5
start --es page supplier --es state waiting;  shot 14m-stato-minimo 5
start --es page supplier --es state refused;  shot 14n-stato-non-ordinato 5
start --es page supplier --es state ordered;  shot 14o-stato-ordinato 5
start --es page supplier --es state bms;      shot 14p-stato-bms 5
start --es page supplier --es state full --es open offline; shot 14q-stato-senza-rete 5
# an item in no Griglia (2026-12-30): the store says whose it is; then what the office did with it
start --es page supplier --es open prop --es scan 8000061065491; shot 14s-non-in-griglia 6
start --es page supplier --es open pickprop --es scan 8000061065491; shot 14s2-scegli-fornitore 6
start --es page supplier --es open prop --es find SAIS --es scan 8000061065491; shot 14s3-proposta-foto 6
start --es page supplier --es open prop --es scan 8001234567890; shot 14s4-sconosciuto 6
start --es page supplier --es open prop --es scan 8009629059132; shot 14s5-senza-lista 6
start --es page supplier --es open prop --es state prop-sent --es scan 8000061065491; shot 14s6-in-verifica 6
start --es page supplier --es open prop --es state prop-no --es scan 8000061065491; shot 14s7-non-aggiunto 6
start --es page supplier --es open prop --es state prop-asked --es scan 8009629059132; shot 14s8-richiesta-inviata 6
start --es page supplier --es state prop-yes; shot 14s9-aggiunto 7
start --es page supplier --es scan 8001001000012; shot 14t-articolo-nuovo 6
start --es page tocount;    shot 14r-da-contare 5
start --es page history;    shot 15-ordini-passati
start --es page volantino;  shot 16-volantino
# the back key (Back.kt, 2026-12-12): every page goes back to the one under it; Oggi asks before leaving
back() { sleep "${1:-5}"; adb shell input keyevent KEYCODE_BACK; }
start --es page home --es scan 8003670000015; back 6; shot 19a-indietro-scheda-a-oggi 1
start --es page scanpage;   back 4; shot 19b-indietro-scansione-a-oggi 1
start --es page dockbolla; back 7; shot 19c-indietro-registra-a-elenco 1
start --es page dockday; back 7; shot 19d-indietro-prenota-a-elenco 1
start --es page orders --es scan 8003670000015; back 6; shot 19e-indietro-scheda-a-ordini 1
start --es page treceive;   back 6; shot 19f-indietro-ricevi-a-trasferimenti 1
start --es page suppliers;  back 4; shot 19g-indietro-altri-fornitori-a-oggi 1
start --es page home;       back 4; shot 19h-oggi-primo-indietro 0.3
start --es page home;       back 4; adb shell input keyevent KEYCODE_BACK; shot 19i-oggi-secondo-indietro-esce 1
# a manager scanner (pairCode GESTIONE, 2026-12-12): choose the store, Oggi, «Cambia negozio», unsent changes, next day
start --es page mchoose --es pairCode GESTIONE; sleep 6
start --es page mchoose --es pairCode GESTIONE;  shot 20-gestione-scegli 4
start --es page mhome --es pairCode GESTIONE;    shot 20b-gestione-oggi 6
start --es page mswitch --es pairCode GESTIONE;  shot 20c-gestione-cambia 6
start --es page mlist --es pairCode GESTIONE;    shot 20d-gestione-lista 6
start --es page mpending --es pairCode GESTIONE; shot 20e-gestione-non-inviate 6
start --es page mstill --es pairCode GESTIONE;   shot 20f-gestione-ancora-qui 6
start --es page mhome --es pairCode GESTIONE --es store 0; shot 20g-gestione-bms 6
start --es page mhome --es pairCode GESTIONE --es scan 8000000000017; shot 20h-gestione-scheda-prodotto 8
# the BMS warehouse scanner (pairCode BMS): its own app (2026-12-11)
start --es page bms --es pairCode BMS; sleep 6
start --es page bms --es pairCode BMS;        shot 18-bms-oggi 5
start --es page bms --es pairCode BMS --es update 1.0.999; shot 18g-bms-oggi-nuova-versione 5
start --es page bmsorder --es pairCode BMS;   shot 18b-bms-ordine 5
start --es page bmsitem --es pairCode BMS;    shot 18c-bms-articolo 6
start --es page bmsitem --es pairCode BMS --es open qty; shot 18d-bms-quantita-diversa 7
start --es page bmsstores --es pairCode BMS;  shot 18e-bms-negozi 5
start --es page bmsstore --es pairCode BMS --es store 3; shot 18f-bms-negozio 5
start --es page bmsstore --es pairCode BMS --es store 1; shot 18g-bms-negozio-pronto 5
start --es page bmsorder --es pairCode BMS --es scan 8001234500024; shot 18h-bms-scansione 6
# 2026-12-19: «Trasferimenti dal BMS» (Oggi has the line, 18) · a new transfer from BMS to the five stores · the order's
# list with the five store cells · its search (the barcode's last digits)
start --es page transfers --es pairCode BMS; shot 18j-bms-trasferimenti 6
start --es page newtr --es pairCode BMS --es scan 8000000000017; shot 18k-bms-nuovo-cinque-negozi 7
adb shell wm size 1080x2160; adb shell wm density 480
start --es page newtr --es pairCode BMS --es scan 8000000000017; shot 18l-bms-nuovo-tc22 7
start --es page bmsorder --es pairCode BMS; shot 18m-bms-ordine-tc22 5
adb shell wm size reset; adb shell wm density reset
start --es page bmsorder --es pairCode BMS --es find 7350; shot 18n-bms-cerca-7350 5
start --es page bmsorder --es pairCode BMS --es find luce; shot 18o-bms-cerca-nome 5
adb shell settings put secure show_ime_with_hard_keyboard 1
start --es page bmsorder --es pairCode BMS; sleep 5; tap_at "Cerca un articolo: anche le ultime cifre del codice" 0.5; sleep 2
adb shell input text 3871; shot 18p-bms-cerca-tastiera 3
adb shell settings put secure show_ime_with_hard_keyboard 0
adb logcat -d -t 400 '*:E' > "$OUT/logcat-errors.txt" || true
ls -la "$OUT"
kill $SRV 2>/dev/null || true
