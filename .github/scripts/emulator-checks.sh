#!/usr/bin/env bash
# Runs on a booted emulator: instrumented tests on the debug build, then the
# minified release build (R8, like the published APK) records a real video.
set -euo pipefail
python3 .github/scripts/test_reliability.py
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
adb shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow
adb logcat -c; adb logcat -b crash -c

adb shell am start -W -n "$PKG/.SettingsActivity" -a com.bcam.app.OPEN_HOME
sleep 5; alive "Home"
python3 .github/scripts/reliability.py baseline "$PKG" reliability --component "$PKG/.SettingsActivity" --action com.bcam.app.OPEN_HOME
python3 .github/scripts/reliability.py ui "$PKG" reliability --label Quit
adb shell am start -W -n "$PKG/.MainActivity"
sleep 15; alive "Recording"
adb shell dumpsys activity services "$PKG" | grep -q "isForeground=true" || fail "The recorder did not start in the foreground"
adb shell dumpsys activity services "$PKG" | grep -q OverlayControlService || fail "The floating controls did not start"
adb shell am startservice -n "$PKG/.RecordService" -a com.bcam.app.STOP
sleep 6; alive "Saving"
size=$(adb shell "stat -c %s /sdcard/Movies/BCam/*.mp4" | tr -d '\r' | sort -n | tail -1)
[ "${size:-0}" -gt 10000 ] || fail "The release build saved no video (size ${size:-none})"
adb shell am start -W -n "$PKG/.SettingsActivity" -a com.bcam.app.OPEN_HOME
adb shell cmd jobscheduler run -f "$PKG" 51 || true
for _ in $(seq 30); do adb logcat -d -s BCam | grep -q "Looked at a video" && break; sleep 1; done
LOOK=$(adb logcat -d -s BCam | grep -o "Looked at a video.*" | tail -1)
[ -n "$LOOK" ] || fail "The release build did not look at the video it recorded"
alive "Recognising the video"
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
