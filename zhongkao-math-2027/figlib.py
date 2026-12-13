"""figlib — a tiny helper for drawing exam-style geometry / function figures as SVG.

Coordinates are mathematical (x to the right, y up); `unit` is the number of
SVG px per unit.  Labels use the KaTeX fonts (letters italic, digits upright) so
figures match the formulas in the running text.
"""
import math
import re

INK = "#1a1a1a"
GRID = "#c9ced6"
SOFT = "#5b6573"
ACCENT = "#1f4e79"
FILL = "#e9eff7"


def P(x, y):
    return (float(x), float(y))


def add(a, b):
    return (a[0] + b[0], a[1] + b[1])


def sub(a, b):
    return (a[0] - b[0], a[1] - b[1])


def mul(a, k):
    return (a[0] * k, a[1] * k)


def dist(a, b):
    return math.hypot(a[0] - b[0], a[1] - b[1])


def unitv(a):
    n = math.hypot(a[0], a[1])
    return (a[0] / n, a[1] / n)


def mid(a, b):
    return ((a[0] + b[0]) / 2, (a[1] + b[1]) / 2)


def lerp(a, b, t):
    return (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t)


def rot(p, deg, c=(0.0, 0.0)):
    """Rotate p about c by deg degrees counter-clockwise."""
    t = math.radians(deg)
    x, y = p[0] - c[0], p[1] - c[1]
    return (c[0] + x * math.cos(t) - y * math.sin(t), c[1] + x * math.sin(t) + y * math.cos(t))


def polar(c, r, deg):
    t = math.radians(deg)
    return (c[0] + r * math.cos(t), c[1] + r * math.sin(t))


def foot(p, a, b):
    """Foot of the perpendicular from p to line ab."""
    d = sub(b, a)
    t = ((p[0] - a[0]) * d[0] + (p[1] - a[1]) * d[1]) / (d[0] ** 2 + d[1] ** 2)
    return (a[0] + d[0] * t, a[1] + d[1] * t)


def reflect(p, a, b):
    f = foot(p, a, b)
    return (2 * f[0] - p[0], 2 * f[1] - p[1])


def inter(a, b, c, d):
    """Intersection of line ab with line cd."""
    x1, y1, x2, y2 = a[0], a[1], b[0], b[1]
    x3, y3, x4, y4 = c[0], c[1], d[0], d[1]
    den = (x1 - x2) * (y3 - y4) - (y1 - y2) * (x3 - x4)
    px = ((x1 * y2 - y1 * x2) * (x3 - x4) - (x1 - x2) * (x3 * y4 - y3 * x4)) / den
    py = ((x1 * y2 - y1 * x2) * (y3 - y4) - (y1 - y2) * (x3 * y4 - y3 * x4)) / den
    return (px, py)


def line_circle(a, b, o, r):
    """Intersections of line ab with circle (o, r), ordered along a->b."""
    d = unitv(sub(b, a))
    f = sub(a, o)
    bq = 2 * (f[0] * d[0] + f[1] * d[1])
    cq = f[0] ** 2 + f[1] ** 2 - r * r
    disc = bq * bq - 4 * cq
    if disc < -1e-9:
        return []
    disc = max(disc, 0.0)
    t1 = (-bq - math.sqrt(disc)) / 2
    t2 = (-bq + math.sqrt(disc)) / 2
    return [add(a, mul(d, t1)), add(a, mul(d, t2))]


def circumcenter(a, b, c):
    d = 2 * (a[0] * (b[1] - c[1]) + b[0] * (c[1] - a[1]) + c[0] * (a[1] - b[1]))
    ux = ((a[0] ** 2 + a[1] ** 2) * (b[1] - c[1]) + (b[0] ** 2 + b[1] ** 2) * (c[1] - a[1])
          + (c[0] ** 2 + c[1] ** 2) * (a[1] - b[1])) / d
    uy = ((a[0] ** 2 + a[1] ** 2) * (c[0] - b[0]) + (b[0] ** 2 + b[1] ** 2) * (a[0] - c[0])
          + (c[0] ** 2 + c[1] ** 2) * (b[0] - a[0])) / d
    return (ux, uy)


_DIRS = {"e": 0, "ne": 45, "n": 90, "nw": 135, "w": 180, "sw": 225, "s": 270, "se": 315}

_CJK = re.compile(r"[⺀-鿿＀-￯　-〿]")


def _esc(s):
    return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")


def _runs(s):
    """Split a label into (kind, text) runs; kind in mi (italic), mn (upright), cn (CJK),
    sub, sup.  Markup: _x or _{..} subscript, ^x or ^{..} superscript, ' -> prime."""
    out = []
    i = 0
    while i < len(s):
        ch = s[i]
        if ch in "_^" and i + 1 < len(s):
            kind = "sub" if ch == "_" else "sup"
            if s[i + 1] == "{":
                j = s.index("}", i)
                out.append((kind, s[i + 2:j]))
                i = j + 1
            else:
                out.append((kind, s[i + 1]))
                i += 2
            continue
        if ch == "'":
            out.append(("mn", "′"))
        elif ch.isalpha() and not _CJK.match(ch):
            out.append(("mi", ch))
        elif _CJK.match(ch):
            out.append(("cn", ch))
        else:
            out.append(("mn", ch))
        i += 1
    merged = []
    for k, t in out:
        if merged and merged[-1][0] == k and k in ("mi", "mn", "cn"):
            merged[-1] = (k, merged[-1][1] + t)
        else:
            merged.append((k, t))
    return merged


_FONT = {
    "mi": 'font-family="KaTeX_Math" font-style="italic"',
    "mn": 'font-family="KaTeX_Main"',
    "cn": 'font-family="Noto Sans SC, Noto Sans CJK SC"',
}


def _kind(ch):
    if _CJK.match(ch):
        return "cn"
    if ch.isalpha():
        return "mi"
    return "mn"


def _tspans(s, upright=False, fs=13.0):
    parts = []
    back = 0.0  # baseline shift (px) to undo on the next run
    for k, t in _runs(s):
        if k in ("sub", "sup"):
            dy = (0.26 if k == "sub" else -0.40) * fs
            inner = "".join(
                '<tspan %s>%s</tspan>' % (_FONT["mn" if (upright and _kind(c) == "mi") else _kind(c)], _esc(c))
                for c in t)
            parts.append('<tspan dy="%.2f" font-size="%.1f">%s</tspan>' % (dy + back, fs * 0.72, inner))
            back = -dy
        else:
            kk = "mn" if (upright and k == "mi") else k
            dyattr = ' dy="%.2f"' % back if back else ""
            parts.append('<tspan %s%s>%s</tspan>' % (_FONT[kk], dyattr, _esc(t)))
            back = 0.0
    return "".join(parts)


def _textw(s, fs):
    w = 0.0
    for k, t in _runs(s):
        f = 0.72 if k in ("sub", "sup") else 1.0
        for c in t:
            w += fs * f * (1.0 if _CJK.match(c) else 0.56)
    return w


class Fig:
    def __init__(self, unit=30, pad=6, fs=13, sw=1.15):
        self.u = unit
        self.pad = pad
        self.fs = fs
        self.sw = sw
        self.items = []
        self.bb = [1e9, 1e9, -1e9, -1e9]

    # ---- coordinate helpers -------------------------------------------------
    def X(self, p):
        return (p[0] * self.u, -p[1] * self.u)

    def _ext(self, x, y, m=0.0):
        b = self.bb
        b[0] = min(b[0], x - m)
        b[1] = min(b[1], y - m)
        b[2] = max(b[2], x + m)
        b[3] = max(b[3], y + m)

    def _style(self, color, w, dash, fill="none", cap="round"):
        s = 'fill="%s" stroke="%s" stroke-width="%.2f" stroke-linecap="%s" stroke-linejoin="round"' % (
            fill, color, self.sw if w is None else w, cap)
        if dash:
            s += ' stroke-dasharray="%s"' % ("4 3" if dash is True else dash)
        return s

    # ---- primitives ---------------------------------------------------------
    def seg(self, a, b, dash=None, color=INK, w=None):
        x1, y1 = self.X(a)
        x2, y2 = self.X(b)
        self._ext(x1, y1, 1)
        self._ext(x2, y2, 1)
        self.items.append('<line x1="%.2f" y1="%.2f" x2="%.2f" y2="%.2f" %s/>' % (
            x1, y1, x2, y2, self._style(color, w, dash)))
        return self

    def segs(self, *pairs, **kw):
        for a, b in pairs:
            self.seg(a, b, **kw)
        return self

    def line(self, a, b, ea=0.5, eb=0.5, **kw):
        """Segment ab extended by ea beyond a and eb beyond b (in units)."""
        d = unitv(sub(b, a))
        return self.seg(sub(a, mul(d, ea)), add(b, mul(d, eb)), **kw)

    def ray(self, a, b, eb=0.6, **kw):
        return self.line(a, b, ea=0, eb=eb, **kw)

    def poly(self, pts, fill="none", dash=None, color=INK, w=None, close=True, opacity=None):
        q = [self.X(p) for p in pts]
        for x, y in q:
            self._ext(x, y, 1)
        tag = "polygon" if close else "polyline"
        op = ' fill-opacity="%.2f"' % opacity if opacity is not None else ""
        self.items.append('<%s points="%s" %s%s/>' % (
            tag, " ".join("%.2f,%.2f" % p for p in q), self._style(color, w, dash, fill), op))
        return self

    def circle(self, o, r, dash=None, color=INK, w=None, fill="none"):
        x, y = self.X(o)
        R = r * self.u
        self._ext(x - R, y - R, 1)
        self._ext(x + R, y + R, 1)
        self.items.append('<circle cx="%.2f" cy="%.2f" r="%.2f" %s/>' % (x, y, R, self._style(color, w, dash, fill)))
        return self

    def arc(self, o, r, a0, a1, dash=None, color=INK, w=None):
        """Arc of circle (o, r) from angle a0 to a1 (degrees, counter-clockwise, a1 > a0)."""
        n = max(8, int(abs(a1 - a0) / 3))
        pts = [polar(o, r, a0 + (a1 - a0) * i / n) for i in range(n + 1)]
        return self.poly(pts, close=False, dash=dash, color=color, w=w)

    def dot(self, p, r=1.9, color=INK, hollow=False):
        x, y = self.X(p)
        self._ext(x, y, r + 1)
        if hollow:
            self.items.append('<circle cx="%.2f" cy="%.2f" r="%.2f" fill="#fff" stroke="%s" stroke-width="1"/>' % (x, y, r + 0.6, color))
        else:
            self.items.append('<circle cx="%.2f" cy="%.2f" r="%.2f" fill="%s"/>' % (x, y, r, color))
        return self

    def dots(self, *pts, **kw):
        for p in pts:
            self.dot(p, **kw)
        return self

    def text(self, p, s, pos=None, d=None, fs=None, color=INK, upright=False, anchor="middle", bold=False):
        """Draw text centred at p, or offset from p towards `pos` (compass name or degrees)."""
        fs = fs or self.fs
        x, y = self.X(p)
        if pos is not None:
            ang = _DIRS[pos] if isinstance(pos, str) else pos
            dd = (fs * 0.82) if d is None else d
            x += dd * math.cos(math.radians(ang))
            y -= dd * math.sin(math.radians(ang))
        w = _textw(s, fs)
        if anchor == "middle":
            self._ext(x - w / 2, y - fs * 0.6)
            self._ext(x + w / 2, y + fs * 0.6)
        elif anchor == "start":
            self._ext(x, y - fs * 0.6)
            self._ext(x + w, y + fs * 0.6)
        else:
            self._ext(x - w, y - fs * 0.6)
            self._ext(x, y + fs * 0.6)
        wt = ' font-weight="bold"' if bold else ""
        self.items.append('<text x="%.2f" y="%.2f" font-size="%.1f" fill="%s" text-anchor="%s" dominant-baseline="central"%s>%s</text>' % (
            x, y, fs, color, anchor, wt, _tspans(s, upright, fs)))
        return self

    def label(self, p, s, pos="ne", d=None, **kw):
        return self.text(p, s, pos=pos, d=d, **kw)

    def pt(self, p, s, pos="ne", d=None, dot=True, **kw):
        if dot:
            self.dot(p)
        return self.text(p, s, pos=pos, d=d, **kw)

    def labels(self, spec, dot=False):
        """spec: iterable of (point, text, pos)"""
        for it in spec:
            self.pt(it[0], it[1], it[2], dot=dot, **(it[3] if len(it) > 3 else {}))
        return self

    # ---- marks --------------------------------------------------------------
    def right_angle(self, o, a, b, s=0.22, color=INK):
        """Right-angle mark at vertex o between rays oa and ob."""
        da = mul(unitv(sub(a, o)), s)
        db = mul(unitv(sub(b, o)), s)
        return self.poly([add(o, da), add(add(o, da), db), add(o, db)], close=False, color=color, w=0.9)

    def angle(self, o, a, b, r=0.42, label=None, n=1, ld=None, color=INK, fs=None):
        """Angle mark at o from ray oa to ray ob (the smaller angle).  n arcs."""
        a0 = math.degrees(math.atan2(a[1] - o[1], a[0] - o[0]))
        a1 = math.degrees(math.atan2(b[1] - o[1], b[0] - o[0]))
        dlt = (a1 - a0) % 360
        if dlt > 180:
            a0, a1 = a1, a0
            dlt = 360 - dlt
        for i in range(n):
            self.arc(o, r + 0.07 * i, a0, a0 + dlt, color=color, w=0.9)
        if label:
            mdeg = a0 + dlt / 2
            rr = (r + 0.07 * (n - 1)) + (0.30 if ld is None else ld)
            self.text(polar(o, rr, mdeg), label, fs=fs or self.fs * 0.92, color=color)
        return self

    def tick(self, a, b, n=1, s=0.12, t=0.5, color=INK):
        """n short strokes across segment ab at parameter t (equal-length marks)."""
        m = lerp(a, b, t)
        d = unitv(sub(b, a))
        nrm = (-d[1], d[0])
        for i in range(n):
            off = (i - (n - 1) / 2) * 0.09
            c = add(m, mul(d, off))
            self.seg(add(c, mul(nrm, s)), sub(c, mul(nrm, s)), color=color, w=0.9)
        return self

    def arrow(self, a, b, color=INK, w=None, head=7.0, dash=None):
        self.seg(a, b, color=color, w=w, dash=dash)
        x1, y1 = self.X(a)
        x2, y2 = self.X(b)
        ang = math.atan2(y2 - y1, x2 - x1)
        pts = []
        for da in (math.radians(160), 0, math.radians(-160)):
            if da == 0:
                pts.append((x2, y2))
            else:
                pts.append((x2 + head * math.cos(ang + da), y2 + head * math.sin(ang + da)))
        self.items.append('<polygon points="%s" fill="%s" stroke="%s" stroke-width="0.6" stroke-linejoin="round"/>' % (
            " ".join("%.2f,%.2f" % p for p in [pts[0], pts[1], pts[2]]), color, color))
        return self

    # ---- coordinate systems ---------------------------------------------------
    def axes(self, x0, x1, y0, y1, xt=None, yt=None, grid=False, origin=True, xl="x", yl="y", tick=0.07,
             nums=True, numfs=None, step=1):
        """Axes with arrow heads.  xt / yt: iterables of tick positions to mark (None = integers)."""
        numfs = numfs or self.fs * 0.82
        if grid:
            gx = math.ceil(x0)
            while gx <= math.floor(x1):
                self.seg((gx, y0), (gx, y1), color=GRID, w=0.6)
                gx += step
            gy = math.ceil(y0)
            while gy <= math.floor(y1):
                self.seg((x0, gy), (x1, gy), color=GRID, w=0.6)
                gy += step
        ex = 0.45
        self.arrow((x0 - 0.1, 0), (x1 + ex, 0), w=1.0)
        self.arrow((0, y0 - 0.1), (0, y1 + ex), w=1.0)
        self.text((x1 + ex, 0), xl, pos="s", d=numfs * 0.95, fs=self.fs)
        self.text((0, y1 + ex), yl, pos="w", d=numfs * 0.9, fs=self.fs)
        if origin:
            self.text((0, 0), "O", pos="sw", d=numfs * 0.95, fs=self.fs)
        if xt is None:
            xt = [i for i in range(math.ceil(x0), math.floor(x1) + 1) if i != 0]
        if yt is None:
            yt = [i for i in range(math.ceil(y0), math.floor(y1) + 1) if i != 0]
        for t in xt:
            self.seg((t, 0), (t, tick), w=0.9)
            if nums:
                self.text((t, 0), _num(t), pos="s", d=numfs * 0.95, fs=numfs)
        for t in yt:
            self.seg((0, t), (tick, t), w=0.9)
            if nums:
                self.text((0, t), _num(t), pos="w", d=numfs * 0.85 + (numfs * 0.25 if t < 0 else 0), fs=numfs)
        return self

    def plot(self, f, x0, x1, n=240, ymin=None, ymax=None, color=INK, w=None, dash=None):
        cur = []
        for i in range(n + 1):
            x = x0 + (x1 - x0) * i / n
            try:
                y = f(x)
            except (ZeroDivisionError, ValueError):
                y = None
            ok = y is not None and (ymin is None or y >= ymin - 1e-9) and (ymax is None or y <= ymax + 1e-9)
            if ok:
                cur.append((x, y))
            else:
                if len(cur) > 1:
                    self.poly(cur, close=False, color=color, w=w, dash=dash)
                cur = []
        if len(cur) > 1:
            self.poly(cur, close=False, color=color, w=w, dash=dash)
        return self

    def gridpaper(self, x0, y0, x1, y1, step=1, color=GRID, border=True):
        x = x0
        while x <= x1 + 1e-9:
            self.seg((x, y0), (x, y1), color=color, w=0.6)
            x += step
        y = y0
        while y <= y1 + 1e-9:
            self.seg((x0, y), (x1, y), color=color, w=0.6)
            y += step
        return self

    def rect(self, a, b, fill="none", color=INK, w=None, dash=None):
        return self.poly([a, (b[0], a[1]), b, (a[0], b[1])], fill=fill, color=color, w=w, dash=dash)

    def raw(self, s):
        self.items.append(s)
        return self

    # ---- output -------------------------------------------------------------
    def svg(self, scale=1.0):
        b = self.bb
        x0, y0 = b[0] - self.pad, b[1] - self.pad
        w, h = b[2] - b[0] + 2 * self.pad, b[3] - b[1] + 2 * self.pad
        return ('<svg xmlns="http://www.w3.org/2000/svg" viewBox="%.2f %.2f %.2f %.2f" width="%.1f" height="%.1f" '
                'data-w="%.1f">%s</svg>') % (x0, y0, w, h, w * scale, h * scale, w * scale, "".join(self.items))

    def save(self, path, scale=1.0):
        with open(path, "w", encoding="utf-8") as fh:
            fh.write(self.svg(scale))
        return self


def _num(t):
    if abs(t - round(t)) < 1e-9:
        t = int(round(t))
    s = str(t)
    return s.replace("-", "−")
