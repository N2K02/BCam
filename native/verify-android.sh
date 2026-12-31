#!/usr/bin/env bash
set -euo pipefail
package="$1"
dir="$RUNNER_TEMP/native-test"
# Avoid incremental loading races for the re-signed native APK and test-only APK.
adb install --no-incremental "$dir/app.apk"
adb install --no-incremental -t "$dir/test.apk"
set +e
adb shell am instrument -w -r -e class "$package.NativeAppDeviceTest" "$package.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/results.txt"
status=${PIPESTATUS[0]}
set -e
# Preserve the real emulator evidence before the emulator is terminated, even on crash.
adb logcat -d -b crash -t 300 > "$dir/crash.txt" || true
adb logcat -d -t 500 > "$dir/logcat.txt" || true
cat "$dir/crash.txt"
test "$status" = 0
grep -F 'OK (1 test)' "$dir/results.txt"
