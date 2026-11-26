#!/usr/bin/env bash
#
# Push the food database to the phone over adb. Run the app once first (it creates its files directory).
#
# Usage: push-fooddb.sh [foods.sqlite]     (default: tools/fooddb/out/foods.sqlite)
#
# It goes to the app's external files directory, where the app looks for it. If adb may not write there, or the
# app then reports it cannot open the file, the script's fallback is ~/Download on the phone: load it from there
# with Settings > Load food database file (the app keeps its own copy, so the download can be deleted).

set -euo pipefail

DB="${1:-$(dirname "$0")/fooddb/out/foods.sqlite}"
PKG=org.fischman.m2fp
DEST="/sdcard/Android/data/$PKG/files"
[ -f "$DB" ] || { echo "No food database at $DB; build it (tools/fooddb/README.md)" >&2; exit 1; }

if adb shell "mkdir -p $DEST" && adb push "$DB" "$DEST/foods.sqlite.tmp" &&
   adb shell "mv $DEST/foods.sqlite.tmp $DEST/foods.sqlite"; then
  echo "Pushed to $DEST/foods.sqlite. In the app: Settings > Recheck (or reopen the app)."
else
  echo "Could not write to $DEST; pushing to /sdcard/Download instead." >&2
  adb push "$DB" /sdcard/Download/foods.sqlite
  echo "In the app: Settings > Load food database file, and pick Download/foods.sqlite."
fi
