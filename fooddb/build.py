#!/usr/bin/env python3
"""Builds the app's food database from Open Food Facts (US and Canada) + USDA FoodData Central.

Stdlib only, Python 3.14 or later (for compression.zstd). Run with -I (inputs are untrusted downloads):

  uv run --python 3.14 --no-project python -I build.py

Reads data/off/en.openfoodfacts.org.products.csv.gz and the USDA zips in data/usda (names matched by prefix,
latest wins): FoodData_Central_branded_food_csv_*.zip, FoodData_Central_foundation_food_csv_*.zip,
FoodData_Central_sr_legacy_food_csv_*.zip, FoodData_Central_survey_food_csv_*.zip.
Writes out/foods.sqlite, the same database packed for the app as out/apk/foods.zdb (the app build puts out/apk into
the APK's assets; see write_zdb), and out/stats.json.

Nutrients are stored per 100 g (or per 100 ml for liquids, as labelled) because all
four sources publish them on that basis; per-serving = value * serving_qty / 100.

What goes in:
- OFF: rows whose countries_tags contains en:united-states, and rows whose barcode has a US or Canada GS1 prefix
  (000-019, 030-039, 060-139, 754-755: the first 3 of 13 digits) or is a store's own (in-store ranges: a UPC-A
  starting with 2, an EAN-13 starting with 20-29), from any country: the app finds a weighed item's food by any
  package's label (see wanted_code).
- USDA Branded: market_country United States or US; per GTIN the record with the latest publication_date (then
  available_date, fdc_id). Branded wins over OFF for a GTIN both have.
- USDA Foundation / SR Legacy / FNDDS: generic foods, no barcode; the first food_portion row (by seq_num) with a
  gram weight becomes the serving. Their values are per 100 g.
- The unit of the per-100 basis of a row without a serving: g for the generic USDA foods; USDA Branded's
  serving_size_unit ("converted to a 100-unit basis, either gram (g) or milliliter (ml), depending on which was
  received from the data provider", Branded Foods documentation); a cleared 100 g/ml serving's unit (below);
  for OFF, whose CSV export does not say (its _100g columns are "for 100 g or 100 ml of product"), the unit its
  package size (quantity) and serving text name, if only metric weight or only volume (see basis_of), and ml only
  for a food tagged en:beverages; otherwise not known.
- The unit of an OFF serving_quantity: that of the amount in the serving text it equals (serving_basis).
- Rows with no name (no ASCII letter), no energy, energy outside 0-1000 kcal/100 g, 0 kcal, or a serving of
  SERVING_MAX (10 kg or 10 l) or more are dropped. Energy fallback: kcal, then Atwater specific/general (USDA
  Foundation), then kJ / 4.184.
- Nutrient values a food cannot hold are dropped (not given): more than 100 g of one nutrient per 100 g, more sodium
  than pure salt has (NA_MAX), and so on (see UNIT_MAX).
- Search order: foods with a serving other than 100 g/ml first, then shorter name + brand; among foods of the same name, those giving
  every nutrient, then those giving the main ones (MAIN), then those giving more (see RANK).
- A serving of exactly 100 g/ml with no household text is cleared (the per-100 basis, not a serving); its unit is
  kept, as the unit of the per-100 basis.
- Rows equal in name, brand, rounded kcal and serving collapse into one (preferring USDA Branded, then rows with a
  serving); every barcode of a collapsed row still resolves through the barcodes table.
- Barcodes are normalised to GTIN-14 (digits only, zero-padded). Codes with > 14 digits, or < 7 significant digits
  count as no barcode, except that a code of 8 or more digits with a good check digit is kept however many of
  them are leading zeros (Trader Joe's EAN-8s such as 00958127). Other bad check digits are counted but kept.
  UPC-E is not expanded (the app expands UPC-E scans).

How: OFF, USDA Branded and the generic USDA foods load in processes of their own at once, each streaming its rows,
finished as far as a row can be on its own, into a staging SQLite file in out/ (deleted at the end); merging,
deduplicating, ranking and writing the app database are SQL over those files. Memory use does not grow with the
rows held: peak 0.7 GB per process for this build, 0.9 GB with no country filter (3.5 million rows).
"""
import argparse, array, collections, concurrent.futures, csv, glob, gzip, io, json, multiprocessing, os, queue, re, sqlite3, sys
import struct, threading, time, traceback, zipfile

csv.field_size_limit(1 << 30)

HERE = os.path.dirname(os.path.abspath(__file__))
# The sources, as numbers in rows (for preferring one over another) and as names in stats.json.
SRC = {1: 'off', 2: 'usda_branded', 3: 'usda_foundation', 4: 'usda_sr_legacy', 5: 'usda_fndds'}
# USDA FoodData Central nutrient ids: the id column of nutrient.csv in each USDA zip (which also has the names, e.g.
# 1008 "Energy" in KCAL), as food_nutrient.csv refers to them. Each zip's "Download API Field Descriptions.xlsx"
# describes the files.
N_KCAL, N_KCAL_SPEC, N_KCAL_GEN, N_KJ = 1008, 2048, 2047, 1062
N_PROT, N_FAT, N_CARB, N_NA = 1003, 1004, 1005, 1093
N_SAT, N_TRANS, N_MONO, N_POLY, N_CHOL = 1258, 1257, 1292, 1293, 1253
N_MONO_NLEA, N_POLY_NLEA = 1327, 1328  # what some Foundation foods carry instead of 1292/1293

# Every nutrient the app database carries, in the order of their ids there (most often given first, which keeps the
# packed form small; see pack()). Per nutrient: key (the app matches on it), display name, unit, scale (the stored
# integer is value * scale), the Open Food Facts column (without "_100g") and the factor from its grams to the
# unit, and the USDA nutrient ids with their factors to the unit, the preferred one first. The first ten are also
# row fields (kcal, carb, ...), filled by the loaders; the rest are collected into a row's 'more'.
NUTRIENTS = [
    ('kcal', 'Calories', 'kcal', 10, None, 1, []),
    ('protein', 'Protein', 'g', 10, None, 1, []),
    ('carb', 'Carbohydrate', 'g', 10, None, 1, []),
    ('fat', 'Fat', 'g', 10, None, 1, []),
    ('sodium', 'Sodium', 'mg', 1, None, 1, []),
    ('sugars', 'Sugars', 'g', 10, 'sugars', 1, [(2000, 1), (1063, 1)]),
    ('sat_fat', 'Saturated fat', 'g', 10, None, 1, []),
    ('fiber', 'Fiber', 'g', 10, 'fiber', 1, [(1079, 1)]),
    ('cholesterol', 'Cholesterol', 'mg', 1, None, 1, []),
    ('iron', 'Iron', 'mg', 100, 'iron', 1e3, [(1089, 1)]),
    ('calcium', 'Calcium', 'mg', 1, 'calcium', 1e3, [(1087, 1)]),
    ('trans_fat', 'Trans fat', 'g', 10, None, 1, []),
    ('potassium', 'Potassium', 'mg', 1, 'potassium', 1e3, [(1092, 1)]),
    ('added_sugars', 'Added sugars', 'g', 10, 'added-sugars', 1, [(1235, 1)]),
    ('vitamin_d', 'Vitamin D', 'µg', 100, 'vitamin-d', 1e6, [(1114, 1), (1110, 0.025)]),  # 1 IU = 0.025 µg
    ('vitamin_c', 'Vitamin C', 'mg', 10, 'vitamin-c', 1e3, [(1162, 1)]),
    ('mono_fat', 'Monounsaturated fat', 'g', 10, None, 1, []),
    ('poly_fat', 'Polyunsaturated fat', 'g', 10, None, 1, []),
    # USDA Branded mostly gives vitamin A in IU, which has no fixed conversion to µg RAE; those are left out.
    ('vitamin_a', 'Vitamin A', 'µg', 1, 'vitamin-a', 1e6, [(1106, 1)]),
    ('thiamin', 'Thiamin (B1)', 'mg', 100, 'vitamin-b1', 1e3, [(1165, 1)]),
    ('riboflavin', 'Riboflavin (B2)', 'mg', 100, 'vitamin-b2', 1e3, [(1166, 1)]),
    ('magnesium', 'Magnesium', 'mg', 1, 'magnesium', 1e3, [(1090, 1)]),
    ('phosphorus', 'Phosphorus', 'mg', 1, 'phosphorus', 1e3, [(1091, 1)]),
    ('zinc', 'Zinc', 'mg', 100, 'zinc', 1e3, [(1095, 1)]),
    ('niacin', 'Niacin (B3)', 'mg', 100, 'vitamin-pp', 1e3, [(1167, 1)]),
    ('vitamin_b6', 'Vitamin B6', 'mg', 100, 'vitamin-b6', 1e3, [(1175, 1)]),
    ('folate', 'Folate', 'µg', 1, 'vitamin-b9', 1e6, [(1177, 1)]),
    ('vitamin_b12', 'Vitamin B12', 'µg', 100, 'vitamin-b12', 1e6, [(1178, 1)]),
    ('copper', 'Copper', 'mg', 1000, 'copper', 1e3, [(1098, 1)]),
    ('selenium', 'Selenium', 'µg', 10, 'selenium', 1e6, [(1103, 1)]),
    ('vitamin_e', 'Vitamin E', 'mg', 100, 'vitamin-e', 1e3, [(1109, 1), (2068, 1)]),
    ('manganese', 'Manganese', 'mg', 1000, 'manganese', 1e3, [(1101, 1)]),
    ('choline', 'Choline', 'mg', 10, 'choline', 1e3, [(1180, 1)]),
    ('vitamin_k', 'Vitamin K', 'µg', 10, 'vitamin-k', 1e6, [(1185, 1)]),
    ('caffeine', 'Caffeine', 'mg', 1, 'caffeine', 1e3, [(1057, 1)]),
    ('starch', 'Starch', 'g', 10, 'starch', 1, [(1009, 1)]),
    ('pantothenic_acid', 'Pantothenic acid', 'mg', 100, 'pantothenic-acid', 1e3, [(1170, 1)]),
    ('water', 'Water', 'g', 10, 'water', 1, [(1051, 1)]),
    ('sugar_alcohols', 'Sugar alcohols', 'g', 10, 'polyols', 1, [(1086, 1)]),
    ('iodine', 'Iodine', 'µg', 1, 'iodine', 1e6, [(1100, 1)]),
    ('soluble_fiber', 'Soluble fiber', 'g', 10, 'soluble-fiber', 1, [(1082, 1)]),
    ('insoluble_fiber', 'Insoluble fiber', 'g', 10, 'insoluble-fiber', 1, [(1084, 1)]),
    ('biotin', 'Biotin', 'µg', 10, 'biotin', 1e6, [(1176, 1)]),
]
# Row fields of the first ten, by key.
FIELD = {'kcal': 'kcal', 'protein': 'protein', 'carb': 'carb', 'fat': 'fat', 'sodium': 'sodium_mg', 'sat_fat': 'sat',
         'trans_fat': 'trans', 'mono_fat': 'mono', 'poly_fat': 'poly', 'cholesterol': 'chol_mg'}
MORE = [n for n in NUTRIENTS if n[0] not in FIELD]
# 100 g of food cannot hold more than 100 g (= 100,000 mg = 100,000,000 µg) of one nutrient, so a value above this
# per 100 g is an error in the source, and is dropped. 100 ml of a liquid can hold more: honey is 82% sugars at
# 1.43 g/ml (339 g a cup; both from USDA SR Legacy), so 118 g of sugars per 100 ml. For a food whose serving is in ml, a
# nutrient measured in g may go up to ML_MAX g per 100 ml. Above that the build of 2026-11-30 found errors such as
# kombucha with 133 g of sugars, coconut water with 140 g of water and olive oil with 143 g of monounsaturated fat.
# A food with no serving gets the limits of its per-100 unit (serving_unit), and the per-100 g ones if that is unknown.
UNIT_MAX = {'g': 100, 'mg': 100000, 'µg': 100000000}
ML_MAX = 120
WANT = {N_KCAL, N_KCAL_SPEC, N_KCAL_GEN, N_KJ, N_PROT, N_FAT, N_CARB, N_NA,
        N_SAT, N_TRANS, N_MONO, N_POLY, N_CHOL, N_MONO_NLEA, N_POLY_NLEA} | {i for n in MORE for i, _ in n[6]}
KCAL_MAX = 1000.0  # per 100 g; pure fat is ~900
# Sodium per 100 g (or ml) cannot exceed pure salt's: 22.990 / 58.443 g of NaCl is sodium, 39,337 mg per 100 g.
# Values above it are errors in the source, often mg entered as g (raw chicken breast at 45,000 mg instead of
# about 50), and are dropped.
NA_MAX = 39337

WANT_INT = {str(i): i for i in WANT}  # food_nutrient.csv nutrient_id values, compared before parsing
WANT_STR = set(WANT_INT)
INF = (float('inf'), float('-inf'))

stats = collections.OrderedDict()


def log(*a):
    print(time.strftime('%H:%M:%S'), *a, file=sys.stderr, flush=True)


def fnum(s):
    """s as a finite float, or None (for None, '', blanks, text, NaN, infinity)."""
    try:
        v = float(s)  # ignores leading and trailing whitespace
    except (TypeError, ValueError):
        return None
    if v != v or v in INF:
        return None
    return v


def clean_text(s):
    if not s:
        return None
    s = re.sub(r'\s+', ' ', s).strip()
    return s or None


def gtin_check_ok(d):
    """GS1 mod-10 check digit on a digit string of length 8..14."""
    tot = 3 * sum(map(int, d[-2::-2])) + sum(map(int, d[-3::-2]))
    return (10 - tot % 10) % 10 == int(d[-1])


def norm_barcode(raw, st):
    """Return GTIN-14 (14-digit, zero-padded) or None. Counts reasons in st."""
    if raw is None:
        return None
    s = raw.strip()
    if not s:
        st['barcode_empty'] += 1
        return None
    if not s.isdigit():
        st['barcode_nondigit'] += 1
        return None
    t = s.lstrip('0')
    if len(t) > 14:
        st['barcode_too_long'] += 1
        return None
    g = t.rjust(14, '0')
    if len(t) < 7:  # <8 digits even counting a leading zero: internal / store codes, unless a checked EAN-8 or longer
        if len(s) < 8 or not gtin_check_ok(g):
            st['barcode_too_short'] += 1
            return None
        st['barcode_short_kept'] += 1
    if not gtin_check_ok(g):
        st['barcode_bad_checkdigit'] += 1  # kept anyway; counted for data-quality report
    return g


def usable(name, kcal, st):
    if not name or not re.search(r'[A-Za-z]', name):
        st['drop_no_name'] += 1
        return False
    if kcal is None:
        st['drop_no_kcal'] += 1
        return False
    if kcal < 0 or kcal > KCAL_MAX:
        st['drop_kcal_out_of_range'] += 1
        return False
    return True


# Nutrient values the limits drop, by basis, and the ml-basis values above 100 g that ML_MAX keeps.
out_of_range = collections.Counter()


def in_range(v, hi, basis, ml_hi=None):
    """v if 0 <= v <= hi, or <= ml_hi when given and the basis is ml; else None."""
    if v is None:
        return None
    lim = ml_hi if ml_hi is not None and basis == 'ml' else hi
    if 0 <= v <= lim:
        if v > hi:
            out_of_range['ml_kept_above_100g'] += 1
        return v
    out_of_range['drop_' + basis] += 1
    return None


# A row: one food from one source, as a dict.
def row(src, sid, barcode, name, brand, sq, su, stext, kcal, carb, fat, prot, na_mg, date,
        sat=None, trans=None, poly=None, mono=None, chol_mg=None, more=None, package=None):
    # package: the source's package size, as text (see package_size).
    # Fat kinds in g and cholesterol in mg, per 100 g/ml; values that cannot be right are dropped.
    basis = 'ml' if su == 'ml' else 'g'
    fat_kind = lambda v: in_range(v, 100, basis, ML_MAX)
    return dict(source=src, source_id=str(sid), barcode=barcode, name=name, brand=brand,
                serving_qty=sq, serving_unit=su, serving_text=stext, kcal=kcal, carb=carb,
                fat=fat, protein=prot, sodium_mg=sodium(na_mg, basis), date=date,
                sat=fat_kind(sat), trans=fat_kind(trans), poly=fat_kind(poly), mono=fat_kind(mono),
                chol_mg=in_range(chol_mg, 5000, basis), more=more_array(more or {}, basis), package=package)


def sodium(v, basis):
    if v is not None and v > NA_MAX:
        out_of_range['drop_sodium_above_salt'] += 1
        return None
    return in_range(v, UNIT_MAX['mg'], basis)


MORE_INDEX = {n[0]: i for i, n in enumerate(MORE)}
MORE_MAX = [UNIT_MAX[n[2]] for n in MORE]
MORE_ML_MAX = [ML_MAX if n[2] == 'g' else None for n in MORE]
NAN = float('nan')
NO_MORE = array.array('d', [NAN]) * len(MORE)


def more_array(more, basis):
    """The other nutrients (MORE) a source gives, from {key: value in the nutrient's unit}: one double per
    nutrient of MORE, NaN where not given. basis is 'ml' for a food whose serving is in ml, else 'g'."""
    a = array.array('d', NO_MORE)
    for k, v in more.items():
        i = MORE_INDEX[k]
        v = in_range(v, MORE_MAX[i], basis, MORE_ML_MAX[i])
        if v is not None:
            a[i] = v
    return a


def usda_fats(n):
    more = {}
    for key, _, _, _, _, _, ids in MORE:
        for nid, factor in ids:
            if nid in n:
                more[key] = n[nid] * factor
                break
    return dict(sat=n.get(N_SAT), trans=n.get(N_TRANS), poly=n.get(N_POLY, n.get(N_POLY_NLEA)),
                mono=n.get(N_MONO, n.get(N_MONO_NLEA)), chol_mg=n.get(N_CHOL), more=more)


def varint(v):
    assert v >= 0
    if v < 0x80:
        return bytes((v,))
    out = bytearray()
    while True:
        b = v & 0x7f
        v >>= 7
        out.append(b | (0x80 if v else 0))
        if not v:
            return bytes(out)


# Per nutrient of NUTRIENTS: its row field (None for one of MORE), its index in MORE, its scale.
PACK = [(FIELD.get(n[0]), MORE_INDEX.get(n[0]), n[3]) for n in NUTRIENTS]


MAIN = ('kcal', 'protein', 'carb', 'fat', 'sodium')
MAIN_INDEXES = [i for i, n in enumerate(NUTRIENTS) if n[0] in MAIN]


def given(r):
    """Per nutrient of NUTRIENTS, whether row r gives it (as pack() stores it)."""
    out = []
    for field, mi, _ in PACK:
        v = r[field] if field else r['more'][mi]
        out.append(not (v is None or v != v or v < 0))
    return out


def completeness(r):
    """(tier, count) of row r's nutrients: tier 0 gives every nutrient of NUTRIENTS, 1 every one of MAIN, 2
    otherwise; count is how many it gives."""
    g = given(r)
    return (0 if all(g) else 1 if all(g[i] for i in MAIN_INDEXES) else 2), sum(g)


def pack(r):
    """A food's nutrients as the app database stores them: a varint whose bit i says nutrient i (its index in
    NUTRIENTS) is given, then for each given one, in that order, a varint of round(value * scale)."""
    mask = 0
    values = bytearray()
    more = r['more']
    for i, (field, mi, scale) in enumerate(PACK):
        v = r[field] if field else more[mi]
        if v is None or v != v or v < 0:  # not given, or a negative amount, which cannot be right
            continue
        mask |= 1 << i
        values += varint(int(round(v * scale)))
    return varint(mask) + bytes(values)


# ---------------------------------------------------------------- staging
# Each loader writes its rows to a SQLite file of its own (out/stage-*.sqlite), finished as far as one row can be
# on its own (the app's columns, the keys for deduplicating and ranking, the data-quality checks), so that the
# rest of the build is SQL. ord is the row's position in what the loader produced. Columns have no types, so values
# keep their Python types.
STAGED = ('source', 'source_id', 'barcode', 'date', 'kcal',
          'sq_raw',  # serving_qty before a 100 g/ml "serving" is cleared
          'name', 'brand', 'lname', 'lbrand', 'rkcal', 'nlen',  # lower-case name and brand, round(kcal), len(name + brand)
          'sq', 'su',  # serving_qty and serving_unit
          'app_sq', 'app_su', 'app_st', 'nutrients', 'label',  # the app's foods columns and kcal_label
          'ntier', 'ngiven',  # how complete the nutrients are (see completeness), for ranking
          'dq',  # bit i set: the row counts towards data-quality counter DQ[i]
          'app_pkg')  # the app's foods.package_qty
STAGE_COLS = 'ord INTEGER PRIMARY KEY, ' + ', '.join(STAGED)
# Data-quality counters in stats.json, counted on the merged rows (serving_100_cleared too, reported on its own).
DQ = (['no_serving_qty', 'kcal_zero', 'missing_some_macro', 'macro_outside_0_100', 'atwater_mismatch_gt50pct',
       'sodium_gt_10g_per100'] + ['has_' + k for k in ('sat', 'trans', 'poly', 'mono', 'chol_mg')]
      + ['has_' + n[0] for n in MORE] + ['sat_gt_fat', 'name_all_caps', 'name_lt4_chars', 'serving_100_cleared'])
DQ_BIT = {k: 1 << i for i, k in enumerate(DQ)}
assert len(DQ) < 63
SERVING_100 = re.compile(r'(?i)\s*(100(\.0+)?\s*(g|gr|grm|gram|grams|ml|mlt)?\.?)?\s*')
SERVING_REPEATS_QTY = re.compile(r'(?i)\s*(\d+(\.\d+)?)\s*(g|gr|grm|gram|grams|ml|mlt)\.?\s*')
SERVING_MAX = 10000  # g or ml; rows with a serving this big or bigger are dropped (OFF has servings such as 5e31 g)


def tenths(v):
    return None if v is None else int(round(v * 10))


def finish(r):
    """The STAGED values of row r."""
    b = DQ_BIT
    dq = 0
    sq, su, stext, kcal, name, brand = (r[k] for k in (
        'serving_qty', 'serving_unit', 'serving_text', 'kcal', 'name', 'brand'))
    if sq is None:
        dq |= b['no_serving_qty']
    if kcal == 0:
        dq |= b['kcal_zero']
    c, f, p = r['carb'], r['fat'], r['protein']
    if None in (c, f, p):
        dq |= b['missing_some_macro']
    else:
        if c > 100 or f > 100 or p > 100 or c < 0 or f < 0 or p < 0:
            dq |= b['macro_outside_0_100']
        est = 4 * c + 9 * f + 4 * p
        if kcal > 50 and abs(est - kcal) / kcal > 0.5:
            dq |= b['atwater_mismatch_gt50pct']
    if r['sodium_mg'] is not None and r['sodium_mg'] > 10000:
        dq |= b['sodium_gt_10g_per100']
    for k in ('sat', 'trans', 'poly', 'mono', 'chol_mg'):
        if r[k] is not None:
            dq |= b['has_' + k]
    for i, v in enumerate(r['more']):
        if v == v:
            dq |= 1 << (11 + i)
    if r['sat'] is not None and f is not None and r['sat'] > f + 0.5:
        dq |= b['sat_gt_fat']
    if name and name.isupper():
        dq |= b['name_all_caps']
    if name and len(name) < 4:
        dq |= b['name_lt4_chars']
    sq_raw = sq
    # a "serving" that is just 100 g/ml is the per-100 basis, not a serving; its unit says which basis
    if sq == 100 and SERVING_100.fullmatch(stext or ''):
        sq = stext = None
        dq |= b['serving_100_cleared']
    app_st = stext
    if stext and sq is not None:
        m = SERVING_REPEATS_QTY.fullmatch(stext)
        if m and abs(float(m.group(1)) - sq) < 0.05:
            app_st = None
    # kcal_label: kcal per serving, or per 100 g/ml without one, rounded as the app shows it.
    app_sq = tenths(sq)
    label = (tenths(kcal) * (1000 if sq is None else app_sq) + 5000) // 10000
    if sq is not None and sq >= SERVING_MAX:  # dropped; may not fit in an SQLite integer
        app_sq = label = None
    pkg = package_size(r.get('package'), su) if su else None
    app_pkg = tenths(pkg) if pkg is not None and 0 < pkg < PACKAGE_MAX else None
    return (r['source'], r['source_id'], r['barcode'], r['date'], kcal, sq_raw,
            name, brand, name.lower(), (brand or '').lower(), round(kcal), len(name) + len(brand or ''),
            sq, su, app_sq, None if su is None else int(su == 'ml'), app_st, pack(r), label, *completeness(r), dq,
            app_pkg)


assert DQ.index('has_' + MORE[0][0]) == 11


def run_job(results, name, fn, *args):
    """Runs fn(*args) (in a process of its own) and puts (name, result, None) on queue results, or (name, None,
    the traceback) if it fails."""
    try:
        results.put((name, fn(*args), None))
    except BaseException:
        results.put((name, None, traceback.format_exc()))


def stage_open(path):
    if os.path.exists(path):
        os.remove(path)
    db = sqlite3.connect(path)
    db.execute('PRAGMA journal_mode=OFF')
    db.execute('PRAGMA synchronous=OFF')
    db.execute('PRAGMA cache_size=-262144')  # 256 MB
    return db


class Stager:
    """Appends rows to a staging table in batches."""

    def __init__(self, db, table, cols=STAGE_COLS):
        self.db, self.buf, self.n = db, [], 0
        db.execute('CREATE TABLE %s(%s)' % (table, cols))
        self.sql = 'INSERT INTO %s VALUES(%s)' % (table, ','.join('?' * len(cols.split(','))))

    def add(self, t):
        self.buf.append(t)
        if len(self.buf) >= 20000:
            self.flush()

    def add_row(self, r, ord=None):
        self.n += 1
        self.add((self.n if ord is None else ord,) + finish(r))

    def flush(self):
        self.db.executemany(self.sql, self.buf)
        self.buf = []


# ---------------------------------------------------------------- Open Food Facts
def gz_lines(path):
    """The lines of a gzip file, as bytes without the newline. A second thread decompresses (zlib releases the
    GIL while it works)."""
    q = queue.Queue(8)

    def pump():
        try:
            with gzip.open(path, 'rb') as f:
                while True:
                    b = f.read(1 << 22)
                    q.put(b)
                    if not b:
                        return
        except BaseException as e:
            q.put(e)
    threading.Thread(target=pump, daemon=True).start()
    rest = b''
    while True:
        b = q.get()
        if isinstance(b, BaseException):
            raise b
        if not b:
            break
        lines = (rest + b).split(b'\n')
        rest = lines.pop()
        yield from lines
    if rest:
        yield rest


# GS1 prefixes (the first 3 digits of a GTIN-13) assigned to the US and Canada.
US_CA_GS1 = frozenset('%03d' % i for i in (*range(0, 20), *range(30, 40), *range(60, 140), 754, 755))
# GS1's in-store ranges, as the first 3 of 13 digits: UPC-A 2xxxxxxxxxxx (020-029) and EAN-13 20-29 (200-299).
IN_STORE_GS1 = frozenset('%03d' % i for i in (*range(20, 30), *range(200, 300)))


def code_prefix(code):
    """The first 3 of the 13 digits of code, if it is a barcode of 7-13 significant digits; else None."""
    t = code.strip().lstrip('0')
    return t.rjust(13, '0')[:3] if t.isdigit() and 7 <= len(t) <= 13 else None


def us_ca_code(code):
    """True if code is a barcode whose GS1 prefix is a US or Canada one."""
    return code_prefix(code) in US_CA_GS1


def wanted_code(code):
    """True if code is a barcode whose GS1 prefix is a US or Canada one, or an in-store one."""
    p = code_prefix(code)
    return p in US_CA_GS1 or p in IN_STORE_GS1


def read_off(path, queues):
    """Sends the OFF header line, then the lines with en:united-states or a wanted_code barcode (the first field, code)
    as [(line number, line)] in batches, to the queues in turn, then None to each. Returns the number of lines."""
    lines = gz_lines(path)
    hdr = next(lines)
    assert hdr.startswith(b'code\t'), hdr[:100]
    for q in queues:
        q.put(hdr)
    batch, n_batch, n_lines = [], 0, 0
    for n_lines, line in enumerate(lines, 1):
        if b'en:united-states' in line or wanted_code(line[:line.find(b'\t')].decode('ascii', 'replace')):
            batch.append((n_lines, line))
            if len(batch) == 2000:
                queues[n_batch % len(queues)].put(batch)
                batch, n_batch = [], n_batch + 1
    queues[n_batch % len(queues)].put(batch)
    for q in queues:
        q.put(None)
    return n_lines


BASIS_ML = re.compile(r'\d\s*(ml|cl|dl|l|lt|ltr|litres?|liters?|fl\.?\s*oz|fluid\s+ounces?)\b', re.I)
BASIS_G = re.compile(r'\d\s*(g|gr|grams?|kg|mg|lbs?|pounds?)\b', re.I)


def basis_of(text):
    """'g' or 'ml' when text names amounts in metric weight (or pounds) only, or in volume (ml, l, fl oz) only; else
    None, also when it names both."""
    v, w = bool(BASIS_ML.search(text)), bool(BASIS_G.search(text))
    return 'ml' if v and not w else 'g' if w and not v else None


# An amount in a serving text, and its size in ml or g. A plain oz is weight, as OFF takes it.
AMOUNT = re.compile(r'(\d+(?:[.,]\d+)?)\s*(ml|cl|dl|l|lt|ltr|litres?|liters?|fl\.?\s*oz|fluid\s+ounces?'
                    r'|g|gr|grams?|kg|mg|oz|ounces?|lbs?|pounds?)\b', re.I)
AMOUNT_UNIT = {'ml': ('ml', 1), 'cl': ('ml', 10), 'dl': ('ml', 100), 'l': ('ml', 1000), 'fl oz': ('ml', 29.5735),
               'g': ('g', 1), 'kg': ('g', 1000), 'mg': ('g', 0.001), 'oz': ('g', 28.3495), 'lb': ('g', 453.592)}


def amount_unit(u):
    u = re.sub(r'[.\s]+', ' ', u.lower()).strip()
    if u.startswith('fl') or u.startswith('fluid'):
        return AMOUNT_UNIT['fl oz']
    if u in ('lt', 'ltr') or u.startswith('lit'):
        return AMOUNT_UNIT['l']
    if u in ('gr',) or u.startswith('gram'):
        return AMOUNT_UNIT['g']
    if u.startswith('ounce'):
        return AMOUNT_UNIT['oz']
    if u.startswith('lb') or u.startswith('pound'):
        return AMOUNT_UNIT['lb']
    return AMOUNT_UNIT[u]


def serving_basis(stext, sq):
    """'g' or 'ml': the unit of OFF's serving_quantity sq, which OFF parses from the serving text, so the unit of
    the amount in the text that sq equals (within 3%, as OFF rounds 8 fl oz to 240 ml at times). Otherwise the unit
    the text names, if one kind (basis_of); otherwise g."""
    found = set()
    for n, u in AMOUNT.findall(stext or ''):
        kind, f = amount_unit(u)
        size = float(n.replace(',', '.')) * f
        if size > 0 and abs(size - sq) <= 0.03 * sq:
            found.add(kind)
    if len(found) == 1:
        return found.pop()
    return basis_of(stext or '') or 'g'


# Serving units of USDA Branded records that label a number of grams or ml all the same (the newest US records of
# 2026-10 have 3,554 MG, 1,846 IU and 26 MC; of StarKist's 74 g tuna pouch, "74.0 IU").
MISLABELLED_UNITS = ('mg', 'iu', 'mc')


def mislabelled_unit(sq, package, household):
    """'g' or 'ml' for a USDA Branded serving of sq in a unit of MISLABELLED_UNITS: the kind that package (its
    package_weight), else household (household_serving_fulltext), names (basis_of). None when neither names one
    kind, or they contradict sq: the household text names amounts of that kind and none is sq (within 3%), or the
    package holds less than sq."""
    kind = basis_of(package or '') or basis_of(household or '')
    if kind is None:
        return None

    def sizes(text):
        out = []
        for n, u in AMOUNT.findall(text or ''):
            k, f = amount_unit(u)
            if k == kind:
                out.append(float(n.replace(',', '.')) * f)
        return out
    said = sizes(household)
    if said and not any(abs(x - sq) <= 0.03 * sq for x in said):
        return None
    held = sizes(package)
    if held and max(held) < sq * 0.97:
        return None
    return kind


# A multipack, whose package text may give the size of one item or of all of them: "6 x 12 oz", "12 ct".
MULTIPACK = re.compile(r'\d\s*[x×]\s*\d|\b\d+\s*(?:ct|count|pk|packs?|pcs|pieces)\b', re.I)
METRIC = re.compile(r'(?:g|gr|grams?|kg|ml|cl|dl|l|lt|ltr|lit(?:er|re)s?)$', re.I)
PACKAGE_MAX = 100000  # g or ml: 100 kg or 100 l


def package_size(text, kind):
    """The size in kind ('g' or 'ml') of the package that text (USDA's package_weight, OFF's quantity) names: its
    amounts of that kind, which must agree within 3%, the metric one if any ("24 oz/680 g" is 680). None when it
    names none, amounts that disagree, or a multipack."""
    if not text or MULTIPACK.search(text):
        return None
    sizes, metric = [], None
    for n, u in AMOUNT.findall(text):
        k, f = amount_unit(u)
        if k != kind:
            continue
        v = float(n.replace(',', '.')) * f
        sizes.append(v)
        if metric is None and METRIC.match(u.strip()):
            metric = v
    if not sizes or max(sizes) > min(sizes) * 1.03:
        return None
    return metric if metric is not None else sizes[0]


def load_off(q, stage):
    """Stages the usable OFF rows of the lines that read_off sends to queue q (table off; ord: the line number).
    Returns its counters: stats, creators, out_of_range."""
    st = collections.Counter()
    creators = collections.Counter()
    db = stage_open(stage)
    out = Stager(db, 'off')
    # The export is TSV with no quoting: one record per line, fields split on tab.
    hdr = q.get().decode('utf-8', 'replace').split('\t')
    ix = {h: i for i, h in enumerate(hdr)}
    nh = len(hdr)
    (i_ct, i_name, i_kcal, i_kj, i_e, i_na, i_chol, i_creator, i_code, i_ss, i_sq, i_brands, i_carb, i_fat,
     i_prot, i_mod, i_sat, i_trans, i_poly, i_mono, i_qty, i_cats) = (ix[k] for k in (
        'countries_tags', 'product_name', 'energy-kcal_100g', 'energy-kj_100g', 'energy_100g', 'sodium_100g',
        'cholesterol_100g', 'creator', 'code', 'serving_size', 'serving_quantity', 'brands', 'carbohydrates_100g',
        'fat_100g', 'proteins_100g', 'last_modified_t', 'saturated-fat_100g', 'trans-fat_100g',
        'polyunsaturated-fat_100g', 'monounsaturated-fat_100g', 'quantity', 'categories_tags'))
    more_cols = [(n[0], n[5], ix[n[4] + '_100g']) for n in MORE]
    for n_line, line in (x for batch in iter(q.get, None) for x in batch):
        rec = line.decode('utf-8', 'replace').split('\t')
        if len(rec) != nh:
            st['rows_bad_field_count_candidate_us'] += 1
            continue
        if 'en:united-states' in rec[i_ct].split(','):
            st['rows_us'] += 1
        elif us_ca_code(rec[i_code]):
            st['rows_us_ca_barcode_not_tagged_us'] += 1
        elif code_prefix(rec[i_code]) in IN_STORE_GS1:
            st['rows_in_store_barcode_not_tagged_us'] += 1
        else:
            continue
        name = clean_text(rec[i_name])
        kcal = fnum(rec[i_kcal])
        if kcal is None:
            kj = fnum(rec[i_kj])
            if kj is None:
                kj = fnum(rec[i_e])
            if kj is not None:
                kcal = kj / 4.184
                st['kcal_from_kj'] += 1
        if not usable(name, kcal, st):
            continue
        na = fnum(rec[i_na])
        chol = fnum(rec[i_chol])  # in g, like sodium
        creators[rec[i_creator]] += 1
        bc = norm_barcode(rec[i_code], st)
        stext = clean_text(rec[i_ss])
        sq = fnum(rec[i_sq])
        if sq is not None and sq <= 0:
            sq = None
        if sq is not None:
            su = serving_basis(stext, sq)
            st['serving_basis_%s' % su] += 1
        else:
            # The per-100 basis, which the export does not give: the unit the package size or serving names, when
            # only one kind (a plain oz can be weight or fluid). OFF fills its own per-100 unit from the former.
            # Many foods sold by volume (oils, sauces, ice cream) give nutrients per 100 g, so ml only for drinks.
            text = rec[i_qty] + ' | ' + (stext or '')
            su = basis_of(text)
            if su == 'ml' and 'en:beverages' not in rec[i_cats].split(','):
                su = None
                st['basis_from_text_ml_not_beverage'] += 1
            elif su is None and BASIS_ML.search(text) and BASIS_G.search(text):
                st['basis_from_text_both'] += 1
            st['basis_from_text_%s' % (su or 'unknown')] += 1
        more = {}
        for k, f, i in more_cols:
            if rec[i]:
                v = fnum(rec[i])
                if v is not None:
                    more[k] = v * f
        out.add_row(ord=n_line, r=row(1, rec[i_code], bc, name, clean_text(rec[i_brands]), sq, su, stext,
                        kcal, fnum(rec[i_carb]), fnum(rec[i_fat]),
                        fnum(rec[i_prot]), na * 1000 if na is not None else None,
                        int(rec[i_mod] or 0),
                        sat=fnum(rec[i_sat]), trans=fnum(rec[i_trans]),
                        poly=fnum(rec[i_poly]), mono=fnum(rec[i_mono]),
                        chol_mg=chol * 1000 if chol is not None else None, more=more, package=rec[i_qty]))
        if bc is not None:
            st['kept_before_dedupe'] += 1
    out.flush()
    db.commit()
    db.close()
    log('off: staged %d' % out.n)
    return st, creators, out_of_range


# ---------------------------------------------------------------- USDA helpers
def find_zip(d, prefix):
    c = sorted(glob.glob(os.path.join(d, prefix + '*.zip')))
    if not c:
        sys.exit('missing %s*.zip in %s' % (prefix, d))
    return c[-1]


def zfile(z, name):
    m = [i for i in z.namelist() if i.endswith('/' + name) or i == name]
    if not m:
        raise KeyError(name)
    return io.TextIOWrapper(z.open(m[0]), encoding='utf-8', errors='replace', newline='')


def zcsv(z, name):
    return csv.DictReader(zfile(z, name))


def zrows(z, name):
    """A CSV in a zip as ({column: index}, iterator of non-empty rows as lists); faster than zcsv."""
    r = csv.reader(zfile(z, name))
    return {h: i for i, h in enumerate(next(r))}, filter(None, r)


def load_nutrients(z, ids, by_nbr=False):
    # by_nbr: the FNDDS (survey) CSV puts the legacy nutrient_nbr (e.g. 208 = energy kcal) in
    # food_nutrient.nutrient_id; map it to the nutrient id via nutrient.csv.
    remap = None
    if by_nbr:
        remap = {}
        for r in zcsv(z, 'nutrient.csv'):
            v = fnum(r['nutrient_nbr'])
            if v is not None and v == int(v):  # skip e.g. 205.2 (carb by summation) colliding with 205
                remap[int(v)] = int(r['id'])
    out = {}
    ix, rows = zrows(z, 'food_nutrient.csv')
    fi, ni, ai = ix['fdc_id'], ix['nutrient_id'], ix['amount']
    for r in rows:
        nid = int(r[ni])
        if remap is not None:
            nid = remap.get(nid, -1)
        if nid not in WANT:
            continue
        fid = int(r[fi])
        if fid not in ids:
            continue
        v = fnum(r[ai])
        if v is None:
            continue
        out.setdefault(fid, {})[nid] = v
    return out


def nutrient_runs(z):
    """food_nutrient.csv as (fdc_id, {nutrient id: amount}), one per run of rows with the same fdc_id, keeping
    only the nutrients in WANT."""
    ix, rows = zrows(z, 'food_nutrient.csv')
    fi, ni, ai = ix['fdc_id'], ix['nutrient_id'], ix['amount']
    cur, n = None, {}
    for r in rows:
        f = r[fi]
        if f != cur:
            if cur is not None:
                yield int(cur), n
            cur, n = f, {}
        nid = r[ni]
        if nid in WANT_STR:
            try:  # as fnum, inline: this runs for most of the 26 million rows
                v = float(r[ai])
            except ValueError:
                continue
            if v == v and v not in INF:
                n[WANT_INT[nid]] = v
    if cur is not None:
        yield int(cur), n


def read_nutrients(path, q):
    """Sends food_nutrient.csv of USDA Branded to queue q as batches of [(fdc_id, kcal, the stats key kcal_of counts
    for it, the nutrients as pack_nut packs them)], one per run of rows of a food, then None."""
    batch = []
    for fid, n in nutrient_runs(zipfile.ZipFile(path)):
        how = collections.Counter()
        batch.append((fid, kcal_of(n, how), next(iter(how), None), pack_nut(n)))
        if len(batch) == 5000:
            q.put(batch)
            batch = []
    q.put(batch)
    q.put(None)


def kcal_of(n, st):
    for k in (N_KCAL, N_KCAL_SPEC, N_KCAL_GEN):
        if k in n:
            if k != N_KCAL:
                st['kcal_from_atwater_%d' % k] += 1
            return n[k]
    if N_KJ in n:
        st['kcal_from_kj'] += 1
        return n[N_KJ] / 4.184
    return None


UNIT = {'g': 'g', 'grm': 'g', 'gm': 'g', 'gram': 'g', 'grams': 'g', 'ml': 'ml', 'mlt': 'ml', 'mililiter': 'ml'}


# ---------------------------------------------------------------- USDA Branded
# One staged record per US food of branded_food.csv, before choosing the latest per GTIN, with its text as the
# source has it (cleaned only for the records kept). kcal_how is the stats key kcal_of counts for it; nut: the
# nutrients (see pack_nut).
BREC_COLS = 'ord INTEGER PRIMARY KEY, fid, bc, descr, brand_name, brand_owner, sq, su, ht, pub, disc, kcal, kcal_how, nut, pkg'
WANT_LIST = sorted(WANT)
WANT_INDEX = {n: i for i, n in enumerate(WANT_LIST)}


def pack_nut(n):
    """{nutrient id in WANT: amount} as bytes: the count, the ids' indexes in WANT_LIST, the amounts."""
    return bytes((len(n),)) + bytes(WANT_INDEX[k] for k in n) + array.array('d', n.values()).tobytes()


NO_NUT = bytes(1)  # no nutrients


def unpack_nut(b):
    a = array.array('d')
    a.frombytes(b[1 + b[0]:])
    return {WANT_LIST[i]: v for i, v in zip(b[1:1 + b[0]], a)}


def load_branded(path, stage, q):
    """Stages the US records of USDA Branded (table brec; ord: the record's row number), with the nutrients that
    read_nutrients sends to queue q. Returns its counters (stats and countries) and the records to keep: the latest
    per GTIN, in the order the GTINs first appear, then those without a GTIN, as [(ord, whether an older record of
    its GTIN is usable)]."""
    st = collections.Counter()
    z = zipfile.ZipFile(path)
    db = stage_open(stage)
    recs = Stager(db, 'brec', BREC_COLS)
    countries = collections.Counter()
    gtins = {}  # GTIN: [-, ord of its latest record, that record's key, any record usable, records]; first seen first
    nobc = []  # ords of the records without a GTIN
    # food.csv and branded_food.csv list the same foods in the same order, and food_nutrient.csv has the rows of
    # each food together, in that order (checked below), so the three are read side by side.
    fix, foods = zrows(z, 'food.csv')
    bix, brows = zrows(z, 'branded_food.csv')
    runs = (x for batch in iter(q.get, None) for x in batch)
    run = next(runs, None)
    f_fid, f_type, f_desc, f_pub = fix['fdc_id'], fix['data_type'], fix['description'], fix['publication_date']
    b_fid, b_mc, b_gtin, b_bn, b_bo, b_su, b_sq, b_ht, b_av, b_disc, b_pkg = (bix[k] for k in (
        'fdc_id', 'market_country', 'gtin_upc', 'brand_name', 'brand_owner', 'serving_size_unit', 'serving_size',
        'household_serving_fulltext', 'available_date', 'discontinued_date', 'package_weight'))
    for i, (f, r) in enumerate(zip(foods, brows), 1):  # i: ord in brec
        if f[f_fid] != r[b_fid]:
            sys.exit('food.csv and branded_food.csv differ in order at fdc_id %s / %s' % (f[f_fid], r[b_fid]))
        fid = int(r[b_fid])
        kcal = how = None
        nut = NO_NUT
        if run is not None and run[0] == fid:
            _, kcal, how, nut = run
            run = next(runs, None)
        branded = f[f_type] == 'branded_food'
        if not branded:
            st['food_csv_non_branded'] += 1
        st['rows_total'] += 1
        mc = r[b_mc].strip()
        countries[mc] += 1
        if mc not in ('United States', 'US'):
            continue
        st['rows_us'] += 1
        if not branded:
            st['missing_in_food_csv'] += 1
            continue
        bc = norm_barcode(r[b_gtin], st)
        unit = r[b_su].strip().lower()
        su = UNIT.get(unit)
        sq = fnum(r[b_sq])
        if sq is not None and sq <= 0:
            sq = None
        if sq is not None and su is None and unit in MISLABELLED_UNITS:
            su = mislabelled_unit(sq, r[b_pkg], r[b_ht])
            if su is not None:
                st['serving_unit_mislabelled_' + su] += 1
        if sq is not None and su is None:  # '', or MG, IU, MC that mislabelled_unit cannot read
            st['serving_unit_unknown'] += 1
            sq = None
        desc = f[f_desc]
        pub = f[f_pub]
        recs.add((i, fid, bc, desc, r[b_bn], r[b_bo], sq, su, r[b_ht], pub, r[b_disc].strip() != '', kcal, how,
                  nut, r[b_pkg]))
        if bc is None:
            nobc.append(i)
            continue
        key = (pub, r[b_av], fid)
        ok = bool(desc.strip() and kcal is not None and 0 <= kcal <= KCAL_MAX)  # strip(): as clean_text
        g = gtins.get(bc)
        if g is None:
            gtins[bc] = [i, i, key, ok, 1]
        else:
            if key > g[2]:
                g[1], g[2] = i, key
            g[3] = g[3] or ok
            g[4] += 1
    if next(foods, None) is not None or next(brows, None) is not None:
        sys.exit('food.csv and branded_food.csv differ in length')
    if run is not None:
        sys.exit('food_nutrient.csv is not in food.csv order: fdc_id %d' % run[0])
    recs.flush()
    db.execute('PRAGMA journal_mode=DELETE')  # others read it next
    db.commit()
    db.close()
    log('branded: read')
    st['dup_gtin_historical'] = sum(g[4] for g in gtins.values()) - len(gtins)
    return st, countries, [(g[1], g[3]) for g in gtins.values()] + [(o, False) for o in nobc]


def finish_branded(brec, stage, keep):
    """Stages the usable ones of the records keep [(ord in table brec of staging file brec, position, whether an
    older record of its GTIN is usable)] (table br; ord: the position). Returns its counters: stats and
    out_of_range."""
    log('branded: finishing %d' % len(keep))
    out_of_range.clear()
    st = collections.Counter()
    src = sqlite3.connect('file:%s?mode=ro' % brec, uri=True)
    src.execute('PRAGMA cache_size=-65536')
    db = stage_open(stage)
    out = Stager(db, 'br')
    src.execute('CREATE TEMP TABLE keep(ord INTEGER PRIMARY KEY, pos, any_ok)')
    src.executemany('INSERT INTO keep VALUES(?,?,?)', keep)
    q = src.execute('SELECT keep.pos, keep.any_ok, brec.* FROM keep JOIN brec USING (ord) ORDER BY ord')
    cols = [d[0] for d in q.description]
    for t in q:
        rc = dict(zip(cols, t))
        pos, any_ok = rc['pos'], rc['any_ok']
        kcal = rc['kcal']
        if rc['kcal_how']:
            st[rc['kcal_how']] += 1
        name = clean_text(rc['descr'])
        if not usable(name, kcal, st):
            if any_ok:
                st['latest_unusable_but_older_usable'] += 1
            continue
        if rc['disc']:
            st['kept_discontinued'] += 1
        n = unpack_nut(rc['nut'])
        rw = row(2, rc['fid'], rc['bc'], name, clean_text(rc['brand_name']) or clean_text(rc['brand_owner']),
                 rc['sq'], rc['su'], clean_text(rc['ht']), kcal, n.get(N_CARB), n.get(N_FAT), n.get(N_PROT),
                 n.get(N_NA), rc['pub'], package=rc['pkg'], **usda_fats(n))
        if rc['sq'] is None:
            st['kept_no_serving'] += 1
        st['kept_without_barcode' if rc['bc'] is None else 'kept_with_barcode'] += 1
        out.add_row(rw, pos)
    out.flush()
    db.commit()
    db.close()
    src.close()
    log('branded: finished, staged %d' % out.n)
    return st, out_of_range


# ---------------------------------------------------------------- USDA generic
def load_generic(path, data_type, src, by_nbr=False):
    st = collections.Counter()
    z = zipfile.ZipFile(path)
    food = {}
    for r in zcsv(z, 'food.csv'):
        if r['data_type'] == data_type:
            food[int(r['fdc_id'])] = clean_text(r['description'])
    st['rows_total'] = len(food)
    units = {int(r['id']): r['name'] for r in zcsv(z, 'measure_unit.csv')}
    portions = {}
    for r in zcsv(z, 'food_portion.csv'):
        if not r['fdc_id'].isdigit():
            st['portion_bad_fdc_id'] += 1
            continue
        fid = int(r['fdc_id'])
        if fid not in food:
            continue
        gw = fnum(r['gram_weight'])
        if not gw or gw <= 0:
            continue
        seq = fnum(r['seq_num'])
        key = (seq if seq is not None else 1e9, int(r['id']))
        if fid in portions and portions[fid][0] <= key:
            continue
        parts = []
        amt = fnum(r['amount'])
        if amt is not None:
            parts.append(('%g' % amt))
        u = units.get(int(r['measure_unit_id'] or 9999), '')
        if u and u != 'undetermined':
            parts.append(u)
        for k in ('portion_description', 'modifier'):
            v = (r[k] or '').strip()
            if v and not v.isdigit():
                parts.append(v)
        portions[fid] = (key, gw, clean_text(' '.join(parts)))
    nut = load_nutrients(z, food, by_nbr)
    out = []
    for fid, name in food.items():
        n = nut.get(fid, {})
        kcal = kcal_of(n, st)
        if not usable(name, kcal, st):
            continue
        p = portions.get(fid)
        if p is None:
            st['kept_no_portion'] += 1
        # Their values are per 100 g, serving or not.
        out.append(row(src, fid, None, name, None, p[1] if p else None, 'g',
                       p[2] if p else None, kcal, n.get(N_CARB), n.get(N_FAT), n.get(N_PROT),
                       n.get(N_NA), None, **usda_fats(n)))
    st['kept'] = len(out)
    return (SRC[src], dict(st)), out


def load_generics(usda, stage):
    """Stages the USDA Foundation, SR Legacy and FNDDS foods (table gen)."""
    out_of_range.clear()
    db = stage_open(stage)
    out = Stager(db, 'gen')
    added = []
    for prefix, data_type, src, by_nbr in (
            ('FoodData_Central_foundation_food_csv_', 'foundation_food', 3, False),
            ('FoodData_Central_sr_legacy_food_csv_', 'sr_legacy_food', 4, False),
            ('FoodData_Central_survey_food_csv_', 'survey_fndds_food', 5, True)):
        s, rows = load_generic(find_zip(usda, prefix), data_type, src, by_nbr)
        added.append(s)
        for r in rows:
            out.add_row(r)
    out.flush()
    db.commit()
    db.close()
    return added, out_of_range


# ---------------------------------------------------------------- merge + write


# The schema of the database the app ships. Which source a food came from stays on the build machine.
APP_SCHEMA = """
CREATE TABLE brands(id INTEGER PRIMARY KEY, name TEXT NOT NULL);
CREATE TABLE foods(
  id INTEGER PRIMARY KEY,
  name TEXT NOT NULL,
  brand_id INTEGER REFERENCES brands(id),
  serving_qty INTEGER,     -- tenths of serving_unit; NULL = no serving, values are per 100 g/ml only
  serving_unit INTEGER,    -- 0 = g, 1 = ml; with no serving, the per-100 basis (NULL: not known)
  serving_text TEXT,       -- household serving, free text; NULL if it only repeats serving_qty
  nutrients BLOB NOT NULL, -- per 100 g/ml, packed: see pack()
  package_qty INTEGER      -- tenths of serving_unit (with no serving, of the per-100 basis): the package's size; NULL if not known
);
-- The nutrients in a foods.nutrients blob: id is the bit and position there; a stored integer is value * scale.
CREATE TABLE nutrients(id INTEGER PRIMARY KEY, key TEXT NOT NULL, name TEXT NOT NULL, unit TEXT NOT NULL, scale INTEGER NOT NULL);
CREATE TABLE barcodes(barcode INTEGER PRIMARY KEY, food_id INTEGER NOT NULL REFERENCES foods(id));  -- GTIN as a number
-- Words of a serving that never match a search (SERVING_UNITS); foods_fts.serving leaves them out.
CREATE TABLE serving_units(word TEXT PRIMARY KEY) WITHOUT ROWID;
-- One row: the mark before each word in foods_fts.serving (SERVING_MARK), and the fewest characters such a word has
-- (SERVING_MIN).
CREATE TABLE serving_search(mark TEXT NOT NULL, min_length INTEGER NOT NULL);
-- Contentless FTS5 (the app's bundled SQLite has it; Android's own has only FTS3/4); kcal_label (3rd column) is
-- the kcal figure shown: per serving if there is one, else per 100 g/ml. serving holds some words of serving_text,
-- each after SERVING_MARK, so that a query tells them from name and brand words (see serving_words). detail='none'
-- stores no positions or columns: the app's queries have no phrases or column filters. Food ids are assigned
-- in display-rank order (see RANK), so "MATCH ? ORDER BY rowid LIMIT n" returns the best n without sorting.
-- columnsize=0 drops the token counts per row, which only bm25() ranking uses (13.5 MB).
CREATE VIRTUAL TABLE foods_fts USING fts5(name, brand, kcal_label, serving, content='', detail='none', columnsize=0,
  tokenize='unicode61 remove_diacritics 2');
"""
# Display rank, over staged rows: foods with a serving other than 100 g/ml first (user, 2026-12-11), then shorter name + brand; of foods with the same
# name, those giving every nutrient first, then those giving the main ones (see completeness), then those giving
# more. The last terms only order ties as the build did when it held all rows in memory.
RANK = 'coalesce(sq, 100) = 100, nlen, lname, ntier, ngiven DESC, source, source_id, coalesce(barcode, \'\'), ord'


# Marks a serving word in foods_fts: a private-use character, which the tokenizer keeps in a token and the app's
# search text never has (searchWords there keeps letters and digits only). The database's serving_search table holds
# it, and SERVING_MIN, for the app's queries.
SERVING_MARK = '\ue000'
SERVING_MIN = 3
# Units and containers, too common in servings to find a food by (user, 2026-12-17). The database's serving_units
# table holds them for the app, which leaves them out of its queries and searches the user's own foods without them.
SERVING_UNITS = frozenset('''cup cups portion tbsp tbsps tablespoon tablespoons tsp tsps teaspoon teaspoons onz oza
    ounce ounces floz gram grams pieces piece serving bar package slice container can scoop'''.split())


def serving_words(text):
    """foods_fts.serving for a serving_text: its words of SERVING_MIN or more characters that are not all digits
    nor in SERVING_UNITS, each once, after SERVING_MARK. The app searches the serving for no other words (ServingSearch.matches there)."""
    words = dict.fromkeys(w for w in re.findall(r'[^\W_]+', (text or '').lower())
                          if len(w) >= SERVING_MIN and not w.isdigit() and w not in SERVING_UNITS)
    return ' '.join(SERVING_MARK + w for w in words) or None


def write_app_db(db, rows, bc_rows):
    """Writes rows (dicts from row()) and their barcodes [(GTIN, row)], none dropped; for small databases such
    as the test fixture."""
    db.execute("ATTACH ':memory:' AS s")
    db.execute('CREATE TABLE s.m(%s)' % STAGE_COLS)
    db.executemany('INSERT INTO s.m VALUES(%s)' % ','.join('?' * (len(STAGED) + 1)),
                   ((i,) + finish(r) for i, r in enumerate(rows, 1)))
    db.execute('CREATE TABLE s.f(id INTEGER PRIMARY KEY, ord)')
    db.execute('INSERT INTO s.f(ord) SELECT ord FROM s.m ORDER BY ' + RANK)
    ords = {id(r): i for i, r in enumerate(rows, 1)}
    db.execute('CREATE TABLE s.bcs(barcode, ord)')
    db.executemany('INSERT INTO s.bcs VALUES(?,?)', ((int(bc), ords[id(r)]) for bc, r in bc_rows))
    db.execute('CREATE TABLE s.bc AS SELECT barcode, f.id AS food_id FROM s.bcs JOIN s.f USING (ord)')
    write_app(db, 's')


def write_app(db, s):
    """Fills the app database db from schema s attached to it: s.m holds staged rows, s.f(id, ord) the foods in
    display rank (id: the food id), s.bc(barcode, food_id) the barcodes."""
    db.executescript(APP_SCHEMA)
    # most common brands get the smallest ids
    db.execute("""CREATE TABLE %s.bid AS SELECT row_number() OVER (ORDER BY count(*) DESC, min(f.id)) AS id,
                    m.brand AS name FROM %s.f JOIN %s.m USING (ord) WHERE m.brand IS NOT NULL GROUP BY m.brand""" % (s, s, s))
    db.execute('CREATE UNIQUE INDEX %s.bid_name ON bid(name)' % s)
    db.execute('INSERT INTO brands SELECT id, name FROM %s.bid ORDER BY id' % s)
    db.executemany('INSERT INTO serving_units VALUES(?)', ((w,) for w in sorted(SERVING_UNITS)))
    db.execute('INSERT INTO serving_search VALUES(?, ?)', (SERVING_MARK, SERVING_MIN))
    db.executemany('INSERT INTO nutrients VALUES(?,?,?,?,?)', ((i, n[0], n[1], n[2], n[3]) for i, n in enumerate(NUTRIENTS)))
    db.execute("""INSERT INTO foods SELECT f.id, m.name, b.id, m.app_sq, m.app_su, m.app_st, m.nutrients, m.app_pkg
                  FROM %s.f JOIN %s.m USING (ord) LEFT JOIN %s.bid b ON b.name = m.brand ORDER BY f.id""" % (s, s, s))
    db.execute('INSERT INTO barcodes SELECT barcode, food_id FROM %s.bc ORDER BY barcode' % s)
    log('foods written')
    db.create_function('serving_words', 1, serving_words, deterministic=True)
    db.execute("""INSERT INTO foods_fts(rowid, name, brand, kcal_label, serving)
                  SELECT f.id, m.name, m.brand, m.label, serving_words(m.app_st)
                  FROM %s.f JOIN %s.m USING (ord) ORDER BY f.id""" % (s, s))
    log('fts written')
    db.execute("INSERT INTO foods_fts(foods_fts) VALUES('optimize')")
    db.commit()
    db.execute('DETACH ' + s)
    db.execute('VACUUM')


def kcal_disagree(a, b):
    m = max(a, b)
    return m > 0 and abs(a - b) / m > 0.10


def merge(db):
    """Fills table m with the rows of all sources (ord: their order), a GTIN that USDA Branded and OFF both have
    taking Branded's row. OFF keeps the most recently modified row per GTIN, the first one on a tie."""
    db.execute("""CREATE TABLE offw AS SELECT * FROM (
                    SELECT *, row_number() OVER (PARTITION BY barcode ORDER BY date DESC, ord) AS rn,
                           min(ord) OVER (PARTITION BY barcode) AS first
                    FROM off WHERE barcode IS NOT NULL) WHERE rn = 1""")
    db.execute('CREATE UNIQUE INDEX offw_bc ON offw(barcode)')
    db.execute('CREATE UNIQUE INDEX br_bc ON br(barcode)')
    m = collections.Counter()
    one = lambda sql: db.execute(sql).fetchone()[0]
    off_kept = one('SELECT count(barcode) FROM off')
    m['off_barcodes'] = one('SELECT count(*) FROM offw')
    m['usda_branded_barcodes'] = one('SELECT count(barcode) FROM br')
    m['overlap'] = one('SELECT count(*) FROM offw JOIN br USING (barcode)')
    m['off_only'] = m['off_barcodes'] - m['overlap']
    m['usda_only'] = m['usda_branded_barcodes'] - m['overlap']
    for o, u in db.execute('SELECT offw.kcal, br.kcal FROM offw JOIN br USING (barcode)'):
        if kcal_disagree(o, u):
            m['overlap_kcal_differs_gt10pct'] += 1
    m['overlap_usda_no_serving_off_has'] = one(
        'SELECT count(*) FROM offw JOIN br USING (barcode) WHERE br.sq_raw IS NULL AND offw.sq_raw IS NOT NULL')
    cols = ', '.join(STAGED)
    bcols = ', '.join('b.' + c for c in STAGED)
    db.execute('CREATE TABLE m(%s)' % STAGE_COLS)
    # GTINs in the order OFF first had them (Branded's row where it has the GTIN too), then the GTINs only Branded
    # has, then the rows without a GTIN: OFF's, Branded's, the generic foods.
    db.execute("""INSERT INTO m(%s)
                  SELECT %s FROM (
                    SELECT 0 AS part, offw.first AS k, %s FROM offw JOIN br b USING (barcode)
                    UNION ALL SELECT 0, first, %s FROM offw
                              WHERE NOT EXISTS (SELECT 1 FROM br WHERE br.barcode = offw.barcode)
                    UNION ALL SELECT 1, ord, %s FROM br WHERE barcode IS NOT NULL
                              AND NOT EXISTS (SELECT 1 FROM offw WHERE offw.barcode = br.barcode)
                    UNION ALL SELECT 2, ord, %s FROM off WHERE barcode IS NULL
                    UNION ALL SELECT 3, ord, %s FROM br WHERE barcode IS NULL
                    UNION ALL SELECT 4, ord, %s FROM gen)
                  ORDER BY part, k""" % (cols, cols, bcols, cols, cols, cols, cols, cols))
    m['merged_total'] = one('SELECT count(*) FROM m')
    m['by_source'] = {SRC[s]: n for s, n in db.execute(
        'SELECT source, count(*) FROM m GROUP BY source ORDER BY min(ord)')}
    return dict(m), off_kept


# The app's copy of the database: zstd-compressed chunks of ZDB_CHUNK bytes, which the app decompresses as SQLite
# reads them (app/src/main/jni/apkzdb.c). 64 KB chunks: 57% of the size; on a Pixel 8, searches as the user types
# took about 4% longer than reading the database as is, and a barcode lookup under 1 ms.
ZDB_CHUNK = 65536
ZDB_LEVEL = 19


def write_zdb(src, dst):
    """Packs the file src into a zdb container at dst. Format (little-endian):

      0   "ZDB1"
      4   u32 chunk size: bytes of src per chunk (the last chunk may be shorter)
      8   u64 size of src
      16  u32 number of chunks n
      20  u32 0
      24  u64 offsets[n + 1]: where chunk i's zstd frame starts, from the start of the container; offsets[n] is the end
      ... the chunks, one zstd frame each
    """
    from compression import zstd  # Python 3.14
    with open(src, 'rb') as f:
        data = f.read()
    chunks = [data[i:i + ZDB_CHUNK] for i in range(0, len(data), ZDB_CHUNK)]
    with concurrent.futures.ThreadPoolExecutor(4) as ex:  # zstd releases the GIL
        frames = list(ex.map(lambda c: zstd.compress(c, ZDB_LEVEL), chunks))
    for c, z in zip(chunks, frames):
        if zstd.decompress(z) != c:
            sys.exit('zstd round trip failed')
    n = len(frames)
    offsets = [24 + 8 * (n + 1)]
    for z in frames:
        offsets.append(offsets[-1] + len(z))
    with open(dst, 'wb') as f:
        f.write(struct.pack('<4sIQII', b'ZDB1', ZDB_CHUNK, len(data), n, 0))
        f.write(struct.pack('<%dQ' % (n + 1), *offsets))
        for z in frames:
            f.write(z)
    return offsets[-1]


def main():
    argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter).parse_args()
    if sys.version_info < (3, 14):
        sys.exit('build.py needs Python 3.14 or later (compression.zstd): see its docstring')
    t0 = time.time()
    data, out = os.path.join(HERE, 'data'), os.path.join(HERE, 'out')
    os.makedirs(os.path.join(out, 'apk'), exist_ok=True)
    for d in (data, out):
        cachedir_tag(d)
    usda = os.path.join(data, 'usda')
    # Processes: one reads OFF (another thread decompresses) for k_off that parse its US lines; one reads USDA
    # Branded's food_nutrient.csv for another that reads the rest and chooses the records to keep, which k_br
    # then finish; one loads the generic USDA foods. The VM this was tuned on runs about four at full speed.
    k_off, k_br = 2, 3
    stage = {k: os.path.join(out, 'stage-%s.sqlite' % k) for k in
             ['main', 'brec', 'gen'] + ['off%d' % w for w in range(k_off)] + ['br%d' % w for w in range(k_br)]}
    results = multiprocessing.Queue()
    procs = []

    def start(name, fn, *args):
        procs.append(multiprocessing.Process(target=run_job, args=(results, name, fn) + args, daemon=True))
        procs[-1].start()
    off_qs = [multiprocessing.Queue(16) for _ in range(k_off)]
    nut_q = multiprocessing.Queue(16)
    br_path = find_zip(usda, 'FoodData_Central_branded_food_csv_')
    start('off_read', read_off, os.path.join(data, 'off', 'en.openfoodfacts.org.products.csv.gz'), off_qs)
    for w in range(k_off):
        start('off%d' % w, load_off, off_qs[w], stage['off%d' % w])
    start('nut', read_nutrients, br_path, nut_q)
    start('brec', load_branded, br_path, stage['brec'], nut_q)
    start('gen', load_generics, usda, stage['gen'])
    done = {}
    while len(done) < len(procs):
        name, result, error = results.get()
        if error:
            sys.exit('%s failed:\n%s' % (name, error))
        done[name] = result
        if name == 'brec':
            keep = [(o, pos, ok) for pos, (o, ok) in enumerate(result[2], 1)]
            for w in range(k_br):
                start('br%d' % w, finish_branded, stage['brec'], stage['br%d' % w], keep[w::k_br])
    for p in procs:
        p.join()
    off_st, creators = collections.Counter(), collections.Counter()
    off_st['rows_total'] = done['off_read']
    for w in range(k_off):
        st, cr, oor = done['off%d' % w]
        off_st.update(st)
        creators.update(cr)
        out_of_range.update(oor)
    br_st, countries, _ = done['brec']
    for w in range(k_br):
        st, oor = done['br%d' % w]
        br_st.update(st)
        out_of_range.update(oor)
    gen_st, oor = done['gen']
    out_of_range.update(oor)
    for k, v in ([('off', dict(off_st)), ('off_kept_top_creators', creators.most_common(6)),
                  ('usda_branded_market_country_top', countries.most_common(8)), ('usda_branded', dict(br_st))]
                 + gen_st):
        stats[k] = v
        log(k, v)

    db = stage_open(stage['main'])
    # the staged rows, in a table per source
    for table, parts in (('off', ['off%d' % w for w in range(k_off)]), ('br', ['br%d' % w for w in range(k_br)]),
                         ('gen', ['gen'])):
        db.execute('CREATE TABLE %s(%s)' % (table, STAGE_COLS))
        for p in parts:
            db.execute('ATTACH ? AS p', (stage[p],))
            db.execute('INSERT INTO %s SELECT * FROM p.%s' % (table, table))
            db.commit()
            db.execute('DETACH p')
    stats['merge'], off_kept = merge(db)
    off = stats['off']
    off['dup_barcode_within_source'] = off_kept - stats['merge']['off_barcodes']
    off['kept_with_barcode'] = stats['merge']['off_barcodes']
    off['kept_without_barcode'] = db.execute('SELECT count(*) FROM off WHERE barcode IS NULL').fetchone()[0]
    log('merge', stats['merge'])
    db.commit()

    one = lambda sql: db.execute(sql).fetchone()[0]
    sums = db.execute('SELECT %s FROM m' % ', '.join('total((dq >> %d) & 1)' % i for i in range(len(DQ)))).fetchone()
    dq = {k: int(n) for k, n in zip(DQ, sums) if n and k != 'serving_100_cleared'}
    groups = 'SELECT count(*) AS n FROM m WHERE source IN (1, 2) GROUP BY lname, lbrand, rkcal HAVING n > 1'
    dq['branded_same_name_brand_kcal_groups_gt1'] = one('SELECT count(*) FROM (%s)' % groups)
    dq['branded_rows_in_such_groups'] = one('SELECT coalesce(sum(n), 0) FROM (%s)' % groups)
    stats['data_quality'] = dq
    log('dq', dq)
    stats['serving_100_cleared'] = int(sums[DQ.index('serving_100_cleared')])
    log('serving_100_cleared', stats['serving_100_cleared'])

    # prune: drop 0-kcal rows and servings of SERVING_MAX or more; collapse rows equal in name, brand, rounded kcal
    # and serving into the first by preference: USDA Branded, then generic USDA, then OFF; rows with a serving first. keeper: that row's ord.
    pr = collections.Counter()
    pr['rows_in'] = one('SELECT count(*) FROM m')
    db.execute("""CREATE TABLE k AS SELECT ord, first_value(ord) OVER (
                    PARTITION BY lname, lbrand, rkcal, sq, su ORDER BY source = 1, sq IS NULL, source, source_id, ord)
                    AS keeper
                  FROM m WHERE kcal != 0 AND (sq IS NULL OR sq < %d)""" % SERVING_MAX)
    pr['dropped_kcal_zero'] = one('SELECT count(*) FROM m WHERE kcal = 0')
    pr['dropped_serving_too_big'] = pr['rows_in'] - pr['dropped_kcal_zero'] - one('SELECT count(*) FROM k')
    db.execute('CREATE TABLE f(id INTEGER PRIMARY KEY, ord)')
    db.execute('INSERT INTO f(ord) SELECT ord FROM (SELECT m.* FROM k JOIN m USING (ord) WHERE k.keeper = k.ord) '
               'ORDER BY ' + RANK)
    pr['rows_out'] = one('SELECT count(*) FROM f')
    # The rows without a serving, by source and the unit of their per-100 basis.
    pr['no_serving_basis'] = {'%s_%s' % (SRC[src], su or 'unknown'): n for src, su, n in db.execute(
        'SELECT source, su, count(*) FROM f JOIN m USING (ord) WHERE sq IS NULL GROUP BY 1, 2 ORDER BY 1, 2')}
    db.execute('CREATE UNIQUE INDEX f_ord ON f(ord)')
    pr['dropped_duplicates'] = (pr['rows_in'] - pr['dropped_kcal_zero'] - pr['dropped_serving_too_big']
                                - pr['rows_out'])
    db.execute("""CREATE TABLE bc AS SELECT CAST(m.barcode AS INTEGER) AS barcode, f.id AS food_id
                  FROM m JOIN k USING (ord) JOIN f ON f.ord = k.keeper WHERE m.barcode IS NOT NULL""")
    pr['barcodes_out'] = one('SELECT count(*) FROM bc')
    stats['prune'] = dict(pr)
    stats['nutrient_out_of_range'] = dict(out_of_range)
    log('prune', dict(pr))
    db.commit()
    db.close()

    db_path = os.path.join(out, 'foods.sqlite')
    zdb_path = os.path.join(out, 'apk', 'foods.zdb')
    for path in (db_path, zdb_path, os.path.join(out, 'apk', 'foods.sqlite')):  # the last: where older builds put it
        if os.path.exists(path):
            os.remove(path)
    app = sqlite3.connect(db_path)
    app.execute('ATTACH ? AS s', (stage['main'],))
    write_app(app, 's')
    app.close()
    for path in stage.values():
        os.remove(path)
    stats['zdb_bytes'] = write_zdb(db_path, zdb_path)
    log('zdb', zdb_path, stats['zdb_bytes'])
    stats['build_seconds'] = round(time.time() - t0, 1)
    with open(os.path.join(out, 'stats.json'), 'w') as f:
        json.dump(stats, f, indent=1)
    log('done', db_path, stats['build_seconds'], 's')


def cachedir_tag(d):
    """Marks d as a cache directory (http://www.brynosaurus.com/cachedir/), so that backup tools can skip it."""
    if os.path.isdir(d):
        with open(os.path.join(d, 'CACHEDIR.TAG'), 'w') as f:
            f.write(CACHEDIR_TAG)


CACHEDIR_TAG = """Signature: 8a477f597d28d172789f06886806bc55
# This file is a cache directory tag created by nomlog/fooddb/build.py
# For information about cache directory tags, see:
#       http://www.brynosaurus.com/cachedir/
"""


if __name__ == '__main__':
    main()
