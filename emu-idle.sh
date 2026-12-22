#!/bin/bash
# Electric Eel in the emulator, doing nothing: what runs anyway (the start screen with its pieces and title, Home, a playing video)
set -x
APK=ElectricEel-x86.apk
adb logcat -c || true
adb shell wm size 1280x720; adb shell wm density 213
adb shell settings put global hide_error_dialogs 1
(adb logcat -v time > logcat.txt 2>&1 </dev/null &)
for i in 1 2 3; do adb wait-for-device; timeout 180 adb install -r -g $APK && break; sleep 15; done
for p in READ_MEDIA_VIDEO READ_MEDIA_IMAGES READ_EXTERNAL_STORAGE POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$p 2>/dev/null; done
adb shell mkdir -p "'/sdcard/Movies/ElectricEel Offline'"
adb push test.webm "/sdcard/Movies/ElectricEel Offline/Test Video [jNQXAC9IVRw].webm"
adb push test.webm "/sdcard/Movies/ElectricEel Offline/Second Test [dQw4w9WgXcQ].webm"
adb shell content call --method scan_volume --uri content://media --arg external_primary || true
shot() { sleep 0.5; timeout 30 adb exec-out screencap -p > shot_$1.png; }
key() { timeout 10 adb shell input keyevent $1; sleep ${2:-1}; }
adb shell am start -n $PKG/com.liskovsoft.smartyoutubetv2.tv.ui.main.SplashActivity; sleep 45; shot 01_start
timeout 10 adb shell pidof $PKG > pid.txt
idle() {
  adb shell dumpsys gfxinfo $PKG reset >/dev/null
  adb shell perfetto -o /data/misc/perfetto-traces/$1.pftrace -t 15s -b 64mb sched freq gfx view input am wm dalvik binder_driver --app $PKG </dev/null >/dev/null 2>&1
  adb pull /data/misc/perfetto-traces/$1.pftrace $1.pftrace; adb shell dumpsys gfxinfo $PKG > gfx_$1.txt
}
idle idle_start; shot 02_after_start
# Home (Empfohlen): down the rail
key KEYCODE_DPAD_LEFT 1; key KEYCODE_DPAD_DOWN 1; key KEYCODE_DPAD_CENTER 6; key KEYCODE_DPAD_RIGHT 3; shot 03_home
idle idle_home
# a video playing, controls hidden
adb shell am start -a android.intent.action.VIEW -d "https://www.youtube.com/watch?v=jNQXAC9IVRw" $PKG; sleep 25; shot 04_video
timeout 10 adb shell pidof $PKG >> pid.txt
idle idle_player
# which code runs each frame: the main thread's methods for 6 s (ART method trace, sampled)
P=$(timeout 10 adb shell pidof $PKG | tr -d '\r' | awk '{print $1}')
adb shell am profile start $P /data/local/tmp/player.trace; sleep 3; adb shell am profile stop $P; sleep 3
adb pull /data/local/tmp/player.trace player.trace
pkill -f "adb logcat" || true
exit 0
