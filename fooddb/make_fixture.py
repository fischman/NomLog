#!/usr/bin/env python3
"""Writes the tiny food DB the app's unit tests use, through the same code path as the real one.

  python3 make_fixture.py ../app/src/test/resources/foods.sqlite
"""
import os, sqlite3, sys
import build


def r(src, sid, barcode, name, brand, sq, su, stext, kcal, carb, fat, prot, na, **fats):
    return build.row(src, sid, barcode, name, brand, sq, su, stext, kcal, carb, fat, prot, na, '2026-01-01', **fats)


ROWS = [
    r(1, '0894700010137', '00894700010137', 'Greek Yogurt', 'Chobani', 150.0, 'g', '1 container (150 g)', 73.3, 4.0, 0.0, 10.7, 43.0),
    r(2, '111', '00016000275287', 'Cheerios Cereal', 'General Mills', 39.0, 'g', '1.5 cups (39 g)', 359.0, 74.4, 6.4, 12.8, 487.0,
      sat=1.3, trans=0.0, poly=2.6, mono=2.1, chol_mg=10.0,
      more={'sugars': 3.6, 'fiber': 10.3, 'iron': 28.9, 'vitamin_d': 3.6, 'vitamin_b12': 4.82}, package='12 oz/340 g'),
    r(2, '112', '00049000028911', 'Cola', 'Coca-Cola', 355.0, 'ml', '1 can', 39.4, 11.0, 0.0, 0.0, 12.7),
    r(4, '113', None, 'Bananas, raw', None, None, 'g', None, 89.0, 22.8, 0.3, 1.1, 1.0),
    # A serving with words of its own: "medium carrot" finds it.
    r(4, '118', None, 'Carrots', None, 78.0, 'g', '1 medium carrot (78 g)', 41.0, 9.6, 0.2, 0.9, 69.0),
    r(1, '114', '00012345678905', 'Yogurt, strawberry', 'Yoplait', 170.0, 'g', '170.0g', 47.0, 8.8, 0.0, 2.9, 44.0),
    # A store's label for a weighed item: item 37855, $10.09.
    r(1, '115', '00237855010094', 'Fresh Salmon Boneless Fillets', "Trader Joe's", 112.0, 'g', '1 serving (112 g)', 205.0,
      0.0, 12.5, 20.5, 58.0),
    # More packages of the same item, as a food without a serving: the one with a serving still wins.
    r(1, '116', '00237855020091', 'Fresh salmon boneless fillets', None, None, 'g', None, 183.0, 0.0, 11.0, 20.0, 52.0),
    # The same item number at another store: a different name, with fewer barcodes, loses though it has a serving.
    r(1, '117', '00237855003867', 'Beef Sausages', 'Newell Stores', 41.3, 'g', '1 portion (41.3 g)', 193.0, 2.0, 15.0, 13.0, 600.0),
]

out = sys.argv[1]
if os.path.exists(out):
    os.remove(out)
db = sqlite3.connect(out)
build.write_app_db(db, ROWS, [(x['barcode'], x) for x in ROWS if x['barcode']] + [('00237855030090', ROWS[-2])])
db.close()
