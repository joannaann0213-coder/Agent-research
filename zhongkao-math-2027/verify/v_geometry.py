"""Coordinate checks for the Section 6.2 (geometry) problems."""
import math, random, sys, os
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from figlib import rot, mid, dist, foot, reflect, inter
def ang(a, o, b):
    v1 = (a[0]-o[0], a[1]-o[1]); v2 = (b[0]-o[0], b[1]-o[1])
    c = (v1[0]*v2[0]+v1[1]*v2[1])/(math.hypot(*v1)*math.hypot(*v2))
    return math.degrees(math.acos(max(-1, min(1, c))))
def near(x, y, eps=1e-7): return abs(x-y) < eps
random.seed(7)
# Example 3: right isosceles ACB (C right angle); CD rotated 90 ccw -> CE; N = mid AE: BE=AD, BE perp AB, BD = 2CN, CN perp AB
for _ in range(200):
    h = random.uniform(1, 5); A, B, C = (-h, 0), (h, 0), (0, h)
    D = (random.uniform(-h, h) * 0.98, 0); E = rot(D, 90, C); N = mid(A, E)
    assert near(dist(B, E), dist(A, D)) and near(ang(A, B, E), 90) and near(dist(B, D), 2*dist(C, N))
    assert near(N[0], 0)  # CN vertical => perpendicular to AB
    P = (2*N[0]-C[0], 2*N[1]-C[1])
    assert near(dist(A, P), dist(C, D)) and near(dist(C, P), dist(B, D)) and near(ang(C, A, P), ang(B, C, D))
print("PASS ex3")
# Example 4: AB=AC, base angle al<45; DC rotated ccw 2al about D -> DE; F = mid BE: angle AFD = 90; angle ADF = al
for _ in range(400):
    al = random.uniform(3, 44.5); B, C = (-1, 0), (1, 0); A = (0, math.tan(math.radians(al)))
    D = (random.uniform(-0.99, 0.99), 0); E = rot(C, 2*al, D); F = mid(B, E)
    assert near(ang(A, F, D), 90, 1e-6) and near(ang(A, D, F), al, 1e-6)
    G = (2*F[0]-D[0], 2*F[1]-D[1])
    assert near(ang(G, B, C), 2*al, 1e-6) and near(ang(A, B, G), al, 1e-6) and near(dist(A, G), dist(A, D)) and near(dist(B, G), dist(C, D))
    assert E[1] > 0 and G[1] > 0
# part (1): D midpoint -> E on ray BA (beyond A)
al = 32.0; A = (0, math.tan(math.radians(al))); E = rot((1, 0), 2*al, (0, 0))
assert near(ang(E, (-1, 0), (1, 0)), al) and dist((-1, 0), E) > dist((-1, 0), A)
print("PASS ex4")
# Practice 6.2-1: AB=AC apex al; D beyond C; AD rot ccw al -> AE: CE = BC + CD; angle DCE = al; angle ACE = angle ABD
for _ in range(200):
    al = random.uniform(10, 150); B, C = (-1, 0), (1, 0); A = (0, 1/math.tan(math.radians(al/2)))
    D = (1 + random.uniform(0.05, 3), 0); E = rot(D, al, A)
    assert near(dist(C, E), 2 + dist(C, D)) and near(ang(D, C, E), al, 1e-6) and near(ang(A, C, E), ang(A, B, D), 1e-6)
print("PASS p6.2-1")
# Practice 6.2-2: square, F = reflection of B over AE; G = DF ∩ AE: angle AGD = 45, BG + DG = sqrt2 AG
for _ in range(200):
    A, B, C, D = (0, 1), (0, 0), (1, 0), (1, 1); E = (random.uniform(0.02, 0.98), 0)
    F = reflect(B, A, E); G = inter(D, F, A, E)
    assert near(ang(A, G, D), 45, 1e-6) and near(dist(B, G)+dist(D, G), math.sqrt(2)*dist(A, G), 1e-6)
    H = mid(D, F); assert near(ang(A, H, G), 90, 1e-6) and dist(D, G) > dist(D, F)
print("PASS p6.2-2")
# Practice 6.2-3: half-angle model
for _ in range(200):
    h = 3.0; A, B, C = (0, h), (-h, 0), (h, 0)
    th = random.uniform(-44, 0)   # AD direction from vertical (deg), AE = th+45
    D = (h*math.tan(math.radians(th)), 0); E = (h*math.tan(math.radians(th+45)), 0)
    F = rot(D, 90, A)
    assert near(ang(D, A, E), 45, 1e-6) and near(ang(E, C, F), 90, 1e-6) and near(dist(C, F), dist(B, D)) and near(dist(E, F), dist(D, E), 1e-6)
    assert near(dist(B, D)**2 + dist(E, C)**2, dist(D, E)**2, 1e-6)
A, B, C, D, E = (0, 6), (-6, 0), (6, 0), (-3, 0), (2, 0)
assert near(ang(D, A, E), 45) and near(dist(D, E), 5) and near(dist(A, B), 6*math.sqrt(2))
print("PASS p6.2-3  (BD=3, EC=4 -> DE=5, BC=12, AB=6*sqrt2)")
print("ALL GEOMETRY CHECKS PASSED")
