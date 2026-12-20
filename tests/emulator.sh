#!/bin/bash
mkdir -p prove
P=com.galanthusstudio.dritto
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
( while sleep 10; do adb shell dumpsys meminfo $P | grep -E "TOTAL PSS" ; done > prove/memoria.txt 2>&1 ) & M=$!
for t in t4_serverDiRiserva t1_dallaRicercaAllArrivo t2_ricalcolo t3_schermate; do
  adb shell am instrument -w -e class $P.DeviceTest#$t $P.test/androidx.test.runner.AndroidJUnitRunner | tee -a prove/risultato.txt
done
kill $M
adb logcat -d > prove/logcat.txt
adb pull /sdcard/Android/data/$P/files prove/schermate || true
grep -h DRITTO prove/logcat.txt > prove/guida.txt || true
[ "$(grep -c "^OK (" prove/risultato.txt)" = 4 ]
