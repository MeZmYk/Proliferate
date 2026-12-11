# R10 real curve: regenerates bridge/web/app/data/real-curve-baseline.json from a running app server (static analysis of every bundled precon).
# Usage (server on a test port, e.g. 7900): python tools/real-curve-baseline.py engine/forge/forge-gui/res/quest/commanderprecons bridge/web/app/data/real-curve-baseline.json [port]
# R14 lab: optional port (default 7900); also measures board wipes and protection with the optimizer's own counting
# (POST /api/curve/optimize {"precon", "style":"goodstuff"}: the wipes / protection rings' counts), which replace the estimated bands.
import json, os, sys, urllib.request, statistics, datetime
d = sys.argv[1]; out = sys.argv[2]; port = int(sys.argv[3]) if len(sys.argv) > 3 else 7900
names = sorted(f[:-4] for f in os.listdir(d) if f.endswith('.dck'))
vals = {k: [] for k in ['proactiveBy2', 'proactiveBy2Printed', 'ramp', 'draw', 'interaction', 'avgPrinted', 'avgEffective', 'cheapSpells', 'wipes', 'protection']}
skipped = []
for n in names:
    req = urllib.request.Request('http://127.0.0.1:%d/api/curve' % port, data=json.dumps({'precon': n}).encode(), method='POST')
    try:
        r = json.load(urllib.request.urlopen(req, timeout=60))
    except Exception as e:
        skipped.append(n); continue
    if not r.get('ok', True) or 'summary' not in r: skipped.append(n); continue
    s, ro = r['summary'], r['roles']
    for k in ['proactiveBy2', 'proactiveBy2Printed', 'avgPrinted', 'avgEffective', 'cheapSpells']: vals[k].append(s[k])
    vals['ramp'].append(ro.get('ramp', 0))
    vals['draw'].append(ro.get('draw', 0) + ro.get('tutor', 0))
    vals['interaction'].append(s['interaction'] if 'interaction' in s else ro.get('reactive', 0) + ro.get('wipe', 0))   # R15: the server's own interaction count when it sends one
    o = json.load(urllib.request.urlopen(urllib.request.Request('http://127.0.0.1:%d/api/curve/optimize' % port, data=json.dumps({'precon': n, 'style': 'goodstuff'}).encode(), method='POST'), timeout=60))
    rings = {x['id']: x for x in o.get('rings', [])}
    vals['wipes'].append(rings['wipes']['count']); vals['protection'].append(rings['protection']['count'])
def q(v):
    qs = statistics.quantiles(v, n=4, method='inclusive')
    return {'p25': round(qs[0], 2), 'median': round(statistics.median(v), 2), 'p75': round(qs[2], 2), 'mean': round(statistics.mean(v), 2)}
st = {k: q(v) for k, v in vals.items()}
st['decks'] = len(vals['ramp'])
base = {'static': st,
        'method': 'RealCurve static analysis (POST /api/curve {"precon"}) of every bundled Commander precon in engine/forge/forge-gui/res/quest/commanderprecons (%d decks, %d skipped); quartiles p25/median/p75 (inclusive). wipes and protection = the Board wipes / Protection ring counts of the optimizer (role or tag) of the same decks. Generated with tools/real-curve-baseline.py; no measured-game baseline yet ("games" absent).' % (len(vals['ramp']), len(skipped)),
        'generated': datetime.date.today().isoformat()}
if skipped: base['skipped'] = skipped
open(out, 'w', newline='\n', encoding='utf-8').write(json.dumps(base, indent=1) + '\n')
print(json.dumps(base, indent=1))
