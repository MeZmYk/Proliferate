"""Custom brand capitals (set: A D E F I L N O P R T, plus spark/counter marks): cap height 100, baseline y=100. Glyphic display caps with
cupped wedge serifs, classical stroke contrast (thick right/diagonal strokes, hairline joins)."""
from geom import PB, poly, rect, orient, tf_shapes, mat_t

H = 100.0
T = 12.5        # thick vertical stem
TN = 5.6        # thin vertical (N)
DTHK = 15.5     # thick diagonal, horizontal measure
DTHN = 6.4      # thin diagonal, horizontal measure
S = 6.6         # serif reach (outer)
SI = 5.0        # serif reach (inner / counter side)
SH = 10.5       # serif height
TIP = 1.5       # serif tip thickness


def serif(exl, exr, sl, sr, y, d):
    """Cupped wedge serif. exl/exr: functions y->x of the stem edges. d=+1 foot (grows up), -1 head."""
    yt, yh = y - d * TIP, y - d * SH
    pb = PB()
    if sl > 0:
        pb.M(exl(y) - sl, y).L(exl(y) - sl, yt).Q(exl(yt), yt, exl(yh), yh)
    else:
        pb.M(exl(y), y).L(exl(yh), yh)
    if sr > 0:
        pb.L(exr(yh), yh).Q(exr(yt), yt, exr(y) + sr, yt).L(exr(y) + sr, y)
    else:
        pb.L(exr(yh), yh).L(exr(y), y)
    return pb.Z().shape()


def vert(x0, x1):
    return (lambda y: x0), (lambda y: x1)


# --------------------------------------------------------------------------- L
def glyph_L(foot_to=None):
    """foot_to: extend the foot to x (shared ground with next letter) and drop the beak."""
    sh = [rect(0, 0, T, H)]
    l, r = vert(0, T)
    sh.append(serif(l, r, S, S, 0, -1))
    sh.append(serif(l, r, S, 0, H, +1))
    fb = 7.0
    if foot_to is None:
        X = 55.0
        sh.append(rect(T - 1, H - fb, X - 9 - (T - 1), fb))
        # beak serif rising from the foot end
        sh.append(PB().M(X, H).L(X, H - 21).L(X - 1.3, H - 21)
                  .Q(X - 1.3, H - fb, X - 12, H - fb).L(X - 12, H).Z().shape())
    else:
        sh.append(rect(T - 1, H - fb, foot_to - (T - 1), fb))
    return sh, 55.0


# --------------------------------------------------------------------------- A
def glyph_A(variant='plain'):
    W, ax, ay = 73.0, 36.5, -3.0
    k = (ax - 0) / (H - ay)
    xlo = lambda y: (H - y) * k
    xli = lambda y: (H - y) * k + DTHN
    xro = lambda y: W - (H - y) * k
    xri = lambda y: W - (H - y) * k - DTHK
    # inner apex
    yi = H - (W - DTHK - DTHN) / (2 * k)
    xi = xli(yi)
    sh = []
    if variant == 'shard':
        cut = 16.0
        sh.append(poly([(0, H), (xlo(cut), cut), (xro(cut), cut), (W, H), (W - DTHK, H), (xi, yi), (DTHN, H)]))
        # detached falling shard above the cut apex
        cx = (xlo(cut) + xro(cut)) / 2
        sh.append(poly([(cx, -22.0), (cx + 6.2, -6.5), (cx, 9.5), (cx - 6.2, -6.5)]))
    else:
        sh.append(poly([(0, H), (ax, ay), (W, H), (W - DTHK, H), (xi, yi), (DTHN, H)]))
    yb0, yb1 = 63.0, 68.6
    if variant == 'horizon':
        yb0, yb1 = 64.0, 68.4
        sh.append(rect(xlo(yb1) - 9, yb0, xro(yb1) + 9 - (xlo(yb1) - 9), yb1 - yb0))
    else:
        sh.append(rect(xli(yb0) - 1, yb0, xri(yb1) + 1 - (xli(yb0) - 1), yb1 - yb0))
    sh.append(serif(xlo, xli, S, SI, H, +1))
    sh.append(serif(xri, xro, SI, S, H, +1))
    return sh, W


# --------------------------------------------------------------------------- N
def glyph_N():
    W = 76.0
    sh = [rect(0, 0, TN, H),
          poly([(0, 0), (16.5, 0), (W, H), (W - 16.5, H)]),
          rect(W - TN, 0, TN, H)]
    l, r = vert(0, TN)
    sh.append(serif(l, r, S, SI, H, +1))
    sh.append(serif(lambda y: 0, lambda y: 16.5 + y * (W - 16.5) / H, S, 0, 0, -1))
    l2, r2 = vert(W - TN, W)
    sh.append(serif(l2, r2, SI, S, 0, -1))
    return sh, W


# --------------------------------------------------------------------------- D
def glyph_D():
    cx, rx, ry = 35.0, 45.0, 50.0
    side, tb = 14.5, 6.0
    K = 0.5523
    pb = PB().M(0, 0).L(cx, 0)
    pb.C(cx + rx * K, 0, cx + rx, H / 2 - ry * K, cx + rx, H / 2)
    pb.C(cx + rx, H / 2 + ry * K, cx + rx * K, H, cx, H)
    pb.L(0, H).Z()
    irx, iry = rx - side, ry - tb
    pb.M(T, tb).L(cx, tb)
    pb.C(cx + irx * K, tb, cx + irx, H / 2 - iry * K, cx + irx, H / 2)
    pb.C(cx + irx, H / 2 + iry * K, cx + irx * K, H - tb, cx, H - tb)
    pb.L(T, H - tb).Z()
    sh = [pb.shape()]
    l, r = vert(0, T)
    sh.append(serif(l, r, S, 0, 0, -1))
    sh.append(serif(l, r, S, 0, H, +1))
    return sh, cx + rx


# --------------------------------------------------------------------------- F
def glyph_F():
    sh = [rect(0, 0, T, H)]
    X = 55.0
    ta = 6.6
    sh.append(rect(T - 1, 0, X - 12 - (T - 1), ta))
    sh.append(PB().M(X, 0).L(X, 22).L(X - 1.3, 22).Q(X - 1.3, ta, X - 12, ta).L(X - 12, 0).Z().shape())
    # middle arm with a small double spur
    y0, y1, mx = 46.0, 52.0, 45.0
    sh.append(rect(T - 1, y0, mx - 8 - (T - 1), y1 - y0))
    sh.append(PB().M(mx, y0 - 8).L(mx, y1 + 8).L(mx - 1.1, y1 + 8).Q(mx - 1.1, y1, mx - 8, y1)
              .L(mx - 8, y0).Q(mx - 1.1, y0, mx - 1.1, y0 - 8).Z().shape())
    l, r = vert(0, T)
    sh.append(serif(l, r, S, 0, 0, -1))
    sh.append(serif(l, r, S, S, H, +1))
    return sh, X


# --------------------------------------------------------------------------- marks
def diamond(cx, cy, hw, hh):
    return poly([(cx, cy - hh), (cx + hw, cy), (cx, cy + hh), (cx - hw, cy)])


def spark(cx, cy, r, f=0.16):
    """four-point spark with gently concave sides"""
    c = r * f
    return (PB().M(cx, cy - r).Q(cx + c, cy - c, cx + r, cy).Q(cx + c, cy + c, cx, cy + r)
            .Q(cx - c, cy + c, cx - r, cy).Q(cx - c, cy - c, cx, cy - r).Z().shape())


# --------------------------------------------------------------------------- I
def glyph_I(variant='plain'):
    sh = [rect(0, 0, T, H)]
    l, r = vert(0, T)
    sh.append(serif(l, r, S, S, H, +1))
    if variant == 'spark':
        sh.append(spark(T / 2, -21.0, 11.5))
        sh.append(serif(l, r, S, S, 0, -1))
    else:
        sh.append(serif(l, r, S, S, 0, -1))
    return sh, T


# --------------------------------------------------------------------------- E
def glyph_E():
    sh = [rect(0, 0, T, H)]
    X = 54.0
    ta = 6.6
    sh.append(rect(T - 1, 0, X - 12 - (T - 1), ta))
    sh.append(PB().M(X, 0).L(X, 22).L(X - 1.3, 22).Q(X - 1.3, ta, X - 12, ta).L(X - 12, 0).Z().shape())
    y0, y1, mx = 46.0, 52.0, 44.0
    sh.append(rect(T - 1, y0, mx - 8 - (T - 1), y1 - y0))
    sh.append(PB().M(mx, y0 - 8).L(mx, y1 + 8).L(mx - 1.1, y1 + 8).Q(mx - 1.1, y1, mx - 8, y1)
              .L(mx - 8, y0).Q(mx - 1.1, y0, mx - 1.1, y0 - 8).Z().shape())
    fb, XB = 7.0, 58.0
    sh.append(rect(T - 1, H - fb, XB - 12 - (T - 1), fb))
    sh.append(PB().M(XB, H).L(XB, H - 24).L(XB - 1.3, H - 24)
              .Q(XB - 1.3, H - fb, XB - 13, H - fb).L(XB - 13, H).Z().shape())
    l, r = vert(0, T)
    sh.append(serif(l, r, S, 0, 0, -1))
    sh.append(serif(l, r, S, 0, H, +1))
    return sh, XB


# --------------------------------------------------------------------------- T
def glyph_T():
    W = 70.0
    ta = 6.6
    sh = [rect(11, 0, W - 22, ta)]
    for X, d in ((0.0, 1), (W, -1)):
        sh.append(PB().M(X, 0).L(X, 23).L(X + d * 1.3, 23).Q(X + d * 1.3, ta, X + d * 12, ta)
                  .L(X + d * 12, 0).Z().shape())
    x0 = W / 2 - T / 2
    sh.append(rect(x0, 0, T, H))
    l, r = vert(x0, x0 + T)
    sh.append(serif(l, r, S, S, H, +1))
    return sh, W


# --------------------------------------------------------------------------- P / R
def _bowl(cx, rx, yb, side, tb):
    """stem-attached bowl from y=0 to y=yb (outer); returns shape"""
    K = 0.5523
    ry = yb / 2
    pb = PB().M(0, 0).L(cx, 0)
    pb.C(cx + rx * K, 0, cx + rx, ry - ry * K, cx + rx, ry)
    pb.C(cx + rx, ry + ry * K, cx + rx * K, yb, cx, yb)
    pb.L(0, yb).Z()
    irx, iry = rx - side, ry - tb
    pb.M(T, tb).L(cx, tb)
    pb.C(cx + irx * K, tb, cx + irx, ry - iry * K, cx + irx, ry)
    pb.C(cx + irx, ry + iry * K, cx + irx * K, yb - tb, cx, yb - tb)
    pb.L(T, yb - tb).Z()
    return pb.shape()


def glyph_P(variant='plain'):
    sh = [rect(0, 0, T, H), _bowl(30.0, 35.0, 57.0, 14.0, 6.0)]
    l, r = vert(0, T)
    sh.append(serif(l, r, S, 0, 0, -1))
    sh.append(serif(l, r, S, S, H, +1))
    if variant == 'spark':
        sh.append(diamond(39.5, 28.5, 5.6, 9.0))
    return sh, 65.0


def glyph_R():
    sh = [rect(0, 0, T, H), _bowl(28.0, 33.0, 54.0, 13.5, 6.0)]
    l, r = vert(0, T)
    sh.append(serif(l, r, S, 0, 0, -1))
    sh.append(serif(l, r, S, S, H, +1))
    # straight Trajan leg, thick, flaring into a tail at the baseline
    x_top, y_top, x_bot = 25.0, 49.0, 63.0
    lw = 15.0
    sh.append(poly([(x_top, y_top), (x_top + lw, y_top), (x_bot + lw, H), (x_bot, H)]))
    k = (x_bot - x_top) / (H - y_top)
    sh.append(serif(lambda y: x_top + (y - y_top) * k, lambda y: x_top + lw + (y - y_top) * k, SI - 1, S + 1, H, +1))
    return sh, x_bot + lw


# --------------------------------------------------------------------------- O
def glyph_O(variant='plain'):
    from geom import circle_sub, tf_shape, mat_r
    rx, ry, ov = 46.0, 51.5, 1.5
    cx, cy = rx, 50.0
    outer = circle_sub(cx, cy, rx, ry)
    inner = tf_shape([circle_sub(cx, cy, rx - 15.5, ry - 6.6)], mat_r(-13, cx, cy))[0]
    sh = [orient([outer, inner])]
    if variant == 'counter':
        sh.append(diamond(cx, cy, 6.8, 10.5))
    elif variant == 'pip':
        sh.append(orient([circle_sub(cx, cy, 6.2)]))
    return sh, 2 * rx


# --------------------------------------------------------------------------- word
GLYPHS = {'A': glyph_A, 'D': glyph_D, 'E': glyph_E, 'F': glyph_F, 'I': glyph_I, 'L': glyph_L,
          'N': glyph_N, 'O': glyph_O, 'P': glyph_P, 'R': glyph_R, 'T': glyph_T}

# origin-to-origin advances, optically kerned by eye on rendered proofs
ADV = {'PR': 86.0, 'RO': 81.5, 'OL': 106.0, 'LI': 67.0, 'IF': 39.0, 'FE': 68.0, 'ER': 72.0,
       'RA': 89.0, 'AT': 64.0, 'TE': 82.5}


def setword(text='PROLIFERATE', signature='plain', adv=None):
    """signature: plain | counter (diamond counter in the O) | pip (dot in the O) | spark (spark over the I)"""
    adv = adv or ADV
    x, out = 0.0, []
    for i, ch in enumerate(text):
        if ch == 'O':
            g, w = glyph_O({'counter': 'counter', 'pip': 'pip'}.get(signature, 'plain'))
        elif ch == 'I':
            g, w = glyph_I('spark' if signature == 'spark' else 'plain')
        else:
            g, w = GLYPHS[ch]()
        out += tf_shapes(g, mat_t(x, 0))
        if i < len(text) - 1:
            x += adv[ch + text[i + 1]]
    return out
