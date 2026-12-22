#!/usr/bin/env python3
"""Forward view to 2030: how much depreciation is already on its way, how fast the profit
*before* depreciation has to grow for today's prices to pay, and what three futures would return.

  python3 -I build_forward_view.py        -> ../data/forward_view.md, ../data/forward_view.csv, ../data/forward_scenarios.csv

Inputs
  * reported quarters and years: SEC XBRL files of the first study (fundamentals_*.csv)
  * market value, tax rate, payout yield: price_implied_expectations.md of the first study
    (market value 2026-12-20, companiesmarketcap.com, secondary)
  * 2026 capital spending = middle of each company's own guidance (October 2026 calls)
  * 2027 capital spending = S&P Global forecasts quoted by The Motley Fool, 2026-09-06
    https://www.fool.com/investing/2026/09/06/hyperscalers-driving-ai-capex-cash-flow/
    and, as a lower case, a consensus compilation (search summary, consensus_and_valuation.md)
  * one-off items, from the calls: Amazon -4.3 (Q3 2025: FTC settlement 2.5, severance 1.8), -2.4 (Q4 2025),
    +1.2 (Q2 2026: tariff refunds, energy contracts); Alphabet -3.5 (Q3 2025: European Commission fine);
    Meta -3.6 (Q2 2026: legal 2.4, severance 1.2), -9.9 (Q3 2026: legal)
  * asset lives: servers and network gear 6 years, buildings 25 years; short-lived share 75% for
    Microsoft and 65% for Alphabet (their calls), 70% assumed for Amazon and Meta
  * S&P 500: 16.9 times next-12-month profit at 7,196.60 and 16.4% profit growth in 2027 (FactSet
    2026-12-18, search summary) -> 2026 profit per index share of about 366; close 7,301.33
Everything computed is inference; the spending after 2027 and the end P/Es are assumptions.
"""
import csv, os
from collections import defaultdict
HERE = os.path.dirname(os.path.abspath(__file__))
OLD = os.path.join(HERE, "..", "..", "Tech waves and AI agent profits", "data")
OUT = os.path.join(HERE, "..", "data")
S = ["MSFT", "GOOGL", "AMZN", "META"]
SHORT = {"MSFT": .75, "GOOGL": .65, "AMZN": .70, "META": .70}
G26 = {"MSFT": 170, "GOOGL": 200, "AMZN": 220, "META": 140}
F27 = {"MSFT": 189, "GOOGL": 357, "AMZN": 319.1, "META": 164}
F27_META = dict(F27, META=210)   # brokers' average for Meta after its October 2026 call (search summary, late_facts.md of the second study)
F27_LOW = {"MSFT": 207.6, "GOOGL": 284.8, "AMZN": 256.5, "META": 185.6}
MC = {"MSFT": 3357, "GOOGL": 3425, "AMZN": 2858, "META": 1821}
TAX = {"MSFT": 1 - 131.1 / 163.2, "GOOGL": 1 - 128.6 / 157.0, "AMZN": 1 - 80.8 / 104.4, "META": .17}
PAY = {"MSFT": .014, "GOOGL": 0.0, "AMZN": 0.0, "META": .001}
ONEOFF = {("AMZN", "2025-09-30"): 4.3, ("AMZN", "2025-12-31"): 2.4, ("AMZN", "2026-06-30"): -1.2, ("GOOGL", "2025-09-30"): 3.5,
          ("META", "2026-06-30"): 3.6, ("META", "2026-09-30"): 9.9}       # added back to operating income
STAKE = {"GOOGL": 278, "AMZN": 297}   # Anthropic shares at $155.07 (first study)
FLAT, PAUSE, BUST = (1, 1, 1), (.7, .7, .8), (.5, .4, .4)
PATHS = [("stays at the 2027 level", FLAT), ("a pause: 30% lower in 2028-29, 20% lower in 2030", PAUSE), ("a bust: half in 2028, 40% of the 2027 level after", BUST)]
Y = 4                          # four quarters to Sept 2026 -> four quarters to Sept 2030
q, a = defaultdict(dict), defaultdict(dict)
for r in csv.DictReader(open(os.path.join(OLD, "fundamentals_quarterly.csv"))):
    if r["value"]: q[(r["symbol"], r["metric"])][r["period_end"]] = float(r["value"]) / 1e9
for r in csv.DictReader(open(os.path.join(OLD, "fundamentals_annual.csv"))):
    if r["value"]: a[(r["symbol"], r["metric"])][int(r["fiscal_year"])] = float(r["value"]) / 1e9
Q = lambda s, m, d: q[(s, m)][d] + (ONEOFF.get((s, d), 0) if m == "operating_income" else 0)


def ttm(s, m, lag=0):
    k = sorted(q[(s, m)]); k = k[:len(k) - lag] if lag else k
    return sum(Q(s, m, d) for d in k[-4:])


def calendar(s, m):
    by = defaultdict(list)
    for d, v in q[(s, m)].items(): by[int(d[:4])].append(v)
    return {y: sum(v) for y, v in by.items() if len(v) == 4}


def capex_by_year(s, path=FLAT, f27=F27):
    cap = calendar(s, "capex")
    for y, v in a[(s, "capex")].items(): cap.setdefault(y, v)      # fiscal years for the early, small years
    cap = {y: v for y, v in cap.items() if y < 2026}
    cap[2026], cap[2027] = G26[s], f27[s]
    for i, p in enumerate(path): cap[2028 + i] = f27[s] * p
    return cap


def in_service(cap):           # half of a year's purchases start to depreciate that year, half the next
    return {y: .5 * cap[y] + .5 * cap.get(y - 1, .8 * cap[y]) for y in cap}


def straight(n, k):            # straight line over n years, half a year in the first and the last
    return 0 if k < 0 or k > n else (.5 if k in (0, n) else 1) / n


def dep(serv, s, y, life=6):
    return sum(c * (SHORT[s] * straight(life, y - v) + (1 - SHORT[s]) * straight(25, y - v)) for v, c in serv.items())


def da_now(s):                 # calendar 2026, estimated as the middle of the last four quarters and the last quarter x 4
    return (ttm(s, "da") + q[(s, "da")][max(q[(s, "da")])] * 4) / 2


def dep_year(s, path, y, f27=F27, life=6):
    serv = in_service(capex_by_year(s, path, f27))
    return dep(serv, s, y, life) + da_now(s) - dep(serv, s, 2026)  # what the simple model misses today is kept constant


def pre(s, lag=0): return ttm(s, "operating_income", lag) + ttm(s, "da", lag)


def hurdle(s, path, end_pe=20, mc=None, ret=.10, f27=F27, life=6):
    d30 = dep_year(s, path, 2030, f27, life); m = mc or MC[s]
    need = m * ((1 + ret) / (1 + PAY[s])) ** Y / end_pe / (1 - TAX[s])
    return dict(d30=d30, need=need, g_oi=(need / ttm(s, "operating_income")) ** (1 / Y) - 1, g=((need + d30) / pre(s)) ** (1 / Y) - 1)


def spend(s, path):            # capital spending of the four 12-month periods that end in Sept 2026, 2027, 2028, 2029
    first9 = sum(v for d, v in q[(s, "capex")].items() if d.startswith("2026") and d <= "2026-09-30"); f = F27[s]
    return [ttm(s, "capex"), G26[s] - first9 + .75 * f, .25 * f + .75 * f * path[0], .25 * f * path[0] + .75 * f * path[1]]


def pays(s, g, path, end_pe, stake_ret=None):
    oi = pre(s) * (1 + g) ** Y - dep_year(s, path, 2030)
    core = max(oi, 0) * (1 - TAX[s]) * end_pe
    st = STAKE.get(s, 0) * (1 + stake_ret) ** Y if stake_ret is not None else 0
    return (1 + PAY[s]) * ((core + st) / MC[s]) ** (1 / Y) - 1


pc = lambda v: f"{v:+.0%}"
md = ["# Forward view to 2030: the bill that has not reached the income statement yet", "",
      "Generated by `tools/build_forward_view.py`; inputs, one-off items and assumptions are listed at the top of that file. US$ billions. "
      "\"Profit before depreciation\" = operating income (without the one-off items) + depreciation and amortisation. Everything computed is inference.", "",
      "## 1. Today (four quarters to 2026-09-30)", "",
      "| Company | Operating income, like for like | a year earlier | D&A | a year earlier | Profit before depreciation | growth | as reported | Capex | Capex / D&A | D&A, last quarter x 4 |",
      "|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|"]
raw = lambda s, lag: sum(q[(s, m)][d] for m in ("operating_income", "da") for d in (sorted(q[(s, m)])[:-lag] if lag else sorted(q[(s, m)]))[-4:])
T = [0] * 8
for s in S:
    v = [ttm(s, "operating_income"), ttm(s, "operating_income", 4), ttm(s, "da"), ttm(s, "da", 4), ttm(s, "capex"), q[(s, "da")][max(q[(s, "da")])] * 4, raw(s, 0), raw(s, 4)]
    T = [x + y for x, y in zip(T, v)]
    md.append(f"| {s} | {v[0]:.1f} | {v[1]:.1f} | {v[2]:.1f} | {v[3]:.1f} | {v[0]+v[2]:.1f} | {(v[0]+v[2])/(v[1]+v[3])-1:+.1%} | {v[6]/v[7]-1:+.1%} | {v[4]:.1f} | {v[4]/v[2]:.1f} | {v[5]:.1f} |")
v = T
md += [f"| four together | {v[0]:.1f} | {v[1]:.1f} | {v[2]:.1f} | {v[3]:.1f} | {v[0]+v[2]:.1f} | {(v[0]+v[2])/(v[1]+v[3])-1:+.1%} | {v[6]/v[7]-1:+.1%} | {v[4]:.1f} | {v[4]/v[2]:.1f} | {v[5]:.1f} |", "",
       "Quarter by quarter, four together, like for like, against the same quarter a year earlier:", "", "| Quarter | Profit before depreciation | growth | D&A | growth | Capex | growth |", "|---|---:|---:|---:|---:|---:|---:|"]
ds = sorted(q[("MSFT", "da")])
for i, d in enumerate(ds):
    if i >= 4 and all(d in q[(s, "da")] and ds[i - 4] in q[(s, "da")] for s in S):
        f = lambda m, x: sum(Q(s, m, x) for s in S); e = ds[i - 4]
        p, p0 = f("operating_income", d) + f("da", d), f("operating_income", e) + f("da", e)
        md.append(f"| {d} | {p:.1f} | {p/p0-1:+.0%} | {f('da', d):.1f} | {f('da', d)/f('da', e)-1:+.0%} | {f('capex', d):.1f} | {f('capex', d)/f('capex', e)-1:+.0%} |")
md += ["", "Four-year growth of profit before depreciation a year, full fiscal years, as reported:", ""]
H = {}
for s in S:
    ys = sorted(y for y in a[(s, "operating_income")] if y in a[(s, "da")]); P = lambda y: a[(s, "operating_income")][y] + a[(s, "da")][y]
    w = [(y - 4, y, (P(y) / P(y - 4)) ** .25 - 1) for y in ys if y - 4 in ys and y >= 2018]; H[s] = next(g for _, y, g in w if y == 2025)
    md.append(f"- {s}: " + ", ".join(f"FY{p}-{y} {g:.0%}" for p, y, g in w))
o = [sum(a[(s, m)][y] for s in S for m in ("operating_income", "da")) for y in (2021, 2025)]
md += [f"- four together, fiscal 2021 to 2025: {o[0]:.0f} to {o[1]:.0f} = {(o[1]/o[0])**.25-1:.1%} a year", "",
       "## 2. Does the depreciation model work? Predicting later years from the spending actually made", "",
       "The model is set once on a past year (one constant per company) and then only given the later capital spending.", "", "| Set on | Company | Year predicted | Model | Actual | Miss |", "|---|---|---:|---:|---:|---:|"]
def back(base, names, target=2026):
    m = act = 0
    for s in names:
        serv, c = in_service(capex_by_year(s)), calendar(s, "da"); real = c.get(target) if target < 2026 else da_now(s)
        p = dep(serv, s, target) + c[base] - dep(serv, s, base); m += p; act += real
        md.append(f"| {base} | {s} | {target} | {p:.1f} | {real:.1f} | {p/real-1:+.0%} |")
    md.append(f"| {base} | together | {target} | {m:.1f} | {act:.1f} | {m/act-1:+.0%} |")
back(2022, ["AMZN", "META"]); back(2023, ["GOOGL", "AMZN", "META"])
s = "MSFT"; fy = {y: v for y, v in a[(s, "capex")].items() if y <= 2026}; serv = in_service(fy); real = a[(s, "da")]
for base, target in ((2023, 2026),):
    p = dep(serv, s, target) + real[base] - dep(serv, s, base); md.append(f"| FY{base} | MSFT (fiscal years) | {target} | {p:.1f} | {real[target]:.1f} | {p/real[target]-1:+.0%} |")
md += ["", "2026 = middle of the last four quarters and the last quarter times four. Quarterly D&A is tagged from 2022 for Amazon and Meta and from 2023 for Alphabet; Microsoft lengthened server lives in fiscal 2023, so it is set on that year.", "",
       "## 3. The bill: depreciation of the four by year", "", "| Path of capital spending after 2027 | 2026 | 2027 | 2028 | 2029 | 2030 |", "|---|---:|---:|---:|---:|---:|"]
for lab, p in PATHS: md.append(f"| {lab} | " + " | ".join(f"{sum(dep_year(s, p, y) for s in S):.0f}" for y in range(2026, 2031)) + " |")
low = sum(dep_year(s, PAUSE, 2030, F27_LOW) for s in S)
md += [f"| a pause, starting from the lower 2027 forecast ({sum(F27_LOW.values()):.0f} instead of {sum(F27.values()):.0f}) | " + " | ".join(f"{sum(dep_year(s, PAUSE, y, F27_LOW) for s in S):.0f}" for y in range(2026, 2031)) + " |",
       f"| a pause, servers last 5 years instead of 6 | " + " | ".join(f"{sum(dep_year(s, PAUSE, y, F27, 5) for s in S):.0f}" for y in range(2026, 2031)) + " |", "",
       "## 4. How fast profit before depreciation must grow for a 10% yearly return to the end of 2030", "", "Share then trades at 20 times after-tax operating profit unless stated.", "",
       "| Company | Path after 2027 | D&A last four quarters -> 2030 | Operating income needed in 2030 (a year) | **Profit before depreciation must grow** | end P/E 25 | without the Anthropic shares | lower 2027 forecast |", "|---|---|---|---:|---:|---:|---:|---:|"]
rows = []
for s in S:
    for lab, p in PATHS:
        x, x25, xl = hurdle(s, p), hurdle(s, p, 25), hurdle(s, p, f27=F27_LOW); xs = hurdle(s, p, mc=MC[s] - STAKE[s]) if s in STAKE else None
        md.append(f"| {s} | {lab} | {ttm(s,'da'):.0f} -> {x['d30']:.0f} | {x['need']:.0f} ({x['g_oi']:+.0%}) | **{x['g']:+.1%}** | {x25['g']:+.1%} | " + (f"{xs['g']:+.1%}" if xs else "-") + f" | {xl['g']:+.1%} |")
        rows.append([s, lab, round(pre(s), 1), round(ttm(s, "da"), 1), round(x["d30"], 1), round(x["need"], 1), round(x["g"], 4), round(x25["g"], 4), round(xl["g"], 4)])
tp = sum(pre(s) for s in S); tot = {}
for lab, p in PATHS:
    n = sum(hurdle(s, p)["need"] + hurdle(s, p)["d30"] for s in S); tot[lab] = n
    md.append(f"| four together | {lab} | {sum(ttm(s,'da') for s in S):.0f} -> {sum(hurdle(s, p)['d30'] for s in S):.0f} | {sum(hurdle(s, p)['need'] for s in S):.0f} | **{(n/tp)**(1/Y)-1:+.1%}** | | | |")
heavy = (real[2026] - real[2023]) / (dep(serv, "MSFT", 2026) - dep(serv, "MSFT", 2023))     # how much more Microsoft's bill rose than the model says
hm = hurdle("MSFT", PAUSE); extra = (heavy - 1) * (hm["d30"] - ttm("MSFT", "da"))
g_hm = ((hm["need"] + hm["d30"] + extra) / pre("MSFT")) ** (1 / Y) - 1
g_h4 = ((tot[PATHS[1][0]] + extra) / tp) ** (1 / Y) - 1
lease = [a[("MSFT", "finance_lease_additions")][y] for y in (2024, 2025, 2026)]
md += ["", f"If Microsoft's depreciation keeps rising {heavy:.1f} times as fast as the model says (section 2; assets taken on finance leases, {' + '.join(f'{v:.1f}' for v in lease)} in fiscal 2024-2026, are not in capital spending), "
       f"its 2030 bill on the pause path is {hm['d30'] + extra:.0f} instead of {hm['d30']:.0f}, its hurdle {g_hm:.1%} instead of {hm['g']:.1%}, and the hurdle of the four together {g_h4:.1%} instead of {(tot[PATHS[1][0]]/tp)**(1/Y)-1:.1%}."]
xm = hurdle("META", PAUSE, f27=F27_META); xs0 = hurdle("META", PAUSE)
b_meta = lambda f: (1 + PAY["META"]) * ((pre("META") * (1 + g_meta) ** Y - dep_year("META", PAUSE, 2030, f)) * (1 - TAX["META"]) * 20 / MC["META"]) ** .25 - 1
g_meta = (sum(a[("META", m)][2025] for m in ("operating_income", "da")) / sum(a[("META", m)][2021] for m in ("operating_income", "da"))) ** .25 - 1
md += ["", f"If Meta spends {F27_META['META']} in 2027 (brokers' average after its October call, search summary) instead of {F27['META']} (S&P Global in September), its 2030 bill on the pause path is {xm['d30']:.0f} instead of {xs0['d30']:.0f}, "
       f"its hurdle {xm['g']:.1%} instead of {xs0['g']:.1%}, and its return in future B (section 5) {b_meta(F27_META):+.1%} instead of {b_meta(F27):+.1%}.",
       "Not in the model: new debt and new shares. Each needs money from outside in some years, so the true returns of Alphabet, Amazon and Meta are likely to be somewhat lower than shown here."]
md += ["", "What that means in new AI revenue: if everything else keeps growing at the rate in the first column, the rest has to come from AI, at 55 cents of profit before depreciation for each dollar of revenue (first study's assumption).", "",
       "| Other business grows | needed in 2030 beyond that (profit before depreciation) | = AI revenue a year, pause path | same, spending stays at the 2027 level |", "|---:|---:|---:|---:|"]
for g in (.10, .12, .15):
    e = [tot[l] - tp * (1 + g) ** Y for l, _ in PATHS[:2]]
    md.append(f"| {g:.0%} | {e[1]:.0f} | {e[1]/.55:.0f} | {e[0]/.55:.0f} |")
md += ["", "### The same question per dollar: how much extra profit must each dollar of spending bring?", "",
       "Extra profit before depreciation over four years, divided by the capital spending of the four 12-month periods before each step (a dollar spent this year shows up in next year's profit). "
       "Everything a company earns more is credited to the spending, so the true return on the AI part is lower. History of other companies: growth_persistence.md, section 6.", "",
       "| Company | last four quarters | average of the last four fiscal years | needed for 10% a year: spending stays | a pause | a bust |", "|---|---:|---:|---:|---:|---:|"]
fy = {"MSFT": 2026, "GOOGL": 2025, "AMZN": 2025, "META": 2025}
an = lambda s, y: a[(s, "operating_income")][y] + a[(s, "da")][y]
tot_y = [0] * 4
for s in S:
    y = fy[s]; u = [pre(s) - pre(s, 4), ttm(s, "capex", 4), an(s, y) - an(s, y - 4), sum(a[(s, "capex")][t] for t in range(y - 4, y))]; tot_y = [m + n for m, n in zip(tot_y, u)]
    md.append(f"| {s} | {100*u[0]/u[1]:.0f} cents | {100*u[2]/u[3]:.0f} cents | " + " | ".join(f"{100*(hurdle(s, p)['need'] + hurdle(s, p)['d30'] - pre(s))/sum(spend(s, p)):.0f} cents" for _, p in PATHS) + " |")
u = tot_y; ALL = {l: sum(sum(spend(s, p)) for s in S) for l, p in PATHS}
md += [f"| four together | {100*u[0]/u[1]:.0f} cents | {100*u[2]/u[3]:.0f} cents | " + " | ".join(f"{100*(tot[l] - tp)/ALL[l]:.0f} cents" for l, _ in PATHS) + " |", "",
       "Spending counted, four together: " + "; ".join(f"{ALL[l]:.0f} ({l})" for l, _ in PATHS) + ".",
       "", "## 5. Three futures", "",
       "- A \"demand catches up\": each company keeps the like-for-like growth of its last four quarters for four years; spending stays at the 2027 level; end P/E 22; Anthropic shares grow with the index.",
       "- B \"it takes longer\": each grows at its own average of the last four fiscal years; a pause; end P/E 20; Anthropic shares grow with the index.",
       "- C \"it does not pay\": 10% a year for all, about what large companies that had just grown 20% did at the median afterwards (growth_persistence.md, section 4); a bust; end P/E 16; Anthropic shares lose half.", "",
       "NVIDIA: profit moves with the four's spending against the last four quarters, less one fifth for lost share and margin. TSMC: 68% of revenue is high-performance computing (Q3 2026 call) and moves with the four's spending against the last quarter times four; the rest grows 5% a year; dividend 1%. "
       "S&P 500: profit per share +11% / +7% / +1% a year from 366 in 2026, end P/E 21 / 19 / 16, dividend 1.1%.", ""]
G = {"A": {s: pre(s) / pre(s, 4) - 1 for s in S}, "B": H, "C": {s: .10 for s in S}}
PA, PE = {"A": FLAT, "B": PAUSE, "C": BUST}, {"A": 22, "B": 20, "C": 16}
EPS = 7196.60 / 16.9 / 1.164
spx = {k: 1.011 * (EPS * (1 + g) ** 4 * pe / 7301.33) ** .25 - 1 for k, g, pe in (("A", .11, 21), ("B", .07, 19), ("C", .01, 16))}
cap4, capq = sum(ttm(s, "capex") for s in S), sum(q[(s, "capex")][max(q[(s, "capex")])] for s in S) * 4
R = {k: {} for k in "ABC"}
for k in "ABC":
    c30 = sum(F27.values()) * PA[k][2]
    for s in S: R[k][s] = pays(s, G[k][s], PA[k], PE[k], spx[k] if k != "C" else .5 ** .25 - 1)
    R[k]["NVDA"] = 1.023 * (.8 * c30 / cap4 * 199.7 * PE[k] / 3389) ** .25 - 1
    R[k]["TSM"] = 1.01 * ((.68 * c30 / capq + .32 * 1.05 ** 4) * PE[k] / 19) ** .25 - 1
    R[k]["CORE"] = (sum((1 + R[k][s]) ** 4 for s in ("MSFT", "GOOGL", "AMZN", "TSM")) / 4) ** .25 - 1; R[k]["SPX"] = spx[k]
prob = {"A": .30, "B": .40, "C": .30}
md += ["| Yearly return to the end of 2030 | A | B | C | weighted 30 / 40 / 30 |", "|---|---:|---:|---:|---:|"]
for s, n in (("MSFT", "Microsoft"), ("GOOGL", "Alphabet"), ("AMZN", "Amazon"), ("TSM", "TSMC"), ("CORE", "these four, equal parts, never rebalanced"), ("META", "Meta"), ("NVDA", "NVIDIA"), ("SPX", "S&P 500")):
    md.append(f"| {n} | " + " | ".join(pc(R[k][s]) for k in "ABC") + f" | {pc(sum(prob[k]*R[k][s] for k in 'ABC'))} |")
md += ["", "| Growth of profit before depreciation used | A | B | C |", "|---|---:|---:|---:|"] + [f"| {s} | " + " | ".join(f"{G[k][s]:.0%}" for k in "ABC") + " |" for s in S]
oi_h = pre("MSFT") * (1 + H["MSFT"]) ** Y - hm["d30"] - extra
md += [f"| Microsoft with the heavier bill, future B |  | {(1 + PAY['MSFT']) * (oi_h * (1 - TAX['MSFT']) * 20 / MC['MSFT']) ** .25 - 1:+.1%} |  |"]
g4 = {k: (sum(pre(s) * (1 + G[k][s]) ** 4 for s in S) / tp) ** .25 - 1 for k in "ABC"}
lab = dict(zip("ABC", [l for l, _ in PATHS]))
yl = {k: 100 * tp * ((1 + g4[k]) ** 4 - 1) / ALL[lab[k]] for k in "ABC"}
from statistics import NormalDist
SD = 6.3   # points a year: spread of four-stock baskets drawn from the ten largest around the mean of the ten, held four years, starts 1996-2022 (report_arithmetic.md, section 5)
lead = {k: 100 * (R[k]["CORE"] - R[k]["SPX"]) for k in "ABC"}; pb = {k: NormalDist().cdf(lead[k] / SD) for k in "ABC"}
md += [f"| four together | " + " | ".join(f"{g4[k]:.0%}" for k in "ABC") + " |",
       "| = extra profit per dollar of spending | " + " | ".join(f"{yl[k]:.0f} cents" for k in "ABC") + " |", "",
       "Equal basket of Microsoft, Alphabet, Amazon and TSMC minus the S&P 500, points a year: " + "; ".join(f"{k} {lead[k]:+.1f}" for k in "ABC") + ".", "",
       f"Chance that the basket beats the S&P 500, if real results scatter around these figures as such baskets did in the past (standard deviation {SD} points a year): " + "; ".join(f"{k} {pb[k]:.0%}" for k in "ABC")
       + f"; weighted {sum(prob[k]*pb[k] for k in 'ABC'):.0%}. The past alone says 69% (four names out of the ten largest, held four years).", "",
       "The result hangs on the end P/E. Basket minus S&P 500 in future B, points a year, when the four companies end at:", "", "| end P/E | 18 | 20 | 22 | 24 | 26 |", "|---|---:|---:|---:|---:|---:|"]
def core(pe): return (sum((1 + pays(s, G["B"][s], PAUSE, pe, spx["B"])) ** 4 for s in ("MSFT", "GOOGL", "AMZN")) + (1 + R["B"]["TSM"]) ** 4) / 4
md += ["| B, basket minus index | " + " | ".join(f"{100*(core(pe) ** .25 - 1 - spx['B']):+.1f}" for pe in (18, 20, 22, 24, 26)) + " |",
       "", "Today's P/E on like-for-like operating income after tax: " + "; ".join(f"{s} {MC[s]/(ttm(s,'operating_income')*(1-TAX[s])):.1f}" for s in S) + "; without the Anthropic shares: "
       + "; ".join(f"{s} {(MC[s]-STAKE[s])/(ttm(s,'operating_income')*(1-TAX[s])):.1f}" for s in STAKE) + f"; S&P 500 {7301.33/EPS:.1f} on 2026 profit.",
       "", "## 6. What each growth rate would pay (a year to the end of 2030, end P/E 20, pause path, Anthropic shares left out)", "", "| Company | 10% | 15% | 20% | 25% | 30% |", "|---|---:|---:|---:|---:|---:|"]
for s in S: md.append(f"| {s} | " + " | ".join(pc(pays(s, g, PAUSE, 20)) for g in (.10, .15, .20, .25, .30)) + " |")
md += ["", "## 7. What NVIDIA needs", "", f"- Core earnings 199.7, market value 3,389, payout yield 2.3% (first study): for 10% a year at 20 times, profit in 2030 must be {(1.10/1.023)**4*3389/199.7/20:.2f} times today's.",
       f"- The four spent {cap4:.0f} in the last four quarters ({capq:.0f} at the pace of the last quarter); guided {sum(G26.values())} for 2026; {sum(F27.values()):.0f} forecast for 2027. Paths in 2030: " + "; ".join(f"{sum(F27.values())*p[2]:.0f} ({l})" for l, p in PATHS) + "."]
open(os.path.join(OUT, "forward_view.md"), "w").write("\n".join(md) + "\n")
with open(os.path.join(OUT, "forward_view.csv"), "w", newline="") as fh:
    w = csv.writer(fh, lineterminator="\n")
    w.writerow(["symbol", "path_after_2027", "profit_before_dep_ttm", "da_ttm", "da_2030", "op_income_needed_2030", "growth_needed", "growth_needed_end_pe_25", "growth_needed_low_2027_capex"]); w.writerows(rows)
with open(os.path.join(OUT, "forward_scenarios.csv"), "w", newline="") as fh:
    w = csv.writer(fh, lineterminator="\n"); w.writerow(["name", "A_demand_catches_up", "B_takes_longer", "C_does_not_pay"])
    for n in R["A"]: w.writerow([n] + [round(R[k][n], 5) for k in "ABC"])
print("\n".join(md))
