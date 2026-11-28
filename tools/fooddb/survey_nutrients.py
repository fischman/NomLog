#!/usr/bin/env python3
"""Collects every nutrient value the sources give for the foods a build keeps, to see what tracking them would cost.

  python3 -I build.py ... --out out/foods-raw.sqlite --prune          # the kept foods, with source ids
  python3 -I survey_nutrients.py out/foods-raw.sqlite data/off/en.openfoodfacts.org.products.csv.gz data/usda out/nutrients.sqlite

Writes table n(src, sid, key, val): key is the Open Food Facts column name without "_100g", or the USDA nutrient id.
"""
import csv, gzip, sqlite3, sys, zipfile
sys.path.insert(0, __import__("os").path.dirname(__import__("os").path.abspath(__file__)))  # -I drops the script directory
import build

raw, off_path, usda_dir, out = sys.argv[1:5]
kept = {s: set() for s in build.SRC}
for src, sid in sqlite3.connect(raw).execute('SELECT source, source_id FROM foods'):
    kept[src].add(sid)
db = sqlite3.connect(out)
db.executescript('DROP TABLE IF EXISTS n; CREATE TABLE n(src INTEGER, sid TEXT, key TEXT, val REAL);')

with gzip.open(off_path, 'rt', encoding='utf-8', errors='replace', newline='\n') as f:
    hdr = f.readline().rstrip('\n').split('\t')
    cols = [(i, h[:-5]) for i, h in enumerate(hdr) if h.endswith('_100g')]
    code = hdr.index('code')
    seen = set()
    batch = []
    for line in f:
        if 'en:united-states' not in line:
            continue
        rec = line.rstrip('\n').split('\t')
        if len(rec) != len(hdr) or rec[code] not in kept[1] or rec[code] in seen:
            continue
        seen.add(rec[code])
        for i, k in cols:
            v = build.fnum(rec[i])
            if v is not None:
                batch.append((1, rec[code], k, v))
        if len(batch) > 200000:
            db.executemany('INSERT INTO n VALUES(?,?,?,?)', batch); batch = []
    db.executemany('INSERT INTO n VALUES(?,?,?,?)', batch)
    build.log('off', len(seen))

for prefix, src, by_nbr in (('branded_food', 2, False), ('foundation_food', 3, False), ('sr_legacy_food', 4, False), ('survey_food', 5, True)):
    z = zipfile.ZipFile(build.find_zip(usda_dir, 'FoodData_Central_%s_csv_' % prefix))
    remap = None
    if by_nbr:
        remap = {}
        for r in build.zcsv(z, 'nutrient.csv'):
            v = build.fnum(r['nutrient_nbr'])
            if v is not None and v == int(v):
                remap[int(v)] = int(r['id'])
    batch = []
    for r in build.zcsv(z, 'food_nutrient.csv'):
        if r['fdc_id'] not in kept[src]:
            continue
        v = build.fnum(r['amount'])
        if v is None:
            continue
        nid = int(r['nutrient_id'])
        if remap is not None:
            nid = remap.get(nid, -nid)
        batch.append((src, r['fdc_id'], str(nid), v))
        if len(batch) > 200000:
            db.executemany('INSERT INTO n VALUES(?,?,?,?)', batch); batch = []
    db.executemany('INSERT INTO n VALUES(?,?,?,?)', batch)
    build.log(prefix)
db.commit()
