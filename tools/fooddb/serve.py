#!/usr/bin/env python3
"""Search-as-you-type web page over a DB built with `build.py --index`, to judge search feel.

  python3 -I serve.py out/foods.sqlite [PORT]      # default port 8000

Each word typed is a prefix term (numbers match exactly); all must match the name, brand, or the kcal
figure shown. Results come in food-id order, which build.py assigns as the display rank (foods with a
serving first, then shorter names). An all-digit query of 7+ digits is a barcode lookup.
"""
import http.server, json, re, sqlite3, sys, time, urllib.parse

DB = sys.argv[1]
PORT = int(sys.argv[2]) if len(sys.argv) > 2 else 8000
LIMIT = 50
COLS = ('name', 'brand', 'serving_qty', 'serving_unit', 'serving_text', 'kcal', 'kcal_label', 'carb_g', 'fat_g',
        'protein_g', 'sodium_mg', 'source')
SELECT = """SELECT f.name, b.name, f.serving_qty / 10.0, CASE f.serving_unit WHEN 0 THEN 'g' WHEN 1 THEN 'ml' END,
  f.serving_text, f.kcal / 10.0, (f.kcal * coalesce(f.serving_qty, 1000) + 5000) / 10000, f.carb_g / 10.0,
  f.fat_g / 10.0, f.protein_g / 10.0, f.sodium_mg, s.name
  FROM foods f JOIN sources s ON s.id = f.source LEFT JOIN brands b ON b.id = f.brand_id"""

PAGE = """<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
<title>m2fp food search</title>
<style>
body{font:15px system-ui,sans-serif;margin:0 auto;max-width:640px;padding:12px}
input{font:inherit;width:100%;box-sizing:border-box;padding:10px;position:sticky;top:0}
#st{color:#888;font-size:12px;margin:6px 2px}
.r{padding:8px 2px;border-bottom:1px solid #8884}
.n{font-weight:600}.b{color:#888}.m{font-size:13px;color:#666;display:flex;justify-content:space-between}
@media(prefers-color-scheme:dark){body{background:#111;color:#eee}.m{color:#aaa}input{background:#222;color:#eee;border:1px solid #555}}
</style>
<input id=q autofocus autocomplete=off placeholder="Search foods, or type a barcode">
<div id=st></div><div id=out></div>
<script>
const q=document.getElementById('q'),out=document.getElementById('out'),st=document.getElementById('st');
let seq=0;
const SRC={off:'Open Food Facts',usda_branded:'USDA Branded',usda_foundation:'USDA Foundation',usda_sr_legacy:'USDA SR Legacy',usda_fndds:'USDA FNDDS'};
const n=(v,d=0)=>v==null?'?':(+v).toFixed(d);
q.oninput=async()=>{
  const my=++seq,t0=performance.now();
  const r=await (await fetch('search?q='+encodeURIComponent(q.value))).json();
  if(my!==seq)return;
  st.textContent=q.value.trim()?`${r.rows.length}${r.rows.length==r.limit?'+':''} results · query ${r.ms.toFixed(1)} ms · round trip ${(performance.now()-t0).toFixed(0)} ms · ${r.fts}`:'';
  out.replaceChildren(...r.rows.map(f=>{
    const k=f.serving_qty?f.serving_qty/100:1;
    const per=f.serving_qty?(f.serving_text||n(f.serving_qty)+' '+f.serving_unit):'100 g/ml (no serving size)';
    const d=document.createElement('div');d.className='r';
    const a=document.createElement('div');a.className='n';a.textContent=f.name;
    const b=document.createElement('div');b.className='b';b.textContent=(f.brand||'(no brand)')+' · '+(SRC[f.source]||f.source);
    const m=document.createElement('div');m.className='m';
    const l=document.createElement('span');l.textContent=`${f.kcal_label} kcal · C ${n(f.carb_g==null?null:f.carb_g*k,1)} · F ${n(f.fat_g==null?null:f.fat_g*k,1)} · P ${n(f.protein_g==null?null:f.protein_g*k,1)} · Na ${n(f.sodium_mg==null?null:f.sodium_mg*k)} mg`;
    const s=document.createElement('span');s.textContent='per '+per;
    m.append(l,s);d.append(a,b,m);return d;}));
};
</script>"""


def search(q):
    db = sqlite3.connect('file:%s?mode=ro' % DB, uri=True)
    q = q.strip()
    fts = ''
    t0 = time.perf_counter()
    if q.isdigit() and len(q) >= 7:
        rows = db.execute(SELECT + ' JOIN barcodes b ON b.food_id = f.id WHERE b.barcode = ?',
                          (int(q),)).fetchall()
        fts = 'barcode'
    else:
        words = re.findall(r'[^\W_]+', q.lower())
        rows = []
        if words:
            # numbers match exactly (a kcal figure or a number in the name); other words are prefixes
            fts = ' '.join(w if w.isdigit() else w + '*' for w in words)
            rows = db.execute(SELECT + ' JOIN foods_fts ON foods_fts.docid = f.id '
                              'WHERE foods_fts MATCH ? ORDER BY foods_fts.docid LIMIT ?', (fts, LIMIT)).fetchall()
    ms = (time.perf_counter() - t0) * 1000
    db.close()
    return dict(rows=[dict(zip(COLS, r)) for r in rows], ms=ms, limit=LIMIT, fts=fts)


class H(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        u = urllib.parse.urlparse(self.path)
        if u.path.endswith('/search'):
            body = json.dumps(search(urllib.parse.parse_qs(u.query).get('q', [''])[0])).encode()
            ctype = 'application/json'
        else:
            body, ctype = PAGE.encode(), 'text/html; charset=utf-8'
        self.send_response(200)
        self.send_header('Content-Type', ctype)
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *a):
        pass


http.server.ThreadingHTTPServer(('', PORT), H).serve_forever()
