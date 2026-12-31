#!/usr/bin/env bash
# The Google Play build on Android 16 (scanner.yml «play», label "google-play"):
#   bash mobile/shots/play.sh play.apk test-on-api-36.apk out/
# 1. the real Play build: starts, pairing page, no self-update left. 2. the TEST app built with the same target (36) and
# the fake platform: the pages keep clear of the bars and the keyboard, the back key works, pictures for the store page.
set -u
PLAY=$1; TEST=$2; OUT=$3; PKG=it.casate.scanner
mkdir -p "$OUT/store"
python3 "$(dirname "$0")/server.py" 8080 > /dev/null 2> "$OUT/server.log" < /dev/null &
SRV=$!
trap 'kill $SRV 2>/dev/null' EXIT
sleep 1
adb reverse tcp:8080 tcp:8080
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 0; done
adb shell settings put global hide_error_dialogs 1
FAIL=0
ok() { if [ "$1" = 0 ]; then echo "OK   $2"; else echo "FAIL $2"; FAIL=1; fi | tee -a "$OUT/checks.txt"; [ "$1" = 0 ] || FAIL=1; }
snap() { timeout 20 adb exec-out screencap -p > "$OUT/$1.png"; echo "shot $1"; }
front() { adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'; }

adb install -r -g "$PLAY"; ok $? "play build installs on Android 16"
adb shell am start -W -n $PKG/$PKG.MainActivity > /dev/null; sleep 6; snap p1-collega
front | grep -q "$PKG/"; ok $? "play build is open"
adb shell dumpsys package $PKG | grep -q REQUEST_INSTALL_PACKAGES; [ $? = 1 ]; ok $? "no permission to install packages"
adb shell dumpsys jobscheduler | grep -q "$PKG/.AutoUpdateJob"; [ $? = 1 ]; ok $? "no night update job"
adb shell input tap 540 1000; sleep 3; snap p2-collega-tastiera
adb shell input keyevent KEYCODE_BACK; sleep 1; adb shell input keyevent KEYCODE_BACK; sleep 2
front | grep -q "$PKG/"; [ $? = 1 ]; ok $? "back leaves the pairing page"

T=$PKG.test
adb install -r -g "$TEST"; ok $? "test build (target 36) installs"
start() { timeout 40 adb shell am start -S -W -n $T/$PKG.MainActivity --es pairUrl http://127.0.0.1:8080 "$@" > /dev/null; }
start --es page home; sleep 10
start --es page home; sleep 6; snap t1-oggi
start --es page det; sleep 6; snap t2-detersivi
start --es page det --es scan 8000000000017; sleep 7; snap t3-scheda
adb shell input keyevent KEYCODE_BACK; sleep 2; snap t3b-scheda-indietro
front | grep -q "$T/"; ok $? "back closes the card, not the app"
start --es page list; sleep 6; snap t4-lista
start --es page listsearch; sleep 4; adb shell input text DIXAN; sleep 3; snap t5-lista-cerca-tastiera
start --es page thread; sleep 6; snap t6-richiesta
start --es page newtr --es scan 8000000000017; sleep 8; snap t7-nuovo-trasferimento
start --es page scanpage; sleep 5; snap t8-scansione
start --es page pick --es open menu; sleep 6; snap t9-finestra-in-basso
start --es page home; sleep 5; adb shell input keyevent KEYCODE_BACK; sleep 1; front | grep -q "$T/"; ok $? "first back on Oggi stays"
adb shell cmd overlay enable com.android.internal.systemui.navbar.threebutton; sleep 3
start --es page list; sleep 6; snap t10-lista-tre-tasti
adb shell cmd overlay disable com.android.internal.systemui.navbar.threebutton; sleep 2

# pictures for the store page: 9:16 (Google Play refuses anything longer than 2:1), clean status bar
adb shell wm size 1080x1920; adb shell wm density 400; sleep 3
adb shell settings put global sysui_demo_allowed 1
demo() { adb shell am broadcast -a com.android.systemui.demo -e command "$@" > /dev/null; }
demo enter; demo clock -e hhmm 0900; demo notifications -e visible false; demo battery -e level 100 -e plugged false
store() { sleep 7; snap "store/$1"; }
start --es page det --es scan 8000000000017; store 1-scheda-articolo
start --es page list; store 2-lista
start --es page home --es scan 8003670000015; store 3-giacenze-negozi
start --es page newtr --es scan 8000000000017; store 4-trasferimento
start --es page pick; store 5-prepara
start --es page prodsales --es scan 8003670000015; store 6-vendite
start --es page bms --es pairCode BMS; sleep 8
start --es page bmsorder --es pairCode BMS; store 7-magazzino
demo exit; adb shell wm size reset; adb shell wm density reset
adb logcat -d -b crash > "$OUT/crash.txt" 2>&1
grep -q "it.casate.scanner" "$OUT/crash.txt"; [ $? = 1 ]; ok $? "no crash"
cat "$OUT/checks.txt"
exit $FAIL
