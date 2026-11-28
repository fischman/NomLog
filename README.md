# m2fp

Personal food and exercise diary for Android (a MyFitnessPal replacement). Kotlin, Jetpack Compose, no server.

- Requirements: [docs/requirements.md](docs/requirements.md)
- Decisions taken along the way and open TODOs: [docs/todo.md](docs/todo.md)
- Food database build: [tools/fooddb/README.md](tools/fooddb/README.md)

## Build

```sh
git submodule update --init
.headless/install-android-sdk.sh                  # once per machine
.headless/build-and-deploy.sh --build-only         # debug APK: app/build/outputs/apk/debug/
.headless/build-and-deploy.sh --release --build-only   # optimised APK: app/build/outputs/apk/debugRelease/
./gradlew :app:testDebugUnitTest                   # unit tests (plain JVM, no device)
```

Drop `--build-only` to install and launch on a phone reachable over adb.

Tests on a running emulator:

```sh
.headless-local/device-test.sh            # database and backup tests, inside the debug app; leave the app's data alone
.headless-local/ui-test.sh                # end-to-end tests of the debug build; they wipe m2fp's data
.headless-local/ui-test.sh debugRelease   # ... of the minified build (each test under 5 s; debug is slower)
SCAN=1 .headless-local/ui-test.sh         # also the barcode test; emulator started with -camera-back virtualscene
```

The end-to-end tests make the emulator's display 7200 px tall, so that nothing needs scrolling, and turn
animations off; `ui-test.sh` puts both back when it ends. A test whose helpers had to retry anything (repeat a tap,
start the app again) fails, saying what was retried.

User data is kept three ways: in the app, in Android Auto Backup, and in `Documents/m2fp/m2fp-backup.json` on the
phone (after "All files access" is granted in the app). The file is what survives an uninstall; Auto Backup also
needs the same signing key to restore.

All build types are signed with `keystore/m2fp.keystore` (git-ignored; created with
`keytool -genkeypair -keystore keystore/m2fp.keystore -storepass android -keypass android -alias m2fp -keyalg RSA
-validity 36500 -dname "CN=m2fp local"`). Keep that file: an APK signed with a different key cannot update an
installed app, and `build-and-deploy.sh` then uninstalls first, which deletes the diary. Export first
(Settings > Export) if in doubt.

`./gradlew :app:testDebugUnitTest -Pscreenshots --tests '*ScreenshotTest*'` renders the main screens to `app/build/screenshots/`.

## Food database

The app does not contain the food database. Build it (`tools/fooddb/README.md`), then:

```sh
tools/push-fooddb.sh
```

Without it the diary, custom foods and saved meals work; database search and barcode lookup say it is missing.
