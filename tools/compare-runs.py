"""Compare two deck-tester result folders, ideally run with the same --seed (same random opponents per game).

Usage: python tools/compare-runs.py results/<run A> results/<run B> [--md out.md]
Prints win rates with 95% ranges, a game-by-game comparison on identical opponents, commander and engine stats by
turn, drain sources, and cards the AI never cast.
"""
import csv
import json
import math
import os
import sys


def wilson(w, n):
    if n == 0:
        return (0, 0)
    z, p = 1.96, w / n
    c = (p + z * z / (2 * n)) / (1 + z * z / n)
    h = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / (1 + z * z / n)
    return (round(100 * max(0, c - h), 1), round(100 * min(1, c + h), 1))


def load(d):
    s = json.load(open(os.path.join(d, 'summary.json'), encoding='utf-8'))
    games = {r['game']: r for r in csv.DictReader(open(os.path.join(d, 'games.csv'), encoding='utf-8'))}
    cards = {r['card']: r for r in csv.DictReader(open(os.path.join(d, 'cards.csv'), encoding='utf-8'))}
    return s, games, cards


def main(a, b, md=None):
    out = []
    p = out.append
    sa, ga, ca = load(a)
    sb, gb, cb = load(b)
    na, nb = sa['games'], sb['games']
    p(f"# {sa['yourDeck']} vs {sb['yourDeck']}\n")
    p(f"| | {sa['yourDeck']} | {sb['yourDeck']} |\n|---|---|---|")
    p(f"| Games | {na} | {nb} |")
    p(f"| Win % (95% range) | {sa['yourWinRate']} ({wilson(sa['yourWins'], na)[0]}-{wilson(sa['yourWins'], na)[1]}) | "
      f"{sb['yourWinRate']} ({wilson(sb['yourWins'], nb)[0]}-{wilson(sb['yourWins'], nb)[1]}) |")
    for k, label in [('avgWinTurn', 'Avg winning round'), ('avgLossTurn', 'Avg losing round')]:
        da = next(x for x in sa['decks'] if x['deck'] == sa['yourDeck'])
        db = next(x for x in sb['decks'] if x['deck'] == sb['yourDeck'])
        p(f"| {label} | {da[k]} | {db[k]} |")
    ea, eb = sa['yourMana'].get('engine', {}), sb['yourMana'].get('engine', {})
    for k, label in [('pctGamesCommanderActivated', '% games Irulan activated'), ('avgCommanderActivations', 'Irulan activations / game'),
                     ('avgFirstActivationTurn', 'First activation (own turn)'), ('avgCommanderLeftBattlefield', 'Irulan removed / game'),
                     ('avgDrain', 'Life drained from opponents / game')]:
        p(f"| {label} | {ea.get(k)} | {eb.get(k)} |")
    ma, mb = sa['yourMana'], sb['yourMana']
    for k, label in [('avgCommanderTurn', 'Irulan first cast (own turn)'), ('pctMulliganed', '% mulligan'),
                     ('pctStuckOn3OrFewerLandsTurn5', '% stuck on <=3 lands T5'), ('avgCardsDrawn', 'Cards drawn / game')]:
        p(f"| {label} | {ma.get(k)} | {mb.get(k)} |")

    common = [g for g in ga if g in gb and ga[g]['seat2_deck'] == gb[g]['seat2_deck'] and ga[g]['seat3_deck'] == gb[g]['seat3_deck']
              and not ga[g]['error'] and not gb[g]['error']]
    both = sum(1 for g in common if ga[g]['winner_seat'] == '1' and gb[g]['winner_seat'] == '1')
    only_a = sum(1 for g in common if ga[g]['winner_seat'] == '1' and gb[g]['winner_seat'] != '1')
    only_b = sum(1 for g in common if ga[g]['winner_seat'] != '1' and gb[g]['winner_seat'] == '1')
    p(f"\nSame opponents in {len(common)} games: both won {both}, only {sa['yourDeck']} won {only_a}, only {sb['yourDeck']} won {only_b}.")
    if only_a + only_b:
        z = (only_b - only_a) / math.sqrt(only_a + only_b)
        p(f"Difference {only_b - only_a:+d} games (z = {z:+.2f}; |z| > 2 would be a clear difference, below 1 is noise).")

    p("\n## By own turn (A / B)\n\n| Turn | % Irulan out | % Irulan protected | Avg punishers out | Avg lands |\n|---|---|---|---|---|")
    for ta, tb in zip(ma['byTurn'], mb['byTurn']):
        p(f"| {ta['turn']} | {ta.get('pctCommanderOut')} / {tb.get('pctCommanderOut')} | {ta.get('pctCommanderProtected')} / "
          f"{tb.get('pctCommanderProtected')} | {ta.get('avgPunishers')} / {tb.get('avgPunishers')} | {ta['avgLands']} / {tb['avgLands']} |")

    p(f"\n## Drain sources, life per game (A / B)\n\n| Card | {sa['yourDeck']} | {sb['yourDeck']} |\n|---|---|---|")
    da = {x['card']: x['perGame'] for x in ea.get('drainBy', [])}
    db = {x['card']: x['perGame'] for x in eb.get('drainBy', [])}
    for c in sorted(set(da) | set(db), key=lambda c: -(da.get(c, 0) + db.get(c, 0))):
        p(f"| {c} | {da.get(c, '-')} | {db.get(c, '-')} |")

    for s, cards, label in [(sa, ca, sa['yourDeck']), (sb, cb, sb['yourDeck'])]:
        dead = [f"{c} (drawn {r['games_seen']}x)" for c, r in cards.items()
                if r['games_cast'] == '0' and int(r['games_seen']) >= 10 and not any(x in c for x in
                   ('Island', 'Plains', 'Swamp', 'Tower', 'Temple', 'Wastes', 'Caves', 'Chapel', 'Catacomb', 'Fortress', 'River', 'Orchard',
                    'Beach', 'Marsh', 'Sanctum', 'Stream', 'Hollow', 'Bog', 'Hall'))]
        p(f"\nNever cast by the AI in {label}: " + (', '.join(dead) if dead else 'none'))
    text = '\n'.join(out)
    print(text)
    if md:
        open(md, 'w', encoding='utf-8').write(text + '\n')


if __name__ == '__main__':
    args = [x for x in sys.argv[1:] if not x.startswith('--md')]
    md = sys.argv[sys.argv.index('--md') + 1] if '--md' in sys.argv else None
    if md in args:
        args.remove(md)
    main(args[0], args[1], md)
