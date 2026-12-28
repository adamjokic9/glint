#!/bin/bash
# Drives the real app on an emulator and prints small screenshots as base64.
shot() { adb exec-out screencap -p > s.png; convert s.png -resize 560x -quality 55 s.jpg; echo "SHOT $1 $(base64 -w0 s.jpg)"; echo "STATE $1 files $(adb shell run-as app.adamtv.tv ls cache/rewind 2>/dev/null | wc -l)"; tail -1 mock.log; }
k() { for c in "$@"; do adb shell input keyevent $c; sleep 0.15; done; }
adb install -r android/app/build/outputs/apk/debug/AdamTV-debug.apk
adb logcat -c
adb shell am start -n app.adamtv.tv/.MainActivity; sleep 15; shot 01-start
k 22; sleep 1; k 22; sleep 1
for i in 1 2 3 4; do k 23; sleep 3; grep -q "OPEN 1" <(tail -1 mock.log) && break; done; sleep 5; shot 02-preview
k 23; sleep 8; shot 03-full
k 20; sleep 5; k 20; sleep 56; shot 04-ch3-live-after-restart
k 89 89 89 89; sleep 2; for i in 05 06 07 08 09 10 11 12; do shot $i-ch3-across; sleep 3; done
k 23; sleep 1; k 22 22; k 23; sleep 3; shot 13-ch3-golive
k 4; sleep 1; k 20; sleep 9; k 85; sleep 1; shot 14-ch4-paused; sleep 30; k 85; sleep 1
for i in 15 16 17 18 19 20 21; do shot $i-ch4-across; sleep 3; done
k 3; sleep 4; echo "after home:"; tail -2 mock.log
cat mock.log | sed 's/^/MOCK /'
adb logcat -d | grep -E " ATV |FATAL|E AndroidRuntime|ExoPlayerImplInternal|Playback error" | tail -80 | sed "s/^/LOGC /"
