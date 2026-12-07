"""Converts a MyFitnessPal export to a NomLog export, for NomLog's merge import (docs/requirements.md, E3 and E7).

MyFitnessPal's export is a .zip of three .csv files:
- Nutrition-Summary-*.csv has one row per day and meal: that meal's totals, not its foods. Each row becomes one
  NomLog diary entry carrying those totals as its own nutrients, logged as one serving of the hidden food
  "MyFitnessPal" ("meal total").
- Exercise-Summary-*.csv has one row per exercise. Each becomes a NomLog exercise with source "MyFitnessPal" (a
  source multiplier can scale them); sets, reps and weight are not kept.
- Measurement-Summary-*.csv (weight, body fat) is not converted: NomLog has no weight log.

Standard library only, so it runs as is in a notebook (Colab: upload the zip, then call mfp_to_nomlog) or as
    python3 mfp_to_nomlog.py export.zip nomlog-import.json [--before YYYY-MM-DD]
"""

import csv
import io
import json
import os
import sys
import zipfile

# MyFitnessPal column -> NomLog nutrient key (UserDb food-table column, or Nutrient.key). Fat kinds and fiber/sugar
# are in g, cholesterol and potassium in mg. Vitamin A, Vitamin C, Calcium and Iron are left out: the export gives
# them as % of daily value, and NomLog keeps amounts.
COLUMNS = {
    'Calories': 'kcal',
    'Carbohydrates (g)': 'carb',
    'Fat (g)': 'fat',
    'Protein (g)': 'protein',
    'Sodium (mg)': 'sodium',
    'Saturated Fat': 'sat_fat',
    'Trans Fat': 'trans_fat',
    'Polyunsaturated Fat': 'poly_fat',
    'Monounsaturated Fat': 'mono_fat',
    'Cholesterol': 'cholesterol',
    'Fiber': 'fiber',
    'Sugar': 'sugars',
    'Potassium': 'potassium',
}
# Always written: they have their own columns in NomLog. The others are written only when not 0, as an unknown
# amount and 0 look the same in the export.
CORE = ('kcal', 'carb', 'fat', 'protein', 'sodium', 'sat_fat', 'trans_fat', 'poly_fat', 'mono_fat', 'cholesterol')
MEALS = {'Breakfast': 0, 'Lunch': 1, 'Dinner': 2, 'Snacks': 3}

FOOD_NAME = 'MyFitnessPal'
SERVING = 'meal total'
# MyFitnessPal exercise type -> NomLog category (Model.kt CARDIO, WEIGHTS).
CATEGORIES = {'Cardio': 0, 'Strength': 1}
EXERCISE_COLUMNS = ('Date', 'Exercise', 'Type', 'Exercise Calories', 'Exercise Minutes')


def _csv_files(path):
    """The .csv files of [path] (a .zip, a directory, or one .csv), as {file name: text}."""
    if zipfile.is_zipfile(path):
        with zipfile.ZipFile(path) as z:
            return {n.rsplit('/', 1)[-1]: z.read(n).decode('utf-8-sig') for n in z.namelist() if n.endswith('.csv')}
    names = [os.path.join(path, n) for n in os.listdir(path)] if os.path.isdir(path) else [path]
    out = {}
    for n in names:
        if n.endswith('.csv'):
            with open(n, encoding='utf-8-sig') as f:
                out[os.path.basename(n)] = f.read()
    return out


def _rows(files, prefix, columns):
    """The rows of the one file in [files] named [prefix]*, or None when there is none."""
    texts = [t for n, t in files.items() if n.startswith(prefix)]
    if not texts:
        return None
    if len(texts) > 1:
        raise ValueError(f'more than one {prefix} file')
    rows = csv.DictReader(io.StringIO(texts[0]))
    missing = set(columns) - set(rows.fieldnames or ())
    if missing:
        raise ValueError(f'{prefix} file has no column(s) {sorted(missing)}')
    return rows


def mfp_to_nomlog(path, before=None, meals=None):
    """Returns the NomLog export (a dict, to write with json.dump) of the nutrition and exercise in MyFitnessPal
    export [path]: the .zip, a directory it was unpacked to, or one of its .csv files.

    before: only days before this date ('YYYY-MM-DD'), e.g. the first day logged in NomLog, so that no day is
    counted twice.
    meals: MyFitnessPal meal name -> NomLog meal (0 Breakfast, 1 Lunch, 2 Dinner, 3 Snacks), for meals renamed or
    added in MyFitnessPal, on top of the four standard names. Raises ValueError naming any meal not mapped.
    """
    meals = {**MEALS, **(meals or {})}
    files = _csv_files(path)
    nutrition = _rows(files, 'Nutrition-Summary', ('Date', 'Meal', *COLUMNS))
    exercise = _rows(files, 'Exercise-Summary', EXERCISE_COLUMNS)
    if nutrition is None and exercise is None:
        raise ValueError(f'no Nutrition-Summary or Exercise-Summary .csv in {path}')

    # (date, meal) -> totals; a meal in several rows is summed.
    totals = {}
    unknown = set()
    for r in nutrition or ():
        if before is not None and r['Date'] >= before:
            continue
        if r['Meal'] not in meals:
            unknown.add(r['Meal'])
            continue
        t = totals.setdefault((r['Date'], meals[r['Meal']]), dict.fromkeys(COLUMNS.values(), 0.0))
        for col, key in COLUMNS.items():
            t[key] += float(r[col] or 0)
    if unknown:
        raise ValueError(f'meals with no NomLog meal: {sorted(unknown)}; map them with meals=')

    # The hidden custom food the entries are logged as; dedupe_key as Food.key makes it.
    food = {
        'id': 1, 'name': FOOD_NAME, 'brand': '', 'serving_desc': SERVING, 'serving_amount': None, 'serving_unit': 'g',
        'kcal': 0.0, 'carb': 0.0, 'fat': 0.0, 'protein': 0.0, 'sodium': 0.0, 'custom': 1, 'barcode': None, 'per100': 0,
        'last_used': 0, 'hidden': 1, 'dedupe_key': '\u0001'.join([FOOD_NAME, '', SERVING, '0', '0', '0', '0', '0']),
        'sat_fat': 0.0, 'trans_fat': 0.0, 'poly_fat': 0.0, 'mono_fat': 0.0, 'cholesterol': 0.0, 'more': '',
    }
    entries = []
    for (date, meal), t in sorted(totals.items()):
        if not any(t.values()):
            continue
        per = ';'.join(f'{k}={round(v, 3)!r}' for k, v in t.items() if k in CORE or v)
        entries.append({
            'id': len(entries) + 1, 'date': date, 'meal': meal, 'food_id': 1, 'servings': 1.0, 'in_units': 0, 'per': per,
        })

    # (date, name, kcal) -> exercise. Rows alike in these are summed: merge import would take them for one.
    exercises = {}
    unknown = set()
    for r in exercise or ():
        if before is not None and r['Date'] >= before:
            continue
        if r['Type'] not in CATEGORIES:
            unknown.add(r['Type'])
            continue
        kcal = float(r['Exercise Calories'] or 0)
        e = exercises.setdefault((r['Date'], r['Exercise'], kcal), {
            'date': r['Date'], 'category': CATEGORIES[r['Type']], 'name': r['Exercise'], 'minutes': 0.0, 'kcal': 0.0,
            'source': FOOD_NAME, 'steps': 0,
        })
        e['minutes'] += float(r['Exercise Minutes'] or 0)
        e['kcal'] += kcal
        e['steps'] += round(float(r.get('Steps') or 0))
    if unknown:
        raise ValueError(f'exercise types with no NomLog category: {sorted(unknown)}')
    exercise_rows = [{'id': i + 1, **e} for i, (_, e) in enumerate(sorted(exercises.items()))]

    tables = {'food': [food], 'entry': entries} if entries else {}
    if exercise_rows:
        tables['exercise'] = exercise_rows
    return {'format': 'nomlog', 'version': 4, 'tables': tables}


if __name__ == '__main__':
    args = sys.argv[1:]
    before = None
    if '--before' in args:
        i = args.index('--before')
        before = args[i + 1]
        del args[i:i + 2]
    if len(args) != 2:
        sys.exit(__doc__)
    out = mfp_to_nomlog(args[0], before)
    with open(args[1], 'w') as f:
        json.dump(out, f, indent=1)
    t = out['tables']
    print(f'{len(t.get("entry", ()))} meals and {len(t.get("exercise", ()))} exercises written to {args[1]}')
