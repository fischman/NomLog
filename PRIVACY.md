# Privacy Policy

**Effective date:** 2026-12-13

NomLog is free and open-source software. The developer does not collect, receive, sell, or share any of your data:
the app has no account, no server, no analytics, and no advertising, and it does not have Android's permission to
use the internet.

## Data the App Stores on Your Device

Everything you enter or that NomLog reads stays on your device:

- your food diary, custom foods, saved meals, goals, and settings, and exercise read from Health Connect (see below),
  are kept in the app's private storage, and in the local copy if you choose a folder for it (see "Copies of Your
  Data" below);
- photos of food labels are kept in the app's private storage while you are adding a food from them (see below).

The food database (from Open Food Facts and USDA FoodData Central) is part of the app. Searching it and looking up
barcodes happen on the device.

## Health Connect

With your permission, NomLog reads these from Health Connect: exercise sessions, active calories burned, total calories burned, steps, weight.
It uses them only to show workouts recorded by other apps, the calories they burned, and, if you set a calorie rate
for steps, your daily steps in your NomLog diary. It reads your latest weight only to work out the calories of an
activity you pick from the Compendium of Physical Activities, and does not store it. The other
data is stored with the rest of your diary. NomLog does not send it anywhere, use it for advertising,
or share it with anyone. It leaves the device only in the copies you control, described under "Copies of Your Data"
below. NomLog does not write to Health Connect.

The permissions are optional: without them, you enter workouts in NomLog yourself. You can withdraw them at any time
in Health Connect's settings.

## Barcode Scanning

Barcode scanning uses the Google code scanner, which is part of Google Play services and runs there. NomLog receives
only the scanned barcode. Google says its ML Kit libraries, including this scanner, collect device information, app
information, and performance metrics for diagnostics and usage analytics, and send them to Google. See
[Google's ML Kit data disclosure](https://developers.google.com/ml-kit/android-data-disclosure) and [Google's Privacy Policy](https://policies.google.com/privacy). Scanning is optional: you can type a barcode or
search foods by name instead.

## Photos of Food Labels

To add a food from its package, you can photograph the package with your camera app. When you tap send, NomLog
combines the photos into one image and shares it with Google Lens in the Google app if it is installed, and copies a
text prompt to the clipboard for you to paste there. If the Google app is not installed, NomLog uses Android's share
sheet, and you choose which app receives the image. The receiving app's own privacy policy then applies to it.
Nothing is sent unless you tap send.

NomLog keeps the photos in its private storage. They are deleted when you finish or discard the set. If the app is
closed before then, they are deleted the next time it starts.

## Copies of Your Data

Your data leaves the device only in these ways, all under your control:

- **Android backup.** If Android's System Backup is on (to Google's cloud, or when moving to a new phone), it includes
  NomLog's diary and settings. Android handles these backups under Google's terms; NomLog and its developer have no
  access to them. To exclude NomLog, turn it off in your phone's backup settings; where that is depends on the
  device and Android version.
- **Local copy.** If you choose a folder for it, NomLog keeps a copy of your data there. This is optional. If that
  folder belongs to a cloud storage provider, that provider's terms apply to the copy.
- **Export.** You can export your data to a file in a location you choose. The same applies if that location belongs
  to a cloud storage provider.

## Data Retention and Deletion

Your data stays on your device until you delete it. You can clear the app's data or uninstall the app. Uninstalling
does not delete the local copy or any exports, because they are in folders you chose; you can delete those files
yourself. The developer holds no data about you, so there is nothing to request or delete from the developer.

## Permissions

NomLog requests only these permissions:

- `android.permission.health.READ_EXERCISE`
- `android.permission.health.READ_ACTIVE_CALORIES_BURNED`
- `android.permission.health.READ_TOTAL_CALORIES_BURNED`
- `android.permission.health.READ_STEPS`
- `android.permission.health.READ_WEIGHT`

They are the Health Connect permissions described above. NomLog has no other permissions.

## Changes

Changes to this privacy policy will be published at this location, with a new effective date.

## Contact

Questions or concerns? Open an issue in the [GitHub repository](https://github.com/fischman/NomLog/).

## Source Code

The source code is publicly available in the [GitHub repository](https://github.com/fischman/NomLog/).
