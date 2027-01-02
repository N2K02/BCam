#!/usr/bin/env bash
# Runs on a booted emulator: instrumented tests on the debug build, then the
# minified release build (R8, like the published APK) records a real video.
set -euo pipefail
python3 .github/scripts/test_reliability.py
python3 .github/scripts/test_system_palette.py
PKG=com.bcam.app
SDK="${ANDROID_HOME:-$ANDROID_SDK_ROOT}"

fail() {
  echo "::error title=Release startup check::$1"
  adb logcat -d -b crash | tail -60 || true
  adb logcat -d | grep -E "BCam|AndroidRuntime|MediaRecorder|CameraService" | tail -80 || true
  exit 1
}
alive() {
  adb shell pidof "$PKG" >/dev/null || fail "$1: the app is not running"
  if adb logcat -d -b crash | grep -q "$PKG"; then fail "$1: the app crashed"; fi
}

chmod +x gradlew
./gradlew --no-daemon connectedDebugAndroidTest assembleRelease -PemulatorAbi=true || {
  adb logcat -d | grep -E "BCam|AndroidRuntime|TestRunner|MediaRecorder|CameraService" | tail -120 || true
  exit 1
}

BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
keytool -genkeypair -keystore "$RUNNER_TEMP/check.jks" -storepass checkcheck -alias check -keyalg RSA \
  -dname CN=check -validity 30
"$BT/apksigner" sign --ks "$RUNNER_TEMP/check.jks" --ks-pass pass:checkcheck \
  --out "$RUNNER_TEMP/release-check.apk" app/build/outputs/apk/release/app-release-unsigned.apk
adb root >/dev/null; sleep 3; adb wait-for-device
adb uninstall "$PKG" >/dev/null 2>&1 || true
adb install -g "$RUNNER_TEMP/release-check.apk"
# Manual updater only: no inherited Shizuku authorization, recording's
# previously declared notification consent remains unchanged.
permissions=$(adb shell dumpsys package "$PKG")
! grep -q 'moe.shizuku.manager.permission.API_V23' <<< "$permissions" || fail "Unexpected Shizuku permission in manual host"
grep -q 'android.permission.POST_NOTIFICATIONS' <<< "$permissions" || fail "Recording's existing notification permission disappeared"
adb shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow
adb logcat -c; adb logcat -b crash -c

adb shell am start -W -n "$PKG/.SettingsActivity" -a com.bcam.app.OPEN_HOME
sleep 5; alive "Home"
python3 .github/scripts/reliability.py baseline "$PKG" reliability --component "$PKG/.SettingsActivity" --action com.bcam.app.OPEN_HOME
python3 .github/scripts/reliability.py ui "$PKG" reliability --label Quit --label "Start recording" --label "Ready to record"
python3 .github/scripts/reliability.py settings "$PKG" reliability
adb shell am start -W -n "$PKG/.MainActivity"
sleep 15; alive "Recording"
adb logcat -d -s BCam | grep -F "Native recording policy active" || fail "Real recording did not use native domain policy"
adb shell dumpsys activity services "$PKG" | grep -q "isForeground=true" || fail "The recorder did not start in the foreground"
adb shell dumpsys activity services "$PKG" | grep -q OverlayControlService || fail "The floating controls did not start"
# The existing real recording and floating panel must survive both system
# palette changes. No production markers or changed recorder settings.
mkdir -p reliability
for mode in no yes; do
  adb shell cmd uimode night "$mode"
  sleep 5
  adb exec-out screencap -p > "reliability/overlay-system-$mode.png"
  PKG="$PKG" MODE="$mode" PYTHONPATH=.github/scripts python3 - <<'PYCODE'
import os,re,subprocess
from pathlib import Path
from neutral_screenshot import assert_region_color, platform_roles
density=int(re.findall(r"\d+",subprocess.check_output(["adb","shell","wm","density"],text=True))[-1])/160
path=Path("reliability")/f"overlay-system-{os.environ['MODE']}.png"
roles=platform_roles(os.environ["PKG"])
# Fresh overlay default 12dp,160dp; allow status-bar inset. Actual opaque
# action icons must use system primary or contrast-safe shared on-surface.
assert_region_color(path,(0,int(130*density),int(265*density),int(245*density)),
                    [roles["primary"],roles["on_surface"],roles["on_surface_variant"]],minimum_pixels=20)
PYCODE
  alive "System palette while recording"
  adb shell dumpsys activity services "$PKG" | grep -q OverlayControlService || fail "Floating controls stopped during palette change"
done
adb shell cmd uimode night no
sleep 3
# The camera's partial wake lock is necessary; only the display-only overlay
# animation must stop. Two actual sleep/wake cycles also prove catch-up.
blink_count() {
  adb logcat -d -s BCam-OVERLAY:D '*:S' | sed -n "s/.*$1 blink_count=\([0-9][0-9]*\).*/\1/p" | tail -1
}
wait_log_count() {
  local state="$1" previous="$2" count=""
  for _ in $(seq 20); do
    count=$(blink_count "$state")
    if [ -n "$count" ] && [ "$count" != "$previous" ]; then printf '%s' "$count"; return 0; fi
    sleep 1
  done
  return 1
}
adb shell input keyevent KEYCODE_SLEEP
off=$(wait_log_count DISPLAY_OFF "") || fail "Overlay did not observe screen off"
[ "$off" -gt 0 ] || fail "Recording dot was never blinking before screen off"
sleep 12
alive "Screen-off recording"
adb shell dumpsys activity services "$PKG" | grep -q "isForeground=true" || fail "Recorder stopped while display was off"
adb shell input keyevent KEYCODE_WAKEUP
on=$(wait_log_count DISPLAY_ON "") || fail "Overlay did not observe screen on"
[ "$off" = "$on" ] || fail "Display-only blink callbacks ran while dark: $off -> $on"
sleep 4
adb shell input keyevent KEYCODE_SLEEP
off2=$(wait_log_count DISPLAY_OFF "$off") || fail "Blinking did not restart on screen wake"
[ "$off2" -gt "$on" ] || fail "Blinking did not resume on screen wake"
sleep 3
adb shell input keyevent KEYCODE_WAKEUP
on2=$(wait_log_count DISPLAY_ON "$on") || fail "Overlay did not observe second screen wake"
[ "$off2" = "$on2" ] || fail "Display-only blink callbacks ran while dark on second cycle"
adb shell wm dismiss-keyguard || true
printf 'BCam active recording: dark blink callbacks = 0 twice; visible callbacks resumed (%s -> %s).\n' "$on" "$off2"
mkdir -p reliability
printf '{"dark_callbacks_first":0,"dark_callbacks_second":0,"visible_callbacks_between":%s}\n' "$((off2-on))" > reliability/overlay-screen-gate.json
adb shell am startservice -n "$PKG/.RecordService" -a com.bcam.app.STOP
sleep 6; alive "Saving"
size=$(adb shell "stat -c %s /sdcard/Movies/BCam/*.mp4" | tr -d '\r' | sort -n | tail -1)
[ "${size:-0}" -gt 10000 ] || fail "The release build saved no video (size ${size:-none})"
adb shell am start -W -n "$PKG/.SettingsActivity" -a com.bcam.app.OPEN_HOME
adb shell cmd jobscheduler run -f "$PKG" 51 || true
for _ in $(seq 30); do adb logcat -d -s BCam | grep -q "Looked at a video" && break; sleep 1; done
LOOK=$(adb logcat -d -s BCam | grep -o "Looked at a video.*" | tail -1)
[ -n "$LOOK" ] || fail "The release build did not look at the video it recorded"
MODEL_MODE=$(adb logcat -d -s BCam | grep -o "Model buffer mode=mapped bytes=[0-9]*" | tail -1)
[ -n "$MODEL_MODE" ] || fail "The release model was not mapped from the APK"
echo "::notice title=Mapped model::$MODEL_MODE"

alive "Recognising the video"
RANK=$(adb logcat -d -s BCam | grep -o "Video tensor batch ranked natively" | tail -1)
[ -n "$RANK" ] || fail "Real video scan did not use native tensor batch"
echo "::notice title=Video recognition::$LOOK"
adb shell am start -W -n "$PKG/.SettingsActivity"
sleep 4; alive "Settings"
adb shell am start -W -n "$PKG/.UpdatesActivity"
sleep 4; alive "Updates"
echo "Release build recorded $size bytes and every screen opened."

# Exercise the UI Quit with two app tasks and an actual release recorder running.
# Settings has a separate task affinity from Updates; both must go away.
before_count=$(adb shell "ls /sdcard/Movies/BCam/*.mp4" | wc -l)
adb shell am start -W -n "$PKG/.MainActivity"
sleep 10; alive "Second recording"
adb shell am start -W -n "$PKG/.SettingsActivity" -a com.bcam.app.OPEN_HOME
sleep 3
python3 .github/scripts/reliability.py quit "$PKG" reliability --service RecordService --service OverlayControlService
after_count=$(adb shell "ls /sdcard/Movies/BCam/*.mp4" | wc -l)
[ "$after_count" -gt "$before_count" ] || fail "Quit did not preserve the second recording"
