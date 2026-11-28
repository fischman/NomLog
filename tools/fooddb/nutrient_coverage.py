#!/usr/bin/env python3
"""Maps both sources onto one nutrient list and prints per-source coverage. Run after survey_nutrients.py, from tools/fooddb: python3 -I nutrient_coverage.py"""
import sqlite3, os
db=sqlite3.connect('out/nutrients.sqlite')
# canonical nutrient, unit, OFF column (in g unless noted) and factor to unit, USDA ids with factor
C=[
('energy','kcal','energy-kcal',1,[(1008,1),(2047,1),(2048,1)]),('fat','g','fat',1,[(1004,1)]),('carbohydrate','g','carbohydrates',1,[(1005,1)]),('protein','g','proteins',1,[(1003,1)]),
('sodium','mg','sodium',1000,[(1093,1)]),('saturated fat','g','saturated-fat',1,[(1258,1)]),('trans fat','g','trans-fat',1,[(1257,1)]),
('monounsaturated fat','g','monounsaturated-fat',1,[(1292,1),(1327,1)]),('polyunsaturated fat','g','polyunsaturated-fat',1,[(1293,1),(1328,1)]),('cholesterol','mg','cholesterol',1000,[(1253,1)]),
('sugars','g','sugars',1,[(2000,1),(1063,1)]),('added sugars','g','added-sugars',1,[(1235,1)]),('fiber','g','fiber',1,[(1079,1)]),
('potassium','mg','potassium',1000,[(1092,1)]),('calcium','mg','calcium',1000,[(1087,1)]),('iron','mg','iron',1000,[(1089,1)]),
('vitamin D','µg','vitamin-d',1e6,[(1114,1),(1110,0.025)]),('vitamin C','mg','vitamin-c',1000,[(1162,1)]),('vitamin A','µg RAE','vitamin-a',1e6,[(1106,1)]),
('magnesium','mg','magnesium',1000,[(1090,1)]),('phosphorus','mg','phosphorus',1000,[(1091,1)]),('zinc','mg','zinc',1000,[(1095,1)]),('copper','mg','copper',1000,[(1098,1)]),
('manganese','mg','manganese',1000,[(1101,1)]),('selenium','µg','selenium',1e6,[(1103,1)]),('iodine','µg','iodine',1e6,[(1100,1)]),
('thiamin (B1)','mg','vitamin-b1',1000,[(1165,1)]),('riboflavin (B2)','mg','vitamin-b2',1000,[(1166,1)]),('niacin (B3)','mg','vitamin-pp',1000,[(1167,1)]),('vitamin B6','mg','vitamin-b6',1000,[(1175,1)]),
('folate','µg','vitamin-b9',1e6,[(1177,1)]),('vitamin B12','µg','vitamin-b12',1e6,[(1178,1)]),('vitamin E','mg','vitamin-e',1000,[(1109,1),(2068,1)]),('vitamin K','µg','vitamin-k',1e6,[(1185,1)]),
('pantothenic acid','mg','pantothenic-acid',1000,[(1170,1)]),('biotin','µg','biotin',1e6,[(1176,1)]),('choline','mg','choline',1000,[(1180,1)]),('caffeine','mg','caffeine',1000,[(1057,1)]),
('starch','g','starch',1,[(1009,1)]),('sugar alcohols','g','polyols',1,[(1086,1)]),('soluble fiber','g','soluble-fiber',1,[(1082,1)]),('insoluble fiber','g','insoluble-fiber',1,[(1084,1)]),
('water','g','water',1,[(1051,1)]),
]
db.executescript('DROP TABLE IF EXISTS m; CREATE TABLE m(usda INTEGER, key TEXT, canon INTEGER, factor REAL, pri INTEGER); DROP TABLE IF EXISTS c; ')
for i,(name,unit,off,f,us) in enumerate(C):
    db.execute('INSERT INTO m VALUES(0,?,?,?,0)',(off,i,f))
    for p,(nid,uf) in enumerate(us): db.execute('INSERT INTO m VALUES(1,?,?,?,?)',(str(nid),i,uf,p))
# canonical values: one per food and nutrient (first-priority source id wins)
db.executescript('''CREATE TABLE c AS SELECT src, sid, canon, val FROM (
  SELECT n.src, n.sid, m.canon, n.val*m.factor AS val, row_number() OVER (PARTITION BY n.src, n.sid, m.canon ORDER BY m.pri) AS r
  FROM n JOIN m ON m.key = n.key AND m.usda = (n.src > 1)) WHERE r = 1;
CREATE INDEX c_i ON c(canon, src);''')
db.commit()
tot=dict(db.execute('select src,count(distinct sid) from n group by 1')); gen=tot[3]+tot[4]+tot[5]
print('%-22s %-7s %6s %8s %8s %6s'%('nutrient','unit','OFF %','Branded%','generic%','all %'))
for i,(name,unit,*_) in enumerate(C):
    r=dict(db.execute('select case when src>2 then 3 else src end, count(*) from c where canon=? group by 1',(i,)))
    a=sum(r.values())
    print('%-22s %-7s %6.1f %8.1f %8.1f %6.1f'%(name,unit,100*r.get(1,0)/tot[1],100*r.get(2,0)/tot[2],100*r.get(3,0)/gen,100*a/sum(tot.values())))
print('canonical values', db.execute('select count(*) from c').fetchone()[0], 'of which beyond the 10 tracked', db.execute('select count(*) from c where canon>=10').fetchone()[0])
# sanity: median per nutrient per source for unit agreement
print('--- median value per 100 g where present (unit check): OFF / Branded / SR')
for i in (4,9,13,14,15,16,17,18,30,31):
    med=[]
    for s in (1,2,4):
        v=[x[0] for x in db.execute('select val from c where canon=? and src=? and val>0 order by val',(i,s))]
        med.append(round(v[len(v)//2],2) if v else None)
    print('  %-14s %-7s'%(C[i][0],C[i][1]),med)
