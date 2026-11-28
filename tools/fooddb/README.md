# fooddb — offline food DB size prototype

Builds a SQLite food DB (US products) from Open Food Facts + USDA FoodData Central and
measures size/speed of schema variants. Prototype only; not the final schema.

Stdlib Python only (`build.py`, `measure.py`, `query.py`); `measure.py` also calls the
`gzip` and `zstd` binaries. Inputs are untrusted downloads: keep them outside this repo
and run with `python3 -I`.

## Reproduce

```sh
D=/path/outside/repo/fooddb; mkdir -p $D/dl/off $D/dl/usda $D/out
curl -L -o $D/dl/off/en.openfoodfacts.org.products.csv.gz \
  https://static.openfoodfacts.org/data/en.openfoodfacts.org.products.csv.gz
for f in FoodData_Central_branded_food_csv_2026-10-29.zip \
         FoodData_Central_foundation_food_csv_2026-10-29.zip \
         FoodData_Central_sr_legacy_food_csv_2018-04.zip \
         FoodData_Central_survey_food_csv_2024-10-31.zip; do
  curl -L -o $D/dl/usda/$f https://fdc.nal.usda.gov/fdc-datasets/$f
done
python3 -I build.py --off $D/dl/off/en.openfoodfacts.org.products.csv.gz \
  --usda-dir $D/dl/usda --out $D/out/foods.sqlite --stats $D/out/stats.json   # ~2.5 min
python3 -I measure.py --base $D/out/foods.sqlite --outdir $D/out/variants \
  > $D/out/measure.json                                                        # ~20 min
python3 -I query.py $D/out/variants/real_fts_ext.sqlite 'chobani yog*' 016000275287
```

App-shaped DB (pruned, compact schema — see `APP_SCHEMA` in build.py — with FTS4 index) and a search-as-you-type page:

```sh
python3 -I build.py --off data/off/en.openfoodfacts.org.products.csv.gz --usda-dir data/usda \
  --out out/foods.sqlite --stats out/stats.json --prune --index      # ~3.5 min, 111 MB
python3 -I serve.py out/foods.sqlite 8000                             # http://localhost:8000
```

A serving of exactly 100 g/ml with no household text is cleared (treated as per-100, not a serving).
`--prune` drops 0-kcal rows and collapses rows equal in name, brand, rounded kcal and serving
(preferring USDA Branded, then rows with a serving); every barcode of a collapsed row still
resolves through the `barcodes` table. Food ids are assigned in display order (foods with a serving first, then shorter names) so FTS4 matches
come back ranked without sorting. `--index` also indexes `kcal_label` (kcal per serving,
or per 100 g/ml when there is no serving) so a typed number matches the calorie figure shown. `data/` and `out/` are git-ignored.

Without `--index`, build.py writes the raw REAL-valued table that `measure.py` (the original
size experiment) reads.

Current file names are listed at https://fdc.nal.usda.gov/download-datasets/ (build.py picks
the lexically last zip per prefix in `--usda-dir`).

## What build.py does

- OFF: keeps rows whose `countries_tags` contains `en:united-states`.
- USDA Branded: keeps `market_country` in (`United States`, `US`); per GTIN keeps the record
  with the latest `publication_date` (then `available_date`, `fdc_id`).
- USDA Foundation / SR Legacy / FNDDS: generic foods, no barcode; first `food_portion` row
  (by `seq_num`) with a gram weight becomes the serving.
- Nutrients stored per 100 g (per 100 ml for liquids where the label is per ml) — the
  native basis of every source; per serving = value × serving_qty / 100.
- 43 nutrients (`NUTRIENTS` in build.py, with each one's Open Food Facts column and USDA ids) are kept where the
  source gives them, packed into one blob per food (`pack()`); values that are negative or impossibly large per
  100 g are dropped.
- Drops rows with no name (no ASCII letter), no energy, or energy outside 0–1000 kcal/100 g.
  Energy fallback: kcal → Atwater specific/general (USDA Foundation) → kJ/4.184.
- Barcodes normalised to GTIN-14 (digits only, zero-padded to 14). Codes with
  < 7 significant digits or > 14 digits are treated as no barcode. Bad check digits are
  counted but kept. UPC-E is not expanded (the app must expand UPC-E scans to UPC-A).
- Cross-source dedupe by GTIN: USDA Branded wins over OFF.

## Licences (as stated by the sources)

- OFF (https://world.openfoodfacts.org/data): "The Open Food Facts database is available under
  the Open Database License (ODbL). The individual contents of the database are available under
  the Database Contents License (DbCL)." ODbL share-alike applies to the merged DB.
- USDA FDC (https://fdc.nal.usda.gov/api-guide/): "USDA FoodData Central data are in the public
  domain and they are not copyrighted. They are published under CC0 1.0 Universal (CC0 1.0)".
