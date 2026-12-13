#!/usr/bin/env python3
"""Checks for the sample problems of chapter 3 (new curriculum content)."""
import itertools
import random
from fractions import Fraction as Fr

import sympy as sp

ok = True


def check(name, cond, extra=""):
    global ok
    print(("PASS " if cond else "FAIL ") + name + ((" (" + str(extra) + ")") if extra else ""))
    ok = ok and bool(cond)


x, m, a, b, n = sp.symbols("x m a b n", real=True)

# 样题 1: x^2-4x+1=0
r = sp.solve(x ** 2 - 4 * x + 1, x)
check("S1 x1^2+x2^2=14, 1/x1+1/x2=4", sp.simplify(r[0] ** 2 + r[1] ** 2) == 14 and sp.simplify(1 / r[0] + 1 / r[1]) == 4)

# 样题 2: x^2-(m+2)x+2m=0
disc = sp.expand((m + 2) ** 2 - 8 * m)
check("S2 (1) discriminant = (m-2)^2", sp.expand(disc - (m - 2) ** 2) == 0)
sols = sp.solve(sp.Eq((m + 2) ** 2 - 4 * m, 13), m)
check("S2 (2) m = ±3", sorted(sols) == [-3, 3])
check("S2 roots are 2 and m", sp.expand((x - 2) * (x - m) - (x ** 2 - (m + 2) * x + 2 * m)) == 0)

# 样题 3: quartiles
d = [132, 140, 145, 150, 152, 156, 160, 164, 168, 172, 180, 190]
med = Fr(d[5] + d[6], 2)
q1 = Fr(d[2] + d[3], 2)
q3 = Fr(d[8] + d[9], 2)
check("S3 (1) 158, 147.5, 170, IQR 22.5", (med, q1, q3, q3 - q1) == (158, Fr(295, 2), 170, Fr(45, 2)))
check("S3 (2) 3 excellent, 3 need practice", sum(v >= q3 for v in d) == 3 and sum(v < q1 for v in d) == 3)

# 样题 4: box plots 甲 (60,70,78,86,96), 乙 (52,72,80,84,100)
jia, yi = (60, 70, 78, 86, 96), (52, 72, 80, 84, 100)
s4 = [yi[2] > jia[2], jia[3] - jia[1] > yi[3] - yi[1], yi[2] >= 80, jia[4] - jia[0] > yi[4] - yi[0]]
check("S4 ①②③ true, ④ false", s4 == [True, True, True, False], s4)


# 样题 5: split 1,2,3,8,9 into two consecutive groups minimising total SS
def ss(g):
    mu = Fr(sum(g), len(g))
    return sum((Fr(v) - mu) ** 2 for v in g)


data = [1, 2, 3, 8, 9]
splits = [(ss(data[:k]), ss(data[k:])) for k in range(1, 5)]
check("S5 sums 37, 0.5+62/3, 2.5, 29", [p + q for p, q in splits] == [37, Fr(1, 2) + Fr(62, 3), Fr(5, 2), 29], splits)
check("S5 best {1,2,3},{8,9}", min(range(4), key=lambda i: sum(splits[i])) == 2)

# 样题 6: (2n+1)^2-(2n-1)^2 = 8n; difference of squares of any two odd numbers is a multiple of 8
check("S6 (1)", sp.expand((2 * n + 1) ** 2 - (2 * n - 1) ** 2 - 8 * n) == 0)
check("S6 (2)", all(((2 * p + 1) ** 2 - (2 * q + 1) ** 2) % 8 == 0 for p, q in itertools.product(range(-60, 61), repeat=2)))

# 样题 7: a+b=2 -> ab<=1
check("S7", sp.expand(1 - a * (2 - a) - (a - 1) ** 2) == 0
      and all(u * (2 - u) <= 1 + 1e-12 for u in [random.uniform(-50, 50) for _ in range(5000)]))

# 样题 10: y = x^2-2x+c
f = lambda xv, c: xv ** 2 - 2 * xv + c
xs = [Fr(i, 100) for i in range(0, 301)]
check("S10 (1) c=-3 on [0,3]: min -4, max 0", min(f(v, -3) for v in xs) == -4 and max(f(v, -3) for v in xs) == 0)
xs2 = [Fr(i, 100) for i in range(-100, 201)]
check("S10 (2) max on [-1,2] is 5 -> c=2", max(f(v, 2) for v in xs2) == 5)

print("ALL CHAPTER 3 CHECKS PASSED" if ok else "SOME CHECKS FAILED")
