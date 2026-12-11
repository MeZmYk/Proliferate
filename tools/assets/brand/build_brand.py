"""Build the Proliferate brand kit (SVG + PNG + ICO) from one geometry source.

  python tools/assets/brand/build_brand.py

Writes SVGs to bridge/web/app/assets/brand/ and PNG/ICO renders to tools/assets/brand/.
Pure Python + Pillow; no font or cairo dependency (all letterforms are paths)."""
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from PIL import Image  # noqa: E402
from geom import (shapes_d, bbox, raster, rrect, rrect_sub, orient, tf_shapes, mat_t, mat_s,  # noqa: E402
                  mat_mul, fnum)
from wordmark import setword  # noqa: E402
from symbols import CONCEPTS  # noqa: E402

ROOT = os.path.abspath(os.path.join(HERE, '..', '..', '..'))
SVG_DIR = os.path.join(ROOT, 'bridge', 'web', 'app', 'assets', 'brand')
PNG_DIR = HERE
NAME = 'proliferate'

GOLD_STOPS = [(0, '#ffe6ad'), (0.5, '#f4b860'), (1, '#c08440')]
BRONZE = '#a8712f'
LIGHT, LIGHT_SHADE = '#efe8d6', '#bdb5a2'
TINTS = ['#f2e8c9', '#98c1dc', '#ad9cbc', '#e79a78', '#98c8a0']     # muted five (top, clockwise)
TSHADE = ['#d6cba8', '#7ea7c4', '#9483a9', '#cf8262', '#7fb089']
SIGNATURE = {'bloom': 'counter', 'crystal': 'spark', 'ripple': 'pip', 'monogram': 'counter'}


# ------------------------------------------------------------------ paint resolution
def resolve(layers, variant):
    """role -> paint for a colour variant. 'G' = gold gradient."""
    out = []
    for shapes, role in layers:
        if variant == 'mono':
            p = 'currentColor'
        elif variant == 'light':
            p = LIGHT_SHADE if role == 'shade' or role.startswith('s') else LIGHT
        elif variant == 'gold':
            p = BRONZE if role == 'shade' or role.startswith('s') else 'G'
        else:  # color
            if role == 'main':
                p = 'G'
            elif role == 'shade':
                p = BRONZE
            elif role[0] == 't':
                p = TINTS[int(role[1:])]
            else:
                p = TSHADE[int(role[1:])]
        out.append((shapes, p))
    return out


def group(layers):
    """merge consecutive same-paint layers -> fewer paths"""
    out = []
    for shapes, p in layers:
        if out and out[-1][1] == p:
            out[-1] = (out[-1][0] + shapes, p)
        else:
            out.append((list(shapes), p))
    return out


# ------------------------------------------------------------------ SVG writer
def svg(view, items, title, extra_defs=''):
    """items: list of (layers_resolved, y0, y1) gradient range per item"""
    vx, vy, vw, vh = view
    defs, body = [], []
    gid = 0
    for layers, y0, y1, *pre in items:
        gname = None
        for shapes, p in group(layers):
            if p == 'G' and gname is None:
                gname = 'g%d' % gid
                gid += 1
                stops = ''.join('<stop offset="%s" stop-color="%s"/>' % (fnum(o), c) for o, c in GOLD_STOPS)
                defs.append('<linearGradient id="%s" x1="0" y1="%s" x2="0" y2="%s" gradientUnits="userSpaceOnUse">%s</linearGradient>'
                            % (gname, fnum(y0), fnum(y1), stops))
            fill = 'url(#%s)' % gname if p == 'G' else p
            body.append('<path fill="%s" d="%s"/>' % (fill, shapes_d(shapes)))
    d = '<defs>%s%s</defs>' % (''.join(defs), extra_defs) if (defs or extra_defs) else ''
    return ('<svg xmlns="http://www.w3.org/2000/svg" viewBox="%s %s %s %s" role="img" aria-label="%s">%s%s</svg>\n'
            % (fnum(vx), fnum(vy), fnum(vw), fnum(vh), title, d, ''.join(body)))


def write(path, text):
    with open(path, 'w', encoding='utf-8', newline='\n') as f:
        f.write(text)


# ------------------------------------------------------------------ helpers
def all_shapes(layers):
    return [s for shapes, _ in layers for s in shapes]


def fit(layers, box, square=True):
    """scale+translate layers so their bbox fits centred in box (x, y, w, h)."""
    x0, y0, x1, y1 = bbox(all_shapes(layers))
    bx, by, bw, bh = box
    s = min(bw / (x1 - x0), bh / (y1 - y0))
    m = mat_mul(mat_t(bx + (bw - (x1 - x0) * s) / 2, by + (bh - (y1 - y0) * s) / 2), mat_mul(mat_s(s), mat_t(-x0, -y0)))
    return [(tf_shapes(sh, m), role) for sh, role in layers]


TILE = [(0, '#1a2440'), (1, '#080b16')]


def tile_layers(small):
    if small:
        bg = rrect(0, 0, 256, 256, 52)
        return [([bg], ('grad', TILE, 0, 256))], None
    bg = rrect(8, 8, 240, 240, 54)
    edge = orient([rrect_sub(8, 8, 240, 240, 54), rrect_sub(11.5, 11.5, 233, 233, 50.5)])
    return [([bg], ('grad', TILE, 8, 248))], edge


def raster_paint(layers, y0, y1):
    out = []
    for shapes, p in layers:
        if p == 'G':
            out.append((shapes, ('grad', GOLD_STOPS, y0, y1), 1))
        elif p == 'currentColor':
            out.append((shapes, '#000000', 1))
        else:
            out.append((shapes, p, 1))
    return out


# ------------------------------------------------------------------ build
def build():
    os.makedirs(SVG_DIR, exist_ok=True)
    report = {}
    for slug, title, desc, fn in CONCEPTS:
        base = '%s-%s' % (NAME, slug)
        full = fn(False)
        small = fn(True)
        # ---- symbol-only (fit 0..256 with 8 margin)
        sym = fit(full, (8, 8, 240, 240))
        sx0, sy0, sx1, sy1 = bbox(all_shapes(sym))
        for v in ('color', 'gold', 'light', 'mono'):
            r = resolve(sym, v)
            write(os.path.join(SVG_DIR, '%s-symbol-%s.svg' % (base, v)),
                  svg((0, 0, 256, 256), [(r, sy0, sy1)], 'Proliferate'))
        # ---- app icon tiles
        icon_full = fit(full, (50, 50, 156, 156))
        icon_small = fit(small, (30, 30, 196, 196))
        for tag, lay, sm in (('icon', icon_full, False), ('icon-small', icon_small, True)):
            bgl, edge = tile_layers(sm)
            y0, y1 = bbox(all_shapes(lay))[1], bbox(all_shapes(lay))[3]
            r = resolve(lay, 'color')
            tile_grad = '<linearGradient id="bg" x1="0" y1="0" x2="0" y2="256" gradientUnits="userSpaceOnUse"><stop offset="0" stop-color="%s"/><stop offset="1" stop-color="%s"/></linearGradient>' % (TILE[0][1], TILE[1][1])
            bgpath = '<path fill="url(#bg)" d="%s"/>' % shapes_d(bgl[0][0])
            edgepath = ('<path fill="%s" fill-opacity=".55" d="%s"/>' % (BRONZE, shapes_d([edge]))) if edge else ''
            doc = svg((0, 0, 256, 256), [(r, y0, y1)], 'Proliferate', extra_defs=tile_grad)
            doc = doc.replace('</defs>', '</defs>' + bgpath + edgepath, 1)
            write(os.path.join(SVG_DIR, '%s-%s.svg' % (base, tag)), doc)
            # rasters
            rl = [(bgl[0][0], bgl[0][1], 1)]
            if edge:
                rl.append(([edge], BRONZE, 0.55))
            rl += raster_paint(r, y0, y1)
            sizes = (16, 20, 24) if sm else (32, 40, 48, 64, 128, 256)
            for px in sizes:
                im = raster(rl, px, (0, 0, 256, 256), ss=max(4, 512 // px))
                report.setdefault(slug, {})[px] = im
        # ---- wordmark
        sig = SIGNATURE[slug]
        wm = setword('PROLIFERATE', sig)
        wx0, wy0, wx1, wy1 = bbox(wm)
        pad = 4
        for v in ('gold', 'light', 'mono'):
            p = {'gold': 'G', 'light': LIGHT, 'mono': 'currentColor'}[v]
            write(os.path.join(SVG_DIR, '%s-wordmark-%s.svg' % (base, v)),
                  svg((wx0 - pad, min(wy0, -3) - pad, wx1 - wx0 + 2 * pad, 100 - min(wy0, -3) + 2 * pad),
                      [([(wm, p)], -3, 100)], 'Proliferate'))
        # ---- lockups
        for kind in ('h', 'stacked'):
            if kind == 'h':
                sh_ = 172.0
                symL = fit(full, (wx0 - 56 - sh_, 50 - sh_ / 2, sh_, sh_))
                bx0, by0, bx1, by1 = bbox(all_shapes(symL))
                vb = (bx0 - 12, min(by0, wy0) - 12, wx1 - bx0 + 24, max(by1, 100) - min(by0, wy0) + 24)
            else:
                sh_ = 250.0
                cx = (wx0 + wx1) / 2
                symL = fit(full, (cx - sh_ / 2, wy0 - 70 - sh_, sh_, sh_))
                bx0, by0, bx1, by1 = bbox(all_shapes(symL))
                vb = (wx0 - 12, by0 - 12, wx1 - wx0 + 24, 100 - by0 + 24)
            for v in ('color', 'gold', 'light', 'mono'):
                wp = {'color': 'G', 'gold': 'G', 'light': LIGHT, 'mono': 'currentColor'}[v]
                items = [(resolve(symL, v), by0, by1), ([(wm, wp)], -3, 100)]
                write(os.path.join(SVG_DIR, '%s-lockup-%s-%s.svg' % (base, kind, v)), svg(vb, items, 'Proliferate'))
        # ---- PNG + ICO
        ims = report[slug]
        for px in (16, 32, 48, 256):
            ims[px].save(os.path.join(PNG_DIR, '%s-%d.png' % (base, px)))
        ico_sizes = [16, 20, 24, 32, 40, 48, 64, 128, 256]
        big = ims[256]
        big.save(os.path.join(PNG_DIR, '%s.ico' % base), sizes=[(s, s) for s in ico_sizes],
                 append_images=[ims[s] for s in ico_sizes if s != 256])
        # 4x nearest-neighbour proofs of the small sizes for review
        proof = Image.new('RGBA', (16 * 8 + 24 * 8 + 32 * 8 + 48, 32 * 8), (6, 8, 15, 255))
        x = 0
        for px in (16, 24, 32):
            proof.alpha_composite(ims[px].resize((px * 8, px * 8), Image.NEAREST), (x, 0))
            x += px * 8 + 16
        proof.save(os.path.join(PNG_DIR, '%s-smallproof.png' % base))
    return report


if __name__ == '__main__':
    build()
    print('ok')
