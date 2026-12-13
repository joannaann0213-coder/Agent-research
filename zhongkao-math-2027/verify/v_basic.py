#!/usr/bin/env python3
"""Checks for chapter 5 (basic / middle questions): examples and practice."""
import itertools
import math
from fractions import Fraction as Fr

import sympy as sp

ok = True


def check(name, cond, extra=""):
    global ok
    print(("PASS " if cond else "FAIL ") + name + ((" (" + str(extra) + ")") if extra else ""))
    ok = ok and bool(cond)


x, y, a, b, k, m = sp.symbols("x y a b k m", real=True)

# ---------------- 5.1 quick test ----------------
check("q1 1.28e6", sp.Float(1280000) == sp.Float(1.28) * 10 ** 6)
# q2: -2<a<-1, 0<b<1 : only -a > b always true
import random
random.seed(5)
res = {"A": True, "B": True, "C": True, "D": True}
for _ in range(20000):
    aa, bb = random.uniform(-2, -1), random.uniform(0, 1)
    res["A"] &= aa + bb > 0
    res["B"] &= abs(aa) < abs(bb)
    res["C"] &= -aa > bb
    res["D"] &= aa * bb > -1
check("q2 only C always true", res == {"A": False, "B": False, "C": True, "D": False}, res)
check("q4 interior 140 -> 9 sides", (9 - 2) * 180 == 140 * 9)
check("q5 prob 4/9", Fr(2, 3) * Fr(2, 3) == Fr(4, 9))
check("q6 m<9", sp.solve_univariate_inequality(36 - 4 * m > 0, m, relational=False) == sp.Interval.open(-sp.oo, 9))
check("q8 3a^2-12 = 3(a+2)(a-2)", sp.expand(3 * (a + 2) * (a - 2) - (3 * a ** 2 - 12)) == 0 and str(sp.factor(3 * a ** 2 - 12)) == "3*(a - 2)*(a + 2)")
check("q9 2/(x-1)=3/x -> x=3", sp.solve(sp.Eq(2 / (x - 1), 3 / x), x) == [3])
check("q10 m=2", sp.solve(sp.Eq(-3 * 2, m * (-3)), m) == [2])
check("q11 360", 1200 * 18 // 60 == 360)
r = sp.solve(x ** 2 - 3 * x - 2, x)
check("q12 x1^2+x2^2=13", sp.simplify(r[0] ** 2 + r[1] ** 2) == 13)
check("q13 counterexample a=1,b=-2", 1 > -2 and not (1 ** 2 > (-2) ** 2))
check("q14 chord 8 in r=5 -> 3", math.isclose(math.sqrt(25 - 16), 3))

# 5.1 Q15 example: square side 5, DF ⊥ AE, BG ⊥ AE, DF=4 -> FG=1
c, s = 4 / 5, 3 / 5
A = (0, 0)
B, D = (5, 0), (0, 5)
u = (c, s)
AG = B[0] * u[0] + B[1] * u[1]
AF = D[0] * u[0] + D[1] * u[1]
DF = abs(D[0] * u[1] - D[1] * u[0])
tE = 5 / c
E = (tE * c, tE * s)
check("ex15 FG=1 (AG=4, AF=3, DF=4), E on BC", math.isclose(DF, 4) and math.isclose(AG - AF, 1) and 0 <= E[1] <= 5 and AG < tE, (AG, AF, E))

# 5.1 Q15 practice: square OABC, B on y=9/x, y=k/x meets AB at E, BC at F, area OEF = 4 -> k = 3
kk = sp.symbols("kk", positive=True)
area = 9 - kk / 2 - kk / 2 - sp.Rational(1, 2) * (3 - kk / 3) ** 2
sol = [v for v in sp.solve(sp.Eq(area, 4), kk) if 0 < v < 9]
check("p15 k=3", sol == [3], sp.solve(sp.Eq(area, 4), kk))

# ---------------- 5.2 ----------------
e17 = sp.sqrt(12) + sp.Rational(1, 2) ** -1 - 4 * sp.sin(sp.pi / 3) + sp.Abs(1 - sp.sqrt(3))
check("ex17 = sqrt3 + 1", sp.simplify(e17 - (sp.sqrt(3) + 1)) == 0, sp.nsimplify(e17))
p17 = sp.Rational(-1, 3) ** -1 + sp.sqrt(18) - 6 * sp.sin(sp.pi / 4) + sp.Abs(2 - sp.sqrt(2))
check("p17 = -1 - sqrt2", sp.simplify(p17 - (-1 - sp.sqrt(2))) == 0, sp.simplify(p17))
s1 = sp.solve_univariate_inequality(2 * (x + 1) > x - 1, x, relational=False)
s2 = sp.solve_univariate_inequality((2 * x + 3) / 3 >= x, x, relational=False)
check("ex18 -3<x<=3", s1.intersect(s2) == sp.Interval.Lopen(-3, 3), s1.intersect(s2))
s1 = sp.solve_univariate_inequality(4 * x - 3 < x + 6, x, relational=False)
s2 = sp.solve_univariate_inequality((x + 4) / 3 <= 2 * x - 2, x, relational=False)
check("p18 2<=x<3", s1.intersect(s2) == sp.Interval.Ropen(2, 3), s1.intersect(s2))
expr = (x - 1) ** 2 + (x + 1) * (x - 3)
check("ex19 = 2(x^2-2x)-2 -> 4", sp.expand(expr - (2 * (x ** 2 - 2 * x) - 2)) == 0 and all(
    sp.simplify(expr.subs(x, r0) - 4) == 0 for r0 in sp.solve(x ** 2 - 2 * x - 3, x)))
e = ((a ** 2 - b ** 2) / a) / (a - (2 * a * b - b ** 2) / a)
check("p19 = (a+b)/(a-b) -> 3 when a=2b", sp.simplify(e - (a + b) / (a - b)) == 0 and sp.simplify(e.subs(a, 2 * b)) == 3)

# ---------------- 5.3 Q20 ----------------
B_, C_, A_, D_ = sp.Point(0, 0), sp.Point(8, 0), sp.Point(3, 4), sp.Point(11, 4)
E_, F_ = sp.Point(3, 0), sp.Point(8, 4)
check("ex20 setup AB=5 BE=3 BC=8 DF=BE", A_.distance(B_) == 5 and E_.distance(B_) == 3 and D_.distance(F_) == 3)
check("ex20 AECF rectangle", sp.Segment(A_, E_).is_perpendicular(sp.Segment(E_, C_)) and (F_ - A_) == (C_ - E_))
check("ex20 tan FBC = 1/2, BF = 4sqrt5", sp.Rational(4, 8) == sp.Rational(1, 2) and B_.distance(F_) == 4 * sp.sqrt(5))
# practice: triangle with AC=6, BC=8, right angle at C ; D,E midpoints of AB,AC; F with EF=DE
C2, A2, B2 = sp.Point(0, 0), sp.Point(0, 6), sp.Point(8, 0)
D2, E2 = (A2 + B2) / 2, (A2 + C2) / 2
F2 = E2 + (E2 - D2)
sides = [A2.distance(D2), D2.distance(C2), C2.distance(F2), F2.distance(A2)]
check("p20 ADCF rhombus side 5 perimeter 20", all(s_ == 5 for s_ in sides) and sum(sides) == 20, sides)

# ---------------- 5.4 Q21 ----------------
def holds(mv, cond, f, g, lo=-60, hi=60, n=24001):
    for i in range(n):
        xv = lo + (hi - lo) * i / (n - 1)
        if cond(xv) and not f(mv, xv) > g(xv) - 1e-12 * 0:
            return False
    return True


ms = [i / 100 for i in range(-500, 501) if i != 0]
good = [mv for mv in ms if all(mv * xv < 2 * xv + 1 for xv in [1 - 1e-9, -1e6, -1e9] + [1 - j / 50 for j in range(1, 3000)])]
check("ex21 2<=m<=3", min(good) == 2.0 and max(good) == 3.0, (min(good), max(good)))
good = [mv for mv in ms if all(mv * xv > 0.5 * xv + 1 for xv in [-1 - 1e-9, -1e6, -1e9] + [-1 - j / 50 for j in range(1, 3000)])]
check("p21 m<=-1/2", max(good) == -0.5 and min(good) == -5.0, (min(good), max(good)))
check("p21 (1) line through (-2,0),(0,1): y=x/2+1", 0.5 * -2 + 1 == 0 and 0.5 * 0 + 1 == 1)

# ---------------- 5.5 Q22 ----------------
check("ex22 x=30", sp.solve(sp.Eq(1200 / (x + 10), 900 / x), x) == [30])
check("p22-1 v=12", sp.solve(sp.Eq(12 / x - 12 / (sp.Rational(3, 2) * x), sp.Rational(1, 3)), x) == [12])
check("p22-2 20%", [v for v in sp.solve(sp.Eq(20 * (1 + x) ** 2, sp.Rational(288, 10)), x) if v > 0] == [sp.Rational(1, 5)])

# ---------------- 5.6 Q23 ----------------
def stats(d):
    n = len(d)
    mu = Fr(sum(d), n)
    s = sorted(d)
    med = Fr(s[n // 2 - 1] + s[n // 2], 2) if n % 2 == 0 else Fr(s[n // 2])
    cnt = {v: d.count(v) for v in d}
    mx = max(cnt.values())
    modes = sorted(v for v in cnt if cnt[v] == mx)
    var = sum((Fr(v) - mu) ** 2 for v in d) / n
    return mu, med, modes, var


jia = [8, 7, 9, 8, 8, 9, 7, 8]
yi = [6, 10, 7, 9, 8, 10, 7, 7]
check("ex23 jia: mean 8 med 8 mode 8 var 1/2", stats(jia) == (8, 8, [8], Fr(1, 2)), stats(jia))
check("ex23 yi: mean 8 med 7.5 mode 7 var 2", stats(yi) == (8, Fr(15, 2), [7], 2), stats(yi))
bing = [8, 8, 8, 8, 8, 8, 8, 16]
check("ex23 (3) counterexample mean 9 > 8, one round > 8", Fr(sum(bing), 8) > 8 and sum(1 for v in bing if v > 8) == 1)
mA = [499, 501, 500, 502, 498, 500, 501, 499, 500, 500]
mB = [497, 503, 500, 501, 499, 502, 498, 500, 504, 496]
sa, sb = stats(mA), stats(mB)
check("p23 A: mean 500, mode 500, var 1.2", sa[0] == 500 and sa[2] == [500] and sa[3] == Fr(6, 5), sa)
check("p23 B: mean 500, median 500, var 6", sb[0] == 500 and sb[1] == 500 and sb[3] == 6, sb)
check("p23 B qualified 6/10 -> 1200", sum(1 for v in mB if 498 <= v <= 502) == 6 and 2000 * 6 // 10 == 1200)

# ---------------- 5.7 Q24 ----------------
# example: AB=10 diameter, AD bisects BAC, DE ⊥ AE tangent, DE=4 -> AD = 4 sqrt5, AC=6, AE=8
th = sp.symbols("th")
O = sp.Point(0, 0)
A3 = sp.Point(-5, 0)
# choose angle BOD = phi with sin phi = 4/5, cos phi = 3/5 (acute)
D3 = sp.Point(3, 4)
# BAC = BOD (=2 BAD); C on circle with angle BAC: direction from A rotated by phi
dirAC = sp.Point(sp.Rational(3, 5), sp.Rational(4, 5))
tC = 10 * sp.Rational(3, 5)  # AC = AB cos(BAC)
C3 = A3 + dirAC * tC
check("ex24 C on circle", sp.simplify(C3.distance(O) - 5) == 0, C3)
lineAC = sp.Line(A3, C3)
E3 = lineAC.projection(D3)
check("ex24 DE=4, tangent (OD ⊥ DE)", sp.simplify(D3.distance(E3) - 4) == 0 and sp.Line(O, D3).is_perpendicular(sp.Line(D3, E3)))
angBAD = math.atan2(float(D3.y - A3.y), float(D3.x - A3.x))
angBAC = math.atan2(float(C3.y - A3.y), float(C3.x - A3.x))
check("ex24 AD bisects BAC", math.isclose(2 * angBAD, angBAC), (math.degrees(angBAD), math.degrees(angBAC)))
check("ex24 AD=4sqrt5, AE=8, AC=6, E beyond C", A3.distance(D3) == 4 * sp.sqrt(5) and A3.distance(E3) == 8 and A3.distance(C3) == 6)
# practice 1: r=3, PA=4 -> BC = 18/5
r_, PA = 3, 4
OP = 5
OM = sp.Rational(r_ ** 2, OP)
check("p24-1 BC = 18/5 (AB=24/5)", 2 * OM == sp.Rational(18, 5) and sp.sqrt(36 - sp.Rational(18, 5) ** 2) == sp.Rational(24, 5))
# practice 2: PA=2, PC=4 -> PB=8, r=3, tanB=1/2
PB = sp.Rational(16, 2)
check("p24-2 r=3, tanB=1/2", (PB - 2) / 2 == 3 and sp.Rational(2, 4) == sp.Rational(1, 2))
# numeric construction for p24-2
Oo = sp.Point(0, 0)
Bq, Aq, Pq = sp.Point(3, 0), sp.Point(-3, 0), sp.Point(-5, 0)
Cq = sp.Point(sp.Rational(-9, 5), sp.Rational(12, 5))
check("p24-2 C on circle, PC tangent, PC=4, tanB=AC/BC=1/2",
      Cq.distance(Oo) == 3 and sp.Line(Oo, Cq).is_perpendicular(sp.Line(Pq, Cq)) and Pq.distance(Cq) == 4
      and sp.simplify(Aq.distance(Cq) / Bq.distance(Cq)) == sp.Rational(1, 2))

# ---------------- 5.8 Q25 ----------------
t = [0, 1, 2, 3, 4, 5, 6]
jia25 = [168, 143, 124, 109, 99, 93, 89]
yi25 = [150, 133, 121, 112, 105, 100, 97]


def lin(ts, vs, v):  # first time value drops to v (linear interpolation)
    for i in range(len(ts) - 1):
        if vs[i] >= v >= vs[i + 1]:
            return ts[i] + (vs[i] - v) / (vs[i] - vs[i + 1]) * (ts[i + 1] - ts[i])


# crossing
d = [j - q for j, q in zip(jia25, yi25)]
i = next(i for i in range(len(d) - 1) if d[i] > 0 >= d[i + 1])
tc = t[i] + d[i] / (d[i] - d[i + 1])
check("ex25 crossing about 2.5 min at about 116", abs(tc - 2.5) < 1e-9 and abs(124 - 15 * 0.5 - 116.5) < 1e-9, round(tc, 3))
t_j, t_y = lin(t, jia25, 100), lin(t, yi25, 100)
check("ex25 jia ~3.9 min, yi 5 min, gap ~1.1", abs(t_j - 3.9) < 0.01 and t_y == 5 and 1.0 <= t_y - t_j <= 1.2, (t_j, t_y))
dj = [jia25[i] - jia25[i + 1] for i in range(6)]
dy = [yi25[i] - yi25[i + 1] for i in range(6)]
check("ex25 both decreasing with shrinking drops", all(v > 0 for v in dj + dy) and dj == sorted(dj, reverse=True) and dy == sorted(dy, reverse=True), (dj, dy))
L = [10, 15, 20, 24, 30, 40]
F = [12, 8, 6, 5, 4, 3]
check("p25 F*l = 120 constant", all(l_ * f_ == 120 for l_, f_ in zip(L, F)))
check("p25 F<=10 -> l>=12", 120 / 12 == 10)

print("ALL CHAPTER 5 CHECKS PASSED" if ok else "SOME CHECKS FAILED")
