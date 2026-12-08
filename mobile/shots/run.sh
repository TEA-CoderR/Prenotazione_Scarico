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
start --es page orders;     shot 02-ordini
start --es page orders --es open actions; shot 02b-ordine-azioni 5
start --es page orders --es open book;    shot 02c-prenota-scarico 6
start --es page orders --es open book2;   shot 02d-prenota-giorno 6
start --es page orders --es open register; shot 02e-registra-arrivo 5
adb shell input swipe 540 1700 540 700 400; shot 02f-registra-arrivo-sotto 2
start --es page scanpage;   shot 01b-pagina-scansione 3
start --es page home --es scan 8000000000017; shot 01c-scheda-prodotto 6
start --es page det;        shot 03-detersivi
start --es page det --es scan 8000000000017; shot 04-scan-ordinabile 6
start --es page det --es scan 8720181389917; shot 05-scan-sostituito 6
start --es page det --es scan 8000000000116; shot 06-scan-non-disponibile 6
start --es page det --es scan 8000000000079; shot 07-scan-solo-urgenze 6
start --es page det --es scan 8000000000123; shot 08-scan-non-in-griglia 6
start --es page det --es scan 8051234567890; shot 09-scan-sconosciuto 6
start --es page instore --es scan 8000000000017; shot 04b-in-negozio 4
start --es page list;       shot 10-lista
adb shell input swipe 540 1700 540 1100 400; shot 10d-lista-scorre 2
adb shell input swipe 540 1100 540 1500 400; shot 10e-lista-risale 2
start --es page send;       shot 10b-invia
start --es page sent;       shot 10c-inviata
start --es page tasks;      shot 11-da-fare
start --es page requests;   shot 12-ufficio
start --es page thread;     shot 12b-richiesta
start --es page transfers;  shot 13-trasferimenti
start --es page pick --es scan 8000000000017,8000000000017,8000000000055;  shot 13b-prepara 6
start --es page pick --es open menu; shot 13e-scelta 6
start --es page pick --es open short; shot 13f-ne-mancano 6
start --es page treceive --es open got; shot 13g-ricevi-riga 6
start --es page device;     shot 17-menu-scanner 5
start --es page ready;      shot 13h-pronto 6
start --es page tddt;       shot 13c-ddt 5
start --es page treceive;   shot 13d-ricevi 5
start --es page suppliers;  shot 14-altri-fornitori
start --es page history;    shot 15-ordini-passati
start --es page volantino;  shot 16-volantino
adb logcat -d -t 400 '*:E' > "$OUT/logcat-errors.txt" || true
ls -la "$OUT"
kill $SRV 2>/dev/null || true
