"""Reads AiDuel's files: python tools/ai-duel.py runs/x-*.jsonl
New against old: share of decided games won by a "new" seat (two of four seats are new, so 50 % = no difference), with a
95 % range from the tables (a table's two games belong together). Then what new and old seats did in combat."""
import json, sys, glob, random
rows = {}
for a in sys.argv[1:]:
    for f in glob.glob(a):
        for l in open(f, encoding='utf-8'):
            if l.startswith('{'):
                o = json.loads(l); rows[(o['t'], o['g'])] = o
games = list(rows.values())
print(f"{len(games)} games, errors {sum('error' in g for g in games)}, stopped by a limit "
      f"{sum(bool(g.get('timedOut') or g.get('cap') or g.get('stoppedBy')) for g in games)}, no winner {sum(not g.get('winner') for g in games)}")
ok = [g for g in games if 'error' not in g]
if not ok: sys.exit()
med = lambda x: sorted(x)[len(x) // 2]
print(f"turns: median {med([g['turns'] for g in ok])}, seconds: median {med([g['ms'] for g in ok]) / 1000:.0f}, all {sum(g['ms'] for g in ok) / 3.6e6:.1f} h; "
      f"ms per turn {sum(g['ms'] for g in ok) / sum(g['turns'] for g in ok):.0f}")
print("wins by seat", {s: sum(g.get('winner') == s for g in ok) for s in ('P1', 'P2', 'P3', 'P4')})
pairs = [(rows[(t, 'a')], rows[(t, 'b')]) for (t, g) in rows if g == 'a' and (t, 'b') in rows]
pairs = [p for p in pairs if 'error' not in p[0] and 'error' not in p[1]]
if pairs:
    score = []
    for p in pairs:
        dec = [g for g in p if g.get('winner')]
        score.append((sum(g['winner'] in g['new'].split(',') for g in dec), len(dec)))
    def share(s):
        n = sum(x[1] for x in s)
        return sum(x[0] for x in s) / n if n else .5
    r = random.Random(1); boot = sorted(share([r.choice(score) for _ in score]) for _ in range(4000))
    same = sum(p[0].get('winner') == p[1].get('winner') and p[0]['turns'] == p[1]['turns'] for p in pairs)
    print(f"NEW wins {100 * share(score):.1f} % of {sum(x[1] for x in score)} decided games ({len(pairs)} tables; 95 % range {100 * boot[100]:.1f} to {100 * boot[3899]:.1f}); "
          f"both games of a table alike: {same}")
sums = {}
for g in ok:
    new = set(g['new'].split(','))
    for s, v in g['seats'].items():
        d = sums.setdefault('new' if s in new else 'old', {})
        for k, x in v.items(): d[k] = d.get(k, 0) + x
for k, d in sums.items():
    t = max(1, d['turns']); a = max(1, d['attacks']); p = max(1, d['atPlayer'])
    print(f"{k}: attacks in {100 * d['attacks'] / t:.0f} % of own turns, {d['sent'] / a:.2f} creatures each, at the strongest rival {100 * d['atStrongest'] / p:.0f} %, "
          f"at the weakest {100 * d['atWeakest'] / p:.0f} %, split {100 * d['split'] / a:.0f} %; combat damage dealt {d['dealt'] / t:.2f} and taken {d['taken'] / t:.2f} per own turn; "
          f"blocks {d['blocks'] / t:.2f}; {d['turnMs'] / t:.0f} ms per own turn")
