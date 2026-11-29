# m2fp: decisions taken without asking, and TODOs

Recorded while implementing the first version (2026-11-26). Each decision took the simplest route; change any of
them freely. Requirement ids refer to [requirements.md](requirements.md).

## Verified on an emulator, not on a phone

Android 17 (API 37) Google APIs emulator, last run 2026-11-28, debug and minified builds, by the `:uitest`
end-to-end tests (`.headless-local/ui-test.sh`): food database read in place inside the APK (since 2026-11-29; earlier, pushed over adb), FTS4 search (on Android's SQLite before 2026-11-29)
(results about 220 ms after typing, including the 100 ms debounce), logging and editing foods, custom foods, saved
meals, copying, manual exercise, goals, weekly view, Health Connect sync (permission grant, first sync, changes,
calories, multiplier, edit conflict with both answers, forced sync, deletion at the source), Android backup and
restore of the app through the emulator's local test transport (backup by a test, restore by hand), export/import through the system file picker, the backup file
(offer, write on leaving the app, restore after `pm clear`), and the day's totals of all nutrients.

By hand on the same emulator:

- Backup file through a real `adb uninstall` + install: restored once "All files access" was granted again (before the
  change to a picked folder; not repeated since).
- Auto Backup (B2) with the local transport (`bmgr backupnow`): data restored on reinstall of a build signed with
  the same key, whether debug or release type; restore refused for the same package signed with another key
  ("Restore manifest signatures do not match installed application").

Still unverified:

- TODO: everything on the real phone, including search speed and barcode focus distance there.
- TODO: which calorie record Strava writes. Sync sums the session app's active-calorie records over the session's
  time span, and falls back to its total-calorie records if there are none.
- Exercise duration as Strava's "moving time" (asked 2026-11-29): not available through Health Connect. For a
  Strava hike with pauses (2026-11-29), Strava wrote a session with no segments or laps, one total-calorie record
  and one distance record (4123 m) each spanning the whole 127 min session, and no speed or step records; Strava
  itself reported 46 min 44 s moving time. Decided 2026-11-29: no Strava web API (it would need network access
  and a Strava login); durations stay start to end.
- TODO: Auto Backup against Google's servers, and device transfer.

## Decisions

- **Search index: FTS4, not FTS5.** Android's platform SQLite is built with FTS3/4 only (checked in AOSP's
  `external/sqlite/dist/Android.bp`). FTS4 has no bm25 ranking, so `build.py` assigns food ids in display order
  (foods with a serving first, then shorter name + brand) and queries return matches in id order. No sorting, so
  short queries are fast. TODO: ranking by something better than name length.
- **Barcode scanner: Google code scanner in Google Play services** (Q4, F7; user, 2026-11-28).
  `play-services-code-scanner`; the scan screen runs inside Play services, so the app has no camera code and no
  camera permission. The library pulls in Google's telemetry upload libraries (`com.google.android.datatransport`),
  which ask for INTERNET and ACCESS_NETWORK_STATE; both are removed in the manifest. A toy app built the same
  way (`/work/0-Bridge/scantoy`, no permissions, minified) scanned UPC-A and EAN-8 on the user's phone,
  2026-11-28. R8 needs a keep rule for ML Kit's component registrars (`app/proguard-rules.pro`), or the first
  scan crashes. Play services fetches its scanner module on demand; the manifest asks for it at install. The
  emulator never gets the module, so a scan cannot be tested there: the end-to-end test only checks that the
  button reaches Play services. From 2026-11-27 until this change the app used ZXing with its own Camera2
  screen (CAMERA permission, no Play services); that code and its emulator test (virtual camera) are in git
  history before this change.
- **8-digit barcodes are looked up two ways** (2026-11-28): the same bars can be an EAN-8 or a UPC-E, and the
  Play services scanner reported a Trader Joe's UPC-E (00757492) as EAN-8. A code read as EAN-8 is looked up as
  it is and then as the UPC-A it expands to as UPC-E (here 007574000092, which the database has).
- **Learned activities** (X18; user, 2026-11-28): nothing extra is stored. An activity's minutes and calories
  (and so its kcal per minute) are those of the latest hand-entered entry of that name (by date, then by entry;
  names compared without regard to case) in the same category. Consequences: editing the calories of an older
  entry does not change what the next entry starts from, and deleting the only entry forgets the activity.
  Synced entries are not offered and do not rescale calories when their minutes are edited; copies made with
  "Copy to" are hand entries and are offered. Auto-set calories are rounded to whole numbers.
- **Calendar button** (user, 2026-11-28): the diary's top bar has a calendar icon between the arrows in place of
  the date (the title names the day). The weekly view has the same icon in place of "This week": the day picked
  becomes the last day of the week shown, and weeks stay aligned to that weekday until the app is restarted or
  "Week ends on" is changed in Settings. The calendar opens on the last day of the week shown.
- **Weekly view counts only days with food logged** (user, 2026-11-28): other days are grey, whatever exercise
  they have, and are left out of the total and the average, as future days are. A future day is grey even if
  food is logged on it. With no day counting, the average row is absent.
- **Names in capitals** (user, 2026-11-28): 45% of food names and 32% of brands in the food database are in
  capitals throughout (94% of USDA Branded names). The app title-cases such a name when it reads it
  (`properCase`: small words stay lower-case; a name with any lower-case letter is left alone), so the database
  file needs no rebuild or re-push. Abbreviations suffer ("BBQ" becomes "Bbq"). User DB version 4 renames foods
  copied earlier the same way, so that logging one again does not make a second copy; custom foods are not
  touched. An import or backup file written before the change keeps its capitals.
- **How fast the sources change** (measured 2026-11-28 on the files of 2026-11-26): Open Food Facts gained 7,000
  to 15,000 US products with a name and calories per month over the last year (1 to 2% of its 861,000) and
  changed 10,000 to 26,000 per month. USDA Branded has 465,622 US barcodes, of which 250 to 2,700 per month
  carry a date in the last year (under 0.6% a month). A product missing at a scan can be created on the spot.
- **End-to-end tests wait out closing windows**: after the file or folder picker closes, its window can stay on
  top for a moment after it has left the accessibility tree, and the system then drops a tap on the app under it
  ("untrusted touch due to occlusion"; seen once in about 25 runs). `waitLeft` also waits until the other app's
  windows have no surface.
- **Clear button**: the food search box and the name box of a new exercise (it filters the recent activities)
  have a circled × while they hold text. No other box filters a list.
- **Backup file** (B4): `Backup.kt`. The user picks a folder (suggested: `Documents/m2fp`) in the system folder
  picker, once per install; the diary shows a card until then. The app holds access to that folder only and
  needs no storage permission (user, 2026-11-28; before that it used "All files access", which found the file
  again after a reinstall without a step by the user). Picking a folder that holds newer data restores it;
  otherwise the data is written there at once. Auto Backup stays on, but it cannot
  meet B4 alone: it runs about daily when idle, charging and on Wi-Fi, the app cannot trigger a restore (Android
  restores once, at install), and Android refuses to restore into an install signed with a different key.
- **Macro targets follow the exercise-extended budget** (G2, confirmed): carbs/fat/protein targets are
  percentages of goal + exercise calories. The weekly view compares net calories (food − exercise) with the
  plain goal.
- **Sodium** (G3): 2,300 mg default, editable in Settings. TODO: check for a newer Dietary Guidelines edition.
- **Fat kinds and cholesterol** (D3, G5, added 2026-11-27): saturated, trans, polyunsaturated, monounsaturated
  fat and cholesterol are stored per food and totalled per day and week. Limits for saturated fat (% of
  calories, follows the exercise-extended budget) and cholesterol; none for the others. Share of the 837,460
  database foods that give each: saturated 87.8%, trans 58.3%, polyunsaturated 9.1%, monounsaturated 9.2%,
  cholesterol 65.1%; a food that does not give one counts as 0, so totals can be undercounts. They came with
  user database version 2 and export format version 2. A food copied into the user database before this gets
  the values the next time it is logged from the food database.
- **43 nutrients carried** (2026-11-28): the food database stores each food's nutrients as one packed blob
  (`pack()` in `tools/fooddb/build.py`: a bit mask of which are given, then a varint per given value), listed by
  its `nutrients` table. The database is 111.1 MB: 2.0 MB more than with ten nutrients as columns (109.0 MB),
  since packing shrank those too. Negative source values are dropped as not given. The app rejects a database of the older format. The 33
  beyond the ten tracked ones are kept per food (user database version 3, column `more`; export version 3), shown
  with a food's quantity and in Diary > All nutrients with how many of the day's entries list each. They have no
  targets, are not in the week tables, and cannot be typed for a custom food. A food logged before this gets
  them the next time it is logged from the food database. Older exports (versions 1 and 2) still import.
- **More nutrients: the measurements behind that** (2026-11-28; `tools/fooddb/survey_nutrients.py`, `nutrient_coverage.py`,
  `nutrient_sizes.py`). The sources give 12.4 million values for the 837,460 foods; 43 nutrients map between
  Open Food Facts columns (grams) and USDA nutrient ids (unit conversion only; medians agree across sources).
  Beyond today's 10, only these are given for more than a quarter of foods: sugars 92.5%, fiber 81.3%, iron
  60.3%, calcium 59.9%, potassium 42.2%, added sugars 34.2%, vitamin D 34.0%, vitamin C 28.6%. Everything else
  is under 10% overall (under 6% of branded foods) and comes almost only from USDA's 13,500 generic foods.
  Vitamin A in USDA Branded is mostly in IU (40% of foods), which cannot be converted to µg RAE without knowing
  the form, so only 5.8% is usable. Estimates made before building, of the size added to the then 109 MB
  database, each measured as a separate table beside the ten nutrient columns: those 8 as columns 17 MB; all 33 mapped ones as columns 39 MB, as
  one row per value 53 MB, as one packed blob per food 18 MB; every value either source gives (330 nutrients,
  5.3 million values) as rows 67 MB, as blobs 27 MB. What was built (previous entry) packs the ten columns into
  the blob as well, which is why it cost 2 MB and not 18.
- **Quantity model** (D7, Q8): a food has one serving (description, optional size in g/ml) and nutrients per
  serving. Quantity is typed as servings or, when the size is known, as g/ml. Database foods with no serving are
  treated as "100 g/ml" and entered by amount; whether such a food is g or ml is not known.
- **Missing nutrient values**: for calories, the macros, sodium, the fat kinds and cholesterol, a value the food
  database does not give is treated as 0. TODO: show "unknown" instead. The 33 other nutrients are simply absent
  from a food that does not give them, and All nutrients says how many entries count towards each total.
- **Logged foods are copied into the user database** (D4), which also provides recents (F10) and what saved
  meals point at. Food-database ids are never stored.
- **Editing a custom food changes past diary entries that use it.** Deleting one hides it; the diary keeps it.
  TODO: version custom foods if history should be frozen.
- **Undo** for deleting a diary entry, exercise, custom food, saved meal or multiplier: a bar with "Undo" for about
  10 seconds; only the latest deletion can be undone. Import > Replace has no undo.
- **About page** (T13): Settings > About. Open Food Facts is credited in the notice form the ODbL suggests (4.3),
  USDA in its suggested citation form, AndroidX by licence; the Google code scanner is named. Not checked against the providers' current
  attribution pages.
- **Saved meals** (C2, Q17) are created from a diary meal (⋮ > Save as meal). They can be renamed and deleted.
  TODO: editing a saved meal's items.
- **Search list** (F9–F11): saved meals, then recent/custom foods (newest first), then database matches. A typed
  number matches the calorie figure exactly in the database, and as a substring in recents.
- **Exercise multipliers** (X6, Q13): rules keyed by activity name, source (app package) or type; name beats
  source beats type; they apply to manual entries too (source `manual`). Default × 1.
- **Sync conflicts** (X13): if Health Connect changes a session the user edited, the entry shows a warning and
  offers "Use synced" / "Keep mine". "Keep mine" is remembered for those values, so reading the session again
  (forced sync, expired token) does not ask again; different values do. A synced entry the user deleted stays
  deleted.
- **Entries outlive their source** (user, 2026-11-28): a session deleted in Health Connect keeps its diary entry,
  edited or not. Consequence: a source app that replaces a session by deleting it and writing a new one leaves two
  entries (same source, so not flagged as duplicates); the user deletes one.
- **Debug sync screen** (user, 2026-11-28): Settings → ⋮ → Debug sync. Shows Health Connect availability,
  permissions, last result, last successful sync, token, counts of synced entries; Android backup; the backup
  file; a log of what each sync saw (sessions with ids, calorie records read, what was done; deletions; errors),
  400 lines, in no-backup storage; syncs that found nothing are not logged. "Sync last N hours" (default 24)
  reads every session in that window again and leaves the ordinary sync's token alone. "Copy all" puts it all on
  the clipboard.
- **Permissions** (checked in the built APK, 2026-11-28): Health Connect read of exercise, active calories and
  total calories (total is the fallback when a source writes no active calories); nothing else: no camera, storage
  or network permission. AndroidX core's app-private permission (for Android before 13) is removed in the manifest.
- **Android backup status**: Android offers an app no query for its last backup. `AutoBackupAgent` (the default
  Auto Backup behaviour plus notes) records when Android collected the data (with database size and quota), a
  failed collection, quota exceeded, and a restore. Whether the upload succeeded is not visible to the app.
- **Duplicates** (X11): two entries from different sources with overlapping times are flagged; the user picks
  "Keep both" or "Keep only this".
- **Weightlifting** (X2, L1): the data model has a category for it and synced strength sessions show in their
  own section. No manual entry. TODO: define what it records.
- **Copy** (D5, D6, X8): copies append to the target; copying twice duplicates. Copied exercises become manual
  entries.
- **Goals** (G4): the first goal ever saved applies to all days; later changes apply from the day they are made.
  TODO: per-weekday goals (Q15).
- **Weekly view** (W1, W2, Q16): one row per day, plus total and average over days up to today. Week ends on
  Sunday by default.
- **Import merge rules** (E3, Q9): foods match by content; diary entries, exercises and saved meals that already
  exist are skipped; existing goals, settings and multipliers win.
- **Quantity and exercise editors are full screens, not dialogs.** Chosen when the UI flows were tested under
  Robolectric, where a dialog containing a text field never went idle. Those tests are gone (see the test
  tiers below), so this is now only a layout choice.
- **minSdk 37, compile SDK 37.1** (T11). `.headless` installs platform 37.1 (local commit, not pushed).
- **Calories for a synced session are summed from the source app's records**, not taken from Health Connect's
  aggregation: that only counts apps in its data-source priority list, and otherwise returned a resting-burn
  estimate (33 kcal for a 321 kcal test run).
- **Tests are in three tiers** (2026-11-27), by what each needs. Plain JVM (`app/src/test`, about 0.1 s): model
  logic and barcode decoding. Inside the debug app on the emulator (`app/src/androidTest`,
  `.headless-local/device-test.sh`, about 0.2 s): the user database, export/import, backup, the food database
  fixture. End to end (`:uitest`, UiAutomator, own APK, `.headless-local/ui-test.sh [debug|debugRelease]`, wipes
  the app's data): every flow through the UI. The database tests left the JVM because Robolectric takes about
  10 s to start; the Robolectric Compose flow tests were dropped, the end-to-end tests cover the same flows.
- **End-to-end test speed**: a 7200 px tall display instead of scrolling, animations off, one app start per test.
  All waits poll for a condition.
  Each test takes 2 to 8 s on the minified build and 4 to 10 s on the debug build, which starts and renders
  more slowly.
  A test for which the app had to be started again fails, naming the retry. Until 2026-11-29 the helpers also
  repeated a tap, or swiped to look for something, after 1.5 to 3 s without the expected result, and counted that
  as a retry; with a release build running alongside, the app took longer than that and a test failed. They now act
  once and wait the full 10 s (three runs under a forced parallel release rebuild passed).
  Two emulator quirks are designed around rather than retried. After `pm clear` the app's old task lingers for a
  moment and its removal kills any process of the app then alive, so a start waits for the old task to be gone.
  About 1 app start in 40 the system never marks the splash animation as finished, and UiAutomator's clicks
  wait for animations (10 s per click then), so taps are injected without that wait, each after a wait for the
  thing tapped, and each step into or out of another app's screen waits for that screen to appear or go.
  Last check (2026-11-28): 25 runs in shuffled orders (17 minified, 8 debug), no failure.
- **Sync** (2026-11-27): "Sync now" keeps running if Settings is left (it was cancelled, and the cancelled
  calorie read was stored as 0 kcal). A failed calorie read now fails the sync, to be retried, instead of
  recording 0. TODO: a fitness app that writes a session before its calorie records can still leave a 0 kcal
  entry, since only session changes trigger a re-read.
- **Signing** (T12): all build types use `keystore/m2fp.keystore` (git-ignored). See README.
- **Food database in the APK** (F5, 2026-11-29). Measured on the emulator with the 111 MB database: install
  about 1 s; open 40–180 ms; searches as fast as Android's SQLite on a file except one-letter prefixes (up to
  1.5× slower, a difference of the SQLite builds). The VFS finds the bundled SQLite's functions by name in
  libsqliteJni.so, which exports them; that is not a documented interface. Should a later androidx.sqlite hide
  them, the fallback is a SQLite extension loaded with `BundledSQLiteDriver.addExtension` that registers the VFS
  (an in-memory connection opened first would register it before the real open). The screenshot renderer
  (Robolectric) cannot load native code, so it reads its fixture with androidx.sqlite's framework driver.
- **Food from label photos** (C5, 2026-11-29). Verified on the emulator: the camera app's capture, two photos,
  the share sheet with both images and the prompt, and pasting a JSON answer. Not verified: the Claude app as
  the target on the emulator (not installed there), and whether a share can start an incognito chat (no known way; the user switches).
  The photos and the screen's state are lost if Android kills the app while the camera or Claude is open.
  On the phone (2026-11-29): two photos went straight to the Claude app and its JSON parsed; Claude dropped the
  prompt text that came with the images, so the user pastes the prompt from the clipboard (the dialog says so).
- **Test-only dependencies**: JUnit, AndroidX Test, and for the screenshot renderer Robolectric and Compose UI
  test. They are not in the APK.

## Other TODOs

- TODO (reconsider later): **bundle SQLite to get FTS5.** `androidx.sqlite:sqlite-bundled` 2.7.1 ships an arm64
  library (1.3 MB) compiled with FTS5 (checked with `strings`: `ENABLE_FTS5`). Gain: the food database shrinks
  by about 20 MB, from 111 MB (an 8 MB FTS5 index with `detail=none, columnsize=0` instead of the 28 MB FTS4
  one, both measured 2026-11-26), and bm25 ranking becomes available. No speed gain: results already come in
  precomputed id order. Cost: one dependency, `FoodDb.kt` moves to the androidx.sqlite driver API, and the
  screenshot renderer (Robolectric) needs the JVM build of the library. Left on FTS4 for now (decided
  2026-11-26).

- Names in capitals (2026-11-29): the title-casing keeps a list of abbreviations in capitals (`CAPITALS` in
  `Model.kt`: BBQ, PB, USDA, ...), reviewed by the user. It came from the food database: words that names written
  in mixed case keep in capitals at least twice as often as not. Left out because they are also ordinary words or
  name parts: US, LA, CO, NO, AM, PC, AA, IF, ID, ACT, PAM, OJ. Units after a number are lower-case ("12 fl oz").
  User database version 5 renames the foods version 4 had title-cased.

- Quantity units (2026-11-29, D7): the units come from the serving text when a food is shown (`labelMeasures`):
  the amount at its start and each amount in brackets. Nothing is stored for them; an entry stores the unit's
  code in `in_units` (0 servings, 1 g/ml, 2 and up the part of the serving text), and falls back to servings when
  the text no longer has that part. A unit of which one makes a serving ("1 cup") is not offered. Units are not
  converted into each other (no cups from fl oz). Amounts show up to three decimals.

- TODO: MyFitnessPal history import (L3): offline converter to the export JSON format (`ExportImport.kt`).
- TODO: weight tracking from Health Connect (L2).
- TODO: food database: quality filters (macros inconsistent with calories), stale rows, non-US coverage (L4).
- TODO: zero-calorie foods (water, diet soda) are not in the database (F13); add them as custom foods if wanted.
- TODO: UI polish: icons are text glyphs (no icon library), no screen transitions.
