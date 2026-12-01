# fooddb: the app's food database

`build.py` builds the SQLite food database (US products) that the APK ships, from Open Food Facts and USDA
FoodData Central; its docstring and comments say what goes in and how it is stored. `make_fixture.py` writes the
small database the tests use (`app/src/test/resources/foods.sqlite`) through the same code.

Stdlib Python only, 3.14 or later (for `compression.zstd`; `uv` fetches it). The inputs are untrusted downloads: run
with `-I`.

## Files

- `data/` (git-ignored): the downloads build.py reads.
- `out/` (git-ignored): what build.py writes. `out/foods.sqlite` is the database, and `out/apk/foods.zdb` the same
  database as zstd chunks for the app (build.py, `write_zdb`); the app build puts `out/apk` into the APK's assets.
  `out/stats.json` counts what each step kept and dropped.

build.py writes a `CACHEDIR.TAG` into both, so that backup tools can skip them.

## Build

```sh
mkdir -p data/off data/usda
curl -L -o data/off/en.openfoodfacts.org.products.csv.gz \
  https://static.openfoodfacts.org/data/en.openfoodfacts.org.products.csv.gz
for f in FoodData_Central_branded_food_csv_2026-10-29.zip \
         FoodData_Central_foundation_food_csv_2026-10-29.zip \
         FoodData_Central_sr_legacy_food_csv_2018-04.zip \
         FoodData_Central_survey_food_csv_2024-10-31.zip; do
  curl -L -o data/usda/$f https://fdc.nal.usda.gov/fdc-datasets/$f
done
uv run --python 3.14 --no-project python -I build.py   # about 2 min and 1 GB of memory (8 vCPUs)
                                                        # foods.sqlite: about 115 MB; foods.zdb: about 66 MB
```

Current USDA file names are listed at https://fdc.nal.usda.gov/download-datasets/ (build.py takes the lexically last
zip per prefix).
