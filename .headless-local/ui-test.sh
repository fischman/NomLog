#!/usr/bin/env bash
#
# Run the end-to-end UI tests (:uitest) on the attached device or emulator: builds with Gradle, installs the two
# APKs, stages the food database, and runs the tests with `am instrument` directly.
#
# Usage: .headless-local/ui-test.sh [debug|debugRelease] [Class#method,...]
#   debug (default)   test the debug build
#   debugRelease      test the minified build
# With SEED=N in the environment the tests run in an order shuffled by N.
# With SCAN=1 the barcode test runs too. It needs an emulator started with `-camera-back virtualscene`: the script
# hangs the test barcode on the virtual room's wall and walks the camera up to it (in half a second).
#
# The tests wipe m2fp's data on the device. They need the food database: this script stages
# tools/fooddb/out/foods.sqlite on the device (in /data/local/tmp) if it is not there yet or has changed.

set -uo pipefail
cd "$(dirname "$0")/.."

TYPE="${1:-debug}"
case "$TYPE" in debug|debugRelease) ;; *) echo "Unknown build type $TYPE (debug|debugRelease)" >&2; exit 2 ;; esac
DB=tools/fooddb/out/foods.sqlite
STAGED=/data/local/tmp/m2fp-foods.sqlite
[ -f "$DB" ] || { echo "No food database at $DB; build it (tools/fooddb/README.md)" >&2; exit 1; }
adb devices | grep -q 'device$' || { echo "No device attached" >&2; exit 1; }

# Installs an APK unless the device already has exactly that file installed (about 0.8 s saved per APK).
install() {  # install APK PACKAGE [flag]
  local installed
  installed=$(adb shell "sha256sum \$(pm path $2 2>/dev/null | head -1 | cut -d: -f2) 2>/dev/null" | cut -d' ' -f1)
  [ "$installed" = "$(sha256sum "$1" | cut -d' ' -f1)" ] && return 0
  adb install -r -t ${3:-} "$1" >/dev/null
}

START=$(date +%s)
ARGS=()
if [ -n "${SCAN:-}" ]; then
  # The emulator's recorded walk to the wall with the poster takes 14.6 s; play a copy 30 times as fast.
  adb emu virtualscene-image wall "$PWD/uitest/assets/barcode-016000119451.png" >/dev/null || exit 1
  mkdir -p build
  python3 .headless-local/fast-walk.py "$(dirname "$(command -v emulator)")/resources/macros/Walk_to_image_room" build/walk-to-barcode 30 || exit 1
  adb emu automation play "$PWD/build/walk-to-barcode" >/dev/null || exit 1
  ARGS+=(-e barcode 1)
fi
./gradlew -q --console=plain ":app:assemble${TYPE^}" ":uitest:assemble${TYPE^}" || exit 1
install "app/build/outputs/apk/$TYPE/app-$TYPE.apk" org.fischman.m2fp || exit 1
install "uitest/build/outputs/apk/$TYPE/uitest-$TYPE.apk" org.fischman.m2fp.uitest -g || exit 1
if [ "$(adb shell stat -c %s "$STAGED" 2>/dev/null | tr -d '\r')" != "$(stat -c %s "$DB")" ]; then
  adb push "$DB" "$STAGED" >/dev/null 2>&1 || exit 1
  adb shell chmod 644 "$STAGED"
fi

[ -n "${2:-}" ] && ARGS+=(-e class "org.fischman.m2fp.uitest.$2")
[ -n "${SEED:-}" ] && ARGS+=(-e seed "$SEED")
# The tests make the display tall and turn animations off; put both back even if the run is cut short.
restore() {
  adb shell 'wm size reset; for k in window_animation_scale transition_animation_scale animator_duration_scale; do settings put global $k 1; done' >/dev/null 2>&1
}
trap restore EXIT
adb logcat -c
adb shell am instrument -w -r ${ARGS[@]+"${ARGS[@]}"} org.fischman.m2fp.uitest/androidx.test.runner.AndroidJUnitRunner |
python3 -c '
import re, sys, time
began = {}; done = []; test = None; failures = []; stack = []
for line in sys.stdin:
    m = re.match(r"INSTRUMENTATION_STATUS: test=(\S+)", line)
    if m: test = m.group(1)
    if line.startswith("INSTRUMENTATION_STATUS: stack="): stack = [line.split("=", 1)[1].rstrip()]
    elif stack and not line.startswith("INSTRUMENTATION_") and not line.startswith("\tat androidx.") and not line.startswith("\tat org.junit."): stack.append(line.rstrip())
    m = re.match(r"INSTRUMENTATION_STATUS_CODE: (-?\d+)", line)
    if m and test:
        code = int(m.group(1))
        if code == 1: began[test] = time.monotonic()
        elif test in began:
            done.append((time.monotonic() - began.pop(test), test, code))
            if code not in (0, -3, -4): failures.append((test, stack[:70]))
            stack = []
    if line.startswith("INSTRUMENTATION_RESULT") or line.startswith("INSTRUMENTATION_FAILED"): sys.stdout.write(line)
print(f"Tests ({len(done)} run, {len(failures)} failed):")
for d, t, c in done: print(f"  {d:6.1f}s  {t}" + ("  FAILED" if c not in (0, -3, -4) else "  skipped" if c else ""))
for t, s in failures: print("FAILED", t, *s, sep="\n  ")
sys.exit(1 if failures or not done else 0)
'
STATUS=$?
# For a failure, keep the device log: it has the app's crash traces and the tests' step timings.
[ $STATUS = 0 ] || { mkdir -p build; adb logcat -d -v time > "build/uitest-failure-$TYPE.log"; echo "Device log: build/uitest-failure-$TYPE.log"; }
echo "== $TYPE UI tests: $(( $(date +%s) - START ))s wall"
exit $STATUS
