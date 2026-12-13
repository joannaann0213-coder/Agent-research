#!/usr/bin/env python3
"""Numerical checks for section 6.3 (Q28-style) and 6.4 (Q8 / Q16-style) problems."""
import itertools
import math
import random

ok = True


def check(name, cond, extra=""):
    global ok
    print(("PASS " if cond else "FAIL ") + name + ((" (" + extra + ")") if extra else ""))
    ok = ok and cond


def close(a, b, eps=2e-3):
    return abs(a - b) < eps


def rot_ccw(p, a):
    return (a[0] - (p[1] - a[1]), a[1] + (p[0] - a[0]))


def bisect_edge(pred, lo, hi, it=60):
    """pred(lo) != pred(hi); return boundary."""
    plo = pred(lo)
    for _ in range(it):
        m = (lo + hi) / 2
        if pred(m) == plo:
            lo = m
        else:
            hi = m
    return (lo + hi) / 2


# ---------------- 例 5 “直转点” ----------------
def is_zz(p, a):
    q = rot_ccw(p, a)
    return math.hypot(*q) <= 1 + 1e-12


A = (1, 0)
res = [is_zz(p, A) for p in [(1, 1), (2, 1), (0, 0)]]
check("ex5 (1)1 P1,P2 yes, P3 no", res == [True, True, False])


def line_has(b, a=A):
    # min over points on y=x+b of |P'|; sample densely then refine
    best = min(math.hypot(*rot_ccw((x, x + b), a)) for x in [i / 400 for i in range(-2400, 2400)])
    return best <= 1 + 1e-9


lo = bisect_edge(line_has, -3, 0)
hi = bisect_edge(line_has, 0, 3)
check("ex5 (1)2 b in [-sqrt2, sqrt2]", close(lo, -math.sqrt(2)) and close(hi, math.sqrt(2)), "%.4f %.4f" % (lo, hi))


def seg_has(a):
    pa = (a, 0)
    best = min(math.hypot(*rot_ccw((3 * t, 3 - 3 * t), pa)) for t in [i / 3000 for i in range(3001)])
    return best <= 1 + 1e-9


lo = bisect_edge(seg_has, -1, 1.5)
hi = bisect_edge(seg_has, 1.5, 4)
check("ex5 (2) a in [(3-sqrt2)/2, (3+sqrt2)/2]",
      close(lo, (3 - math.sqrt(2)) / 2) and close(hi, (3 + math.sqrt(2)) / 2), "%.4f %.4f" % (lo, hi))


# ---------------- 练 6.3-1 “倍距点” ----------------
def is_bj(p, c=(0, 0)):
    d = math.hypot(p[0] - c[0], p[1] - c[1])
    d1, d2 = abs(d - 1), d + 1
    return abs(d2 - 2 * d1) < 1e-9


check("p6.3-1 (1) P1,P2 yes, P3 no", [is_bj(p) for p in [(3, 0), (0, -1 / 3), (2, 2)]] == [True, True, False])


def count_bj_on_line(b):
    # intersections of y=x+b with circles r=3 and r=1/3
    n = 0
    for r in (3, 1 / 3):
        dist = abs(b) / math.sqrt(2)
        n += 2 if dist < r - 1e-12 else (1 if abs(dist - r) < 1e-12 else 0)
    return n


bs = [i / 1000 for i in range(-1000, 1001)]
four = [b for b in bs if count_bj_on_line(b) == 4]
check("p6.3-1 (2) |b| < sqrt2/3", close(min(four), -math.sqrt(2) / 3, 2e-3) and close(max(four), math.sqrt(2) / 3, 2e-3)
      and count_bj_on_line(math.sqrt(2) / 3) == 3, "%.4f..%.4f" % (min(four), max(four)))


def seg_has_bj(t):
    # points on x=2, 2<=y<=4 at distance 3 or 1/3 from (t,0)
    for r in (3, 1 / 3):
        h2 = r * r - (2 - t) ** 2
        if h2 >= -1e-12:
            y = math.sqrt(max(h2, 0))
            if 2 - 1e-12 <= y <= 4 + 1e-12:
                return True
    return False


lo = bisect_edge(seg_has_bj, -3, 2)
hi = bisect_edge(seg_has_bj, 2, 7)
check("p6.3-1 (3) t in [2-sqrt5, 2+sqrt5]", close(lo, 2 - math.sqrt(5)) and close(hi, 2 + math.sqrt(5)) and seg_has_bj(2 + math.sqrt(5) - 1e-9),
      "%.4f %.4f" % (lo, hi))


# ---------------- 练 6.3-2 “中联点” ----------------
def is_zl(m, p):
    q = (2 * m[0] - p[0], 2 * m[1] - p[1])
    return abs(math.hypot(*q) - 1) < 1e-9


check("p6.3-2 (1)1 M1,M3", [is_zl(m, (2, 0)) for m in [(1, 0.5), (1.5, 0.5), (0.5, 0)]] == [True, False, True])


def line_has_zl(b, p=(2, 0)):
    # midpoints of PQ for Q on unit circle; does y = x + b meet that set?
    for i in range(20000):
        th = 2 * math.pi * i / 20000
        m = ((p[0] + math.cos(th)) / 2, (p[1] + math.sin(th)) / 2)
        if abs(m[1] - m[0] - b) < 4e-4:
            return True
    return False


lo = bisect_edge(line_has_zl, -3, -1, it=30)
hi = bisect_edge(line_has_zl, -1, 1, it=30)
check("p6.3-2 (1)2 b in [-1-sqrt2/2, -1+sqrt2/2]", close(lo, -1 - math.sqrt(2) / 2, 3e-3) and close(hi, -1 + math.sqrt(2) / 2, 3e-3),
      "%.4f %.4f" % (lo, hi))


def meets_r2(t):
    # circle centre (t/2,0) r=1/2 vs circle O r=2
    d = abs(t) / 2
    return 1.5 - 1e-12 <= d <= 2.5 + 1e-12


ts = [i / 1000 for i in range(-7000, 7001)]
good = [t for t in ts if meets_r2(t)]
check("p6.3-2 (2) 3<=|t|<=5", min(good) == -5 and max(good) == 5 and not meets_r2(2.99) and meets_r2(3) and meets_r2(-3)
      and not meets_r2(0))

# ---------------- 例 6 ----------------
random.seed(1)
okk = True
for _ in range(2000):
    a, b = random.uniform(0.1, 10), random.uniform(0.1, 10)
    c = math.hypot(a, b)
    h = a * b / c
    okk &= (a + b > c) and (a + b < c + h) and abs(1 / a ** 2 + 1 / b ** 2 - 1 / h ** 2) < 1e-9 * (1 / h ** 2)
check("ex6 (1)(2)(3) all true -> D", okk)

# ---------------- 例 7 ----------------
T = {"A": [0, 50, 95, 125, 135], "B": [0, 40, 60, 75, 85], "C": [0, 60, 95, 127, 137]}
best = max(((T["A"][x] + T["B"][y] + T["C"][z]), (x, y, z)) for x in range(1, 5) for y in range(1, 5) for z in range(1, 5)
           if x + y + z == 6)
check("ex7 (1) 250", T["A"][2] + T["B"][2] + T["C"][2] == 250)
check("ex7 (2) (2,1,3) -> 262", best == (262, (2, 1, 3)), str(best))
others = sorted(((T["A"][x] + T["B"][y] + T["C"][z]), (x, y, z)) for x in range(1, 5) for y in range(1, 5) for z in range(1, 5)
                if x + y + z == 6)
check("ex7 unique optimum", others[-2][0] < 262, str(others[-2]))

# ---------------- 练 6.4-1 ----------------
okk = True
for _ in range(2000):
    p, q = random.uniform(0.5, 6), random.uniform(0.5, 6)
    k = random.uniform(0.05, 0.95) * p * q
    M, N = (p, k / p), (k / q, q)
    okk &= abs(0.5 * p * M[1] - 0.5 * q * N[0]) < 1e-9                    # (1)
    okk &= abs((q - M[1]) / q - (p - N[0]) / p) < 1e-9                    # (3)
    k2 = p * q / 2
    okk &= abs(k2 / q - p / 2) < 1e-12                                     # (2)
check("p6.4-1 (1)(2)(3) true", okk)
p = 3.0
m = (2 - math.sqrt(3)) * p
k = m * p
M, N = (p, k / p), (k / p, p)
OM, ON, MN = math.hypot(*M), math.hypot(*N), math.hypot(M[0] - N[0], M[1] - N[1])
check("p6.4-1 (4) false: equilateral when p=q, k=(2-sqrt3)p^2", close(OM, MN, 1e-9) and close(OM, ON, 1e-9) and k < p * p,
      "OM=%.4f MN=%.4f" % (OM, MN))


# ---------------- 练 6.4-2 ----------------
def best2(times, pre):
    names = list(times)
    best = None
    for order in itertools.permutations(names):
        pos = {t: i for i, t in enumerate(order)}
        if any(pos[p] > pos[t] for t in names for p in pre[t]):
            continue
        for assign in itertools.product((0, 1), repeat=len(names)):
            free = [0, 0]
            fin = {}
            for t, mm in zip(order, assign):
                s = max([free[mm]] + [fin[p] for p in pre[t]])
                fin[t] = s + times[t]
                free[mm] = fin[t]
            ms = max(fin.values())
            best = ms if best is None else min(best, ms)
    return best


times = {"A": 5, "B": 6, "C": 3, "D": 2, "E": 7, "F": 8}
pre = {"A": [], "B": ["A"], "C": [], "D": ["C"], "E": ["D"], "F": ["A"]}
check("p6.4-2 (1) 31", sum(times.values()) == 31)
check("p6.4-2 (2) 18", best2(times, pre) == 18)

# ---------------- 练 6.4-3 ----------------
pos = [0, 3, 5, 6, 10]
ppl = [4, 2, 1, 1, 3]
tot = [sum(n * abs(x - pos[k]) for x, n in zip(pos, ppl)) for k in range(5)]
check("p6.4-3 (1) at A3 = 40", tot[2] == 40, str(tot))
check("p6.4-3 (2) A2 minimal (38)", min(tot) == tot[1] == 38 and sorted(tot)[1] > 38)

print("ALL 6.3/6.4 CHECKS PASSED" if ok else "SOME CHECKS FAILED")
