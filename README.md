# NomLog

Personal food and exercise diary for Android. Offline-first, no servers.

## Motivation

This app was born of over a decade of using another tracking app and
being annoyed by a myriad of the choices its developers made. Some of
the aspects of NomLog I particularly appreciate in comparison with its
predecessor include:
- Activity sync from Strava is rock solid in NomLog, across all
  activity types. A few years ago, "walking" stopped syncing entirely
  (forcing use of "hike" in Strava), but even other types that do sync
  sometimes are always opaque and impossible to debug from the outside
  (and customer support was useless when I tried to engage them).
- Offline and instant access to the full food database.
- Barcode scanning built-in, not a "premium" feature, and also offline.
  - "Reduced for quick sale" store barcodes are understood by NomLog.
  - GS1 QR codes are supported
- No social features, no nags, no streaks, etc.
- UI is fast, limited to the features I use, and has no upsells.
- Data is fully user-controlled; every bit the app stores can be
  extracted for migration to another app, backup, or device transfer.

## **CAVEAT**

This was almost entirely written using LLMs. I (a human) have reviewed
the code for non-maliciousness, and it works well, but most of the
code was not written by me.

## Build

```sh
git submodule update --init
.headless/install-android-sdk.sh                  # once per machine
.headless/build-and-deploy.sh --build-only         # debug APK: app/build/outputs/apk/debug/
.headless/build-and-deploy.sh --release --build-only   # optimised APK: app/build/outputs/apk/debugRelease/
./gradlew :app:testDebugUnitTest                   # unit tests (plain JVM, no device)
./gradlew ktlintFormat ktlintCheck                 # format and lint Kotlin (build-and-deploy.sh runs both)
```

Drop `--build-only` to install and launch on a phone reachable over adb.

Tests run only on an emulator, never on a phone (the scripts pick the running emulator, and the test APKs refuse
other hardware):

```sh
.headless-local/device-test.sh            # database and backup tests, inside the debug app; leave the app's data alone
.headless-local/ui-test.sh                # end-to-end tests of the debug build; they wipe NomLog's data
.headless-local/ui-test.sh debugRelease   # ... of the minified build (3 to 7 s a test; debug is slower)
```

The end-to-end tests scroll to what is off screen, so they run on an emulator as small as 600x800 at 160 dpi;
`ui-test.sh` makes the display 3 times as tall, which needs less scrolling and is faster (`UI_SIZE` and `UI_DENSITY`
set another, see `ui-test.sh`). The tests turn animations off; `ui-test.sh` puts that and the display back when it
ends. The helpers act once and then wait up to 10 s; none repeats a tap after a shorter
wait, so a busy machine (a build running alongside) does not fail tests. A test for which the app had to be started
again fails, saying so.

User data is kept three ways: in the app, in Android Auto Backup, and in `nomlog-backup.json`
(`nomlog-local-backup.json` for local builds) in a folder on the phone that is picked in the app (again after a
reinstall). The file is what survives an uninstall; Auto Backup also needs the same signing key to restore.

The debug and debugRelease builds are the app `org.fischman.nomlog.local` ("NomLog LOCAL", red icon), which
installs next to the Play Store's `org.fischman.nomlog`.

All build types are signed with `keystore/nomlog.keystore` (git-ignored; created with
`keytool -genkeypair -keystore keystore/nomlog.keystore -storepass android -keypass android -alias nomlog -keyalg RSA
-validity 36500 -dname "CN=nomlog local"`). Keep that file: an APK signed with a different key cannot update an
installed app, and `build-and-deploy.sh` then uninstalls first, which deletes the diary. Export first
(Settings > Export) if in doubt.

`./gradlew :app:testDebugUnitTest -Pscreenshots --tests '*ScreenshotTest*'` renders the main screens to `app/build/screenshots/`.

## Food database

The APK contains the food database as zstd-compressed chunks, read in place: the app's SQLite VFS decompresses the
chunks SQLite reads (`FoodDb`, `ApkZdb`, `app/src/main/jni`), with zstd's decompressor, built from the
`third_party/zstd` submodule ([facebook/zstd](https://github.com/facebook/zstd), pinned to a release). Building the
app needs the database: build it first (`fooddb/README.md`).

## License

NomLog is released into the public domain under the [Unlicense](https://unlicense.org/),
except for the bits pulled in from elsewhere:
- the icons in
  `app/src/main/kotlin/org/fischman/nomlog/ui/AppIcons.kt` which are
  from [google/material-design-icons](https://github.com/google/material-design-icons) and licensed
  under the [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0.html).
- [OpenFoodFacts](https://world.openfoodfacts.org/data): used under [ODbL v1.0](https://opendatacommons.org/licenses/odbl/1-0/).
- [USDA FoodData Licensing](https://fdc.nal.usda.gov/api-guide#:~:text=setting%20is%20needed.-,Licensing,-USDA%20FoodData%20Central): "data are in the public domain and
  they are not copyrighted. They are published under [CC0 1.0 Universal (CC0 1.0)](https://creativecommons.org/publicdomain/zero/1.0/)".
- `app/src/test/resources/foods.sqlite`: a test fixture derived from above food DBs.

