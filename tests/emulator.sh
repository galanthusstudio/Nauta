#!/bin/bash
mkdir -p prove
P=com.galanthusstudio.dritto
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w $P.test/androidx.test.runner.AndroidJUnitRunner | tee prove/risultato.txt
adb logcat -d > prove/logcat.txt
adb pull /sdcard/Android/data/$P/files prove/schermate || true
grep -h DRITTO prove/logcat.txt > prove/guida.txt || true
grep -q "^OK (" prove/risultato.txt
