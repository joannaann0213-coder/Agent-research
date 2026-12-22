#!/usr/bin/env python3
"""Did the rules used in the two earlier reports pick better stocks in the past?

  python3 -I test_rules.py      -> ../data/rules_test.md, ../data/rules_test_rows.csv

Two groups are tested.
A. Wide list: every US filer with a technology industry code and revenue of $1bn or more that year
   (fiscal years 2009-2023), chosen with that year's figures only.  Filers that no longer have a
   price (bought or gone) cannot be scored; they are counted by group, because leaving them out
   can bend the result.
B. The ten largest technology companies at each year-end 2007-2023 (first study's names,
   first-filed figures), where almost nothing is missing.
Signal month = about three months after the fiscal year-end (A) or the month after the filing (B).
Results are total returns against the S&P 500 with dividends, percentage points a year.
"""
import collections, csv, os, statistics as st, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from common import DATA, OLD1, TECH_SIC, growth, m2i, panel, prices, share, worst_fall, yearend_caps
PX, CL, SPX, SPL = prices(broad=True); MC = yearend_caps(CL)
ABROAD = ("CN", "HK", "KY", "KR", "JP", "TW")
SAME_BUSINESS_TWICE = {1649345, 1644675}                      # Broadcom vehicles filed in parallel
# JOYY is a Chinese company now registered in Singapore, so the filter on location did not catch it. Its US price is for a
# certificate of 20 shares while the share count is in single shares, which made its market value 20 times too large.
# Found and removed on 2026-12-22; it had supplied 5 of the 19 cases "above 20 times sales".
QUOTED_IN_BUNDLES_OF_SHARES = {1530238}


def on_todays_basis(s, count, filed):
    for d, x in SPL[s]:
        if d > filed: count *= x
    return count


def finish(d, s, i, m, p1, p3, p5, sh, sh1):
    """Fill in the signals and the later returns for one company-year."""
    rev = d["rev"] = m["revenue"]
    if "ocf" in m and "capex" in m: d["fcf"] = m["ocf"] - m["capex"]; d["fcfm"] = d["fcf"] / rev
    if p1.get("revenue", 0) > 0: d["g1"] = rev / p1["revenue"] - 1
    if p3.get("revenue", 0) > 0: d["g3"] = rev / p3["revenue"] - 1
    if "operating_income" in m: d["om"] = m["operating_income"] / rev
    if "operating_income" in p3 and p3.get("revenue", 0) > 0: d["om3"] = p3["operating_income"] / p3["revenue"]
    if m.get("operating_income", 0) > 0 and p5.get("operating_income", 0) > 0: d["pg"] = (m["operating_income"] / p5["operating_income"]) ** .2 - 1
    if sh and sh1 and .4 < sh / sh1 < 3: d["dsh"] = sh / sh1 - 1
    if sh and CL[s].get(i) and m.get("usd", True):
        d["ps"] = sh * CL[s][i] / rev
        if m.get("operating_income", 0) > 0: d["pe"] = sh * CL[s][i] / (.8 * m["operating_income"]); d["req"] = (1.1 ** 5 * d["pe"] / 20) ** .2 - 1
    for n in (36, 60):
        r, b = growth(PX[s], i, n), growth(SPX, i, n)
        if r and b: d[f"r{n}"] = r; d[f"x{n}"] = (r ** (12 / n) - b ** (12 / n)) * 100; d[f"dd{n}"] = worst_fall(PX[s], i, n)
    return d


# --- A. wide list
P, name, loc = panel()
code = {int(r["cik"]): r for r in csv.DictReader(open(os.path.join(DATA, "filer_codes.csv")))}
A, gone = [], []
for (c, y), m in P.items():
    if c not in code or code[c]["sic"] not in TECH_SIC or not 2009 <= y <= 2023 or m.get("revenue", 0) < 1e9 or loc[c][:2] in ABROAD or c in SAME_BUSINESS_TWICE or c in QUOTED_IN_BUNDLES_OF_SHARES: continue
    s = code[c]["tickers"].split("|")[0]; i = m2i(m["end"]) + 3; ok = bool(s) and bool(PX[s].get(i)) if s else False
    d = dict(group="wide", s=s or f"CIK{c}", name=name[c], y=y, i=i)
    def sh(yy):
        q = P.get((c, yy), {})
        return on_todays_basis(s, q["diluted_shares"], f"{q['shyear']}-{(int(q['end'][5:7]) + 1) % 12 + 1:02d}-28") if ok and q.get("diluted_shares") else None
    finish(d, s, i, m, P.get((c, y - 1), {}), P.get((c, y - 3), {}), P.get((c, y - 5), {}), sh(y), sh(y - 1))
    (A if ok else gone).append(d)

# --- B. the ten largest
F, FD = collections.defaultdict(dict), {}
for r in csv.DictReader(open(os.path.join(OLD1, "fundamentals_annual.csv"))):
    v = r["first_value"] or r["value"]
    if not v: continue
    k = (r["symbol"], int(r["period_end"][:4]) - (int(r["period_end"][5:7]) <= 3)); F[k][r["metric"]] = float(v)
    if r["metric"] == "revenue": FD[k] = r["first_filed"] or r["filed"]; F[k]["end"] = r["period_end"]; F[k]["usd"] = r["currency"] == "USD"
B = []
for (s, y), m in F.items():
    if (s, y) not in FD or not 2007 <= y <= 2023: continue
    ten = [t for v, t in sorted(((v, t) for t, v in MC[y].items() if PX[t].get(m2i(f"{y}-12"))), reverse=True)[:10]]
    i = max(min(m2i(FD[(s, y)]), m2i(m["end"]) + 4), m2i(m["end"]) + 1)
    if s not in ten or not PX[s].get(i): continue
    sh = lambda yy: on_todays_basis(s, F[(s, yy)]["diluted_shares"], FD[(s, yy)]) if (s, yy) in FD and F[(s, yy)].get("diluted_shares") else None
    B.append(finish(dict(group="ten largest", s=s, name=s, y=y, i=i), s, i, m, F.get((s, y - 1), {}), F.get((s, y - 3), {}), F.get((s, y - 5), {}), sh(y), sh(y - 1)))

has = lambda d, *k: all(x in d for x in k)
RULES = [
    ("Free cash flow above zero (\"own money\")", lambda d: d["fcf"] > 0 if has(d, "fcf") else None),
    ("Free cash flow at least 10% of revenue", lambda d: d["fcfm"] >= .10 if has(d, "fcfm") else None),
    ("Share count not rising", lambda d: d["dsh"] <= 0 if has(d, "dsh") else None),
    ("Revenue grew last year", lambda d: d["g1"] > 0 if has(d, "g1") else None),
    ("Revenue grew 10% or more last year", lambda d: d["g1"] >= .10 if has(d, "g1") else None),
    ("Revenue up over three years and margin not lower", lambda d: d["g3"] > 0 and d["om"] >= d["om3"] if has(d, "g3", "om", "om3") else None),
    ("Growth the price needs is no higher than past growth", lambda d: d["req"] <= d["pg"] if has(d, "req", "pg") else None),
    ("Core P/E below 15", lambda d: d["pe"] < 15 if has(d, "pe") else None),
    ("Cheap and slow: core P/E below 15, revenue growth 0-10%", lambda d: d["pe"] < 15 and 0 <= d["g1"] < .10 if has(d, "pe", "g1") else None),
    ("Cheap and shrinking: core P/E below 15, revenue down", lambda d: d["pe"] < 15 and d["g1"] < 0 if has(d, "pe", "g1") else None),
    ("Price above 10 times sales", lambda d: d["ps"] > 10 if has(d, "ps") else None),
    ("Price above 20 times sales", lambda d: d["ps"] > 20 if has(d, "ps") else None),
]
md = ["# Did my rules work in the past?", "", "Generated by `tools/test_rules.py`; how the groups are built is described at the top of that file. "
      "\"Beat\" = share of cases that beat the S&P 500 with dividends; \"median\" = percentage points a year against it; \"halved\" = the price fell by half or more at some month-end on the way. "
      "Many tests were run on the same data, so small differences mean nothing. Everything here is inference.", ""]
def block(rows, lab, last):
    for n in (60, 36):
        base = [d for d in rows if f"x{n}" in d]; X = lambda z: [d[f"x{n}"] for d in z]
        md.extend([f"## {lab}, next {n//12} years", "",
                   f"{len(base)} company-years, {len({d['s'] for d in base})} companies, fiscal years {min(d['y'] for d in base)}-{max(d['y'] for d in base)}. All: beat {share(X(base), lambda v: v > 0):.0%}, median {st.median(X(base)):+.1f}, halved {share(base, lambda d: (d[f'dd{n}'] or 0) <= -.5):.0%}.", "",
                   "| Rule | yes: cases, beat, median, halved | no: cases, beat, median, halved | years in which \"yes\" did better |" + (" no price today: yes / no |" if last else ""), "|---|---|---|---:|" + ("---:|" if last else "")])
        for r, fn in RULES:
            a, b = [d for d in base if fn(d) is True], [d for d in base if fn(d) is False]
            if len(a) < 5 or len(b) < 5: md.append(f"| {r} | {len(a)} cases | {len(b)} cases | too few |" + (" |" if last else "")); continue
            w = t = 0
            for y in sorted({d["y"] for d in base}):
                p, q = X([d for d in a if d["y"] == y]), X([d for d in b if d["y"] == y])
                if len(p) >= 3 and len(q) >= 3: t += 1; w += st.median(p) > st.median(q)
            f = lambda z: f"{len(z)}, {share(X(z), lambda v: v > 0):.0%}, {st.median(X(z)):+.1f}, {share(z, lambda d: (d[f'dd{n}'] or 0) <= -.5):.0%}"
            line = f"| {r} | {f(a)} | {f(b)} | {w} of {t} |"
            if last:
                yy = max(d["y"] for d in base); ga = [d for d in gone if d["y"] <= yy and fn(d) is True]; gb = [d for d in gone if d["y"] <= yy and fn(d) is False]
                line += f" {len(ga)/(len(ga)+len(a)):.0%} / {len(gb)/(len(gb)+len(b)):.0%} |" if ga and gb else " not known |"
            md.append(line)
        md.append("")
allc = [d for d in A + gone]
c0 = {d["name"] for d in allc}
md += [f"Wide list: {len(allc)} company-years from {len(c0)} companies; {len(gone)} company-years from {len({d['name'] for d in gone})} companies have no price today (bought by others, taken private, or gone).", ""]
block(A, "A. Wide list", True); block(B, "B. The ten largest", False)
neg, seen = [], 0
for (s, y), m in F.items():                                    # here through fiscal 2025
    if 2007 <= y <= 2025 and "ocf" in m and "capex" in m and s in [t for v, t in sorted(((v, t) for t, v in MC[y].items() if PX[t].get(m2i(f"{y}-12"))), reverse=True)[:10]]:
        seen += 1
        if m["ocf"] < m["capex"]: neg.append((s, y, round((m["ocf"] - m["capex"]) / 1e9, 1)))
md += [f"Ten largest, fiscal years 2007-2025: {seen} company-years with cash-flow figures; free cash flow below zero in {len(neg)}: " + ", ".join(f"{s} {y} ({v})" for s, y, v in sorted(neg, key=lambda t: t[1])) + "."]
scored = [d for d in A if d.get("ps") and "x60" in d]
for t in (10, 20):                                             # how much of the "too expensive" result is one year
    hi = [d for d in scored if d["ps"] > t]; one = [d for d in hi if d["y"] == 2020]; rest = [d for d in hi if d["y"] != 2020]
    f = lambda z: f"{len(z)} cases, beat {share([d['x60'] for d in z], lambda v: v > 0):.0%}, halved {share([d['dd60'] for d in z], lambda v: v <= -.5):.0%}"
    md += ["", f"Price above {t} times sales, next 5 years: {len(hi)} cases from {len({d['s'] for d in hi})} companies. Fiscal 2020 alone: {f(one)}; all other years: {f(rest)}."]
md.append("")
chk = [d["s"] for d in A if d.get("ps") and MC[d["y"]].get(d["s"]) and d["i"] % 12 == 2]
off = [f"{d['s']} {d['y']}" for d in A if d.get("ps") and MC[d["y"]].get(d["s"]) and d["i"] % 12 == 2
       and not .85 < d["ps"] * d["rev"] / (MC[d["y"]][d["s"]] * CL[d["s"]][d["i"]] / CL[d["s"]][d["y"] * 12 + 11]) < 1.2]
md += ["", f"Check of the market values against the vendor: {len(chk)} compared, {len(off)} off by more than 15-20% ({', '.join(off)})."]
open(os.path.join(DATA, "rules_test.md"), "w").write("\n".join(md) + "\n")
with open(os.path.join(DATA, "rules_test_rows.csv"), "w", newline="") as fh:
    K = ["group", "s", "name", "y", "fcf", "fcfm", "dsh", "g1", "g3", "om", "om3", "pg", "ps", "pe", "req", "x36", "x60", "dd36", "dd60"]
    w = csv.writer(fh, lineterminator="\n"); w.writerow(["group", "symbol", "company", "fiscal_year"] + K[4:] + ["price_today"])
    for d in A + gone + B: w.writerow([d.get(k) if not isinstance(d.get(k), float) else f"{d[k]:.4g}" for k in K] + ["no" if d in gone else "yes"])
print("\n".join(md))
