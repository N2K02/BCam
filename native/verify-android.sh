#!/usr/bin/env bash
set -euo pipefail
package="$1"
dir="$RUNNER_TEMP/native-test"
# Avoid incremental loading races for the re-signed native APK and test-only APK.
adb install --no-incremental "$dir/app.apk"
adb install --no-incremental -t "$dir/test.apk"
adb shell pm list instrumentation "$package" | tr -d '\r' > "$dir/instrumentation.txt"
grep -F "$package.nativeverify/" "$dir/instrumentation.txt" | grep -F "(target=$package)"
expected="$(sha256sum "$dir/app.apk" | awk '{print $1}')"
path="$(adb shell pm path "$package" | tr -d '\r' | sed -n 's/^package://p' | head -1)"
test -n "$path"
actual="$(adb shell sha256sum "$path" | tr -d '\r' | awk '{print $1}')"
test "$actual" = "$expected"
echo "Installed signed release SHA-256: $actual"
version="$(sed -n "s/.*versionName='\([^']*\)'.*/\1/p" "$dir/app-badging.txt" | head -1)"
test -n "$version"
adb shell dumpsys package "$package" | tr -d '\r' > "$dir/package.txt"
grep -F "versionName=$version" "$dir/package.txt"
code="$(sed -n "s/.*versionCode='\([^']*\)'.*/\1/p" "$dir/app-badging.txt" | head -1)"
test -n "$code"
grep -F "versionCode=$code" "$dir/package.txt"
set +e
adb shell am instrument -w -r -e expectedVersionName "$version" -e expectedVersionCode "$code" "$package.nativeverify/$package.nativeverify.NativeProbe" | tee "$dir/results.txt"
status=${PIPESTATUS[0]}
set -e
# Preserve the real emulator evidence before the emulator is terminated, even on crash.
adb logcat -d -b crash -t 300 > "$dir/crash.txt" || true
adb logcat -d -t 500 > "$dir/logcat.txt" || true
adb logcat -d -s N2K02-NativeSmoke:I '*:S' > "$dir/native-marker.txt" || true
cat "$dir/crash.txt"
test "$status" = 0
grep -F 'NATIVE_ASSERTIONS_PASSED' "$dir/results.txt"
grep -F 'INSTRUMENTATION_CODE: -1' "$dir/results.txt"
grep -F 'Native kernel loaded and validated' "$dir/native-marker.txt"
grep -F 'Verified transitive NetworkCore native planner' "$dir/native-marker.txt"
