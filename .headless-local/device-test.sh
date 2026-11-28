#!/usr/bin/env bash
#
# Run the database and backup tests (app/src/androidTest) on the attached emulator, inside the debug app.
# They use their own database files, not the app's data.
#
# Usage: .headless-local/device-test.sh [Class#method,...]

set -uo pipefail
cd "$(dirname "$0")/.."
adb devices | grep -q 'device$' || { echo "No device attached" >&2; exit 1; }

# Installs an APK unless the device already has exactly that file installed (about 0.8 s saved per APK).
install() {  # install APK PACKAGE [flag]
  local installed
  installed=$(adb shell "sha256sum \$(pm path $2 2>/dev/null | head -1 | cut -d: -f2) 2>/dev/null" | cut -d' ' -f1)
  [ "$installed" = "$(sha256sum "$1" | cut -d' ' -f1)" ] && return 0
  adb install -r -t ${3:-} "$1" >/dev/null
}

START=$(date +%s%N)
./gradlew -q --console=plain :app:assembleDebug :app:assembleDebugAndroidTest || exit 1
install app/build/outputs/apk/debug/app-debug.apk org.fischman.m2fp || exit 1
install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk org.fischman.m2fp.test || exit 1
ARGS=()
[ -n "${1:-}" ] && ARGS+=(-e class "org.fischman.m2fp.$1")
OUT=$(adb shell am instrument -w ${ARGS[@]+"${ARGS[@]}"} org.fischman.m2fp.test/androidx.test.runner.AndroidJUnitRunner)
echo "$OUT" | grep -v '^$'
echo "== device tests: $(( ($(date +%s%N) - START) / 1000000 )) ms wall"
echo "$OUT" | grep -q '^OK ('
