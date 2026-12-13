#!/usr/bin/env python3
"""Checks for the original mock paper (chapter 8)."""
import itertools
import math
import random
from fractions import Fraction as Fr

import sympy as sp

ok = True


def check(name, cond, extra=""):
    global ok
    print(("PASS " if cond else "FAIL ") + name + ((" (" + str(extra) + ")") if extra else ""))
    ok = ok and bool(cond)


x, a, m, n, t = sp.symbols("x a m n t", real=True)
random.seed(7)

# Q2: 11 200 000 = 1.12e7
check("Q2", 11200000 == 112 * 10 ** 5)
# Q3: -3<a<-2, a+b>0 for b in {1,2,3,-3}: only 3 always works
okb = {b: all(aa + b > 0 for aa in [-3 + 1e-9 + i * (1 - 2e-9) / 1000 for i in range(1001)]) for b in (1, 2, 3, -3)}
check("Q3 b=3 (C)", okb == {1: False, 2: False, 3: True, -3: False}, okb)
# Q4: (n-2)*180 = 3*360 -> n=8
check("Q4 octagon (C)", sp.solve((n - 2) * 180 - 3 * 360, n) == [8])
# Q6: pairs from 1..4 with even sum
pairs = list(itertools.combinations([1, 2, 3, 4], 2))
check("Q6 1/3 (C)", Fr(sum(1 for p in pairs if sum(p) % 2 == 0), len(pairs)) == Fr(1, 3))
# Q8: 和积点 x+y=xy
def hj(p):
    return p[0] + p[1] == p[0] * p[1]
s1 = hj((2, 2))
s2 = hj((0, 0))
s3 = all(not hj((1, yy)) for yy in [Fr(k, 7) for k in range(-200, 200)])
s3_sym = sp.solve(sp.Eq(1 + sp.Symbol("yy"), sp.Symbol("yy")), sp.Symbol("yy")) == []
s4_false = hj((0, 0)) or hj((-1, Fr(1, 2)))
check("Q8 (1)(2)(3) true, (4) false -> D", s1 and s2 and s3 and s3_sym and s4_false and hj((-1, Fr(1, 2))))
# Q11: 1/x = 3/(x+4) -> x=2
check("Q11 x=2", sp.solve(sp.Eq(1 / x, 3 / (x + 4)), x) == [2])
# Q12: k<0, x=1 and x=3: y1<y2
kk = -6
check("Q12 y1<y2", kk / 1 < kk / 3)
# Q13: first quartile of 3,5,6,8,9,10,12,15 -> 5.5 (both methods)
d = [3, 5, 6, 8, 9, 10, 12, 15]
lower = d[:4]
q1_median_method = Fr(lower[1] + lower[2], 2)
i = len(d) * Fr(1, 4)
q1_pct = Fr(d[int(i) - 1] + d[int(i)], 2) if i.denominator == 1 else Fr(d[math.ceil(i) - 1])
check("Q13 Q1=5.5", q1_median_method == Fr(11, 2) == q1_pct)
# Q14: AD=2, DB=3, DE=4 -> BC=10
check("Q14 BC=10", Fr(4) * Fr(5, 2) == 10)
# Q15: rectangle AB=6, BC=8 fold B onto AC: BE=3
xx = sp.symbols("xx", positive=True)
check("Q15 BE=3", sp.solve(sp.Eq(xx ** 2 + 4 ** 2, (8 - xx) ** 2), xx) == [3])
# Q16: photo order; times and people
T = {"A": 10, "B": 6, "C": 4, "D": 8}
N = {"A": 4, "B": 6, "C": 1, "D": 5}
start = 0
st = {}
for c_ in "ABCD":
    st[c_] = start
    start += T[c_]
check("Q16 (1) D waits 20", st["D"] == 20)
best = None
res = []
for order in itertools.permutations("ABCD"):
    s_ = 0
    tot = 0
    for c_ in order:
        tot += N[c_] * s_
        s_ += T[c_]
    res.append((tot, "".join(order)))
res.sort()
check("Q16 (2) unique optimum B-D-A-C", res[0][1] == "BDAC" and res[1][0] > res[0][0] and sum(N.values()) == 16, res[:3])

# Q17
e17 = 2 * sp.cos(sp.pi / 6) - sp.sqrt(27) + sp.Rational(1, 2) ** -2 + sp.Abs(sp.sqrt(3) - 2)
check("Q17 = 6 - 3sqrt3", sp.simplify(e17 - (6 - 3 * sp.sqrt(3))) == 0, sp.simplify(e17))
# Q18
s1 = sp.solve_univariate_inequality(5 * x - 2 > 3 * (x - 2), x, relational=False)
s2 = sp.solve_univariate_inequality((x - 1) / 2 <= (x + 3) / 4, x, relational=False)
check("Q18 -2<x<=5", s1.intersect(s2) == sp.Interval.Lopen(-2, 5), s1.intersect(s2))
# Q19
e19 = (a + 2) * (a - 2) + a * (a + 4)
check("Q19 = 2(a^2+2a)-4 = -2", sp.expand(e19 - (2 * (a ** 2 + 2 * a) - 4)) == 0
      and all(sp.simplify(e19.subs(a, r)) == -2 for r in sp.solve(a ** 2 + 2 * a - 1, a)))
# Q20: B(0,0) D(8,0) A(0,6) C(8,-6) O(4,0), EF ⊥ BD at O
B, D, A = sp.Point(0, 0), sp.Point(8, 0), sp.Point(0, 6)
C = B + D - A
O = (B + D) / 2
E = sp.Line(A, D).intersection(sp.Line(O, O + sp.Point(0, 1)))[0]
F = sp.Line(B, C).intersection(sp.Line(O, O + sp.Point(0, 1)))[0]
check("Q20 BFDE rhombus, BE=5", E.distance(B) == E.distance(D) == F.distance(B) == F.distance(D) == 5, (E, F))
# Q21: y = x/2 + 2 ; x>2 : mx > x/2+2  -> m >= 3/2
ms = [i / 100 for i in range(-400, 401) if i != 0]
good = [mv for mv in ms if all(mv * xv > 0.5 * xv + 2 for xv in [2 + 1e-9, 1e6, 1e9] + [2 + j / 50 for j in range(1, 3000)])]
check("Q21 m>=3/2", min(good) == 1.5 and max(good) == 4.0, (min(good), max(good)))
# Q22
sol = sp.solve([3 * x + 2 * m - 460, 2 * x + 4 * m - 520], [x, m])
check("Q22 (1) 100, 80", sol == {x: 100, m: 80}, sol)
check("Q22 (2) at most 12", max(k for k in range(0, 23) if 100 * k + 80 * (22 - k) <= 2000) == 12)


# Q23
def stats(dd):
    nn = len(dd)
    mu = Fr(sum(dd), nn)
    s = sorted(dd)
    med = Fr(s[nn // 2 - 1] + s[nn // 2], 2) if nn % 2 == 0 else Fr(s[nn // 2])
    cnt = {v: dd.count(v) for v in dd}
    mx = max(cnt.values())
    modes = sorted(v for v in cnt if cnt[v] == mx)
    var = sum((Fr(v) - mu) ** 2 for v in dd) / nn
    low = s[:nn // 2]
    q1 = Fr(low[len(low) // 2]) if len(low) % 2 else Fr(low[len(low) // 2 - 1] + low[len(low) // 2], 2)
    return mu, med, modes, var, q1


A23 = [3, 5, 5, 6, 7, 7, 7, 8, 9, 13]
B23 = [2, 4, 6, 6, 7, 8, 8, 8, 10, 11]
sa, sb = stats(A23), stats(B23)
check("Q23 A: 7, 7, [7], 6.6, Q1=5", sa == (7, 7, [7], Fr(33, 5), 5), sa)
check("Q23 B: 7, 7.5, [8], 6.4, Q1=6", sb == (7, Fr(15, 2), [8], Fr(32, 5), 6), sb)
check("Q23 (3) add 7 -> variance 6 < 6.6", stats(A23 + [7])[3] == 6)
# percentile method agrees for Q1 (n=10: 2.5 -> 3rd)
check("Q23 percentile Q1 agrees", sorted(A23)[2] == 5 and sorted(B23)[2] == 6)

# Q24: CD=8, BE=2 -> r=5, OE=3, BF=10/3 ; also check tangent condition ∠FCB = ∠BCD
r = 5
O24 = sp.Point(0, 0)
B24 = sp.Point(5, 0)
E24 = sp.Point(3, 0)
C24, D24 = sp.Point(3, 4), sp.Point(3, -4)
F24 = sp.Point(sp.Rational(25, 3), 0)
check("Q24 CF tangent", sp.Line(O24, C24).is_perpendicular(sp.Line(C24, F24)))
ang = lambda P_, Q_, R_: sp.acos(((P_ - Q_).dot(R_ - Q_)) / ((P_ - Q_).distance(sp.Point(0, 0)) * (R_ - Q_).distance(sp.Point(0, 0))))
check("Q24 ∠FCB = ∠BCD", sp.simplify(ang(F24, C24, B24) - ang(B24, C24, D24)) == 0)
check("Q24 BF = 10/3", F24.distance(B24) == sp.Rational(10, 3))

# Q25: enzyme data peak and y>=40 range (piecewise-linear / local quadratic estimates)
X25 = [10, 20, 30, 35, 40, 45, 50, 60]
Y25 = [8, 20, 40, 52, 56, 48, 30, 6]
u = sp.symbols("u")
q = sp.interpolate([(-1, 52), (0, 56), (1, 48)], u)
umax = sp.solve(sp.diff(q, u), u)[0]
xmax = 40 + 5 * umax
check("Q25 peak about 39", 38 <= float(xmax) <= 40, float(xmax))
right = 45 + (48 - 40) / (48 - 30) * 5
check("Q25 y>=40 from 30 to about 47", Y25[2] == 40 and 46.5 <= right <= 47.5, right)

# Q26: points (-2,m), (0,c), (4,n), a>0, axis t
check("Q26 (1) m=n -> t=1", sp.Rational(-2 + 4, 2) == 1)
good = []
for tv in [i / 100 for i in range(-400, 401)]:
    dm, dc, dn = abs(-2 - tv), abs(0 - tv), abs(4 - tv)
    if dc < dm < dn:
        good.append(tv)
check("Q26 (2) -1<t<1", min(good) == -0.99 and max(good) == 0.99, (min(good), max(good)))
# symbolic check with actual parabola family
okq = True
for _ in range(2000):
    av = random.uniform(0.1, 3)
    tv = random.uniform(-3, 3)
    cv = random.uniform(-5, 5)
    f = lambda xv: av * (xv - tv) ** 2 + cv - av * tv ** 2
    cond = f(0) < f(-2) < f(4)
    okq &= (cond == (-1 < tv < 1))
check("Q26 (2) random parabolas agree", okq)

# Q27: AB=AC, angle BAC=alpha, D on BC, rotate AD clockwise by 180-alpha -> AE, M mid CE: BD = 2 AM
okk = True
for _ in range(3000):
    al = random.uniform(10, 170)
    h = 1 / math.tan(math.radians(al / 2))
    A27 = (0.0, h)
    B27, C27 = (-1.0, 0.0), (1.0, 0.0)
    s = random.uniform(0.02, 0.98)
    D27 = (-1 + 2 * s, 0.0)
    v = (D27[0] - A27[0], D27[1] - A27[1])
    th = -math.radians(180 - al)  # clockwise
    E27 = (A27[0] + v[0] * math.cos(th) - v[1] * math.sin(th), A27[1] + v[0] * math.sin(th) + v[1] * math.cos(th))
    M27 = ((C27[0] + E27[0]) / 2, (C27[1] + E27[1]) / 2)
    BD = math.dist(B27, D27)
    AM = math.dist(A27, M27)
    # angle BAD + angle CAE = 180
    def angl(p, o, q):
        v1 = (p[0] - o[0], p[1] - o[1])
        v2 = (q[0] - o[0], q[1] - o[1])
        return math.degrees(math.acos(max(-1, min(1, (v1[0] * v2[0] + v1[1] * v2[1]) / (math.hypot(*v1) * math.hypot(*v2))))))
    okk &= abs(BD - 2 * AM) < 1e-9 and abs(angl(B27, A27, D27) + angl(C27, A27, E27) - 180) < 1e-6
check("Q27 BD = 2AM and ∠BAD + ∠CAE = 180° for all alpha, D", okk)


# Q28 “同距点”: exists Q on unit circle with AQ = AP  <=>  |OA-1| <= AP <= OA+1
def tongju(p, A_):
    OA = math.hypot(*A_)
    AP = math.dist(p, A_)
    return abs(OA - 1) - 1e-12 <= AP <= OA + 1 + 1e-12


A28 = (2, 0)
res28 = [tongju(p, A28) for p in [(2, 2), (5, 1), (-1, 0), (2.5, 0.5)]]
check("Q28 (1)1 P1, P3", res28 == [True, False, True, False], res28)
ps = [i / 1000 for i in range(-4000, 4001)]
good = [p for p in ps if tongju((0, p), A28)]
check("Q28 (1)2 -sqrt5<=p<=sqrt5", abs(min(good) + math.sqrt(5)) < 2e-3 and abs(max(good) - math.sqrt(5)) < 2e-3, (min(good), max(good)))
ts = [i / 100 for i in range(-800, 801)]
seg = [(0, 2 + k / 200) for k in range(201)]
ex = [tv for tv in ts if any(tongju(p, (tv, 0)) for p in seg)]
al_ = [tv for tv in ts if all(tongju(p, (tv, 0)) for p in seg)]
check("Q28 (2)1 exists: |t|>=3/2", min(abs(v) for v in ex) == 1.5 and all(abs(v) >= 1.5 for v in ex) and 1.5 in ex and -1.5 in ex)
check("Q28 (2)2 all: |t|>=4", min(abs(v) for v in al_) == 4.0 and all(abs(v) >= 4 for v in al_) and 4.0 in al_ and -4.0 in al_)

print("ALL MOCK CHECKS PASSED" if ok else "SOME CHECKS FAILED")
