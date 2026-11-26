#!/usr/bin/env python3
"""Derive schema variants from build.py's output and measure size, compressed size, query timings.

  python3 -I measure.py --base foods.sqlite --outdir DIR [--only NAME,...] > results.json

Needs `gzip` and `zstd` binaries on PATH for the compressed sizes.
"""
import argparse, json, os, random, shutil, sqlite3, subprocess, sys, time

REAL_COLS = """barcode TEXT, name TEXT NOT NULL, brand TEXT, serving_qty REAL, serving_unit TEXT,
  serving_text TEXT, kcal REAL, carb_g REAL, fat_g REAL, protein_g REAL, sodium_mg REAL,
  source INTEGER NOT NULL, source_id TEXT NOT NULL"""
REAL_SEL = """barcode, name, brand, serving_qty, serving_unit, serving_text, kcal, carb_g, fat_g,
  protein_g, sodium_mg, source, source_id"""

# integer-scaled: kcal, macros, serving in tenths; sodium in whole mg; barcode as INTEGER (GTIN-14
# is fixed width, re-pad with zeros on read); source_id INTEGER when all digits (BLOB = no affinity,
# so OFF codes with leading zeros stay TEXT); serving_unit 0=g 1=ml
INT_COLS = """barcode INTEGER, name TEXT NOT NULL, brand TEXT, serving_qty10 INTEGER, serving_unit INTEGER,
  serving_text TEXT, kcal10 INTEGER, carb10 INTEGER, fat10 INTEGER, protein10 INTEGER, sodium_mg INTEGER,
  source INTEGER NOT NULL, source_id BLOB NOT NULL"""
INT_SEL = """CAST(barcode AS INTEGER), name, brand, CAST(round(serving_qty*10) AS INTEGER),
  CASE serving_unit WHEN 'g' THEN 0 WHEN 'ml' THEN 1 END, serving_text,
  CAST(round(kcal*10) AS INTEGER), CAST(round(carb_g*10) AS INTEGER), CAST(round(fat_g*10) AS INTEGER),
  CAST(round(protein_g*10) AS INTEGER), CAST(round(sodium_mg) AS INTEGER), source,
  CASE WHEN source_id GLOB '[1-9]*' AND source_id NOT GLOB '*[^0-9]*' AND length(source_id) < 18
       THEN CAST(source_id AS INTEGER) ELSE source_id END"""

UNI = "tokenize='unicode61 remove_diacritics 2'"

# name -> (cols, select, without_rowid, fts spec or None)
#   fts spec: (mode, options)  mode in {'own','external','contentless'}
VARIANTS = {
    'real_nofts':              (REAL_COLS, REAL_SEL, False, None),
    'real_fts_own':            (REAL_COLS, REAL_SEL, False, ('own', UNI)),
    'real_fts_ext':            (REAL_COLS, REAL_SEL, False, ('external', UNI)),
    'real_fts_contentless':    (REAL_COLS, REAL_SEL, False, ('contentless', UNI)),
    'real_fts_ext_col':        (REAL_COLS, REAL_SEL, False, ('external', UNI + ", detail='column'")),
    'real_fts_ext_none':       (REAL_COLS, REAL_SEL, False, ('external', UNI + ", detail='none'")),
    'real_fts_ext_prefix23':   (REAL_COLS, REAL_SEL, False, ('external', UNI + ", prefix='2 3'")),
    'real_fts_ext_trigram':    (REAL_COLS, REAL_SEL, False, ('external', "tokenize='trigram'")),
    'real_wr_nofts':           (REAL_COLS, REAL_SEL, True, None),
    'int_nofts':               (INT_COLS, INT_SEL, False, None),
    'int_wr_nofts':            (INT_COLS, INT_SEL, True, None),
    'int_fts_ext':             (INT_COLS, INT_SEL, False, ('external', UNI)),
    'int_fts_ext_none':        (INT_COLS, INT_SEL, False, ('external', UNI + ", detail='none'")),
    'int_fts_ext_col':         (INT_COLS, INT_SEL, False, ('external', UNI + ", detail='column'")),
}


def build_variant(base, path, cols, sel, wr, fts):
    if os.path.exists(path):
        os.remove(path)
    db = sqlite3.connect(path)
    db.execute("ATTACH ? AS b", (base,))
    db.execute("CREATE TABLE sources AS SELECT * FROM b.sources")
    if wr:
        db.execute("CREATE TABLE foods(id INTEGER NOT NULL PRIMARY KEY, %s) WITHOUT ROWID" % cols)
    else:
        db.execute("CREATE TABLE foods(id INTEGER PRIMARY KEY, %s)" % cols)
    db.execute("INSERT INTO foods SELECT id, %s FROM b.foods ORDER BY id" % sel)
    db.execute("CREATE INDEX foods_barcode ON foods(barcode)")
    if fts:
        mode, opts = fts
        if mode == 'own':
            db.execute("CREATE VIRTUAL TABLE foods_fts USING fts5(name, brand, %s)" % opts)
            db.execute("INSERT INTO foods_fts(rowid, name, brand) SELECT id, name, brand FROM foods")
        elif mode == 'external':
            db.execute("CREATE VIRTUAL TABLE foods_fts USING fts5(name, brand, content='foods', "
                       "content_rowid='id', %s)" % opts)
            db.execute("INSERT INTO foods_fts(foods_fts) VALUES('rebuild')")
        else:
            db.execute("CREATE VIRTUAL TABLE foods_fts USING fts5(name, brand, content='', %s)" % opts)
            db.execute("INSERT INTO foods_fts(rowid, name, brand) SELECT id, name, brand FROM foods")
        db.execute("INSERT INTO foods_fts(foods_fts) VALUES('optimize')")
    db.commit()
    db.execute("DETACH b")
    pre = os.path.getsize(path)
    db.execute("VACUUM")
    db.close()
    return pre, os.path.getsize(path)


def compressed(path):
    out = {}
    for name, cmd in (('gzip9', ['gzip', '-9', '-c', path]), ('zstd19', ['zstd', '-19', '-T0', '-q', '-c', path])):
        if shutil.which(cmd[0]) is None:
            continue
        p = subprocess.run(cmd, stdout=subprocess.PIPE, check=True)
        out[name] = len(p.stdout)
    return out


def tm(db, sql, args, n):
    db.execute(sql, args).fetchall()  # warm
    t = time.perf_counter()
    for _ in range(n):
        r = db.execute(sql, args).fetchall()
    return round((time.perf_counter() - t) / n * 1000, 3), len(r)


def timings(path, fts):
    db = sqlite3.connect('file:%s?mode=ro' % path, uri=True)
    res = {}
    bcs = [r[0] for r in db.execute("SELECT barcode FROM foods WHERE barcode IS NOT NULL ORDER BY random() LIMIT 2000")]
    t = time.perf_counter()
    for b in bcs:
        db.execute("SELECT * FROM foods WHERE barcode = ?", (b,)).fetchall()
    res['barcode_lookup_ms_avg_2000'] = round((time.perf_counter() - t) / len(bcs) * 1000, 4)
    if fts:
        for q in ('cheer*', 'chobani yog*', 'coca cola', 'banana*', 'peanut butter'):
            if 'trigram' in fts[1]:
                continue
            sql = ("SELECT f.id, f.name, f.brand FROM foods_fts JOIN foods f ON f.id = foods_fts.rowid "
                   "WHERE foods_fts MATCH ? ORDER BY rank LIMIT 20")
            res['fts_ms[%s]' % q] = tm(db, sql, (q,), 20)
            res['fts_count[%s]' % q] = db.execute("SELECT count(*) FROM foods_fts WHERE foods_fts MATCH ?", (q,)).fetchone()[0]
        if 'trigram' in fts[1]:
            for q in ('cheer', 'chobani', 'yogurt'):
                sql = ("SELECT f.id, f.name, f.brand FROM foods_fts JOIN foods f ON f.id = foods_fts.rowid "
                       "WHERE foods_fts MATCH ? ORDER BY rank LIMIT 20")
                res['fts_ms[%s]' % q] = tm(db, sql, (q,), 20)
    db.close()
    return res


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--base', required=True)
    ap.add_argument('--outdir', required=True)
    ap.add_argument('--only')
    a = ap.parse_args()
    os.makedirs(a.outdir, exist_ok=True)
    names = a.only.split(',') if a.only else list(VARIANTS)
    results = {'base_file_bytes': os.path.getsize(a.base)}
    for n in names:
        cols, sel, wr, fts = VARIANTS[n]
        p = os.path.join(a.outdir, n + '.sqlite')
        t = time.time()
        pre, post = build_variant(a.base, p, cols, sel, wr, fts)
        r = {'bytes_before_vacuum': pre, 'bytes_after_vacuum': post}
        r.update(compressed(p))
        r.update(timings(p, fts))
        r['build_s'] = round(time.time() - t, 1)
        results[n] = r
        print(n, json.dumps(r), file=sys.stderr, flush=True)
    json.dump(results, sys.stdout, indent=1)


if __name__ == '__main__':
    main()
