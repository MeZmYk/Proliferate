"""Price a deck list with Scryfall's public data: cheapest current USD (non-foil) printing of each card.

Usage: python tools/price-deck.py my-decks/deck.txt [more names...]
Prices are TCGplayer market prices as Scryfall reports them (updated daily). Basic lands are counted as $0.
Results are cached in tools/.price-cache.json for 24 hours.
"""
import json
import os
import re
import sys
import time
import urllib.parse
import urllib.error
import urllib.request

CACHE = os.path.join(os.path.dirname(os.path.abspath(__file__)), '.price-cache.json')
BASICS = {'Island', 'Plains', 'Swamp', 'Mountain', 'Forest', 'Wastes'}
HEADERS = {'User-Agent': 'mtgsim-deck-pricer/1.0', 'Accept': 'application/json'}


def load_cache():
    try:
        c = json.load(open(CACHE, encoding='utf-8'))
        return {k: v for k, v in c.items() if v.get('usd') is not None and time.time() - v['t'] < 86400}
    except Exception:
        return {}


def cheapest(name, cache):
    if name in BASICS:
        return 0.0, 'basic'
    if name in cache:
        return cache[name]['usd'], cache[name]['set']
    q = urllib.parse.quote(f'!"{name}" game:paper')
    url = f'https://api.scryfall.com/cards/search?q={q}&unique=prints&order=usd&dir=asc'
    best, where = None, None
    try:
        while url:
            for attempt in range(6):
                try:
                    data = json.load(urllib.request.urlopen(urllib.request.Request(url, headers=HEADERS), timeout=20))
                    break
                except urllib.error.HTTPError as e:
                    if e.code != 429 or attempt == 5:
                        raise
                    time.sleep(2 * (attempt + 1))   # Scryfall asks clients to back off
            for card in data.get('data', []):
                usd = card.get('prices', {}).get('usd')
                if usd and (best is None or float(usd) < best):
                    best, where = float(usd), card.get('set', '').upper()
            url = data.get('next_page') if best is None else None
            time.sleep(0.5)
    except Exception as e:
        print(f'  ! {name}: {e}', file=sys.stderr)
    if best is not None:
        cache[name] = {'usd': best, 'set': where, 't': time.time()}
    return best, where


def read_list(path):
    cards = []
    for line in open(path, encoding='utf-8'):
        line = line.strip()
        m = re.match(r'^(\d+)x?\s+(.+?)(\s+\([A-Za-z0-9]+\).*)?$', line)
        if m and not line.startswith('//'):
            cards.append((int(m.group(1)), m.group(2).strip()))
    return cards


def main(args):
    cache = load_cache()
    if len(args) == 1 and os.path.isfile(args[0]):
        cards = read_list(args[0])
    else:
        cards = [(1, a) for a in args]
    rows, total, missing = [], 0.0, []
    for n, name in cards:
        usd, where = cheapest(name, cache)
        if usd is None:
            missing.append(name)
            continue
        rows.append((usd * n, n, name, where))
        total += usd * n
    json.dump(cache, open(CACHE, 'w', encoding='utf-8'))
    rows.sort(reverse=True)
    for cost, n, name, where in rows:
        if cost > 0:
            print(f'{cost:8.2f}  {name} ({where})' + (f' x{n}' if n > 1 else ''))
    print(f'TOTAL ${total:.2f} for {sum(n for n, _ in cards)} cards' + (f'; no price found: {missing}' if missing else ''))


if __name__ == '__main__':
    main(sys.argv[1:])
