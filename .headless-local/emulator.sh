# Sourced by the test scripts: points adb at the one running emulator (ANDROID_SERIAL), so that a phone that is
# also connected is never touched. Fails when there is no emulator or more than one.

emulators=$(adb devices | awk '$1 ~ /^emulator-/ && $2 == "device" { print $1 }')
case $(echo "$emulators" | grep -c .) in
  0) echo "No emulator running (tests run only on an emulator, never on a phone)" >&2; exit 1 ;;
  1) export ANDROID_SERIAL=$emulators ;;
  *) echo "More than one emulator running: $(echo $emulators)" >&2; exit 1 ;;
esac
# The serial is only a name; check that the system is an emulator's.
[ "$(adb shell getprop ro.boot.qemu | tr -d '\r')" = 1 ] || { echo "$ANDROID_SERIAL is not an emulator" >&2; exit 1; }
