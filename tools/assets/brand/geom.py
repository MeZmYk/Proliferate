"""Tiny vector toolkit for the Landfall brand: one geometry source -> SVG paths + Pillow rasters.

Shapes are lists of closed subpaths; a subpath is a list of segments
('L', p0, p1) | ('Q', p0, c, p1) | ('C', p0, c1, c2, p1).
Inside a shape the outer contour is CW and holes CCW, so a whole layer can be
emitted as ONE nonzero-fill <path>, and rasterised as (xor within shape, union across shapes).
"""
import math
from PIL import Image, ImageDraw, ImageChops


# ---------------------------------------------------------------- builder
class PB:
    def __init__(self):
        self.subs, self.segs, self.cur, self.start = [], None, None, None

    def M(self, x, y):
        if self.segs:
            self.Z()
        self.start = self.cur = (float(x), float(y))
        self.segs = []
        return self

    def L(self, x, y):
        p = (float(x), float(y))
        if p != self.cur:
            self.segs.append(('L', self.cur, p))
        self.cur = p
        return self

    def Q(self, cx, cy, x, y):
        p = (float(x), float(y))
        self.segs.append(('Q', self.cur, (float(cx), float(cy)), p))
        self.cur = p
        return self

    def C(self, c1x, c1y, c2x, c2y, x, y):
        p = (float(x), float(y))
        self.segs.append(('C', self.cur, (float(c1x), float(c1y)), (float(c2x), float(c2y)), p))
        self.cur = p
        return self

    def arc(self, cx, cy, rx, ry, a0, a1):
        """Elliptical arc from angle a0 to a1 (degrees, y-down screen coords)."""
        n = max(1, int(math.ceil(abs(a1 - a0) / 90.0 - 1e-9)))
        t0 = math.radians(a0)
        dt = math.radians(a1 - a0) / n
        p0 = (cx + rx * math.cos(t0), cy + ry * math.sin(t0))
        if self.segs is None:
            self.M(*p0)
        else:
            self.L(*p0)
        for i in range(n):
            ta, tb = t0 + i * dt, t0 + (i + 1) * dt
            al = 4.0 / 3.0 * math.tan((tb - ta) / 4.0)
            pa = (cx + rx * math.cos(ta), cy + ry * math.sin(ta))
            pb = (cx + rx * math.cos(tb), cy + ry * math.sin(tb))
            c1 = (pa[0] - al * rx * math.sin(ta), pa[1] + al * ry * math.cos(ta))
            c2 = (pb[0] + al * rx * math.sin(tb), pb[1] - al * ry * math.cos(tb))
            self.C(c1[0], c1[1], c2[0], c2[1], pb[0], pb[1])
        return self

    def Z(self):
        if self.segs is None:
            return self
        if self.cur != self.start:
            self.segs.append(('L', self.cur, self.start))
        if self.segs:
            self.subs.append(self.segs)
        self.segs, self.cur = None, self.start
        return self

    def shape(self):
        if self.segs:
            self.Z()
        return orient(self.subs)


# ---------------------------------------------------------------- flatten / orient
def _bez(seg, t):
    if seg[0] == 'Q':
        _, a, c, b = seg
        u = 1 - t
        return (u * u * a[0] + 2 * u * t * c[0] + t * t * b[0], u * u * a[1] + 2 * u * t * c[1] + t * t * b[1])
    _, a, c1, c2, b = seg
    u = 1 - t
    return (u ** 3 * a[0] + 3 * u * u * t * c1[0] + 3 * u * t * t * c2[0] + t ** 3 * b[0],
            u ** 3 * a[1] + 3 * u * u * t * c1[1] + 3 * u * t * t * c2[1] + t ** 3 * b[1])


def flatten_sub(sub, tol=1.0):
    pts = [sub[0][1]]
    for seg in sub:
        if seg[0] == 'L':
            pts.append(seg[2])
        else:
            ctrl = seg[1:]
            ln = sum(math.dist(ctrl[i], ctrl[i + 1]) for i in range(len(ctrl) - 1))
            n = max(6, min(160, int(ln / tol) + 1))
            for i in range(1, n + 1):
                pts.append(_bez(seg, i / n))
    return pts


def area(pts):
    return 0.5 * sum(pts[i][0] * pts[(i + 1) % len(pts)][1] - pts[(i + 1) % len(pts)][0] * pts[i][1]
                     for i in range(len(pts)))


def rev_sub(sub):
    out = []
    for seg in reversed(sub):
        if seg[0] == 'L':
            out.append(('L', seg[2], seg[1]))
        elif seg[0] == 'Q':
            out.append(('Q', seg[3], seg[2], seg[1]))
        else:
            out.append(('C', seg[4], seg[3], seg[2], seg[1]))
    return out


def orient(subs):
    if not subs:
        return subs
    areas = [area(flatten_sub(s, 2)) for s in subs]
    outer = max(range(len(subs)), key=lambda i: abs(areas[i]))
    res = []
    for i, s in enumerate(subs):
        want_pos = (i == outer)
        if (areas[i] > 0) != want_pos:
            s = rev_sub(s)
        res.append(s)
    # outer first
    res.insert(0, res.pop(outer))
    return res


# ---------------------------------------------------------------- transforms
def mat_t(tx, ty):
    return (1, 0, 0, 1, tx, ty)


def mat_s(sx, sy=None):
    return (sx, 0, 0, sx if sy is None else sy, 0, 0)


def mat_r(deg, cx=0, cy=0):
    a = math.radians(deg)
    c, s = math.cos(a), math.sin(a)
    return (c, s, -s, c, cx - c * cx + s * cy, cy - s * cx - c * cy)


def mat_mul(m2, m1):
    """apply m1 then m2"""
    a1, b1, c1, d1, e1, f1 = m1
    a2, b2, c2, d2, e2, f2 = m2
    return (a2 * a1 + c2 * b1, b2 * a1 + d2 * b1, a2 * c1 + c2 * d1, b2 * c1 + d2 * d1,
            a2 * e1 + c2 * f1 + e2, b2 * e1 + d2 * f1 + f2)


def tp(m, p):
    a, b, c, d, e, f = m
    return (a * p[0] + c * p[1] + e, b * p[0] + d * p[1] + f)


def tf_shape(shape, m):
    out = [[(seg[0],) + tuple(tp(m, p) for p in seg[1:]) for seg in sub] for sub in shape]
    if m[0] * m[3] - m[1] * m[2] < 0:  # mirrored: re-orient
        return orient(out)
    return out


def tf_shapes(shapes, m):
    return [tf_shape(s, m) for s in shapes]


# ---------------------------------------------------------------- primitives
def poly(pts):
    pb = PB().M(*pts[0])
    for p in pts[1:]:
        pb.L(*p)
    return pb.Z().shape()


def rect(x, y, w, h):
    return poly([(x, y), (x + w, y), (x + w, y + h), (x, y + h)])


def circle_sub(cx, cy, r, ry=None):
    return PB().arc(cx, cy, r, r if ry is None else ry, 0, 360).Z().subs[0]


def circle(cx, cy, r):
    return orient([circle_sub(cx, cy, r)])


def ring(cx, cy, r, w):
    return orient([circle_sub(cx, cy, r + w / 2), circle_sub(cx, cy, r - w / 2)])


def arc_band(cx, cy, r, w, a0, a1, ry=None, rw=None):
    """Butt-capped arc band; ry for elliptical, rw = radial width on y axis."""
    ry = r if ry is None else ry
    rw = w if rw is None else rw
    pb = PB().arc(cx, cy, r + w / 2, ry + rw / 2, a0, a1)
    pb.arc(cx, cy, r - w / 2, ry - rw / 2, a1, a0)
    return pb.Z().shape()


def rrect_sub(x, y, w, h, r):
    pb = PB().M(x + r, y).L(x + w - r, y)
    pb.arc(x + w - r, y + r, r, r, -90, 0).L(x + w, y + h - r)
    pb.arc(x + w - r, y + h - r, r, r, 0, 90).L(x + r, y + h)
    pb.arc(x + r, y + h - r, r, r, 90, 180).L(x, y + r)
    pb.arc(x + r, y + r, r, r, 180, 270)
    return pb.Z().subs[0]


def rrect(x, y, w, h, r):
    return orient([rrect_sub(x, y, w, h, r)])


def band(p0, p1, w, caps='butt'):
    dx, dy = p1[0] - p0[0], p1[1] - p0[1]
    L = math.hypot(dx, dy)
    nx, ny = -dy / L * w / 2, dx / L * w / 2
    if caps == 'round':
        a = math.degrees(math.atan2(ny, nx))
        pb = PB().M(p0[0] + nx, p0[1] + ny).L(p1[0] + nx, p1[1] + ny)
        pb.arc(p1[0], p1[1], w / 2, w / 2, a, a - 180)
        pb.L(p0[0] - nx, p0[1] - ny)
        pb.arc(p0[0], p0[1], w / 2, w / 2, a + 180, a)
        return pb.Z().shape()
    return poly([(p0[0] + nx, p0[1] + ny), (p1[0] + nx, p1[1] + ny), (p1[0] - nx, p1[1] - ny), (p0[0] - nx, p0[1] - ny)])


def stroke_polyline(pts, w, round_caps=True):
    """Offset a gently curving polyline into a single closed outline."""
    left, right = [], []
    n = len(pts)
    for i in range(n):
        a = pts[max(0, i - 1)]
        b = pts[min(n - 1, i + 1)]
        dx, dy = b[0] - a[0], b[1] - a[1]
        L = math.hypot(dx, dy)
        nx, ny = -dy / L * w / 2, dx / L * w / 2
        left.append((pts[i][0] + nx, pts[i][1] + ny))
        right.append((pts[i][0] - nx, pts[i][1] - ny))
    pb = PB().M(*left[0])
    for p in left[1:]:
        pb.L(*p)
    if round_caps:
        e, f = pts[-1], pts[-2]
        a = math.degrees(math.atan2(left[-1][1] - e[1], left[-1][0] - e[0]))
        pb.arc(e[0], e[1], w / 2, w / 2, a, a - 180)
    for p in reversed(right):
        pb.L(*p)
    if round_caps:
        s = pts[0]
        a = math.degrees(math.atan2(right[0][1] - s[1], right[0][0] - s[0]))
        pb.arc(s[0], s[1], w / 2, w / 2, a, a - 180)
    return pb.Z().shape()


def _isect(p1, d1, p2, d2):
    den = d1[0] * d2[1] - d1[1] * d2[0]
    t = ((p2[0] - p1[0]) * d2[1] - (p2[1] - p1[1]) * d2[0]) / den
    return (p1[0] + d1[0] * t, p1[1] + d1[1] * t)


def inset(pts, d):
    """Inset a convex polygon (any winding) by d (scalar or per-edge list; edge i = pts[i]->pts[i+1])."""
    n = len(pts)
    ds = d if isinstance(d, (list, tuple)) else [d] * n
    sgn = 1 if area(pts) > 0 else -1
    lines = []
    for i in range(n):
        a, b = pts[i], pts[(i + 1) % n]
        dx, dy = b[0] - a[0], b[1] - a[1]
        L = math.hypot(dx, dy)
        nx, ny = -dy / L * sgn, dx / L * sgn   # inward normal (y-down, area>0 = clockwise)
        lines.append(((a[0] + nx * ds[i], a[1] + ny * ds[i]), (dx, dy)))
    return [_isect(*lines[i - 1], *lines[i]) for i in range(n)]


# ---------------------------------------------------------------- SVG
def fnum(v):
    s = f"{v:.2f}".rstrip('0').rstrip('.')
    return '0' if s in ('-0', '') else s


def pt(p):
    return f"{fnum(p[0])} {fnum(p[1])}"


def shapes_d(shapes):
    out = []
    for shape in shapes:
        for sub in shape:
            parts = ['M' + pt(sub[0][1])]
            last = sub[-1]
            for i, seg in enumerate(sub):
                if seg[0] == 'L':
                    if i == len(sub) - 1 and seg[2] == sub[0][1]:
                        continue  # closed by Z
                    parts.append('L' + pt(seg[2]))
                elif seg[0] == 'Q':
                    parts.append('Q' + pt(seg[2]) + ' ' + pt(seg[3]))
                else:
                    parts.append('C' + pt(seg[2]) + ' ' + pt(seg[3]) + ' ' + pt(seg[4]))
            parts.append('Z')
            out.append(''.join(parts))
    return ''.join(out)


def bbox(shapes):
    xs, ys = [], []
    for shape in shapes:
        for sub in shape:
            for p in flatten_sub(sub, 2):
                xs.append(p[0]); ys.append(p[1])
    return min(xs), min(ys), max(xs), max(ys)


# ---------------------------------------------------------------- raster
def hex2rgb(h):
    h = h.lstrip('#')
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


def grad_img(W, H, stops, y0, y1, scale, oy):
    """vertical gradient defined in source units y0..y1 mapped to pixels."""
    strip = Image.new('RGB', (1, H))
    px = strip.load()
    for j in range(H):
        y = (j + 0.5) / scale + oy
        t = 0 if y1 == y0 else min(1, max(0, (y - y0) / (y1 - y0)))
        for k in range(len(stops) - 1):
            if t <= stops[k + 1][0] or k == len(stops) - 2:
                a, b = stops[k], stops[k + 1]
                u = 0 if b[0] == a[0] else min(1, max(0, (t - a[0]) / (b[0] - a[0])))
                ca, cb = hex2rgb(a[1]), hex2rgb(b[1])
                px[0, j] = tuple(int(round(ca[i] + (cb[i] - ca[i]) * u)) for i in range(3))
                break
    return strip.resize((W, H))


def raster(layers, size, view, ss=8, size_h=None):
    """layers: [(shapes, paint, opacity)], paint = '#hex' or ('grad', stops, y0, y1).
    view = (x, y, w, h) in source units."""
    vx, vy, vw, vh = view
    W = size * ss
    H = (size_h or int(round(size * vh / vw))) * ss
    sc = W / vw
    canvas = Image.new('RGBA', (W, H), (0, 0, 0, 0))
    for shapes, paint, op in layers:
        mask = Image.new('L', (W, H), 0)
        for shape in shapes:
            polys = [[((x - vx) * sc, (y - vy) * sc) for x, y in flatten_sub(sub, 2.0 / sc)] for sub in shape]
            xs = [p[0] for pl in polys for p in pl]
            ys = [p[1] for pl in polys for p in pl]
            bx0, by0 = max(0, int(min(xs)) - 2), max(0, int(min(ys)) - 2)
            bx1, by1 = min(W, int(max(xs)) + 3), min(H, int(max(ys)) + 3)
            if bx1 <= bx0 or by1 <= by0:
                continue
            bw, bh = bx1 - bx0, by1 - by0
            sm = Image.new('L', (bw, bh), 0)
            for pl in polys:
                m = Image.new('L', (bw, bh), 0)
                ImageDraw.Draw(m).polygon([(x - bx0, y - by0) for x, y in pl], fill=255)
                sm = ImageChops.difference(sm, m)
            region = mask.crop((bx0, by0, bx1, by1))
            mask.paste(ImageChops.lighter(region, sm), (bx0, by0))
        if op < 1:
            mask = mask.point(lambda v, o=op: int(v * o + 0.5))
        if isinstance(paint, tuple):
            fill = grad_img(W, H, paint[1], paint[2], paint[3], sc, vy)
        else:
            fill = Image.new('RGB', (W, H), hex2rgb(paint))
        fill = fill.convert('RGBA')
        fill.putalpha(mask)
        canvas = Image.alpha_composite(canvas, fill)
    return canvas.convert('RGBa').reduce(ss).convert('RGBA')
