#!/usr/bin/env bash
#
# Run the end-to-end UI tests (:uitest) on the running emulator (never on a phone): builds with Gradle, installs
# the two APKs, and runs the tests with `am instrument` directly.
#
# Usage: .headless-local/ui-test.sh [debug|debugRelease] [Class#method,...]
#   debug (default)   test the debug build
#   debugRelease      test the minified build
# With SEED=N in the environment the tests run in an order shuffled by N. The tests scroll to what is off screen,
# but run on a display 3 times as tall as the emulator's (`wm size` allows no more), which needs less scrolling: on
# a 600x800 emulator at 160 dpi the suite takes about 130 s at 600x2400 against 190 s at 600x800. UI_SIZE=WxH and
# UI_DENSITY=dpi set another display; UI_SIZE=native keeps the emulator's own.
#
# The tests wipe NomLog's data on the emulator. The app's build needs the food database (fooddb/README.md).

set -uo pipefail
START=$(date +%s)
cd "$(dirname "$0")/.."

TYPE="${1:-debug}"
case "$TYPE" in debug|debugRelease) ;; *) echo "Unknown build type $TYPE (debug|debugRelease)" >&2; exit 2 ;; esac
. .headless-local/emulator.sh

# Installs an APK unless the device already has exactly that file installed (about 0.8 s saved per APK).
install() {  # install APK PACKAGE [flag]
  local installed
  # </dev/null: with the package not installed, sha256sum gets no file and would wait on its input.
  installed=$(adb shell "sha256sum \$(pm path $2 2>/dev/null | head -1 | cut -d: -f2) </dev/null 2>/dev/null" | cut -d' ' -f1)
  [ "$installed" = "$(sha256sum "$1" | cut -d' ' -f1)" ] && return 0
  adb install -r -t ${3:-} "$1" >/dev/null
}

ARGS=()
./gradlew --no-scan -q --console=plain ":app:assemble${TYPE^}" ":uitest:assemble${TYPE^}" || exit 1
install "app/build/outputs/apk/$TYPE/app-$TYPE.apk" org.fischman.nomlog.local || exit 1
install "uitest/build/outputs/apk/$TYPE/uitest-$TYPE.apk" org.fischman.nomlog.uitest -g || exit 1

[ -n "${2:-}" ] && ARGS+=(-e class "org.fischman.nomlog.uitest.$2")
[ -n "${SEED:-}" ] && ARGS+=(-e seed "$SEED")
if [ -z "${UI_SIZE:-}" ]; then
  PHYS=$(adb shell wm size | sed -n 's/^Physical size: //p' | tr -d '\r')
  UI_SIZE="${PHYS%x*}x$((${PHYS#*x} * 3))"
fi
[ "$UI_SIZE" != native ] && ARGS+=(-e size "$UI_SIZE")
[ -n "${UI_DENSITY:-}" ] && ARGS+=(-e density "$UI_DENSITY")
# The tests may change the display, turn animations off and set the clock to noon (with automatic time off); put
# them back even if the run is cut short.
restore() {
  adb shell 'wm size reset; wm density reset; for k in window_animation_scale transition_animation_scale animator_duration_scale; do settings put global $k 1; done; settings put global auto_time 1' >/dev/null 2>&1
}
trap restore EXIT
# A camera app left running for hours can stop answering its shutter button (fillsANewFoodFromLabelPhotos): start
# the suite with it closed. It is whichever app takes photos for other apps (com.android.camera2 on the emulator).
CAMERA=$(adb shell cmd package resolve-activity --brief -a android.media.action.IMAGE_CAPTURE | tail -1 | cut -d/ -f1)
[[ "$CAMERA" == *.* ]] && adb shell am force-stop "$CAMERA"
adb logcat -c
adb shell am instrument -w -r ${ARGS[@]+"${ARGS[@]}"} org.fischman.nomlog.uitest/org.fischman.nomlog.uitest.EmulatorRunner |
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
