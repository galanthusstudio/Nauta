#!/bin/bash
mkdir -p prove
P=com.galanthusstudio.dritto
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell settings put global hide_error_dialogs 1
adb shell wm size 720x1560; adb shell wm density 280 # meno pixel: il telefono virtuale disegna via software
( while sleep 10; do adb shell dumpsys meminfo $P | grep -E "TOTAL PSS" ; done > prove/memoria.txt 2>&1 ) & M=$!
for t in t4_serverDiRiserva t5_civici t6_voci t1_dallaRicercaAllArrivo t2_ricalcolo t3_schermate; do
  adb shell am instrument -w -e class $P.DeviceTest#$t $P.test/androidx.test.runner.AndroidJUnitRunner | tee -a prove/risultato.txt
done
kill $M
adb logcat -d > prove/logcat.txt
adb pull /sdcard/Android/data/$P/files prove/schermate || true
grep -h DRITTO prove/logcat.txt > prove/guida.txt || true
[ "$(grep -c "^OK (" prove/risultato.txt)" = 6 ]
[ $? = 0 ] || exit 1
# --- APK definitivo (compresso), con GPS del telefono, servizio in primo piano e schermo spento
adb uninstall $P.test; adb uninstall $P
adb install -r app/build/outputs/apk/release/app-release.apk
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION POST_NOTIFICATIONS; do adb shell pm grant $P android.permission.$p || true; done
adb shell settings put secure location_mode 3
adb logcat -c
adb emu geo fix 12.4870 41.8600
adb shell am start -W -a android.intent.action.VIEW -d "geo:41.8763,12.4810?q=41.8763,12.4810\(Piramide\)" $P
for i in 1 2 3 4 5 6; do adb emu geo fix 12.4870 41.8600; sleep 3; done
tap() { for i in 1 2 3 4 5 6; do adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; B=$(adb shell cat /sdcard/u.xml | grep -oE "text=\"$1\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -oE "[0-9]+" | tail -4 | tr '\n' ' '); set -- "$1" $B; [ -n "$5" ] && { adb shell input tap $((($2+$4)/2)) $((($3+$5)/2)); echo "tocco $1"; return; }; sleep 4; done; echo "non trovo $1"; }
adb shell am force-stop com.google.android.apps.nexuslauncher; sleep 10
adb exec-out screencap -p > prove/finale-1.png
sleep 15 # il percorso deve essere pronto
for k in 1 2 3; do tap Avvia; sleep 6; adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml | grep -q 'text="Termina"' && { echo "guida partita"; break; }; done
# finestrella: tasto Home, app recenti, tasto Indietro
pinned() { adb shell dumpsys activity activities | grep -qiE "windowingMode=pinned|mode=pinned" && echo "finestrella $1: SI" || echo "finestrella $1: NO"; }
adb shell input keyevent 3; sleep 5; pinned home | tee prove/pip.txt; adb exec-out screencap -p > prove/pip-home.png
adb shell am start -n $P/.MainActivity >/dev/null; sleep 5
adb shell input keyevent 187; sleep 5; pinned recenti | tee -a prove/pip.txt; adb exec-out screencap -p > prove/pip-recenti.png
adb shell input keyevent 3; sleep 2; adb shell am start -n $P/.MainActivity >/dev/null; sleep 5
adb shell input keyevent 4; sleep 5; pinned indietro | tee -a prove/pip.txt; adb exec-out screencap -p > prove/pip-indietro.png
adb shell am start -n $P/.MainActivity >/dev/null; sleep 5
adb shell input keyevent 26 # schermo spento
for i in $(seq 1 12); do adb emu geo fix 12.4870 $(python3 -c "print(41.8600-$i*0.00025)"); sleep 2; done
adb shell dumpsys activity services $P > prove/servizio.txt
adb shell dumpsys notification --noredact | grep -E "android.(title|text)=" | grep -iE " m ·| km ·|min ·|Navigazione" | tee prove/notifica.txt
adb shell input keyevent 224; adb shell wm dismiss-keyguard; sleep 6; adb exec-out screencap -p > prove/finale-2.png
adb logcat -d > prove/logcat-finale.txt
grep -A12 "FATAL EXCEPTION" prove/logcat-finale.txt | grep -A12 "$P" && exit 1
grep -q "isForeground=true" prove/servizio.txt && [ -s prove/notifica.txt ] && adb shell pidof $P
