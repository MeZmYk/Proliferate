"""Proliferate symbol concepts on a 256 grid (centre 128,128).
Each concept returns layers [(shapes, role)] where role is a paint role resolved per colour variant:
  'main'  primary metal, 'shade' secondary/shadow facet, 'tN' (t0..t4) five muted tints (colour variant only)."""
import math
from geom import (PB, poly, circle, ring, arc_band, inset, tf_shapes, mat_r, mat_t, mat_s, mat_mul,
                  orient, circle_sub)
from wordmark import glyph_P, diamond, spark

C = 128.0


def polar(r, deg, cx=C, cy=C):
    a = math.radians(deg)
    return (cx + r * math.cos(a), cy + r * math.sin(a))


def faceted_diamond(cx, cy, hw, hh, gap, angle=0.0):
    """rhombus split into 4 facets (lit: upper-left & lower-right... see roles)."""
    top, rgt, bot, lft = (cx, cy - hh), (cx + hw, cy), (cx, cy + hh), (cx - hw, cy)
    ctr = (cx, cy)
    tris = {'ul': [lft, top, ctr], 'ur': [top, rgt, ctr], 'lr': [rgt, bot, ctr], 'll': [bot, lft, ctr]}
    out = {}
    for k, t in tris.items():
        p = inset(t, [0, gap / 2, gap / 2]) if gap else t
        sh = poly(p)
        if angle:
            sh = tf_shapes([sh], mat_r(angle, cx, cy))[0]
        out[k] = sh
    return out


def kite(cx, cy, r_in, r_mid, r_out, half_w, deg):
    """radial kite pointing outward along deg, split lengthwise into two facets."""
    a = math.radians(deg)
    ux, uy = math.cos(a), math.sin(a)
    vx, vy = -uy, ux
    pin = (cx + ux * r_in, cy + uy * r_in)
    pout = (cx + ux * r_out, cy + uy * r_out)
    m = (cx + ux * r_mid, cy + uy * r_mid)
    pl = (m[0] + vx * half_w, m[1] + vy * half_w)
    pr = (m[0] - vx * half_w, m[1] - vy * half_w)
    return pin, pl, pout, pr


# ============================================================ 1  COUNTER BLOOM
def bloom(small=False):
    """One seed counter, five counters spreading around it on an orbit."""
    L = []
    if small:
        L.append(([diamond(C, C, 40, 52)], 'main'))
        for k in range(5):
            p = polar(92, -90 + 72 * k)
            sh = tf_shapes([diamond(p[0], p[1], 21, 21)], mat_r(45, *p))
            L.append((sh, 't%d' % k))
        return L
    f = faceted_diamond(C, C, 34, 47, 3.4)
    L.append(([f['ul'], f['lr']], 'main'))
    L.append(([f['ur'], f['ll']], 'shade'))
    R = 88.0
    # orbit: arc segments between the five counters
    for k in range(5):
        a0 = -90 + 72 * k + 15.5
        L.append(([arc_band(C, C, R, 5.5, a0, a0 + 72 - 31)], 'main'))
    for k in range(5):
        deg = -90 + 72 * k
        p = polar(R, deg)
        hw, hh = 14.0, 20.0
        a = [(p[0], p[1] - hh), (p[0], p[1] + hh), (p[0] - hw, p[1])]
        b = [(p[0], p[1] - hh), (p[0] + hw, p[1]), (p[0], p[1] + hh)]
        m = mat_r(deg + 90, *p)
        L.append((tf_shapes([poly(a)], m), 't%d' % k))
        L.append((tf_shapes([poly(b)], m), 's%d' % k))
    return L


# ============================================================ 2  SEED CRYSTAL
def crystal(small=False):
    """A faceted pentagonal seed with five crystal shards growing out of its faces."""
    L = []
    gap = 0 if small else 3.4
    core_r = 46 if small else 38
    pent = [polar(core_r, -90 + 72 * k) for k in range(5)]
    if small:
        L.append(([poly(pent)], 'main'))
    else:
        ctr = (C, C)
        for k in range(5):
            tri = [pent[k], pent[(k + 1) % 5], ctr]
            role = 'main' if k in (0, 4, 2) else 'shade'
            role = ['main', 'shade', 'main', 'shade', 'main'][k]
            L.append(([poly(inset(tri, [0, gap / 2, gap / 2]))], role))
    for k in range(5):
        deg = -90 + 36 + 72 * k   # out of each face
        if small:
            pin, pl, pout, pr = kite(C, C, core_r * 0.809 + 16, 70, 124, 22, deg)
            L.append(([poly([pin, pl, pout, pr])], 't%d' % k))
        else:
            pin, pl, pout, pr = kite(C, C, core_r * 0.809 + 10, 60, 120, 15.5, deg)
            L.append(([poly([pin, pl, pout])], 't%d' % k))
            L.append(([poly([pin, pout, pr])], 's%d' % k))
    return L


# ============================================================ 3  RIPPLE
def ripple(small=False):
    """A centre counter whose influence spreads in rings; the outer ring breaks into five counters."""
    L = []
    if small:
        L.append(([diamond(C, C, 30, 38)], 'main'))
        L.append(([ring(C, C, 64, 20)], 'main'))
        for k in range(5):
            p = polar(106, -90 + 72 * k)
            L.append(([circle(p[0], p[1], 15)], 't%d' % k))
        return L
    f = faceted_diamond(C, C, 20, 28, 2.6)
    L.append(([f['ul'], f['lr']], 'main'))
    L.append(([f['ur'], f['ll']], 'shade'))
    L.append(([ring(C, C, 56, 9)], 'main'))
    R2 = 96.0
    for k in range(5):
        a0 = -90 + 72 * k
        L.append(([arc_band(C, C, R2, 9, a0 + 13, a0 + 72 - 13)], 'main'))
        p = polar(R2, a0)
        L.append(([circle(p[0], p[1], 8.5)], 't%d' % k))
    return L


# ============================================================ 4  P MONOGRAM
def monogram(small=False):
    """The wordmark's P whose bowl holds a counter; at small sizes the counter IS the bowl's hole."""
    if small:
        x = 64.0
        pb = PB().M(x, 28).L(x + 70, 28)
        pb.arc(x + 70, 28 + 56, 56, 56, -90, 90)
        pb.L(x + 44, 140).L(x + 44, 228).L(x, 228).Z()
        # diamond-shaped counter
        cx, cy = x + 72, 84
        pb.M(cx, cy - 30).L(cx - 18, cy).L(cx, cy + 30).L(cx + 18, cy).Z()
        return [([pb.shape()], 'main')]
    g, w = glyph_P('spark')
    # seal ring around the letter, centred on the P's optical centre
    return [(g[:4] + [ring(31.0, 50.0, 76.0, 4.2)], 'main'), ([g[4]], 't0')]


CONCEPTS = [
    ('bloom', 'Counter Bloom', 'A faceted seed counter with five counters spreading on an orbit around it.', bloom),
    ('crystal', 'Seed Crystal', 'A pentagonal seed crystal multiplying into five faceted shards.', crystal),
    ('ripple', 'Ripple', 'A centre counter radiating rings; the outer ring breaks into five counters.', ripple),
    ('monogram', 'P Monogram', 'A seal: the wordmark P holding a counter-diamond in its bowl; at 16 px its counter becomes the diamond.', monogram),
]
