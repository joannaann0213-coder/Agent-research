"""Brute-force checks for the Section 6.1 (quadratic) problems."""
import itertools
import numpy as np

def lin(a, b, n, open_=True):
    xs = np.linspace(a, b, n)
    return xs[1:-1] if open_ else xs

def ok(msg, cond):
    print(("PASS " if cond else "FAIL ") + msg)
    assert cond, msg

# ---- Example 1: a>0, axis t.  -2<x1<-1, 2<x2<3, all y1>y2  <=>  t>=1
def ex1(t, a=1.0):
    f = lambda x: a * (x - t) ** 2
    X1 = lin(-2, -1, 400); X2 = lin(2, 3, 400)
    return all(f(x1) > f(x2) for x1 in X1[[0, -1, 200]] for x2 in X2) and all(f(x1) > f(x2) for x1 in X1 for x2 in X2[[0, -1, 200]])
ok("ex1 t=1 holds", ex1(1.0)); ok("ex1 t=5 holds", ex1(5.0)); ok("ex1 t=0.99 fails", not ex1(0.99)); ok("ex1 t=-3 fails", not ex1(-3))

# ---- Example 2: y=ax^2-4a^2x+1, x1=a, 3<=x2<=5, all y1>y2  <=>  a<0 or 5/3<a<3
def ex2(a):
    f = lambda x: a * x * x - 4 * a * a * x + 1
    return all(f(a) > f(x2) + 1e-12 for x2 in lin(3, 5, 2001, open_=False))
for a in np.linspace(-6, 6, 2401):
    if abs(a) < 1e-9: continue
    exp = (a < 0) or (5 / 3 < a < 3)
    if abs(a - 5 / 3) < 1e-6 or abs(a - 3) < 1e-6: continue
    assert ex2(a) == exp, a
ok("ex2 range a<0 or 5/3<a<3", True)
ok("ex2 a=3 fails", not ex2(3.0)); ok("ex2 a=5/3 fails", not ex2(5 / 3))

# ---- Practice 6.1-1: y=ax^2+bx (a<0); (2,4),(6,-12) -> axis 2 ; mn<0 -> y3<y1<y2
a, b = np.linalg.solve([[4, 2], [36, 6]], [4, -12])
ok("p1 (1) a=-1,b=4, axis x=2", abs(a + 1) < 1e-9 and abs(b - 4) < 1e-9 and abs(-b / (2 * a) - 2) < 1e-9)
cnt = 0
for a in (-0.3, -1, -2.5):
    for t in np.linspace(-6, 9, 3001):
        b = -2 * a * t
        f = lambda x: a * x * x + b * x
        if f(2) * f(6) < 0:
            cnt += 1
            assert 1 < t < 3
            assert f(7) < f(-1) < f(3), (a, t)
ok("p1 (2) y3<y1<y2 whenever mn<0 (and then 1<t<3), cases=%d" % cnt, cnt > 100)

# ---- Practice 6.1-2: a>0; (1) y(3)=c -> t=3/2 ; (2) 1<x1<2: y1<c<y2  <=> 1<=t<3/2
def p2(t, a=1.0, c=0.7):
    f = lambda x: a * (x - t) ** 2 - a * t * t + c
    return all(f(x1) < c - 1e-13 for x1 in lin(1, 2, 2001)) and c < f(3) - 1e-13
for t in np.linspace(-3, 5, 1601):
    exp = (1 <= t < 1.5)
    if abs(t - 1) < 1e-9 or abs(t - 1.5) < 1e-9: continue
    assert p2(t) == exp, t
ok("p2 range 1<=t<3/2", True); ok("p2 t=1 holds", p2(1.0)); ok("p2 t=1.5 fails", not p2(1.5))

# ---- Practice 6.1-3: y=(x-t)^2-t ; (2)(i) min=-2 -> t=2, max=2 ; (ii) all y1<y2 <=> t<-1/2 or t>3/2
f = lambda x, t: (x - t) ** 2 - t
t = 2.0
ys = [f(x, t) for x in lin(t - 1, t + 2, 3001, open_=False)]
ok("p3 (i) min -2, max 2", abs(min(ys) + 2) < 1e-9 and abs(max(ys) - 2) < 1e-9)
def p3(t):
    return all(f(x1, t) < f(1 - t, t) - 1e-12 for x1 in lin(t - 1, t + 2, 1501, open_=False))
for t in np.linspace(-4, 5, 1801):
    exp = (t < -0.5) or (t > 1.5)
    if abs(t + 0.5) < 1e-9 or abs(t - 1.5) < 1e-9: continue
    assert p3(t) == exp, t
ok("p3 (ii) t<-1/2 or t>3/2", True); ok("p3 t=-1/2 fails", not p3(-0.5)); ok("p3 t=3/2 fails", not p3(1.5))
print("ALL QUADRATIC CHECKS PASSED")
