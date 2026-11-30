#!/usr/bin/env python3
"""Builds the app's food database from Open Food Facts (US) + USDA FoodData Central.

Stdlib only. Run with `python3 -I` (inputs are untrusted downloads).

  python3 -I build.py

Reads data/off/en.openfoodfacts.org.products.csv.gz and the USDA zips in data/usda (names matched by prefix,
latest wins): FoodData_Central_branded_food_csv_*.zip, FoodData_Central_foundation_food_csv_*.zip,
FoodData_Central_sr_legacy_food_csv_*.zip, FoodData_Central_survey_food_csv_*.zip.
Writes out/apk/foods.sqlite (the app build puts out/apk into the APK's assets) and out/stats.json.

Nutrients are stored per 100 g (or per 100 ml for liquids, as labelled) because all
four sources publish them on that basis; per-serving = value * serving_qty / 100.

What goes in:
- OFF: rows whose countries_tags contains en:united-states.
- USDA Branded: market_country United States or US; per GTIN the record with the latest publication_date (then
  available_date, fdc_id). Branded wins over OFF for a GTIN both have.
- USDA Foundation / SR Legacy / FNDDS: generic foods, no barcode; the first food_portion row (by seq_num) with a
  gram weight becomes the serving.
- Rows with no name (no ASCII letter), no energy, energy outside 0-1000 kcal/100 g, or 0 kcal are dropped. Energy
  fallback: kcal, then Atwater specific/general (USDA Foundation), then kJ / 4.184.
- A serving of exactly 100 g/ml with no household text is cleared (the per-100 basis, not a serving).
- Rows equal in name, brand, rounded kcal and serving collapse into one (preferring USDA Branded, then rows with a
  serving); every barcode of a collapsed row still resolves through the barcodes table.
- Barcodes are normalised to GTIN-14 (digits only, zero-padded). Codes with < 7 significant digits or > 14 digits
  count as no barcode. Bad check digits are counted but kept. UPC-E is not expanded (the app expands UPC-E scans).
"""
import argparse, array, collections, csv, glob, gzip, io, json, os, re, sqlite3, sys, time, zipfile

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
# A food with no serving gets the per-100 g limits.
UNIT_MAX = {'g': 100, 'mg': 100000, 'µg': 100000000}
ML_MAX = 120
WANT = {N_KCAL, N_KCAL_SPEC, N_KCAL_GEN, N_KJ, N_PROT, N_FAT, N_CARB, N_NA,
        N_SAT, N_TRANS, N_MONO, N_POLY, N_CHOL, N_MONO_NLEA, N_POLY_NLEA} | {i for n in MORE for i, _ in n[6]}
KCAL_MAX = 1000.0  # per 100 g; pure fat is ~900

stats = collections.OrderedDict()


def log(*a):
    print(time.strftime('%H:%M:%S'), *a, file=sys.stderr, flush=True)


def fnum(s):
    if s is None:
        return None
    s = s.strip()
    if not s:
        return None
    try:
        v = float(s)
    except ValueError:
        return None
    if v != v or v in (float('inf'), float('-inf')):
        return None
    return v


def clean_text(s):
    if not s:
        return None
    s = re.sub(r'\s+', ' ', s).strip()
    return s or None


def gtin_check_ok(d):
    """GS1 mod-10 check digit on a digit string of length 8..14."""
    digits = [int(c) for c in d]
    body, chk = digits[:-1], digits[-1]
    tot = sum(v * (3 if i % 2 == 0 else 1) for i, v in enumerate(reversed(body)))
    return (10 - tot % 10) % 10 == chk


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
    if len(t) < 7:  # <8 digits even counting a leading zero: internal / store codes
        st['barcode_too_short'] += 1
        return None
    g = t.rjust(14, '0')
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


def row(src, sid, barcode, name, brand, sq, su, stext, kcal, carb, fat, prot, na_mg, date,
        sat=None, trans=None, poly=None, mono=None, chol_mg=None, more=None):
    # Fat kinds in g and cholesterol in mg, per 100 g/ml; values that cannot be right are dropped.
    basis = 'ml' if su == 'ml' else 'g'
    fat_kind = lambda v: in_range(v, 100, basis, ML_MAX)
    return dict(source=src, source_id=str(sid), barcode=barcode, name=name, brand=brand,
                serving_qty=sq, serving_unit=su, serving_text=stext, kcal=kcal, carb=carb,
                fat=fat, protein=prot, sodium_mg=na_mg, date=date,
                sat=fat_kind(sat), trans=fat_kind(trans), poly=fat_kind(poly), mono=fat_kind(mono),
                chol_mg=in_range(chol_mg, 5000, basis), more=more_array(more or {}, basis))


MORE_INDEX = {n[0]: i for i, n in enumerate(MORE)}
MORE_MAX = [UNIT_MAX[n[2]] for n in MORE]
MORE_ML_MAX = [ML_MAX if n[2] == 'g' else None for n in MORE]
NAN = float('nan')


def more_array(more, basis):
    """The other nutrients (MORE) a source gives, from {key: value in the nutrient's unit}: one double per
    nutrient of MORE, NaN where not given. (A dict per food would take tens of GB for the whole build.)
    basis is 'ml' for a food whose serving is in ml, else 'g'."""
    a = array.array('d', [NAN]) * len(MORE)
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
    out = bytearray()
    while True:
        b = v & 0x7f
        v >>= 7
        out.append(b | (0x80 if v else 0))
        if not v:
            return bytes(out)


def pack(r):
    """A food's nutrients as the app database stores them: a varint whose bit i says nutrient i (its index in
    NUTRIENTS) is given, then for each given one, in that order, a varint of round(value * scale)."""
    mask = 0
    values = bytearray()
    for i, (key, _, _, scale, _, _, _) in enumerate(NUTRIENTS):
        v = r[FIELD[key]] if key in FIELD else r['more'][MORE_INDEX[key]]
        if v is None or v != v or v < 0:  # not given, or a negative amount, which cannot be right
            continue
        mask |= 1 << i
        values += varint(int(round(v * scale)))
    return varint(mask) + bytes(values)


# ---------------------------------------------------------------- Open Food Facts
def load_off(path):
    st = collections.Counter()
    best = {}  # gtin -> row
    nobarcode = []
    creators = collections.Counter()
    # The export is TSV with no quoting: one record per line, fields split on tab.
    with gzip.open(path, 'rt', encoding='utf-8', errors='replace', newline='\n') as f:
        hdr = f.readline().rstrip('\n').split('\t')
        ix = {h: i for i, h in enumerate(hdr)}
        nh = len(hdr)
        g = lambda rec, k: rec[ix[k]]
        for line in f:
            st['rows_total'] += 1
            if 'en:united-states' not in line:
                continue
            rec = line.rstrip('\n').split('\t')
            if len(rec) != nh:
                st['rows_bad_field_count_candidate_us'] += 1
                continue
            ctags = g(rec, 'countries_tags')
            if 'en:united-states' not in ctags.split(','):
                continue
            st['rows_us'] += 1
            name = clean_text(g(rec, 'product_name'))
            kcal = fnum(g(rec, 'energy-kcal_100g'))
            if kcal is None:
                kj = fnum(g(rec, 'energy-kj_100g'))
                if kj is None:
                    kj = fnum(g(rec, 'energy_100g'))
                if kj is not None:
                    kcal = kj / 4.184
                    st['kcal_from_kj'] += 1
            if not usable(name, kcal, st):
                continue
            na = fnum(g(rec, 'sodium_100g'))
            chol = fnum(g(rec, 'cholesterol_100g'))  # in g, like sodium
            creators[g(rec, 'creator')] += 1
            bc = norm_barcode(g(rec, 'code'), st)
            stext = clean_text(g(rec, 'serving_size'))
            sq = fnum(g(rec, 'serving_quantity'))
            if sq is not None and sq <= 0:
                sq = None
            # OFF serving_quantity is grams (or ml, parsed from serving_size)
            su = None
            if sq is not None:
                su = 'ml' if stext and re.search(r'\d\s*ml\b', stext, re.I) else 'g'
            rw = row(1, g(rec, 'code'), bc, name, clean_text(g(rec, 'brands')), sq, su, stext,
                     kcal, fnum(g(rec, 'carbohydrates_100g')), fnum(g(rec, 'fat_100g')),
                     fnum(g(rec, 'proteins_100g')), na * 1000 if na is not None else None,
                     int(g(rec, 'last_modified_t') or 0),
                     sat=fnum(g(rec, 'saturated-fat_100g')), trans=fnum(g(rec, 'trans-fat_100g')),
                     poly=fnum(g(rec, 'polyunsaturated-fat_100g')), mono=fnum(g(rec, 'monounsaturated-fat_100g')),
                     chol_mg=chol * 1000 if chol is not None else None,
                     more={k: v * f for k, f, v in ((n[0], n[5], fnum(g(rec, n[4] + '_100g'))) for n in MORE) if v is not None})
            if bc is None:
                nobarcode.append(rw)
                continue
            st['kept_before_dedupe'] += 1
            prev = best.get(bc)
            if prev is not None:
                st['dup_barcode_within_source'] += 1
                if prev['date'] >= rw['date']:
                    continue
            best[bc] = rw
    st['kept_with_barcode'] = len(best)
    st['kept_without_barcode'] = len(nobarcode)
    stats['off'] = dict(st)
    stats['off_kept_top_creators'] = creators.most_common(6)
    log('off done', dict(st))
    return best, nobarcode


# ---------------------------------------------------------------- USDA helpers
def find_zip(d, prefix):
    c = sorted(glob.glob(os.path.join(d, prefix + '*.zip')))
    if not c:
        sys.exit('missing %s*.zip in %s' % (prefix, d))
    return c[-1]


def zcsv(z, name):
    m = [i for i in z.namelist() if i.endswith('/' + name) or i == name]
    if not m:
        raise KeyError(name)
    f = io.TextIOWrapper(z.open(m[0]), encoding='utf-8', errors='replace', newline='')
    return csv.DictReader(f)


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
    for i, r in enumerate(zcsv(z, 'food_nutrient.csv')):
        nid = int(r['nutrient_id'])
        if remap is not None:
            nid = remap.get(nid, -1)
        if nid not in WANT:
            continue
        fid = int(r['fdc_id'])
        if fid not in ids:
            continue
        v = fnum(r['amount'])
        if v is None:
            continue
        out.setdefault(fid, {})[nid] = v
        if i % 10000000 == 0 and i:
            log('  food_nutrient', i)
    return out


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
def load_branded(path):
    st = collections.Counter()
    z = zipfile.ZipFile(path)
    food = {}
    for r in zcsv(z, 'food.csv'):
        if r['data_type'] != 'branded_food':
            st['food_csv_non_branded'] += 1
            continue
        food[int(r['fdc_id'])] = (r['description'], r['publication_date'])
    log('branded food.csv', len(food))
    recs = {}
    countries = collections.Counter()
    for r in zcsv(z, 'branded_food.csv'):
        st['rows_total'] += 1
        fid = int(r['fdc_id'])
        mc = r['market_country'].strip()
        countries[mc] += 1
        if mc not in ('United States', 'US'):
            continue
        st['rows_us'] += 1
        if fid not in food:
            st['missing_in_food_csv'] += 1
            continue
        desc, pub = food[fid]
        bc = norm_barcode(r['gtin_upc'], st)
        brand = clean_text(r['brand_name']) or clean_text(r['brand_owner'])
        su = UNIT.get(r['serving_size_unit'].strip().lower())
        sq = fnum(r['serving_size'])
        if sq is not None and sq <= 0:
            sq = None
        if sq is not None and su is None:  # '', MG, IU, MC: not a usable mass/volume
            st['serving_unit_unknown'] += 1
            sq = None
        recs[fid] = (bc, clean_text(desc), brand, sq, su, clean_text(r['household_serving_fulltext']),
                     (pub, r['available_date'], fid), r['discontinued_date'].strip() != '')
    stats['usda_branded_market_country_top'] = countries.most_common(8)
    log('branded_food.csv', len(recs))
    nut = load_nutrients(z, recs)
    log('branded nutrients', len(nut))
    # latest record per GTIN (publication_date, available_date, fdc_id)
    latest = {}
    nobc = []
    for fid, rc in recs.items():
        if rc[0] is None:
            nobc.append(fid)
            continue
        p = latest.get(rc[0])
        if p is not None:
            st['dup_gtin_historical'] += 1
            if recs[p][6] >= rc[6]:
                continue
        latest[rc[0]] = fid
    # cheap check: latest unusable but an older record usable
    usable_any = set()
    for fid, rc in recs.items():
        k = kcal_of(nut.get(fid, {}), collections.Counter())
        if rc[0] and rc[1] and k is not None and 0 <= k <= KCAL_MAX:
            usable_any.add(rc[0])
    best = {}
    out_nobc = []
    for fid in list(latest.values()) + nobc:
        bc, name, brand, sq, su, ht, key, disc = recs[fid]
        n = nut.get(fid, {})
        kcal = kcal_of(n, st)
        if not usable(name, kcal, st):
            if bc in usable_any:
                st['latest_unusable_but_older_usable'] += 1
            continue
        if disc:
            st['kept_discontinued'] += 1
        rw = row(2, fid, bc, name, brand, sq, su, ht, kcal, n.get(N_CARB), n.get(N_FAT), n.get(N_PROT),
                 n.get(N_NA), key[0], **usda_fats(n))
        if sq is None:
            st['kept_no_serving'] += 1
        if bc is None:
            out_nobc.append(rw)
        else:
            best[bc] = rw
    st['kept_with_barcode'] = len(best)
    st['kept_without_barcode'] = len(out_nobc)
    stats['usda_branded'] = dict(st)
    log('branded done', dict(st))
    return best, out_nobc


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
        out.append(row(src, fid, None, name, None, p[1] if p else None, 'g' if p else None,
                       p[2] if p else None, kcal, n.get(N_CARB), n.get(N_FAT), n.get(N_PROT),
                       n.get(N_NA), None, **usda_fats(n)))
    st['kept'] = len(out)
    stats[SRC[src]] = dict(st)
    log(SRC[src], dict(st))
    return out


# ---------------------------------------------------------------- merge + write


# The schema of the database the app ships. Which source a food came from stays on the build machine.
APP_SCHEMA = """
CREATE TABLE brands(id INTEGER PRIMARY KEY, name TEXT NOT NULL);
CREATE TABLE foods(
  id INTEGER PRIMARY KEY,
  name TEXT NOT NULL,
  brand_id INTEGER REFERENCES brands(id),
  serving_qty INTEGER,     -- tenths of serving_unit; NULL = no serving, values are per 100 g/ml only
  serving_unit INTEGER,    -- 0 = g, 1 = ml
  serving_text TEXT,       -- household serving, free text; NULL if it only repeats serving_qty
  nutrients BLOB NOT NULL  -- per 100 g/ml, packed: see pack()
);
-- The nutrients in a foods.nutrients blob: id is the bit and position there; a stored integer is value * scale.
CREATE TABLE nutrients(id INTEGER PRIMARY KEY, key TEXT NOT NULL, name TEXT NOT NULL, unit TEXT NOT NULL, scale INTEGER NOT NULL);
CREATE TABLE barcodes(barcode INTEGER PRIMARY KEY, food_id INTEGER NOT NULL REFERENCES foods(id));  -- GTIN as a number
-- Contentless FTS5 (the app's bundled SQLite has it; Android's own has only FTS3/4); kcal_label (3rd column) is
-- the kcal figure shown: per serving if there is one, else per 100 g/ml. detail='none' stores no positions or
-- columns: the app's queries are all-words-must-match, with no phrases or column filters. Food ids are assigned
-- in display-rank order (see write_app_db), so "MATCH ? ORDER BY rowid LIMIT n" returns the best n without sorting.
CREATE VIRTUAL TABLE foods_fts USING fts5(name, brand, kcal_label, content='', detail='none',
  tokenize='unicode61 remove_diacritics 2');
"""
SERVING_REPEATS_QTY = re.compile(r'(?i)\s*(\d+(\.\d+)?)\s*(g|gr|grm|gram|grams|ml|mlt)\.?\s*')


def write_app_db(db, rows, bc_rows):
    tenths = lambda v: None if v is None else int(round(v * 10))
    db.executescript(APP_SCHEMA)
    # display rank: foods with a serving first, then shorter name + brand
    rows.sort(key=lambda r: (r['serving_qty'] is None, len(r['name']) + len(r['brand'] or ''), r['name'].lower(),
                             r['source'], r['source_id']))
    # most common brands get the smallest ids
    brands = {b: i for i, (b, _) in enumerate(
        collections.Counter(r['brand'] for r in rows if r['brand']).most_common(), 1)}
    db.executemany('INSERT INTO brands VALUES(?,?)', ((i, b) for b, i in brands.items()))

    def conv(i, r):
        st, sq = r['serving_text'], r['serving_qty']
        if st and sq is not None:
            m = SERVING_REPEATS_QTY.fullmatch(st)
            if m and abs(float(m.group(1)) - sq) < 0.05:
                st = None
        return (i, r['name'], brands.get(r['brand']), tenths(sq),
                None if r['serving_unit'] is None else int(r['serving_unit'] == 'ml'), st, pack(r))
    ids = {}
    for i, r in enumerate(rows, 1):
        ids[id(r)] = i
    db.executemany('INSERT INTO nutrients VALUES(?,?,?,?,?)', ((i, n[0], n[1], n[2], n[3]) for i, n in enumerate(NUTRIENTS)))
    db.executemany('INSERT INTO foods VALUES(?,?,?,?,?,?,?)', (conv(ids[id(r)], r) for r in rows))
    db.executemany('INSERT INTO barcodes VALUES(?,?)', sorted((int(bc), ids[id(r)]) for bc, r in bc_rows))
    # kcal_label: kcal per serving, or per 100 g/ml without one, rounded as the app shows it.
    def label(r):
        sq = r['serving_qty']
        return (tenths(r['kcal']) * (1000 if sq is None else tenths(sq)) + 5000) // 10000
    log('foods written')
    db.executemany('INSERT INTO foods_fts(rowid, name, brand, kcal_label) VALUES(?,?,?,?)',
                   ((ids[id(r)], r['name'], r['brand'], label(r)) for r in rows))
    log('fts written')
    db.execute("INSERT INTO foods_fts(foods_fts) VALUES('optimize')")
    db.commit()
    db.execute('VACUUM')


def kcal_disagree(a, b):
    m = max(a, b)
    return m > 0 and abs(a - b) / m > 0.10


def main():
    argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter).parse_args()
    t0 = time.time()
    data, out = os.path.join(HERE, 'data'), os.path.join(HERE, 'out')
    os.makedirs(os.path.join(out, 'apk'), exist_ok=True)
    for d in (data, out):
        cachedir_tag(d)
    usda = os.path.join(data, 'usda')

    off, off_nobc = load_off(os.path.join(data, 'off', 'en.openfoodfacts.org.products.csv.gz'))
    br, br_nobc = load_branded(find_zip(usda, 'FoodData_Central_branded_food_csv_'))
    gen = []
    gen += load_generic(find_zip(usda, 'FoodData_Central_foundation_food_csv_'), 'foundation_food', 3)
    gen += load_generic(find_zip(usda, 'FoodData_Central_sr_legacy_food_csv_'), 'sr_legacy_food', 4)
    gen += load_generic(find_zip(usda, 'FoodData_Central_survey_food_csv_'), 'survey_fndds_food', 5, by_nbr=True)

    # cross-source dedupe by GTIN: USDA Branded wins
    ov = set(off) & set(br)
    m = collections.Counter()
    m['off_barcodes'] = len(off)
    m['usda_branded_barcodes'] = len(br)
    m['overlap'] = len(ov)
    m['off_only'] = len(off) - len(ov)
    m['usda_only'] = len(br) - len(ov)
    for bc in ov:
        o, u = off[bc], br[bc]
        if kcal_disagree(o['kcal'], u['kcal']):
            m['overlap_kcal_differs_gt10pct'] += 1
        if u['serving_qty'] is None and o['serving_qty'] is not None:
            m['overlap_usda_no_serving_off_has'] += 1
    merged = dict(off)
    merged.update(br)
    rows = list(merged.values()) + off_nobc + br_nobc + gen
    m['merged_total'] = len(rows)
    m['by_source'] = dict(collections.Counter(SRC[r['source']] for r in rows))
    stats['merge'] = dict(m)
    log('merge', dict(m))

    # data-quality counters on merged rows
    dq = collections.Counter()
    for r in rows:
        if r['serving_qty'] is None:
            dq['no_serving_qty'] += 1
        if r['kcal'] == 0:
            dq['kcal_zero'] += 1
        c, f, p = r['carb'], r['fat'], r['protein']
        if None in (c, f, p):
            dq['missing_some_macro'] += 1
        else:
            if c > 100 or f > 100 or p > 100 or c < 0 or f < 0 or p < 0:
                dq['macro_outside_0_100'] += 1
            est = 4 * c + 9 * f + 4 * p
            if r['kcal'] > 50 and abs(est - r['kcal']) / r['kcal'] > 0.5:
                dq['atwater_mismatch_gt50pct'] += 1
        if r['sodium_mg'] is not None and r['sodium_mg'] > 40000:
            dq['sodium_gt_40g_per100'] += 1
        for k in ('sat', 'trans', 'poly', 'mono', 'chol_mg'):
            if r[k] is not None:
                dq['has_' + k] += 1
        for i, v in enumerate(r['more']):
            if v == v:
                dq['has_' + MORE[i][0]] += 1
        if r['sat'] is not None and f is not None and r['sat'] > f + 0.5:
            dq['sat_gt_fat'] += 1
        if r['name'] and (r['name'].isupper()):
            dq['name_all_caps'] += 1
        if r['name'] and len(r['name']) < 4:
            dq['name_lt4_chars'] += 1
    key = collections.Counter((r['name'].lower(), (r['brand'] or '').lower(), round(r['kcal']))
                              for r in rows if r['source'] in (1, 2))
    dq['branded_same_name_brand_kcal_groups_gt1'] = sum(1 for v in key.values() if v > 1)
    dq['branded_rows_in_such_groups'] = sum(v for v in key.values() if v > 1)
    stats['data_quality'] = dict(dq)
    log('dq', dict(dq))

    # a "serving" that is just 100 g/ml is the per-100 basis, not a serving
    n100 = 0
    for r in rows:
        if r['serving_qty'] == 100 and re.fullmatch(r'(?i)\s*(100(\.0+)?\s*(g|gr|grm|gram|grams|ml|mlt)?\.?)?\s*',
                                                    r['serving_text'] or ''):
            r['serving_qty'] = r['serving_unit'] = r['serving_text'] = None
            n100 += 1
    stats['serving_100_cleared'] = n100
    log('serving_100_cleared', n100)

    # barcode -> row; survives pruning so every barcode of a collapsed duplicate still resolves
    bc_rows = [(r['barcode'], r) for r in rows if r['barcode']]
    # prune: drop 0-kcal rows; collapse rows equal in name, brand, rounded kcal and serving
    pr = collections.Counter()
    pr['rows_in'] = len(rows)
    rows = [r for r in rows if r['kcal'] != 0]
    pr['dropped_kcal_zero'] = pr['rows_in'] - len(rows)
    # keep order of preference: USDA Branded, then generic USDA, then OFF; rows with a serving first
    rows.sort(key=lambda r: (r['source'] == 1, r['serving_qty'] is None, r['source'], r['source_id']))
    keep = {}
    for r in rows:
        k = (r['name'].lower(), (r['brand'] or '').lower(), round(r['kcal']), r['serving_qty'], r['serving_unit'])
        w = keep.setdefault(k, r)
        if w is not r:
            r['dup_of'] = w
    pr['dropped_duplicates'] = len(rows) - len(keep)
    rows = list(keep.values())
    pr['rows_out'] = len(rows)
    bc_rows = [(bc, r.get('dup_of', r)) for bc, r in bc_rows if r['kcal'] != 0]
    pr['barcodes_out'] = len(bc_rows)
    stats['prune'] = dict(pr)
    stats['nutrient_out_of_range'] = dict(out_of_range)
    log('prune', dict(pr))

    db_path = os.path.join(out, 'apk', 'foods.sqlite')
    if os.path.exists(db_path):
        os.remove(db_path)
    db = sqlite3.connect(db_path)
    rows.sort(key=lambda r: (r['source'], r['barcode'] or '', r['source_id']))
    write_app_db(db, rows, bc_rows)
    db.close()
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
# This file is a cache directory tag created by m2fp/tools/fooddb/build.py
# For information about cache directory tags, see:
#       http://www.brynosaurus.com/cachedir/
"""


if __name__ == '__main__':
    main()
