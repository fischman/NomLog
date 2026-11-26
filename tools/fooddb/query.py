#!/usr/bin/env python3
"""Ad-hoc lookups against a built DB (one built with `build.py --index`).

  python3 -I query.py DB 'cheer*'            # FTS4 query, top 10 in display-rank order
  python3 -I query.py DB 16000275287         # barcode (any zero padding)
"""
import sqlite3, sys

db = sqlite3.connect('file:%s?mode=ro' % sys.argv[1], uri=True)
cols = [r[1] for r in db.execute("PRAGMA table_info(foods)")]
for q in sys.argv[2:]:
    print('###', q)
    if q.isdigit():
        rows = db.execute("SELECT f.* FROM barcodes b JOIN foods f ON f.id = b.food_id WHERE b.barcode = ?",
                          (int(q),)).fetchall()
    else:
        rows = db.execute("SELECT f.* FROM foods_fts JOIN foods f ON f.id = foods_fts.docid "
                          "WHERE foods_fts MATCH ? ORDER BY foods_fts.docid LIMIT 10", (q,)).fetchall()
    for r in rows:
        print(' | '.join('%s=%s' % (c, v) for c, v in zip(cols, r)))
