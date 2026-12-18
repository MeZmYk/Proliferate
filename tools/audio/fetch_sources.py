# Fetches CC0 source recordings for render_sfx_samples.py. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.  Standard library only.
#   python -I tools/audio/fetch_sources.py search OUT.json "query" [...]        (CC0-filtered Freesound search, max 8 s)
#   python -I tools/audio/fetch_sources.py get id [id ...]                       (verify CC0 on the sound page, download)
#   python -I tools/audio/fetch_sources.py kenney [pack ...]                     (Kenney CC0 audio packs, audio-only extract)
#   python -I tools/audio/fetch_sources.py pack user pack_id                     (list a Freesound pack's sounds)
# Freesound: no account and no API key - only the public HQ preview files on cdn.freesound.org that each sound's page
# links to; every sound page is checked for the "Creative Commons 0" licence before its preview is downloaded.
# Downloads go to tools/audio/sources/freesound/<id>_<user>.<ext>; tools/audio/sources/freesound/index.json records
# id, title, author, licence, page URL, file URL and the download date (SOURCES.md is written from it).
# Downloaded files are only ever read as audio data (decoded by ffmpeg); nothing downloaded is executed.
import html
import json
import os
import re
import sys
import time
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
DEST = os.path.join(HERE, 'sources', 'freesound')
INDEX = os.path.join(DEST, 'index.json')
UA = {'User-Agent': 'Mozilla/5.0 (sound-design research; CC0 previews)'}


def fetch(url, binary=False):
    req = urllib.request.Request(url, headers=UA)
    with urllib.request.urlopen(req, timeout=60) as r:
        data = r.read()
    return data if binary else data.decode('utf-8', 'replace')


def players(t):
    out = []
    for m in re.finditer(r'class="bw-player"(.*?)tabindex', t, re.S):
        a = m.group(1)
        g = lambda k: (re.search(k + r'="([^"]*)"', a) or [None, ''])[1]
        out.append(dict(id=int(g('data-sound-id')), user=g('data-username'), uid=g('data-user-id'),
                        title=html.unescape(g('data-title')), dur=float(g('data-duration') or 0),
                        dl=int(g('data-num-downloads') or 0), sr=g('data-samplerate')))
    return out


def pack(user, pid, pages=6):
    """List a pack's sounds (licence is still checked per sound by get())."""
    seen = []
    for page in range(1, pages + 1):
        p = players(fetch(f'https://freesound.org/people/{user}/packs/{pid}/?page={page}'))
        new = [s for s in p if s['id'] not in {x['id'] for x in seen}]
        if not new:
            break
        seen += new
        time.sleep(0.8)
    for s in seen:
        print(f'   {s["id"]:>7} {s["dur"]:5.2f}s {s["title"][:90]}')


def search(out, queries, maxdur=8.0, pages=2):
    res = {}
    for q in queries:
        found = []
        for page in range(1, pages + 1):
            f = f'license:"Creative Commons 0" duration:[0 TO {maxdur}]'
            url = 'https://freesound.org/search/?' + urllib.parse.urlencode({'q': q, 'f': f, 's': 'Downloads (most first)', 'page': page})
            found += players(fetch(url))
            time.sleep(1.0)
        res[q] = found
        print(f'{q!r}: {len(found)}')
        for s in found[:15]:
            print(f'   {s["id"]:>7} {s["dur"]:5.2f}s dl{s["dl"]:>6} {s["user"][:16]:16s} {s["title"][:70]}')
    with open(out, 'w', encoding='utf-8') as fh:
        json.dump(res, fh, indent=1)


def get(ids):
    os.makedirs(DEST, exist_ok=True)
    idx = json.load(open(INDEX, encoding='utf-8')) if os.path.exists(INDEX) else {}
    for sid in ids:
        if str(sid) in idx and os.path.exists(os.path.join(DEST, idx[str(sid)]['file'])):
            print('have', sid); continue
        # the sound page: /sounds/<id>/ redirects to /people/<user>/sounds/<id>/
        req = urllib.request.Request(f'https://freesound.org/s/{sid}/', headers=UA)
        with urllib.request.urlopen(req, timeout=60) as r:
            page_url = r.geturl()
            t = r.read().decode('utf-8', 'replace')
        lic = re.search(r'href="(https?://creativecommons\.org/[^"]+)"[^>]*>([^<]+)</a>', t)
        if not lic or 'publicdomain/zero' not in lic.group(1) or 'Creative Commons 0' not in lic.group(2):
            print('SKIP (not CC0):', sid, lic.group(0) if lic else None); continue
        title = html.unescape((re.search(r'<title>Freesound - (.*?)</title>', t, re.S) or [None, str(sid)])[1]).strip()
        user = re.search(r'/people/([^/]+)/sounds/', page_url).group(1)
        prev = sorted(set(re.findall(r'https://cdn\.freesound\.org/previews/\d+/\d+_\d+-hq\.mp3', t)))
        if not prev:
            print('SKIP (no hq preview):', sid); continue
        url, ext = prev[0], 'mp3'                   # the HQ mp3 (~128 kbps) is the preview each page links to
        data = fetch(url, binary=True)
        fn = f'{sid}_{re.sub(r"[^A-Za-z0-9_-]", "", user)[:24]}.{ext}'
        with open(os.path.join(DEST, fn), 'wb') as fh:
            fh.write(data)
        idx[str(sid)] = dict(id=sid, title=title, author=user, license='CC0 1.0 (Creative Commons 0)', license_url=lic.group(1),
                             page=page_url, url=url, file=fn, bytes=len(data), date=time.strftime('%Y-%m-%d'))
        print(f'got {sid} {len(data) / 1024:.0f} KiB  {user}: {title}')
        with open(INDEX, 'w', encoding='utf-8') as fh:
            json.dump(idx, fh, indent=1)
        time.sleep(1.0)


# Kenney audio packs (CC0): the asset page's "Continue without donating" link asks kenney.nl/download-link/<hex id>
# for a fresh signed URL. Each pack goes to its own folder; only Audio/*.ogg and License.txt are extracted (no .url
# shortcuts or anything else from the archive), with a path check so nothing can be written outside the folder.
KENNEY = ['casino-audio', 'impact-sounds', 'rpg-audio', 'ui-audio']


def kenney(packs=None):
    import zipfile
    for p in packs or KENNEY:
        d = os.path.join(HERE, 'sources', f'kenney_{p}')
        os.makedirs(d, exist_ok=True)
        z = os.path.join(d, f'kenney_{p}.zip')
        if not os.path.exists(z):
            hexid = f'assets/{p}'.encode().hex()
            req = urllib.request.Request(f'https://kenney.nl/download-link/{hexid}', headers={**UA, 'Referer': f'https://kenney.nl/assets/{p}'})
            with urllib.request.urlopen(req, timeout=60) as r:
                url = json.loads(r.read().decode())['url']
            req = urllib.request.Request(url, headers={**UA, 'Referer': f'https://kenney.nl/assets/{p}'})
            with urllib.request.urlopen(req, timeout=120) as r, open(z, 'wb') as fh:
                fh.write(r.read())
        x = os.path.join(d, 'x')
        with zipfile.ZipFile(z) as zf:
            for m in zf.namelist():
                if not (re.fullmatch(r'Audio/[A-Za-z0-9_.-]+\.ogg', m) or m == 'License.txt'):
                    continue
                dest = os.path.abspath(os.path.join(x, m))
                if not dest.startswith(os.path.abspath(x) + os.sep):
                    continue
                os.makedirs(os.path.dirname(dest), exist_ok=True)
                with zf.open(m) as src, open(dest, 'wb') as out:
                    out.write(src.read())
        print('kenney', p, len(os.listdir(os.path.join(x, 'Audio'))), 'files')


if __name__ == '__main__':
    if sys.argv[1] == 'kenney':
        kenney(sys.argv[2:] or None)
    elif sys.argv[1] == 'search':
        search(sys.argv[2], sys.argv[3:])
    elif sys.argv[1] == 'pack':
        pack(sys.argv[2], int(sys.argv[3]))
    elif sys.argv[1] == 'get':
        get([int(a) for a in sys.argv[2:]])
