#!/usr/bin/env python3
"""Measures what storing more nutrients would add to the app database, in several layouts. Run after nutrient_coverage.py, from tools/fooddb: python3 -I nutrient_sizes.py"""
import sqlite3, os
src='out/nutrients.sqlite'
db=sqlite3.connect(src)
db.executescript('DROP TABLE IF EXISTS f; CREATE TABLE f(id INTEGER PRIMARY KEY, src INTEGER, sid TEXT, UNIQUE(src,sid)); INSERT INTO f(src,sid) SELECT DISTINCT src,sid FROM n;'); db.commit()
def measure(name, build):
    p='out/size-test.sqlite'
    if os.path.exists(p): os.remove(p)
    d=sqlite3.connect(p); d.execute("ATTACH '%s' AS s"%src); build(d); d.commit(); d.execute('DETACH s'); d.execute('VACUUM'); d.close()
    print('%-62s %6.1f MB'%(name, os.path.getsize(p)/1e6)); os.remove(p)
def wide(cols):
    def b(d):
        d.execute('CREATE TABLE x(id INTEGER PRIMARY KEY, %s)'%','.join('c%d INTEGER'%c for c in cols))
        d.execute('INSERT INTO x SELECT f.id, %s FROM s.f f LEFT JOIN s.c c ON c.src=f.src AND c.sid=f.sid AND c.canon IN (%s) GROUP BY f.id'%(
            ','.join('max(CASE WHEN c.canon=%d THEN CAST(round(c.val*10) AS INTEGER) END)'%c for c in cols), ','.join(map(str,cols))))
    return b
def long_canon(d):
    d.execute('CREATE TABLE x(food INTEGER, nut INTEGER, val INTEGER, PRIMARY KEY(food,nut)) WITHOUT ROWID')
    d.execute('INSERT INTO x SELECT f.id, c.canon, CAST(round(c.val*10) AS INTEGER) FROM s.c c JOIN s.f f ON f.src=c.src AND f.sid=c.sid WHERE c.canon>=10')
REDUNDANT="('energy','energy-kcal','energy-kj','salt','fruits-vegetables-legumes','fruits-vegetables-nuts-estimate-from-ingredients','nutrition-score-fr','nutrition-score-uk','carbon-footprint','carbon-footprint-from-meat-or-fish','1008','1062','2047','2048','fat','carbohydrates','proteins','sodium','saturated-fat','trans-fat','monounsaturated-fat','polyunsaturated-fat','cholesterol','1004','1005','1003','1093','1258','1257','1292','1293','1253')"
EVERY="SELECT f.id AS food, k.id AS nut, CAST(round(n.val*CASE WHEN n.src=1 THEN 1000000 ELSE 100 END) AS INTEGER) AS val FROM s.n n JOIN s.f f ON f.src=n.src AND f.sid=n.sid JOIN k ON k.key=n.key AND k.usda=(n.src>1) WHERE n.key NOT IN "+REDUNDANT
def keys(d):
    d.execute('CREATE TEMP TABLE k(id INTEGER PRIMARY KEY, usda INTEGER, key TEXT)'); d.execute('INSERT INTO k(usda,key) SELECT DISTINCT src>1, key FROM s.n')
def long_all(d):
    keys(d); d.execute('CREATE TABLE x(food INTEGER, nut INTEGER, val INTEGER, PRIMARY KEY(food,nut)) WITHOUT ROWID'); d.execute('INSERT OR IGNORE INTO x '+EVERY)
    print('   values stored:', d.execute('select count(*) from x').fetchone()[0], 'distinct nutrients:', d.execute('select count(distinct nut) from x').fetchone()[0])
def varint(v):
    v=(v<<1)^(v>>63) if v<0 else v<<1
    out=bytearray()
    while True:
        b=v&0x7f; v>>=7
        out.append(b|(0x80 if v else 0))
        if not v: return bytes(out)
def blob(query):
    def b(d):
        if 'k.id' in query: keys(d)
        d.execute('CREATE TABLE x(food INTEGER PRIMARY KEY, b BLOB)')
        cur=None; buf=bytearray(); rows=[]
        for food,nut,val in d.execute(query+' ORDER BY 1,2'):
            if food!=cur:
                if cur is not None: rows.append((cur,bytes(buf)))
                cur=food; buf=bytearray()
            buf+=varint(nut)+varint(val)
        rows.append((cur,bytes(buf))); d.executemany('INSERT INTO x VALUES(?,?)',rows)
    return b
print('Current app database: %.1f MB'%(os.path.getsize('out/foods.sqlite')/1e6))
measure('8 label nutrients as columns (sugars … vitamin C)', wide(range(10,18)))
measure('all 33 mapped nutrients beyond today\'s 10, as columns', wide(range(10,43)))
measure('all 33 mapped, one row per value', long_canon)
measure('all 33 mapped, one packed blob per food', blob('SELECT f.id AS food, c.canon AS nut, CAST(round(c.val*10) AS INTEGER) AS val FROM s.c c JOIN s.f f ON f.src=c.src AND f.sid=c.sid WHERE c.canon>=10'))
measure('every value either source gives, one row per value', long_all)
measure('every value either source gives, one packed blob per food', blob(EVERY))
