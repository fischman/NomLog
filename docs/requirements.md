# NomLog requirements

Personal replacement for the MyFitnessPal Android app, in daily use. Items under [Open questions](#open-questions)
are undecided.

IDs are stable; reference them as e.g. `D3`. New items get the next free number in their section.

## MVP

### Diary (D)

- D1. Each day has four meals: breakfast, lunch, dinner, snacks.
- D2. A meal is a list of food entries.
- D3. A food entry carries a food, a quantity, calories and nutrient info.
- D7. Quantity is entered in the units the food's label lists, chosen from a drop-down next to the amount: a
  number of servings, grams or millilitres when the serving's size is known, or a unit the serving is described
  in (a serving of "1.5 cups (8 fl oz)" also takes cups or fl oz). A serving whose weight is known in grams also
  takes oz, and one known only in oz also takes grams; likewise millilitres and fl oz. A food without a serving size takes the unit its values are per 100
  of, g or ml (and so oz or fl oz), or g/ml when the food database does not say which.
  The diary shows the amount in the unit it was entered in.
  Tapping into a number box selects what it holds, so typing replaces it.
- D15. Nutrient amounts are shown with no space before the unit: 23g, 130mg, 4µg (user, 2026-12-11). Calories
  keep theirs (140 kcal).
- D14. The amount screen (a food's, and a saved meal's, C4) has its Save button at the right of the calories line
  (user, 2026-12-11). Below it (user, 2026-12-11): carbs, fat and protein in grams, with a bar and percentages
  of the calories each gives; then the other nutrients in two columns, filled down the first column first: fat
  kinds and cholesterol, sodium, the parts of carbohydrate, then the rest. Below the nutrients, a food's screen lists its barcodes: every barcode the food database
  has for it, or a custom food's own, printed with at least 12 digits.
- D4. A food entry stores a copy of the food's name and nutrient values at logging time, so history is unaffected
  by food database updates (see F5) and by later edits of a custom food.
- D5. Each meal offers "copy from yesterday": copies yesterday's entries of the same meal into it.
- D6. Each meal offers "copy to": copies its entries to a chosen day and meal (covers both another meal the same
  day and another day).
- D12. The meal's add-food screen has one row of buttons under the search box (user, 2026-12-03): a barcode icon
  (scan, F7), "New Food" (C6), "Quick Cal" (D13) and "Copy from…", which picks a day and meal to append to this
  one, defaulting to the day before and the same meal.
- D13. "Quick Cal" asks for a number of calories, nothing else, and logs it to the meal as the food "Generic", in
  kcal (user, 2026-12-03). The screen stays open, as after other foods (F18).

### Exercise (X)

- X1. Each day has a list of exercise entries.
- X2. Exercise categories: cardio (runs, walks, bike rides, volleyball, other calorie-burning activities) and
  weightlifting. Weightlifting is not implemented in the MVP; the data model must not rule it out (see L1).
- X3. Cardio entries can be entered manually.
- X4. Cardio entries sync from Health Connect, so activities recorded elsewhere (e.g. Strava) appear without manual
  entry.
- X5. Calories burned for a synced activity are the value Health Connect reports; NomLog does not compute its own.
- X6. A user-configurable multiplier applies to burned calories, keyed by activity name, source and type.
  Default 1.0. A rule on the name beats one on the source, which beats one on the type. Rules apply to manual
  entries too (source `manual`). The multiplier screen's boxes select their text on tap and have a clear button.
- X7. Burned calories (after X6) extend the day's calorie budget.
- X9. Synced entries are editable.
- X10. Sync fetches everything changed since the last successful sync, using Health Connect's changes token.
  Tokens expire after 30 days; after expiry, sync reads back to the time of the previous sync. Neither needs
  anything from the user.
- X15. The first sync reads one day back.
- X11. When sync finds likely duplicates of one activity, the user chooses which to keep; keeping both is allowed.
  Detection uses simple heuristics; duplicates are expected to be rare.
- X12. Sync runs each time the app comes to the front. No sync while the app is closed or in the background.
- X14. The app shows sync state (in progress, done, failed) on open.
- X13. If a sync would change an entry the user edited or deleted, the user is asked, with all reasonable
  resolutions offered.
- X16. An entry stays in the diary until the user deletes it, also when its session is deleted in Health Connect.
- X17. A debug screen shows the state of sync and of backups and a log of what sync did, and can sync the last N
  hours again (N configurable, default 24).
- X18. Adding an exercise by hand lists the activities entered by hand before, as the food search lists recent
  foods. Picking one starts from its last minutes and calories (user, 2026-12-24: typing its name does not).
  Calories follow edits of minutes at the activity's calories per minute; editing calories changes that rate,
  which later entries picked from the list start from. A long press on one removes it from the list, keeping the
  diary's entries, until it is entered again (user, 2026-12-24).
- X19. Optionally, steps from Health Connect count as exercise: one cardio entry a day, "Steps", showing the day's
  steps. Its calories are the steps above a number per day the user sets (default 0) at a rate per 1000 steps the
  user sets; without a rate, steps are not counted. Sync updates the entries of the days since the previous sync
  (a forced sync: of its hours), as other synced entries (X9, X13, X16).
- X20. Steps taken during any exercise session in Health Connect are left out, so a session's own calories are not
  counted twice. Of steps recorded by several apps, Health Connect's total counts the app first in its priority list;
  if that total is 0, the app with the most steps counts. Manual entries (X3) have no times, so their steps are not
  left out.
- X21. The rate can be worked out in Settings from weight and step length at 0.5 kcal per kg per km (the ACSM
  walking equation's level-ground cost above resting). Only the rate is stored, not the weight or step length.
  Changing the rate or the steps not counted recalculates every steps entry the user has not edited.
- X22. Adding an exercise by hand also offers the activities of the 2024 Adult Compendium of Physical Activities
  (user, 2026-12-13; pacompendium.com, free for commercial use, MET values unchanged, cited on the About screen;
  exercisedb/build.py makes the app's table from the site's pages) whose description or heading holds every typed
  word anywhere, as saved meals, recipes and the user's own foods are matched (user, 2026-12-13), below the user's
  own (X18), which win for a name both have; the list stays while the typed name is one of the user's, and goes
  once it is a Compendium description (user, 2026-12-24). Picking one names the entry by its description and sets its
  calories per minute to (MET − 1) × weight in kg / 60, the calories above resting, as for steps (X21). The weight
  is the latest in Health Connect, read each time the screen opens (user, 2026-12-13: it follows weight changes);
  without one, it is asked for the first time an activity is picked, in lb or kg with a segmented button (lb
  first, user, 2026-12-16), and kept until the app is closed. With the weight known, the list shows each activity's calories for
  the minutes entered, or per hour without minutes (user, 2026-12-16); without it, its METs.
  NomLog never stores it. An activity entered before under a Compendium description (X18) gets its calories per
  minute from the weight known then, not from its latest entry; without a weight, from its latest entry.
- X8. Each exercise category offers "copy from yesterday" and "copy to", as D5 and D6.

### Goals (G)

- G1. A daily net calorie goal is configured by the user. Net = food calories − exercise calories.
- G2. Carb, fat and protein goals are derived as user-configured percentages of the calorie goal.
- G3. The sodium goal derives from the USDA Dietary Guidelines for Americans. The 2020–2025 edition gives a limit
  of less than 2,300 mg/day for ages 14 and up.
- G5. Saturated fat and cholesterol have user-configurable daily limits: saturated fat as a percentage of calories
  (default 10%, Dietary Guidelines for Americans 2020–2025), cholesterol in mg (default 300 mg, the FDA Daily
  Value). Trans, polyunsaturated and monounsaturated fat are shown without a target.
- G4. A goal change applies from the day it is made. Past days keep the goals in force on that day.

### Daily view (V)

- V1. Shows the day's meals and exercise.
- V2. Shows progress against the calorie goal and macro goals.
- V3. The calorie budget shown includes the exercise extension (X7).
- V4. Tapping a nutrient bar (calories, carbs, fat, protein, sodium, saturated fat, cholesterol), one of the trans,
  polyunsaturated and monounsaturated fat figures under them, or a row of the day's "All nutrients" screen lists the
  day's food entries that have that nutrient, most first, each with its meal, quantity, amount and share of the day's
  total.

### Weekly view (W)

- W1. Shows target and actual net calories for the week.
- W2. Shows macros against goals for the week.
- W3. The day the week ends on is user-configurable.
- W4. A day picked in the weekly view's calendar becomes the last day of the week shown; that alignment lasts
  until the app is restarted.
- W5. Days without food logged are greyed out and do not count in the week's total and average.
- D11. The diary's top bar has previous/next arrows, a calendar icon that opens a month calendar to jump to a day,
  and a ⋮ menu: Settings, Debug sync, About. The weekly view, Settings, Debug sync and About have the same menu
  (without their own entry). Menus open over their ⋮ button.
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
- F5. Shipped inside the APK (decided 2026-11-29, so that a Play Store release needs nothing else) and read in
  place: no second copy on the device. Its version is the app's. Not hosted on the internet. Reading it in place
  takes the app's own SQLite (androidx.sqlite's bundled SQLite) with a small native VFS, since Android's SQLite
  opens only whole files; native code for arm64 (phones) and x86_64 (emulator). Stored as zstd-compressed 64 KB
  chunks that the VFS decompresses as SQLite reads them (user, 2026-12-01): 66 MB instead of 115 MB; on a Pixel 8,
  searches as the user types took about 4% longer and a barcode lookup stayed under 1 ms.
- F12. A food database the app cannot use is a packaging error (user, 2026-12-18): the app shows only the error and
  closes.
- F6. Not in Android Auto Backup: it is part of the APK, not of the app's data (see B2).
- F7. Barcode scan finds a food; the user then enters only the quantity. Scanning uses the scanner in Google Play
  services, so that the app needs neither the camera nor the internet permission.
- F20. A scanned code that is not a known barcode is searched for an embedded one (user, 2026-12-06), for stores'
  markdown stickers that cover the product's barcode: e.g. GS1-128 (92)000111107045600450 holds UPC 01111070456
  without its check digit, then the price $4.50. Every run of 8 or more of its digits is tried as is (if its last
  digit is a valid check digit) and with a check digit added, longest first. Only linear codes are searched so.
- F22. A store's label for a weighed item (user, 2026-12-10) has a barcode in GS1's in-store ranges, a UPC-A
  starting with 2 or an EAN-13 starting with 20 to 29, that holds the store's item number, then the package's
  price or weight: Trader Joe's 269340110897 is item 69340 at $10.89. No food database can list every package, so
  a custom food made from one (C6) is found by any barcode of the same item: the same first 6 digits of a UPC-A,
  or 7 of an EAN-13; so is a food database food (user, 2026-12-10), which has a barcode per package that someone
  scanned. Order: a custom food with the exact barcode, then one of the same item, then the food database's exact
  barcode, then of its foods with barcodes of the item, those with the name (ignoring case) that has the most
  barcodes of the item, of these one with a serving other than 100 g/ml (F14, user, 2026-12-11), then the one with
  the most barcodes. The food database keeps Open Food Facts foods with in-store
  barcodes from every country (user, 2026-12-11), since stores' labels seldom say where they were scanned. An item number means different foods at different
  stores, so a match by item can be another store's food.
- F21. The scanner reads all formats (user, 2026-12-06). A GS1 Digital Link (e.g. https://id.gs1.org/01/00011110704566)
  is looked up by its GTIN; other text from a 2D code is looked up only if it is all digits, as web addresses carry
  runs of digits that are not barcodes.
- F19. A barcode can also be typed into the search box (user, 2026-12-01): a search of only digits, 8 to 14 of
  them, is looked up as a barcode, like a scan (F7), in place of the database's text matches. An unknown barcode
  offers "Create food" with the barcode filled in (C6), as an unknown scanned one does.
- F8. Text search finds a food. The search screen has a search box on top and a result list below it; the box
  filters the list as the user types. The list has no section headings (user, 2026-12-09), and saved meals, recipes,
  custom foods and the food database's foods are ordered alike, whatever their type (user, 2026-12-12; F10, F11).
- F9. Search draws from the full database (plus custom foods and saved meals), case-insensitive, using SQLite
  FTS5 word/prefix matching: each typed word is a prefix that must match a word in the name or brand. A typed word
  may instead be a whole word of the serving ("medium carrot" finds Carrots, 1 medium carrot), as long as another
  typed word matches the name, brand or calories (user, 2026-12-17). Numbers match the calories, not the serving;
  nor do words under 3 characters, or units and containers such as cup, tbsp, ounce, piece, slice, can (user,
  2026-12-17; SERVING_UNITS in fooddb/build.py).
- F24. When USDA Branded and Open Food Facts both have a barcode, USDA Branded's record wins (user, 2026-12-18). In a
  sample of 70 such barcodes whose calories differ by more than 10%, the label matched USDA 18 times and Open Food
  Facts 3 times. A newer Open Food Facts record is no better: 9 to 0 where it was newer, and most of those were
  created by USDA importers.
- F25. A custom food with a barcode, such as one whose pasted JSON brings the barcode of a food the database has,
  is what that barcode then finds, before the database and before the user's copies of database foods (user,
  2026-12-19).
- F26. The database build reads a USDA Branded serving in MG, IU or MC, which label grams or ml all the same, as g
  or ml when the package size or the household serving names one kind and does not contradict the amount (user,
  2026-12-19); otherwise the food has no serving.
- F27. A food-database serving shows in lower case when its text is all capitals, with USDA's ONZ as oz, and with
  its size in g or ml after it when the text names no amount: "1 POUCH" of 74 g shows as "1 pouch (74 g)" (user,
  2026-12-19). Only the display changes: the stored text, and so the food's identity, stay as the database has them.
- F28. A food whose package size the database knows takes an amount in packages too, when the package holds more
  than one serving (user, 2026-12-19). The build reads the size from USDA's package_weight or OFF's quantity, in the
  serving's unit; it leaves it out for a multipack or amounts that disagree. A diary entry's copy of the food keeps
  it (UserDb version 8; export format version 4, which still imports version 3). A custom food can have one too
  (C1).
- F13. The database build drops foods with 0 kcal and collapses foods equal in name, brand, rounded calories
  and serving size. Every barcode of a collapsed food still resolves to the kept food.
- F10. With text typed, the matches logged before come first, most recently logged first (user, 2026-12-16; as
  before 2026-12-12). The rest follow by match quality: a serving other than 100 g/ml first (F14), then shorter
  name plus brand, then name; then the food database's order, fixed when it is built (its food ids). A saved meal
  counts as having a serving. When a saved meal was last logged is kept in the setting table, so that the database
  and the export keep their versions. Logging a row while the search shows does not move it (F17).
  A new search text shows the top of the list (user, 2026-12-16).
- F14. Among database matches, foods with a serving size other than 100 g/ml rank above foods with a 100 g/ml
  serving or only per-100 g/ml values (user, 2026-12-11). A "serving" of exactly 100 g/ml with no household
  description counts as per-100, not as a serving.
- F15. A number typed in the search box (shorter than a barcode, F19) matches exactly (not as a prefix), and also matches the calorie figure shown for a food (per serving, or per
  100 g/ml when it has no serving size).
- F16. A recent food is listed with the amount of its latest diary entry (and that amount's calories), and picking
  it starts from that amount in the unit it was entered in. A food never logged starts from one serving.
- F17. Every row of the food search, and every recent activity when adding an exercise, has a circled + at the
  right edge that logs it in the amount the row shows without asking for an amount. In the food search it also
  empties the search box (user, 2026-12-08); the list stays as it was until something is typed.
- F11. Before anything is typed, the list shows the saved meals and foods logged before, most recently logged first
  (user, 2026-12-12); never-logged custom foods, recipes and saved meals are not listed until searched for.
  The order stays as it first showed while the search is open (user, 2026-12-06): logging one does not move it to
  the top until the search is opened again. What is first logged meanwhile goes at the end.
- F18. Logging food from a meal's search (Save on the amount screen, a row's +, a saved meal, or a new food, C6)
  returns to that search, which says what was added, so that more foods can be added to the same meal. Back from
  there is the diary. Exercise and edits of existing entries return to the diary.
- F23. The meal's search is titled "Add to <meal> <day>" (user, 2026-12-10). The meal and the day each look
  like a menu button (accent color and ▾): tapping the meal offers the other meals, tapping the day opens the
  calendar. What is added afterwards, from the search or the screens it opens, goes to the meal and day picked,
  and back from the search the diary shows the day picked. The title is the size of other titles when it fits on
  the line, else the largest size that fits, down to 14 sp; below that the meal and the day are cut short.

### Custom foods and saved meals (C)

- C1. The user can create custom foods by entering calories and macros, for foods missing from the database.
  The food form has its Save button at the right of its top line, beside "Paste food JSON" on a new food (user,
  2026-12-19). An optional package size, in the serving's g or ml, offers an amount in packages (F28); the JSON
  prompts do not ask for one (user, 2026-12-19).
- C5. A new food can be filled in from photos of its package (decided 2026-11-29): a camera button on "New
  food" takes photos with the system camera app (no camera permission), then sends them to Google Lens in the
  Google app (user, 2026-12-12; Claude before), as one image, one photo above the other: Lens takes one image, and
  ignores text shared with it. So the request for a JSON description (FoodJson.PHOTO_QUERY, a short search query: Lens
  answered nothing to the longer one written for Claude) goes to the clipboard, for the user to paste into "Ask about
  this image". Without the Google app, the share sheet asks. The user copies the JSON from the AI Overview (or AI
  Mode), comes back, and pastes it: the form is filled in for review before saving, including other nutrients
  (keys with or without units, such as "fiber_g") and a barcode Google read.
- C10. A food search can also ask the web (user, 2026-12-07), for foods no database has, such as restaurant
  dishes: "Search the web" below the database results opens Google in the browser (the app keeps no internet
  permission) with a query asking for the food's nutrition as JSON in FoodJson's schema, and opens "New food"
  behind it. The query goes to Chrome as shared text, which Chrome searches as if typed (user, 2026-12-11): a
  signed-in Chrome given a Google AI Mode URL by another app waits about 5 s, then asks to confirm the query.
  Without Chrome, the default browser opens the query's AI Mode URL (udm=50). The query's key names are in
  backquotes, meant to keep Google from rewriting their underscores as spaces (user, 2026-12-08). The user copies
  the JSON from Google's AI Overview (or the AI Mode tab), comes back and pastes it as in C5. Keys match ignoring case and with spaces for
  underscores, as Google's answers have given them. Before the search, a dialog says what to do there, with "Don't show this again" (B5).
  "Photograph the label", next to it, opens "New food" with the camera already open (C5).
- C6. A new food made from a meal's search ("New Food", or "Create food" for an unknown barcode) is also
  logged to that meal, one serving, when saved (F18). One made from Settings > Custom foods is not.
- C2. The user can create saved meals: named combinations of foods and quantities, made from a diary meal
  (its ⋮ > Save as meal).
- C4. Logging a saved meal inserts its foods as separate entries. Picking it in the food search asks, like a
  food, for an amount: servings of the whole meal, 1 to start, showing the foods in the amounts that logs; each
  food's amount is multiplied by it (user, 2026-12-09). Its + logs one serving.
- C8. The user can create recipes (user, 2026-12-03): a name, the number of servings it makes, and any number of
  ingredients, each a food (from the food database, a custom food, or another recipe) and an amount, picked through
  the food search and the amount screen as for a meal. Made and edited from Settings > Custom recipes; Settings >
  Custom foods lists the other custom foods. A recipe is a custom food whose serving is its ingredients' nutrients
  divided by its servings; it is logged, saved in meals and used in other recipes like any food. A serving's weight is known, so it can be logged by weight, when every ingredient's
  weight is, all in g or all in ml. A recipe cannot contain itself, directly or through other recipes.
  The recipe screen has its Save button at the right of the Ingredients title (user, 2026-12-12).
- C9. Editing a custom food or recipe works out again the recipes that contain it; diary entries logged before
  keep the values they were logged with (D4).
- C3. Custom foods, saved meals and recipes are user data (backed up, exported), not part of the food database file.
- C7. Names the user types (food, brand, saved meal, exercise) ask the keyboard for Title Case (user,
  2026-12-02); the keyboard may ignore the hint, and the user can still type lower case.

### Export and import (E)

- E1. Export all user data to a JSON file.
- E2. Import a NomLog JSON export in replace mode: existing user data is discarded first.
- E3. Import a NomLog JSON export in merge mode: imported data is combined with existing user data. Foods match by
  content; diary entries, exercises and saved meals that already exist are skipped, and a recipe that already exists keeps its
  ingredients; existing goals, settings and
  multipliers win.
- E6. Import in replace mode can be undone for a few seconds afterwards, as deletions can.
- E4. Import accepts only NomLog's own format. No MyFitnessPal format support.
- E5. No standalone "clear all" function.

### Backup and storage (B)

- B1. All data is on-device. No server, no web access to data.
- B2. User data is backed up by Android Auto Backup, so device transfer works. Auto Backup caps at 25 MB per app;
  the food database is in the APK, not in the app's data (F6).
- B3. Single user, phone only.
- B4. No data loss through uninstall and reinstall. A copy of all data (the export JSON; the app calls it the "local
  copy", leaving "backup" to Android's) is kept in a folder in shared storage that the user picks (`nomlog-backup.json`, or
  `nomlog-local-backup.json` for the local builds (T15), suggested folder `Documents/NomLog`), rewritten whenever the app is left after a change, with the last copy of each of
  the 7 previous days it was written on. On start, a local copy newer than the app's data replaces it; that covers a
  fresh install and an install Android restored an older Auto Backup into. After a reinstall the user picks the folder
  again; the app asks for no storage permission.
  A local copy written by a newer NomLog, in a data format this one cannot read, is neither restored nor
  overwritten: the app says so and closes when that is dismissed, changing nothing, including the Health Connect
  sync and its token (user, 2026-12-12).
- B5. Every setting and preference the user makes, including a "Don't show this again", is kept in the user
  database (its setting table), so that Auto Backup, export and the local copy (B4) carry it (user, 2026-12-08). No
  SharedPreferences, DataStore or other files for them. Kept elsewhere, and not restored by design: what belongs to
  one install or to Android (the backup folder's access grant, which Android holds, B4; Health Connect permissions;
  the Health Connect changes token, which is in the database but dropped by a replacing import), diagnostics in
  noBackupFilesDir (the sync log, the Auto Backup status), and label photos in the cache.

### Build and technology (T)

- T1. Native Android app in Kotlin.
- T2. UI in Jetpack Compose.
- T3. Health Connect via its AndroidX client library.
- T4. The app is called NomLog (decided 2026-11-30; it was m2fp before), package `org.fischman.nomlog`.
- T5. Buildable from the command line only; no Android Studio.
- T6. Build tooling is https://github.com/fischman/headless-android-helpers as a git submodule at `.headless`.
- T11. Supports only the latest Android SDK level, on Pixel 8 and newer.
- T12. Distributed by sideloading for now. No Play Store release yet.
- T13. An About page credits everything used that asks for credit. Credits Open Food Facts and USDA
  FoodData Central there. It links the app's source code (github.com/fischman/NomLog).
- T7. Minimise dependencies beyond T2 and T3.
- T8. Project layout satisfies the `.headless` scripts:
  - a `settings.gradle(.kts)` at the repo root;
  - a `./gradlew` wrapper at the repo root;
  - exactly one module (root or a top-level directory such as `app/`) applying `com.android.application`;
  - outputs in the default locations (`<module>/build/outputs/apk/<variant>/`, `.../bundle/release/`).
- T9. Build and deploy commands:
  - `.headless/install-android-sdk.sh` once per container;
  - `.headless/build-and-deploy.sh` builds the debug APK, installs it over adb, launches it;
  - `--release` builds a release APK; uses a `debugRelease` build type if the module defines one, else `release`,
    signing an unsigned APK with `$KEYSTORE` (default `~/keystores/android-keystore.jks`, alias `key0`);
  - `--release-aab` builds a Play bundle and installs the APKs bundletool derives from it;
  - `--build-only` skips install; `--no-launch` skips launch.
- T10. Kotlin is formatted and linted by ktlint (plugin `org.jlleitschuh.gradle.ktlint`, style in
  `.editorconfig`); the `.headless` scripts run `ktlintFormat` and `ktlintCheck` before the build. Also available
  if needed: a module build file that reads `hasProperty("sideload")` gets `-Psideload` on `--release`.
- T14. Tests run only on an emulator, never on a phone: the test scripts pick the running emulator and the test
  APKs refuse to run on other hardware.
- T15. The locally built types (debug, debugRelease) are a separate app, package `org.fischman.nomlog.local`, named
  "NomLog LOCAL", with the icon's green replaced by red, so they install next to the Play Store app without touching
  its data. The Play bundle (release) is `org.fischman.nomlog`. The launcher shortcut is made in code
  (`MainActivity`), since a shortcuts XML file has to name the package.

## Later

- L1. Weightlifting tracking. Scope undefined (Q7).
- L2. Weight tracking, possibly read from Health Connect.
- L4. Food database coverage beyond the US.

## Out of scope

- O1. MyFitnessPal's plans, progress and coach tabs.
- O2. Multiple users, tablets, web access, non-Android platforms.
- O3. Server-side storage or sync.
- O4. Reading MyFitnessPal formats inside the app.

## Open questions

- Q7. **Weightlifting scope** (L1). What an entry records; whether it carries calories.
