#!/usr/bin/env python3
"""Generate all figures (figs/*.svg) used in the guide."""
import math
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from figlib import *  # noqa

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "figs")
os.makedirs(OUT, exist_ok=True)
FIGS = {}


def fig(name):
    def deco(fn):
        FIGS[name] = fn
        return fn
    return deco


# ============================ Chapter 6: 26 / 27 ============================
@fig("q26_dist")
def _():
    f = Fig(unit=26, fs=12)
    t = 1.2
    g = lambda x: 0.55 * (x - t) ** 2 - 0.6
    f.arrow((-2.3, 0), (4.9, 0), w=1.0)
    f.arrow((0, -1.2), (0, 4.3), w=1.0)
    f.text((4.9, 0), "x", pos="s", d=11)
    f.text((0, 4.3), "y", pos="w", d=10)
    f.text((0, 0), "O", pos="sw", d=11)
    f.plot(g, -1.75, 4.15)
    f.seg((t, -1.2), (t, 4.2), dash=True, color=SOFT, w=0.9)
    f.text((t, 4.2), "x=t", pos="n", d=9, fs=11)
    M, N = (-0.9, g(-0.9)), (2.6, g(2.6))
    f.seg(M, (t, M[1]), dash="2 2", color=ACCENT, w=0.9)
    f.seg(N, (t, N[1]), dash="2 2", color=ACCENT, w=0.9)
    f.pt(M, "M", "w", d=10)
    f.pt(N, "N", "e", d=10)
    f.text(mid(M, (t, M[1])), "|x_1−t|", pos="n", d=9, fs=10, color=ACCENT)
    f.text(mid(N, (t, N[1])), "|x_2−t|", pos="n", d=9, fs=10, color=ACCENT)
    return f


def _ex1_pts():
    A, B, C = P(-3, 0), P(3, 0), P(0, 3)
    D = P(-0.8, 0)
    E = rot(D, 90, C)
    N = mid(A, E)
    return A, B, C, D, E, N


@fig("g27_ex1")
def _():
    f = Fig(unit=27)
    A, B, C, D, E, N = _ex1_pts()
    f.poly([A, B, C])
    f.segs((C, D), (C, E), (B, E), (A, E), (C, N))
    f.right_angle(C, D, E, s=0.2)
    f.labels([(A, "A", "w"), (B, "B", "se"), (C, "C", "n"), (D, "D", "s"), (E, "E", "e"), (N, "N", "se", {"d": 9})])
    return f


@fig("g27_ex1s")
def _():
    f = Fig(unit=27)
    A, B, C, D, E, N = _ex1_pts()
    Pp = (2 * N[0] - C[0], 2 * N[1] - C[1])
    f.poly([A, B, C])
    f.segs((C, D), (C, E), (B, E), (A, E), (C, N))
    f.seg(N, Pp, dash=True, color=ACCENT)
    f.seg(A, Pp, dash=True, color=ACCENT)
    f.tick(C, N, 2).tick(N, Pp, 2).tick(A, N, 1).tick(N, E, 1)
    f.labels([(A, "A", "w"), (B, "B", "e"), (C, "C", "n"), (D, "D", "sw", {"d": 10}), (E, "E", "e"), (N, "N", "e", {"d": 9}),
              (Pp, "P", "s")])
    return f


def _ex2_base():
    al = 32.0
    B, C = P(-3, 0), P(3, 0)
    A = P(0, 3 * math.tan(math.radians(al)))
    return al, A, B, C


@fig("g27_ex2a")
def _():
    f = Fig(unit=24)
    al, A, B, C = _ex2_base()
    D = P(0, 0)
    E = rot(C, 2 * al, D)
    f.poly([A, B, C])
    f.seg(A, E).seg(D, E)
    f.angle(B, C, A, r=0.55, label="α", ld=0.34)
    f.angle(D, C, E, r=0.42, label="2α", ld=0.42)
    f.labels([(A, "A", "nw", {"d": 9}), (B, "B", "sw"), (C, "C", "se"), (D, "D", "s"), (E, "E", "n")])
    return f


def _ex2_gen():
    al, A, B, C = _ex2_base()
    D = P(-0.9, 0)
    E = rot(C, 2 * al, D)
    F = mid(B, E)
    G = (2 * F[0] - D[0], 2 * F[1] - D[1])
    return al, A, B, C, D, E, F, G


@fig("g27_ex2b")
def _():
    f = Fig(unit=24)
    al, A, B, C, D, E, F, G = _ex2_gen()
    f.poly([A, B, C])
    f.segs((D, E), (B, E), (A, F), (D, F))
    f.angle(B, C, A, r=0.55, label="α", ld=0.34)
    f.labels([(A, "A", "e", {"d": 9}), (B, "B", "sw"), (C, "C", "se"), (D, "D", "s"), (E, "E", "n"), (F, "F", "w", {"d": 9})])
    return f


@fig("g27_ex2s")
def _():
    f = Fig(unit=24)
    al, A, B, C, D, E, F, G = _ex2_gen()
    f.poly([A, B, C])
    f.segs((D, E), (B, E), (A, F), (D, F))
    for a, b in ((F, G), (B, G), (A, G), (A, D)):
        f.seg(a, b, dash=True, color=ACCENT)
    f.tick(D, F, 2).tick(F, G, 2).tick(B, F, 1).tick(F, E, 1)
    f.labels([(A, "A", "e", {"d": 9}), (B, "B", "sw"), (C, "C", "se"), (D, "D", "s"), (E, "E", "n"), (F, "F", "w", {"d": 9}),
              (G, "G", "n")])
    return f


@fig("g27_p1")
def _():
    f = Fig(unit=24)
    al = 50.0
    B, C = P(-1.6, 0), P(1.6, 0)
    A = P(0, 1.6 / math.tan(math.radians(al / 2)))
    D = P(3.1, 0)
    E = rot(D, al, A)
    f.poly([A, B, C])
    f.segs((C, D), (A, D), (A, E), (C, E))
    f.labels([(A, "A", "n"), (B, "B", "sw"), (C, "C", "s"), (D, "D", "se"), (E, "E", "e")])
    return f


def _sq():
    A, B, C, D = P(0, 3), P(0, 0), P(3, 0), P(3, 3)
    E = P(1.5, 0)
    F = reflect(B, A, E)
    G = inter(D, F, A, E)
    return A, B, C, D, E, F, G


@fig("g27_p2")
def _():
    f = Fig(unit=26)
    A, B, C, D, E, F, G = _sq()
    f.poly([A, B, C, D])
    f.seg(A, E)
    f.labels([(A, "A", "nw"), (B, "B", "sw"), (C, "C", "se"), (D, "D", "ne"), (E, "E", "s")])
    return f


@fig("g27_p2s")
def _():
    f = Fig(unit=26)
    A, B, C, D, E, F, G = _sq()
    H = mid(D, F)
    f.poly([A, B, C, D])
    f.segs((A, G), (A, F), (D, G), (B, G))
    f.seg(A, H, dash=True, color=ACCENT)
    f.right_angle(H, A, G, s=0.18, color=ACCENT)
    f.labels([(A, "A", "nw"), (B, "B", "sw"), (C, "C", "se"), (D, "D", "ne"), (E, "E", "sw", {"d": 10}), (F, "F", "e", {"d": 9}),
              (G, "G", "s"), (H, "H", "ne", {"d": 9})])
    return f


def _half():
    A, B, C = P(0, 3), P(-3, 0), P(3, 0)
    D, E = P(-1.5, 0), P(1.0, 0)
    F = rot(D, 90, A)
    return A, B, C, D, E, F


@fig("g27_p3")
def _():
    f = Fig(unit=25)
    A, B, C, D, E, F = _half()
    f.poly([A, B, C])
    f.segs((A, D), (A, E))
    f.labels([(A, "A", "n"), (B, "B", "sw"), (C, "C", "se"), (D, "D", "s"), (E, "E", "s")])
    return f


@fig("g27_p3s")
def _():
    f = Fig(unit=25)
    A, B, C, D, E, F = _half()
    f.poly([A, B, C])
    f.segs((A, D), (A, E))
    for a, b in ((A, F), (C, F), (E, F)):
        f.seg(a, b, dash=True, color=ACCENT)
    f.labels([(A, "A", "n"), (B, "B", "sw"), (C, "C", "s"), (D, "D", "s"), (E, "E", "s"), (F, "F", "e")])
    return f


# ============================ Chapter 3 ============================
@fig("c3_box")
def _():
    f = Fig(unit=34, fs=12)
    sx = lambda v: (v - 50) / 10 * 1.25
    top = 2.55
    for v in range(50, 101, 2):
        f.seg((sx(v), 0), (sx(v), top), color=GRID if v % 10 else "#aab2bd", w=0.5 if v % 10 else 0.7)
    f.arrow((sx(48.5), 0), (sx(104), 0), w=1.0)
    for v in range(50, 101, 10):
        f.seg((sx(v), 0), (sx(v), -0.08), w=0.9)
        f.text((sx(v), 0), str(v), pos="s", d=11, fs=10.5)
    f.text((sx(104) + 0.12, 0), "成绩/分", anchor="start", fs=10.5)
    rows = [("甲班", 1.75, (60, 70, 78, 86, 96)), ("乙班", 0.8, (52, 72, 80, 84, 100))]
    for name, y, (mn, q1, md, q3, mx) in rows:
        h = 0.27
        f.seg((sx(mn), y), (sx(q1), y), w=1.1).seg((sx(q3), y), (sx(mx), y), w=1.1)
        f.seg((sx(mn), y - h * 0.6), (sx(mn), y + h * 0.6), w=1.1)
        f.seg((sx(mx), y - h * 0.6), (sx(mx), y + h * 0.6), w=1.1)
        f.rect((sx(q1), y - h), (sx(q3), y + h), fill=FILL, w=1.1)
        f.seg((sx(md), y - h), (sx(md), y + h), w=1.8)
        f.text((sx(48.6), y), name, anchor="end", fs=11)
    return f


@fig("c3_para")
def _():
    f = Fig(unit=26, fs=12)
    r = 2.2
    A = P(0, 0)
    Pp = polar(A, r, 62)
    B = P(r, 0)
    C = add(Pp, (r, 0))
    f.line((-0.9, 0), (4.0, 0), ea=0, eb=0)
    f.text((4.0, 0), "l", pos="n", d=9)
    f.arc(A, r, -10, 10, color=SOFT, w=0.9)
    f.arc(Pp, r, -12, 12, color=SOFT, w=0.9)
    f.arc(B, r, 50, 74, color=SOFT, w=0.9)
    f.seg(A, Pp, dash=True, color=SOFT, w=0.9)
    f.line(Pp, C, ea=1.3, eb=0.9)
    f.labels([(A, "A", "s"), (B, "B", "s", {"d": 11}), (Pp, "P", "nw", {"d": 10}), (C, "C", 60, {"d": 15})], dot=True)
    return f


@fig("c3_tan")
def _():
    f = Fig(unit=24, fs=12)
    O, Pp = P(0, 0), P(4, 0)
    M = mid(O, Pp)
    r = 1.5
    x = r * r / 4
    y = math.sqrt(r * r - x * x)
    A, B = P(x, y), P(x, -y)
    f.circle(O, r)
    f.circle(M, 2, dash=True, color=SOFT, w=0.9)
    f.seg(O, Pp)
    f.line(Pp, A, ea=0, eb=0.9).line(Pp, B, ea=0, eb=0.9)
    f.tick(O, M, 1).tick(M, Pp, 1)
    f.labels([(O, "O", "sw", {"d": 10}), (M, "M", "s", {"d": 10}), (Pp, "P", "e"), (A, "A", "n", {"d": 10}),
              (B, "B", "s", {"d": 10})], dot=True)
    return f


# ============================ Chapter 6: 28 / 8 / 16 ============================
@fig("n28_grid")
def _():
    """Blank exam-style grid with the unit circle (备用图)."""
    f = Fig(unit=18, fs=12)
    f.gridpaper(-4, -4, 4, 4, border=False)
    f.axes(-4, 4, -4, 4, xt=[-3, -2, -1, 1, 2, 3], yt=[-3, -2, -1, 1, 2, 3], numfs=9.5, tick=0)
    f.circle((0, 0), 1, w=1.1)
    return f


@fig("n28_exs")
def _():
    f = Fig(unit=26, fs=12)
    f.axes(-2.2, 3.0, -2.0, 3.0, grid=True, numfs=9.5, xt=[-2, -1, 1, 2, 3], yt=[-2, -1, 1, 2, 3])
    C = P(1, 1)
    f.circle(C, 1, fill=FILL, color=ACCENT, w=1.3)
    f.circle((0, 0), 1, w=1.1)
    s2 = math.sqrt(2)
    for b in (s2, -s2):
        f.plot(lambda x, b=b: x + b, -2.2, 3.0, ymin=-2.0, ymax=3.0, dash=True, color=SOFT, w=1.0)
    f.text((3.0 - s2, 3.0), "y=x+√2", pos="n", d=9, fs=10.5, color=SOFT)
    f.text((-2.0 + s2, -2.0), "y=x−√2", pos="s", d=9, fs=10.5, color=SOFT)
    T1 = add(C, mul((-1, 1), 1 / s2))
    T2 = add(C, mul((1, -1), 1 / s2))
    f.seg(C, T1, color=ACCENT, w=0.9).seg(C, T2, color=ACCENT, w=0.9)
    f.labels([(P(1, 0), "A", "se", {"d": 10}), (C, "C", "e", {"d": 9, "color": ACCENT}), (P(2, 1), "P_2", "e", {"d": 12})], dot=True)
    return f


@fig("g8_ex")
def _():
    f = Fig(unit=27, fs=13)
    A, B = P(0, 0), P(5, 0)
    C = P(3.2, 2.4)
    D = P(3.2, 0)
    f.poly([A, B, C])
    f.seg(C, D)
    f.right_angle(C, A, B, s=0.24)
    f.right_angle(D, B, C, s=0.22)
    f.labels([(A, "A", "w", {"d": 9}), (B, "B", "e", {"d": 9}), (C, "C", "n", {"d": 9}), (D, "D", "s", {"d": 10})])
    f.text(mid(A, C), "b", pos=125, d=10)
    f.text(mid(B, C), "a", pos=40, d=10)
    f.text(P(2.3, 0), "c", pos="s", d=11)
    f.text(mid(C, D), "h", pos="w", d=8)
    return f


@fig("g8_p1")
def _():
    f = Fig(unit=26, fs=12)
    p, q, k = 4.0, 3.0, 4.0
    O, A, B, C = P(0, 0), P(p, 0), P(0, q), P(p, q)
    M, N = P(p, k / p), P(k / q, q)
    f.axes(-0.4, 5.0, -0.4, 4.0, nums=False, xt=[], yt=[])
    f.plot(lambda x: k / x, 1.02, 5.0, ymax=3.95)
    f.poly([O, A, C, B])
    f.poly([O, M, N], dash=True, color=SOFT, w=1.0)
    f.labels([(A, "A", "s", {"d": 10}), (B, "B", "w", {"d": 9}), (C, "C", "ne", {"d": 9}), (M, "M", "e", {"d": 9}),
              (N, "N", "n", {"d": 10})])
    f.dots(M, N)
    return f


@fig("q16_p3")
def _():
    f = Fig(unit=31, fs=12.5)
    xs = [0, 3, 5, 6, 10]
    f.seg((-0.9, 0), (10.9, 0), w=2.0, color="#8a94a0")
    f.text((-0.9, 0), "西", pos="w", d=12, fs=11)
    f.text((10.9, 0), "东", pos="e", d=12, fs=11)
    for i, x in enumerate(xs):
        f.dot((x, 0), r=2.6)
        f.text((x, 0), "A_%d" % (i + 1), pos="n", d=12)
    for a, b in zip(xs, xs[1:]):
        f.seg((a, -0.42), (b, -0.42), w=0.8, color=SOFT)
        f.seg((a, -0.3), (a, -0.54), w=0.8, color=SOFT).seg((b, -0.3), (b, -0.54), w=0.8, color=SOFT)
        f.text(((a + b) / 2, -0.42), str(b - a), pos="s", d=9, fs=11)
    return f


# ============================ Chapter 5 ============================
def _spline(pts, n=16):
    """Catmull-Rom spline through pts (list of (x, y))."""
    out = []
    ext = [pts[0]] + list(pts) + [pts[-1]]
    for i in range(1, len(ext) - 2):
        p0, p1, p2, p3 = ext[i - 1], ext[i], ext[i + 1], ext[i + 2]
        for j in range(n):
            t = j / n
            t2, t3 = t * t, t * t * t
            out.append(tuple(0.5 * ((2 * p1[c]) + (-p0[c] + p2[c]) * t + (2 * p0[c] - 5 * p1[c] + 4 * p2[c] - p3[c]) * t2
                                    + (-p0[c] + 3 * p1[c] - 3 * p2[c] + p3[c]) * t3) for c in (0, 1)))
    out.append(pts[-1])
    return out


@fig("g15_ex")
def _():
    f = Fig(unit=24, fs=12.5)
    A, B, C, D = P(0, 5), P(0, 0), P(5, 0), P(5, 5)
    E = P(3.75, 0)
    u = unitv(sub(E, A))
    F, G = add(A, mul(u, 3)), add(A, mul(u, 4))
    f.poly([A, B, C, D])
    f.seg(A, E).seg(D, F).seg(B, G)
    f.right_angle(F, D, E, s=0.32)
    f.right_angle(G, B, E, s=0.32)
    f.labels([(A, "A", "nw", {"d": 9}), (B, "B", "sw", {"d": 9}), (C, "C", "se", {"d": 9}), (D, "D", "ne", {"d": 9}),
              (E, "E", "s", {"d": 10}), (F, "F", 60, {"d": 11}), (G, "G", 200, {"d": 11})])
    return f


@fig("g15_p1")
def _():
    f = Fig(unit=34, fs=12)
    O, A, B, C = P(0, 0), P(3, 0), P(3, 3), P(0, 3)
    E, F = P(3, 1), P(1, 3)
    f.axes(-0.3, 4.4, -0.3, 4.0, nums=False, xt=[], yt=[])
    f.plot(lambda x: 9 / x, 2.2, 4.4, ymax=4.0, color=SOFT, w=1.0)
    f.plot(lambda x: 3 / x, 0.76, 4.4, ymax=4.0)
    f.poly([O, A, B, C])
    f.poly([O, E, F], fill=FILL, w=1.0)
    f.labels([(A, "A", "s", {"d": 10}), (B, "B", "ne", {"d": 9}), (C, "C", "w", {"d": 9}), (E, "E", "e", {"d": 9}),
              (F, "F", "n", {"d": 10})])
    f.dots(E, F, B)
    return f


@fig("g20_ex")
def _():
    f = Fig(unit=17, fs=12.5)
    B, C, A, D = P(0, 0), P(8, 0), P(3, 4), P(11, 4)
    E, F = P(3, 0), P(8, 4)
    f.poly([A, B, C, D])
    f.seg(A, E).seg(C, F)
    f.seg(B, F, dash=True, color=SOFT, w=1.0)
    f.right_angle(E, A, C, s=0.6)
    f.labels([(A, "A", "n", {"d": 10}), (B, "B", "sw", {"d": 9}), (C, "C", "s", {"d": 10}), (D, "D", "ne", {"d": 9}),
              (E, "E", "s", {"d": 10}), (F, "F", "n", {"d": 10})])
    return f


@fig("g20_p1")
def _():
    f = Fig(unit=15, fs=12.5)
    C, A, B = P(0, 0), P(0, 6), P(8, 0)
    D, E = mid(A, B), mid(A, C)
    F = add(E, sub(E, D))
    f.poly([A, B, C])
    f.seg(D, F).seg(A, F).seg(C, F).seg(C, D)
    f.labels([(A, "A", "n", {"d": 10}), (B, "B", "se", {"d": 9}), (C, "C", "s", {"d": 10}), (D, "D", "ne", {"d": 9}),
              (E, "E", 60, {"d": 10}), (F, "F", "w", {"d": 10})])
    return f


@fig("g21_ex")
def _():
    f = Fig(unit=22, fs=12)
    f.axes(-2.2, 3.0, -2.0, 5.0, grid=True, numfs=9.5, xt=[-2, -1, 1, 2, 3], yt=[-2, -1, 1, 2, 3, 4, 5])
    f.plot(lambda x: 2 * x + 1, -1.5, 2.0, ymin=-2.0, ymax=5.0, w=1.4)
    f.plot(lambda x: 3 * x, -0.67, 1.67, ymin=-2.0, ymax=5.0, dash=True, color=ACCENT, w=1.1)
    f.plot(lambda x: 2 * x, -1.0, 2.5, ymin=-2.0, ymax=5.0, dash=True, color=SOFT, w=1.1)
    f.text((1.67, 5.0), "y=3x", pos="n", d=9, fs=10.5, color=ACCENT)
    f.text((2.5, 5.0), "y=2x", pos="e", d=5, fs=10.5, color=SOFT, anchor="start")
    f.text((-1.5, -2.0), "y=2x+1", pos="s", d=9, fs=10.5)
    f.labels([(P(1, 3), "P", "w", {"d": 10})], dot=True)
    return f


@fig("g24_ex")
def _():
    f = Fig(unit=15, fs=12.5)
    O, A, B = P(0, 0), P(-5, 0), P(5, 0)
    C, D, E = P(-1.4, 4.8), P(3, 4), P(-0.2, 6.4)
    f.circle(O, 5)
    f.seg(A, B).seg(A, E).seg(A, D).seg(D, E)
    f.right_angle(E, A, D, s=0.55)
    f.labels([(A, "A", "w", {"d": 9}), (B, "B", "e", {"d": 9}), (C, "C", 130, {"d": 11}), (D, "D", "ne", {"d": 9}),
              (E, "E", "n", {"d": 10}), (O, "O", "s", {"d": 10})])
    f.dot(O)
    return f


@fig("g24_p1")
def _():
    f = Fig(unit=17, fs=12.5)
    O, A, C, Pp = P(0, 0), P(0, 3), P(0, -3), P(4, 3)
    B = P(2.88, -0.84)
    f.circle(O, 3)
    f.seg(A, C).seg(Pp, A).seg(Pp, B).seg(A, B).seg(B, C).seg(O, Pp)
    f.labels([(A, "A", "n", {"d": 9}), (C, "C", "s", {"d": 10}), (O, "O", "w", {"d": 9}), (Pp, "P", "e", {"d": 9}),
              (B, "B", "se", {"d": 9})])
    f.dot(O)
    return f


@fig("g24_p2")
def _():
    f = Fig(unit=17, fs=12.5)
    O, A, B, Pp = P(0, 0), P(-3, 0), P(3, 0), P(-5, 0)
    C = P(-1.8, 2.4)
    f.circle(O, 3)
    f.seg(Pp, B).seg(Pp, C).seg(A, C).seg(B, C)
    f.labels([(A, "A", "s", {"d": 10}), (B, "B", "e", {"d": 9}), (C, "C", "n", {"d": 10}), (Pp, "P", "w", {"d": 9}),
              (O, "O", "s", {"d": 10})])
    f.dot(O)
    return f


def _hr_axes(f, X):
    for t in range(0, 7):
        f.seg(X(t, 80), X(t, 170), color=GRID, w=0.6)
    for v in range(80, 171, 10):
        f.seg(X(0, v), X(6.4, v), color=GRID, w=0.6)
    f.arrow(P(0, 0), P(X(6.9, 80)[0], 0), w=1.0)
    f.arrow(P(0, 0), P(0, X(0, 178)[1]), w=1.0)
    # axis break between 0 and 80
    yb = X(0, 80)[1] * 0.5
    f.seg((-0.12, yb - 0.05), (0.12, yb + 0.05), w=1.0).seg((-0.12, yb - 0.17), (0.12, yb - 0.07), w=1.0)
    f.text(P(0, 0), "O", pos="sw", d=9, fs=10.5)
    for t in range(1, 7):
        f.text(P(X(t, 80)[0], 0), str(t), pos="s", d=9, fs=9.5)
    for v in range(80, 171, 10):
        f.text(X(0, v), str(v), pos="w", d=12, fs=9.5)
    f.text(P(X(6.9, 80)[0], 0), "t/min", pos="s", d=10, fs=10.5)
    f.text(P(0, X(0, 178)[1]), "y/(次/分)", pos="e", d=8, fs=10.5, anchor="start")


_HR_T = [0, 1, 2, 3, 4, 5, 6]
_HR_J = [168, 143, 124, 109, 99, 93, 89]
_HR_Y = [150, 133, 121, 112, 105, 100, 97]


def _hr_fig(both):
    f = Fig(unit=24, fs=12)
    X = lambda t, v: P(t * 1.05, 0.9 + (v - 80) / 10 * 0.62)
    _hr_axes(f, X)
    pj = [X(t, v) for t, v in zip(_HR_T, _HR_J)]
    f.poly(_spline(pj), close=False, w=1.4)
    for p in pj:
        f.dot(p, r=1.7)
    f.text(pj[1], "甲", pos="ne", d=9, fs=11)
    if both:
        py = [X(t, v) for t, v in zip(_HR_T, _HR_Y)]
        f.poly(_spline(py), close=False, w=1.3, dash="5 3", color=ACCENT)
        for p in py:
            f.dot(p, r=1.7, color=ACCENT)
        f.text(py[1], "乙", pos="sw", d=10, fs=11, color=ACCENT)
        f.seg(X(0, 100), X(6.4, 100), dash="2 2", color=SOFT, w=1.0)
        cx = X(2.5, 116.5)
        f.seg(cx, P(cx[0], X(0, 80)[1]), dash="2 2", color=SOFT, w=0.9)
    return f


@fig("f25_q")
def _():
    return _hr_fig(False)


@fig("f25_ex")
def _():
    return _hr_fig(True)


@fig("f25_p1")
def _():
    f = Fig(unit=24, fs=12)
    X = lambda l, F: P(l / 5 * 0.72, F / 2 * 0.62)
    for l in range(5, 46, 5):
        f.seg(X(l, 0), X(l, 14), color=GRID, w=0.6)
    for F in range(2, 15, 2):
        f.seg(X(0, F), X(45, F), color=GRID, w=0.6)
    f.arrow(P(0, 0), X(48.5, 0), w=1.0)
    f.arrow(P(0, 0), X(0, 15.5), w=1.0)
    f.text(P(0, 0), "O", pos="sw", d=9, fs=10.5)
    for l in range(10, 46, 10):
        f.text(X(l, 0), str(l), pos="s", d=9, fs=9.5)
    for F in range(2, 15, 2):
        f.text(X(0, F), str(F), pos="w", d=9, fs=9.5)
    f.text(X(48.5, 0), "l/cm", pos="s", d=10, fs=10.5)
    f.text(X(0, 15.5), "F/N", pos="e", d=8, fs=10.5, anchor="start")
    return f


# ============================ Chapter 8: mock paper ============================
@fig("m3")
def _():
    f = Fig(unit=24, fs=12)
    f.arrow(P(-4.5, 0), P(4.6, 0), w=1.0)
    for k in range(-4, 5):
        f.seg(P(k, 0), P(k, 0.14), w=0.9)
        f.text(P(k, 0), str(k).replace("-", "−"), pos="s", d=10, fs=10.5)
    a = P(-2.4, 0)
    f.dot(a, r=2.3)
    f.text(a, "a", pos="n", d=8, fs=12.5)
    return f


@fig("m14")
def _():
    f = Fig(unit=26, fs=12.5)
    A, B, C = P(1.5, 3), P(0, 0), P(5, 0)
    D, E = lerp(A, B, 0.4), lerp(A, C, 0.4)
    f.poly([A, B, C])
    f.seg(D, E)
    f.labels([(A, "A", "n", {"d": 9}), (B, "B", "sw", {"d": 9}), (C, "C", "se", {"d": 9}), (D, "D", "w", {"d": 9}),
              (E, "E", "e", {"d": 9})])
    return f


@fig("m15")
def _():
    f = Fig(unit=19, fs=12.5)
    A, B, C, D = P(0, 6), P(0, 0), P(8, 0), P(8, 6)
    E = P(3, 0)
    F = P(4.8, 2.4)
    f.poly([A, B, C, D])
    f.seg(A, C).seg(A, E).seg(E, F)
    f.right_angle(F, E, C, s=0.45)
    f.labels([(A, "A", "nw", {"d": 9}), (B, "B", "sw", {"d": 9}), (C, "C", "se", {"d": 9}), (D, "D", "ne", {"d": 9}),
              (E, "E", "s", {"d": 10}), (F, "F", 70, {"d": 11})])
    return f


@fig("m20")
def _():
    f = Fig(unit=15, fs=12.5)
    A, B, C, D = P(-3.6, 4.8), P(0, 0), P(10, 0), P(6.4, 4.8)
    O, E, F = P(3.2, 2.4), P(1.4, 4.8), P(5, 0)
    f.poly([A, B, C, D])
    f.seg(A, C).seg(B, D).seg(E, F).seg(B, E).seg(D, F)
    f.right_angle(O, D, E, s=0.55)
    f.labels([(A, "A", "nw", {"d": 9}), (B, "B", "sw", {"d": 9}), (C, "C", "se", {"d": 9}), (D, "D", "ne", {"d": 9}),
              (E, "E", "n", {"d": 10}), (F, "F", "s", {"d": 10}), (O, "O", 200, {"d": 12})])
    return f


@fig("m24")
def _():
    f = Fig(unit=15, fs=12.5)
    O, A, B = P(0, 0), P(-5, 0), P(5, 0)
    C, D, E, F = P(3, 4), P(3, -4), P(3, 0), P(25 / 3, 0)
    f.circle(O, 5)
    f.seg(A, F).seg(C, D).seg(C, F).seg(B, C)
    f.right_angle(E, B, C, s=0.6)
    f.labels([(A, "A", "w", {"d": 9}), (B, "B", 300, {"d": 11}), (C, "C", "n", {"d": 10}), (D, "D", "s", {"d": 10}),
              (E, "E", 225, {"d": 11}), (F, "F", "e", {"d": 9}), (O, "O", "s", {"d": 10})])
    f.dot(O)
    return f


_ENZ_X = [10, 20, 30, 35, 40, 45, 50, 60]
_ENZ_Y = [8, 20, 40, 52, 56, 48, 30, 6]


def _enz_curve(X):
    pts = [X(a, b) for a, b in zip(_ENZ_X, _ENZ_Y)]
    return pts, _spline(pts, n=40)


def _enz(sol):
    f = Fig(unit=30, fs=12)
    X = lambda xv, yv: P(xv / 10 * 1.25, yv / 10 * 0.8)
    for xv in range(5, 71, 5):
        f.seg(X(xv, 0), X(xv, 65), color=GRID, w=0.75 if xv % 10 == 0 else 0.45)
    for yv in range(5, 66, 5):
        f.seg(X(0, yv), X(70, yv), color=GRID, w=0.75 if yv % 10 == 0 else 0.45)
    f.arrow(P(0, 0), X(76, 0), w=1.0)
    f.arrow(P(0, 0), X(0, 71), w=1.0)
    f.text(P(0, 0), "O", pos="sw", d=9, fs=10.5)
    for xv in range(10, 71, 10):
        f.text(X(xv, 0), str(xv), pos="s", d=9, fs=9.5)
    for yv in range(10, 61, 10):
        f.text(X(0, yv), str(yv), pos="w", d=9, fs=9.5)
    f.text(X(76, 0), "x/℃", pos="se", d=9, fs=10.5, anchor="start")
    f.text(X(0, 71), "y", pos="e", d=6, fs=11.5, anchor="start")
    if sol:
        pts, curve = _enz_curve(X)
        f.poly(curve, close=False, w=1.4)
        for p_ in pts:
            f.dot(p_, r=2.0)
        y40 = X(0, 40)[1]
        right = None
        for (x1, y1), (x2, y2) in zip(curve, curve[1:]):
            if x1 > X(45, 0)[0] and y1 >= y40 > y2:
                right = x1 + (y1 - y40) / (y1 - y2) * (x2 - x1)
                break
        f.seg(X(0, 40), X(70, 40), dash="3 2", color=ACCENT, w=1.0)
        for xx in (X(30, 0)[0], right):
            f.seg(P(xx, y40), P(xx, 0), dash="2 2", color=SOFT, w=0.9)
        top = max(curve, key=lambda q: q[1])
        f.seg(top, P(top[0], 0), dash="2 2", color=SOFT, w=0.9)
    return f


@fig("m25")
def _():
    return _enz(False)


@fig("m25s")
def _():
    return _enz(True)


def _m27_pts():
    al = 70.0
    sc = 2.2
    h = 1 / math.tan(math.radians(al / 2))
    A, B, C = P(0, h * sc), P(-sc, 0), P(sc, 0)
    D = P(-sc + 2 * sc * 0.6, 0)
    E = rot(D, -(180 - al), A)
    M = mid(C, E)
    N = add(M, sub(M, A))
    return A, B, C, D, E, M, N


@fig("m27")
def _():
    f = Fig(unit=24, fs=12.5)
    A, B, C, D, E, M, N = _m27_pts()
    f.poly([A, B, C])
    f.seg(A, D)
    f.labels([(A, "A", "n", {"d": 9}), (B, "B", "sw", {"d": 9}), (C, "C", "se", {"d": 9}), (D, "D", "s", {"d": 10})])
    return f


@fig("m27s")
def _():
    f = Fig(unit=27, fs=12.5)
    A, B, C, D, E, M, N = _m27_pts()
    f.poly([A, B, C])
    f.seg(A, D).seg(A, E).seg(C, E).seg(A, M)
    f.seg(M, N, dash=True, color=ACCENT).seg(C, N, dash=True, color=ACCENT)
    f.tick(C, M, 1).tick(M, E, 1)
    f.labels([(A, "A", "ne", {"d": 9}), (B, "B", "sw", {"d": 9}), (C, "C", "se", {"d": 9}), (D, "D", "s", {"d": 10}),
              (E, "E", "w", {"d": 9}), (M, "M", 292, {"d": 12}), (N, "N", 215, {"d": 11, "color": ACCENT})])
    return f


def main(names=None):
    for name, fn in FIGS.items():
        if names and name not in names:
            continue
        fn().save(os.path.join(OUT, name + ".svg"))
    print("figures: %d" % len(FIGS))


if __name__ == "__main__":
    main(sys.argv[1:] or None)
