# m2fp

Personal food and exercise diary for Android (a MyFitnessPal replacement). Offline-first, no servers.

- Requirements: [docs/requirements.md](docs/requirements.md)
- Open TODOs: [docs/todo.md](docs/todo.md)
- Food database build: [tools/fooddb/README.md](tools/fooddb/README.md)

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
.headless-local/ui-test.sh                # end-to-end tests of the debug build; they wipe m2fp's data
.headless-local/ui-test.sh debugRelease   # ... of the minified build (3 to 7 s a test; debug is slower)
```

The end-to-end tests make the emulator's display 7200 px tall, so that nothing needs scrolling, and turn
animations off; `ui-test.sh` puts both back when it ends. The helpers act once and then wait up to 10 s; none repeats a tap after a shorter
wait, so a busy machine (a build running alongside) does not fail tests. A test for which the app had to be started
again fails, saying so.

User data is kept three ways: in the app, in Android Auto Backup, and in `m2fp-backup.json` in a folder on the
phone that is picked in the app (again after a reinstall). The file is what survives an uninstall; Auto Backup also
needs the same signing key to restore.

All build types are signed with `keystore/m2fp.keystore` (git-ignored; created with
`keytool -genkeypair -keystore keystore/m2fp.keystore -storepass android -keypass android -alias m2fp -keyalg RSA
-validity 36500 -dname "CN=m2fp local"`). Keep that file: an APK signed with a different key cannot update an
installed app, and `build-and-deploy.sh` then uninstalls first, which deletes the diary. Export first
(Settings > Export) if in doubt.

`./gradlew :app:testDebugUnitTest -Pscreenshots --tests '*ScreenshotTest*'` renders the main screens to `app/build/screenshots/`.

## Food database

The APK contains the food database, stored uncompressed and read in place (`FoodDb`, `ApkVfs`,
`app/src/main/jni`). Building the app needs it: build it first (`tools/fooddb/README.md`); the build takes
`tools/fooddb/out/foods.sqlite`.
