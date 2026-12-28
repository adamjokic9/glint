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
k 85; sleep 1; shot 04-paused; sleep 9; shot 05-paused10
k 85; sleep 3; shot 06-resumed
k 21 21; sleep 3; shot 07-back20
k 22; sleep 3; shot 08-fwd30
k 89 89; sleep 3; shot 09-rew-key
k 23; sleep 1; shot 10-buttons
k 22 22; k 23; sleep 3; shot 11-golive
k 4; sleep 1; k 85; sleep 3; k 4; sleep 4; shot 12-guide-after-pause
adb shell input keyevent --longpress 4; sleep 5; shot 12b-full-again; k 20; sleep 8; shot 13-ch2-full
k 85; sleep 42; shot 14-ch2-paused-through-drop
k 85; sleep 3; shot 15-ch2-resumed
sleep 40; shot 16-ch2-after-break
k 20; sleep 39; shot 17-ch3
k 89; sleep 14; shot 18-ch3-rewound-over-jump
k 89 89 89 ; sleep 3; shot 19-ch3-back
sleep 25; shot 20-ch3-later
k 3; sleep 4; echo "after home:"; tail -2 mock.log
cat mock.log | sed 's/^/MOCK /'
adb logcat -d | grep -E " ATV |FATAL|E AndroidRuntime|ExoPlayerImplInternal|Playback error" | tail -80 | sed "s/^/LOGC /"
