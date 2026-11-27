#!/usr/bin/env bash
#
# Run the database and backup tests (app/src/androidTest) on the attached emulator, inside the debug app.
# They use their own database files, not the app's data.
#
# Usage: .headless-local/device-test.sh [Class#method,...]

set -uo pipefail
cd "$(dirname "$0")/.."
adb devices | grep -q 'device$' || { echo "No device attached" >&2; exit 1; }

START=$(date +%s%N)
./gradlew -q --console=plain :app:assembleDebug :app:assembleDebugAndroidTest || exit 1
adb install -r -t app/build/outputs/apk/debug/app-debug.apk >/dev/null || exit 1
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk >/dev/null || exit 1
ARGS=()
[ -n "${1:-}" ] && ARGS+=(-e class "org.fischman.m2fp.$1")
OUT=$(adb shell am instrument -w ${ARGS[@]+"${ARGS[@]}"} org.fischman.m2fp.test/androidx.test.runner.AndroidJUnitRunner)
echo "$OUT" | grep -v '^$'
echo "== device tests: $(( ($(date +%s%N) - START) / 1000000 )) ms wall"
echo "$OUT" | grep -q '^OK ('
