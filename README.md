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
./gradlew :app:testDebugUnitTest                   # unit, database and UI-flow tests (Robolectric, no device)
```

Drop `--build-only` to install and launch on a phone reachable over adb.

End-to-end tests on an attached device or emulator (they wipe m2fp's data there):

```sh
.headless-local/ui-test.sh                # debug build
.headless-local/ui-test.sh debugRelease   # minified build
SCAN=1 .headless-local/ui-test.sh         # also the barcode test; emulator started with -camera-back virtualscene
```

User data is kept three ways: in the app, in Android Auto Backup, and in `Documents/m2fp/m2fp-backup.json` on the
phone (after "All files access" is granted in the app). The file is what survives an uninstall; Auto Backup also
needs the same signing key to restore.

All build types are signed with `keystore/m2fp.keystore` (git-ignored; created with
`keytool -genkeypair -keystore keystore/m2fp.keystore -storepass android -keypass android -alias m2fp -keyalg RSA
-validity 36500 -dname "CN=m2fp local"`). Keep that file: an APK signed with a different key cannot update an
installed app, and `build-and-deploy.sh` then uninstalls first, which deletes the diary. Export first
(Settings > Export) if in doubt.

`./gradlew :app:testDebugUnitTest --tests '*ScreenshotTest*'` renders the main screens to `app/build/screenshots/`.

## Food database

The app does not contain the food database. Build it (`tools/fooddb/README.md`), then:

```sh
tools/push-fooddb.sh
```

Without it the diary, custom foods and saved meals work; database search and barcode lookup say it is missing.
