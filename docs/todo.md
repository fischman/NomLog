# m2fp: decisions taken without asking, and TODOs

Recorded while implementing the first version (2026-11-26). Each decision took the simplest route; change any of
them freely. Requirement ids refer to [requirements.md](requirements.md).

## Not verified on a phone

The build environment has no emulator. The app is compiled, and tested on the JVM with Robolectric (database
code, the main UI flows, rendered screenshots). Never run on a device:

- TODO: Health Connect sync (`HealthSync.kt`): permission request, first sync, changes token, calorie lookup.
  None of it can run under Robolectric.
- TODO: which calorie record Strava writes. Sync uses the session app's active calories over the session's time
  span, and falls back to its total calories if there are none.
- TODO: barcode scanning (needs Google Play services and a camera).
- TODO: `tools/push-fooddb.sh`: whether adb may write to the app's external files directory, and whether the app
  can then read the file (Q27). Fallback built in: Settings > Load food database file.
- TODO: export/import through the system file picker; Auto Backup and device transfer (B2).
- TODO: search speed on the phone. Revert to a smaller or prefix-indexed FTS table if needed (`--fts-prefix`).
- TODO: the R8-optimised `debugRelease` APK. The tests run against the debug build only.

## Decisions

- **Search index: FTS4, not FTS5.** Android's platform SQLite is built with FTS3/4 only (checked in AOSP's
  `external/sqlite/dist/Android.bp`). FTS4 has no bm25 ranking, so `build.py` assigns food ids in display order
  (foods with a serving first, then shorter name + brand) and queries return matches in id order. No sorting, so
  short queries are fast. Database: 103.7 MB. TODO: ranking by something better than name length.
- **Barcode scanner: Google Play services code scanner** (Q4). No camera permission or camera code in the app.
  It adds the INTERNET and ACCESS_NETWORK_STATE permissions to the manifest; the app's own code makes no network
  requests. TODO: decide whether to switch to ZXing + CameraX to drop Play services and those permissions.
- **Macro targets follow the exercise-extended budget** (G2, confirmed): carbs/fat/protein targets are
  percentages of goal + exercise calories. The weekly view compares net calories (food − exercise) with the
  plain goal.
- **Sodium** (G3): 2,300 mg default, editable in Settings. TODO: check for a newer Dietary Guidelines edition.
- **Quantity model** (D7, Q8): a food has one serving (description, optional size in g/ml) and nutrients per
  serving. Quantity is typed as servings or, when the size is known, as g/ml. Database foods with no serving are
  treated as "100 g/ml" and entered by amount; whether such a food is g or ml is not known.
- **Missing nutrient values** in the food database are treated as 0. TODO: show "unknown" instead.
- **Logged foods are copied into the user database** (D4), which also provides recents (F10) and what saved
  meals point at. Food-database ids are never stored.
- **Editing a custom food changes past diary entries that use it.** Deleting one hides it; the diary keeps it.
  TODO: version custom foods if history should be frozen.
- **Saved meals** (C2, Q17) are created from a diary meal (⋮ > Save as meal). They can be renamed and deleted.
  TODO: editing a saved meal's items.
- **Search list** (F9–F11): saved meals, then recent/custom foods (newest first), then database matches. A typed
  number matches the calorie figure exactly in the database, and as a substring in recents.
- **Exercise multipliers** (X6, Q13): rules keyed by activity name, source (app package) or type; name beats
  source beats type; they apply to manual entries too (source `manual`). Default × 1.
- **Sync conflicts** (X13): if Health Connect changes a session the user edited, the entry shows a warning and
  offers "Use synced" / "Keep mine". A synced entry the user deleted stays deleted. A session deleted in Health
  Connect is removed from the diary.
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
- **Quantity and exercise editors are full screens, not dialogs.** A dialog containing a text field never goes
  idle under Robolectric, which made the main flow untestable.
- **minSdk 37, compile SDK 37.1** (T11). `.headless` installs platform 37.1 (local commit, not pushed).
- **Signing** (T12): all build types use `keystore/m2fp.keystore` (git-ignored). See README.
- **Test-only dependencies**: JUnit, Robolectric, Compose UI test. They are not in the APK.

## Other TODOs

- TODO (reconsider later): **bundle SQLite to get FTS5.** `androidx.sqlite:sqlite-bundled` 2.7.1 ships an arm64
  library (1.3 MB) compiled with FTS5 (checked with `strings`: `ENABLE_FTS5`). Gain: the food database shrinks
  from about 104 MB to about 84 MB (8 MB FTS5 index with `detail=none, columnsize=0` instead of the 28 MB FTS4
  one), and bm25 ranking becomes available. No speed gain: results already come in precomputed id order. Cost:
  one dependency, `FoodDb.kt` moves to the androidx.sqlite driver API, and the Robolectric tests need the JVM
  build of the library. Left on FTS4 for now (decided 2026-11-26).

- TODO: MyFitnessPal history import (L3): offline converter to the export JSON format (`ExportImport.kt`).
- TODO: weight tracking from Health Connect (L2).
- TODO: food database: quality filters (macros inconsistent with calories), stale rows, non-US coverage (L4).
- TODO: the About page credits Open Food Facts and USDA (T13); review wording against their attribution terms.
- TODO: zero-calorie foods (water, diet soda) are not in the database (F13); add them as custom foods if wanted.
- TODO: UI polish: icons are text glyphs (no icon library), no screen transitions, no undo for delete.
- TODO: the Gradle wrapper and build need an LD_PRELOAD workaround in the krun VM (port-0 binds fail there);
  nothing in the repo depends on it.
