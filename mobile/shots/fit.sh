#!/usr/bin/env bash
# Screenshots «fit the page to the screen» (2026-12-19): the same pages on three screen sizes, before (fit 0) and after.
# CI only (scanner.yml «fit-shots», pull requests labelled "scanner-fit"; nothing is published, only an artifact):
#   bash mobile/shots/fit.sh casate-scanner-test.apk out/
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
# size name · wm size · density · three-button navigation bar (the store scanners have one)
size() {
  case $1 in
    grande) adb shell wm size reset; adb shell wm density reset; adb shell cmd overlay disable com.android.internal.systemui.navbar.threebutton ;;
    tc22)   adb shell wm size 1080x2160; adb shell wm density 480; adb shell cmd overlay enable com.android.internal.systemui.navbar.threebutton ;;
    piccolo) adb shell wm size 720x1280; adb shell wm density 320; adb shell cmd overlay enable com.android.internal.systemui.navbar.threebutton ;;
  esac
  sleep 3
}
start --es page home; sleep 8            # first start: pairs, downloads the catalog
for S in grande tc22 piccolo; do
  size $S
  for F in 0 1; do
    W=$([ $F = 0 ] && echo prima || echo dopo)
    start --es fit $F --es page det --es scan 8000000000017; shot $S-$W-1-ordinabile 6
    start --es fit $F --es page det --es scan 8720181389917; shot $S-$W-2-sostituito 6
    start --es fit $F --es page det --es scan 8000000000079; shot $S-$W-3-solo-urgenze 6
    start --es fit $F --es page det --es scan 8000000000222; shot $S-$W-4-fuori-assortimento 6
    start --es fit $F --es page home --es scan 8000000000017; shot $S-$W-5-scheda-prodotto 6
    start --es fit $F --es page home --es scan 8003670000015; shot $S-$W-6-scheda-altro 6
    start --es fit $F --es page newtr --es scan 8000000000017; shot $S-$W-7-nuovo-trasferimento 7
  done
  start --es page home --es scan 8000000000017 --es sup below; shot $S-fornitore-sotto 6
done
# a manager scanner: supplier and purchase price on the product card
start --es page mchoose --es pairCode GESTIONE; sleep 6
for S in grande tc22 piccolo; do
  size $S
  start --es page mhome --es pairCode GESTIONE --es scan 8000000000017; shot $S-dopo-8-scheda-gestione 8
  start --es page mhome --es pairCode GESTIONE --es scan 8000000000017 --es fit 0; shot $S-prima-8-scheda-gestione 8
done
size grande
adb logcat -d -t 400 '*:E' > "$OUT/logcat-errors.txt" || true
ls -la "$OUT"
