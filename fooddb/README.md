# fooddb: the app's food database

`build.py` builds the SQLite food database (US products) that the APK ships, from Open Food Facts and USDA
FoodData Central; its docstring and comments say what goes in and how it is stored. `make_fixture.py` writes the
small database the tests use (`app/src/test/resources/foods.sqlite`) through the same code.

Stdlib Python only. The inputs are untrusted downloads: run with `python3 -I`.

## Files

- `data/` (git-ignored): the downloads build.py reads.
- `out/` (git-ignored): what build.py writes. `out/apk/foods.sqlite` is the database; the app build puts `out/apk`
  into the APK's assets. `out/stats.json` counts what each step kept and dropped.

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
python3 -I build.py      # about 100 s and 1 GB of memory (8 vCPUs); the database is about 100 MB
```

Current USDA file names are listed at https://fdc.nal.usda.gov/download-datasets/ (build.py takes the lexically last
zip per prefix).

## Licences (as stated by the sources)

- OFF (https://world.openfoodfacts.org/data): "The Open Food Facts database is available under
  the Open Database License (ODbL). The individual contents of the database are available under
  the Database Contents License (DbCL)." ODbL share-alike applies to the merged DB.
- USDA FDC (https://fdc.nal.usda.gov/api-guide/): "USDA FoodData Central data are in the public
  domain and they are not copyrighted. They are published under CC0 1.0 Universal (CC0 1.0)".
