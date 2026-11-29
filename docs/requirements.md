# m2fp requirements (draft)

Personal replacement for the MyFitnessPal Android app. Status: draft; items under
[Open questions](#open-questions) are undecided. Choices made during implementation are in [todo.md](todo.md).

IDs are stable; reference them as e.g. `D3`. New items get the next free number in their section.

## MVP

### Diary (D)

- D1. Each day has four meals: breakfast, lunch, dinner, snacks.
- D2. A meal is a list of food entries.
- D3. A food entry has a food, a quantity, and the resulting calories, carbs, fat, protein and sodium, plus the
  kinds of fat (saturated, trans, polyunsaturated, monounsaturated) and cholesterol where the food lists them.
  Another 33 nutrients (sugars, fiber, minerals, vitamins, ...) are carried where the food's source lists them,
  and totalled per day.
- D7. Quantity is entered in the units the food's label lists, chosen from a drop-down next to the amount: a
  number of servings, grams or millilitres when the serving's size is known, or a unit the serving is described
  in (a serving of "1.5 cups (8 fl oz)" also takes cups or fl oz). A food without a serving size takes g/ml only.
  The diary shows the amount in the unit it was entered in.
  Tapping into a number box selects what it holds, so typing replaces it.
- D4. A food entry stores a copy of the food's name and nutrient values at logging time, so history is unaffected
  by food database updates (see F5).
- D5. Each meal offers "copy from yesterday": copies yesterday's entries of the same meal into it.
- D6. Each meal offers "copy to": copies its entries to a chosen day and meal (covers both another meal the same
  day and another day).

### Exercise (X)

- X1. Each day has a list of exercise entries.
- X2. Exercise categories: cardio (runs, walks, bike rides, volleyball, other calorie-burning activities) and
  weightlifting. Weightlifting is not implemented in the MVP; the data model must not rule it out (see L1).
- X3. Cardio entries can be entered manually.
- X4. Cardio entries sync from Health Connect, so activities recorded elsewhere (e.g. Strava) appear without manual
  entry.
- X5. Calories burned for a synced activity are the value Health Connect reports; m2fp does not compute its own.
- X6. A user-configurable multiplier applies to burned calories, keyed by activity name, source and type.
  Default 1.0.
- X7. Burned calories (after X6) extend the day's calorie budget.
- X9. Synced entries are editable.
- X10. Sync fetches everything changed since the last successful sync, using Health Connect's changes token.
  Tokens expire after 30 days; after expiry, sync reads back to the time of the previous sync.
- X15. The first sync reads one day back.
- X11. When sync finds likely duplicates of one activity, the user chooses which to keep; keeping both is allowed.
  Detection uses simple heuristics; duplicates are expected to be rare.
- X12. Sync runs on app open and every minute while the app is open. No sync while the app is closed.
- X14. The app shows sync state (in progress, done, failed) on open.
- X13. If a sync would change an entry the user edited or deleted, the user is asked, with all reasonable
  resolutions offered.
- X16. An entry stays in the diary until the user deletes it, also when its session is deleted in Health Connect.
- X17. A debug screen shows the state of sync and of backups and a log of what sync did, and can sync the last N
  hours again (N configurable, default 24).
- X18. Adding an exercise by hand lists the activities entered by hand before, as the food search lists recent
  foods. Picking one, or typing its name, starts from its last minutes and calories. Calories follow edits of
  minutes at the activity's calories per minute; editing calories changes that rate, which later entries of the
  name start from.
- X8. Each exercise category offers "copy from yesterday" and "copy to", as D5 and D6.

### Goals (G)

- G1. A daily net calorie goal is configured by the user. Net = food calories − exercise calories.
- G2. Carb, fat and protein goals are derived as user-configured percentages of the calorie goal.
- G3. The sodium goal derives from the USDA Dietary Guidelines for Americans. The 2020–2025 edition gives a limit
  of less than 2,300 mg/day for ages 14 and up; check for a newer edition before implementing.
- G5. Saturated fat and cholesterol have user-configurable daily limits: saturated fat as a percentage of calories
  (default 10%, Dietary Guidelines for Americans 2020–2025), cholesterol in mg (default 300 mg, the FDA Daily
  Value). Trans, polyunsaturated and monounsaturated fat are shown without a target.
- G4. A goal change applies from the day it is made. Past days keep the goals in force on that day.

### Daily view (V)

- V1. Shows the day's meals and exercise.
- V2. Shows progress against the calorie goal and macro goals.
- V3. The calorie budget shown includes the exercise extension (X7).

### Weekly view (W)

- W1. Shows target and actual net calories for the week.
- W2. Shows macros against goals for the week.
- W3. The day the week ends on is user-configurable.
- W4. A day picked in the weekly view's calendar becomes the last day of the week shown; that alignment lasts
  until the app is restarted.
- W5. Days without food logged are greyed out and do not count in the week's total and average.
- D7. The diary's top bar has previous/next arrows, a calendar icon that opens a month calendar to jump to a day,
  and a gear that opens Settings.
- D8. The diary is the app's first screen; there is no tab bar. Tapping the calories at the top of its summary
  (goal, exercise, food, remaining) opens the weekly view. Back returns from the weekly view and from Settings.
- D9. Swiping sideways over the diary goes to the next or previous day; over the weekly view, to the next or
  previous week with the same last day. The content slides in from the side it comes from.
- D10. A launcher shortcut, "Log food or exercise" (long-press the app icon; it can be dragged to the home
  screen): asks which meal, or exercise, and opens that "add" screen for today. Back from there is the diary.

### Food database (F)

- F1. Built by merging open food databases, aiming for maximum coverage. Sources identified so far: Open Food
  Facts (ODbL) and USDA FoodData Central (public domain).
- F2. US products first. Other regions possible later (L4).
- F3. Lookup works offline.
- F4. Stored in a file separate from user data.
- F5. Shipped inside the APK (decided 2026-11-29, so that a Play Store release needs nothing else), stored
  uncompressed and read in place: no second copy on the device. Its version is the app's. Not hosted on the
  internet. Reading it in place takes the app's own SQLite (androidx.sqlite's bundled SQLite) with a small native
  VFS, since Android's SQLite opens only whole files; native code for arm64 (phones) and x86_64 (emulator).
  The database copies that earlier versions pushed or loaded are deleted.
- F12. The app handles a food database it cannot read: diary display still works (D4); search and barcode
  lookup show the error.
- F6. Excluded from Android Auto Backup (see B2).
- F7. Barcode scan finds a food; the user then enters only the quantity. Scanning uses the scanner in Google Play
  services, so that the app needs neither the camera nor the internet permission.
- F8. Text search finds a food. The search screen has a search box on top and a result list below it; the box
  filters the list as the user types.
- F9. Search draws from the full database (plus custom foods and saved meals), case-insensitive, using SQLite
  FTS4 word/prefix matching (Android's SQLite has no FTS5): each typed word is a prefix that must match a word in the name or brand.
- F13. The database build drops foods with 0 kcal and collapses foods equal in name, brand, rounded calories
  and serving size. Every barcode of a collapsed food still resolves to the kept food.
- F10. Recency orders the results: foods the user logged most recently come first. Matches never logged follow,
  ordered by match quality (ranking method TBD).
- F14. Among database matches, foods with a serving size rank above foods with only per-100 g/ml values. A
  "serving" of exactly 100 g/ml with no household description counts as per-100, not as a serving.
- F15. A number typed in the search box matches exactly (not as a prefix), and also matches the calorie figure shown for a food (per serving, or per
  100 g/ml when it has no serving size).
- F16. A recent food is listed with the amount of its latest diary entry (and that amount's calories), and picking
  it starts from that amount in the unit it was entered in. A food never logged starts from one serving.
- F17. Every row of the food search, and every recent activity when adding an exercise, has a circled + at the
  right edge that logs it in the amount the row shows without asking for an amount.
- F11. Before anything is typed, the list shows recent foods. With no history either, any set of foods will do.

### Custom foods and saved meals (C)

- C1. The user can create custom foods by entering calories and macros, for foods missing from the database.
- C5. A new food can be filled in from photos of its package (decided 2026-11-29): a camera button on "New
  food" takes photos with the system camera app (no camera permission), then sends them with a prompt asking
  for a JSON description (schema in FoodJson) to the Claude app, or through the share sheet if it is not
  installed. The prompt also goes to the clipboard. The user copies Claude's JSON, comes back, and pastes it:
  the form is filled in for review before saving, including other nutrients and a barcode Claude read.
- C6. A new food made from a meal's search ("New food", or "Create food" for an unknown barcode) is also
  logged to that meal, one serving, when saved, and the diary is shown. One made from Settings > My foods is not.
- C2. The user can create saved meals: named combinations of foods and quantities.
- C4. Logging a saved meal inserts its foods as separate entries.
- C3. Custom foods and saved meals are user data (backed up, exported), not part of the food database file.

### Export and import (E)

- E1. Export all user data to a JSON file.
- E2. Import an m2fp JSON export in replace mode: existing user data is discarded first.
- E3. Import an m2fp JSON export in merge mode: imported data is combined with existing user data.
- E4. Import accepts only m2fp's own format. No MyFitnessPal format support in the app (see L3).
- E5. No standalone "clear all" function.

### Backup and storage (B)

- B1. All data is on-device. No server, no web access to data.
- B2. User data is backed up by Android Auto Backup, so device transfer works. Auto Backup caps at 25 MB per app,
  which is why the food database is excluded (F6).
- B3. Single user, phone only.
- B4. No data loss through uninstall and reinstall. A copy of all data (the export JSON) is kept in a folder in shared
  storage that the user picks (`m2fp-backup.json`, suggested folder `Documents/m2fp`), rewritten whenever the app is left after a change, with the last copy of each
  of the 7 previous days it was written on. On start, a backup file newer than the app's data replaces it; that
  covers a fresh install and an install Android restored an older Auto Backup into. After a reinstall the user
  picks the folder again; the app asks for no storage permission.

### Build and technology (T)

- T1. Native Android app in Kotlin.
- T2. UI in Jetpack Compose.
- T3. Health Connect via its AndroidX client library.
- T4. Package name `org.fischman.m2fp` (provisional).
- T5. Buildable from the command line only; no Android Studio.
- T6. Build tooling is https://github.com/fischman/headless-android-helpers as a git submodule at `.headless`.
- T11. Supports only the latest Android SDK level, on Pixel 8 and newer.
- T12. Distributed by sideloading for now. No Play Store release yet.
- T13. An About page credits everything used that asks for credit. Credits Open Food Facts and USDA
  FoodData Central there.
- T7. Minimise dependencies beyond T2 and T3.
- T8. Project layout satisfies the `.headless` scripts:
  - a `settings.gradle(.kts)` at the repo root;
  - a `./gradlew` wrapper at the repo root;
  - exactly one module (root or a top-level directory such as `app/`) applying `com.android.application`;
  - outputs in the default locations (`<module>/build/outputs/apk/<variant>/`, `.../bundle/release/`).
- T9. Build and deploy commands:
  - `.headless/install-android-sdk.sh` once per container (SDK platform android-37.0, build-tools 37.0.0, NDK,
    bundletool, JDK);
  - `.headless/build-and-deploy.sh` builds the debug APK, installs it over adb, launches it;
  - `--release` builds a release APK; uses a `debugRelease` build type if the module defines one, else `release`,
    signing an unsigned APK with `$KEYSTORE` (default `~/keystores/android-keystore.jks`, alias `key0`);
  - `--release-aab` builds a Play bundle and installs the APKs bundletool derives from it;
  - `--build-only` skips install; `--no-launch` skips launch.
- T10. Optional behaviours the scripts trigger on, if we choose to use them:
  - ktlint plugin `org.jlleitschuh.gradle.ktlint` present → `ktlintFormat` and `ktlintCheck` run before the build;
  - module build file reads `hasProperty("sideload")` → `-Psideload` is passed on `--release`.

## Later

- L1. Weightlifting tracking. Scope undefined (Q7).
- L2. Weight tracking, possibly read from Health Connect.
- L3. MyFitnessPal history import: an offline converter script turns an MFP export dump into m2fp import format
  (E2/E3). Not built into the app. Blocked on the user supplying an export dump.
- L4. Food database coverage beyond the US.

## Out of scope

- O1. MyFitnessPal's plans, progress and coach tabs.
- O2. Multiple users, tablets, web access, non-Android platforms.
- O3. Server-side storage or sync.
- O4. Reading MyFitnessPal formats inside the app.

## Open questions

- Q1. **Food database build choices.** Built by `tools/fooddb/` (measured 2026-11-26): 837,460 US foods,
  856,967 barcodes, 103.7 MB SQLite file including a 28 MB FTS4 index. Compact schema: integer-scaled
  nutrients, brands table, numeric barcodes, no source record ids. Undecided:
  - USDA wins on barcode overlap; 10.7% of overlaps differ by more than 10% in calories;
  - handling of foods with no serving amount (Q8);
  - search ranking is by name length (see todo.md).
- Q4. **Barcode library.** Decided: the Google code scanner in Google Play services, see F7 (ZXing before
  2026-11-28).
- Q6. **Strava → Health Connect.** Whether Strava activities reach Health Connect on the user's phone. User to
  check in Health Connect settings.
- Q7. **Weightlifting scope** (L1). What an entry records; whether it carries calories.
- Q8. **Quantity and serving model** (D7). How foods lacking a serving size or a gram weight are handled.
- Q9. **Merge import rules** (E3). What identifies a duplicate diary entry, custom food or saved meal, and which
  side wins. Whether merge covers settings (goals, multipliers) or only records.
- Q10. **Food database merge rules** (F1). Deduplication key (barcode) and which source wins on conflict;
  handling of products without barcodes; minimum data quality for inclusion (e.g. drop rows lacking calories).
- Q11. **Food database update process** (F5). How often it is rebuilt.
- Q27. **Food database push path** (F5). Moot: the database ships in the APK (2026-11-29).
- Q13. **Multiplier matching** (X6). Deferred by the user. Precedence when name, source and type rules all match an activity; whether
  it also applies to manual entries.
- Q14. **Manual cardio entry** (X3). Fields: name, duration, calories. Whether calories are always typed in or
  can be estimated.
- Q15. **Per-weekday goals** (G1, G2). Whether goals can differ by weekday.
- Q16. **Weekly view layout** (W1, W2). Per-day rows, weekly totals, averages, or a combination; how the current
  partial week is shown.
- Q17. **Saved meal creation** (C2). Whether a meal in the diary can be saved as a saved meal.
- Q18. **Recipes.** Distinct from saved meals (ingredients totalled, then divided into servings). Needed?
- Q20. **Export/import transport** (E1–E3). File chooser to local storage, share sheet, or both. Whether the
  export format is versioned.
- Q22. **Units.** kcal assumed; sodium in mg; metric vs US serving units.
- Q23. **Project name.** `m2fp` is tentative.
- Q24. **Screens.** No screen list or navigation structure yet; user may supply MFP screenshots, a gripes list and
  a must-not-lose list.
