# m2fp: TODOs

Requirement ids refer to [requirements.md](requirements.md).

- TODO: check Auto Backup (B2) against Google's servers, and device transfer. Verified so far only with the
  emulator's local test transport. A way to check without touching the phone's data (not tried yet): on the
  emulator, which has Google Play services, sign in to a Google account and turn on Backup in Settings; log some
  data in m2fp; run `adb shell bmgr backupnow org.fischman.m2fp`; Debug sync (Settings > ⋮) then shows when
  Android collected the data. Then `adb uninstall org.fischman.m2fp` and install the same APK again: Android
  restores the last backup at install, and the diary should show the data.
