#!/usr/bin/env python3
"""Readable tables from the XBRL fundamentals CSVs (built by build_fundamentals.py).

Inputs : data/fundamentals_annual.csv, data/fundamentals_quarterly.csv  (SEC XBRL via data.sec.gov; primary)
         data/marketcap_latest.csv (companiesmarketcap.com; SECONDARY), data/prices_meta.csv (Yahoo last price)
Outputs: data/fundamentals_annual.md   one table per company, by fiscal year
         data/ai_chain_latest.md       trailing-twelve-month (TTM) cash table, valuation on TTM figures,
                                       quarterly capex / operating cash flow / FCF for the big spenders,
                                       capex intensity by year (the cloud-era comparison)
         data/ai_chain_latest.csv      the TTM table as CSV
Every figure is [FACT: SEC XBRL] unless it is a ratio, sum or TTM, which is [INFERENCE: arithmetic on XBRL facts].
Market caps are [FACT per vendor, secondary]. Valuation ratios are [INFERENCE].
"""
import csv, os
from collections import defaultdict

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DATA = os.path.join(BASE, "data")

def num(x):
    try:
        return float(x)
    except (TypeError, ValueError):
        return None

A = defaultdict(lambda: defaultdict(dict))      # sym -> period_end -> metric -> row
with open(os.path.join(DATA, "fundamentals_annual.csv")) as f:
    for r in csv.DictReader(f):
        v = num(r["value"])
        if v is not None:
            A[r["symbol"]][r["period_end"]][r["metric"]] = (v, r["currency"], r["accn"], r["form"], r["filed"])

Q = defaultdict(lambda: defaultdict(dict))      # sym -> period_end -> metric -> (v, cur, accn, form, filed, start)
with open(os.path.join(DATA, "fundamentals_quarterly.csv")) as f:
    for r in csv.DictReader(f):
        v = num(r["value"])
        if v is not None:
            Q[r["symbol"]][r["period_end"]][r["metric"]] = (v, r["currency"], r["accn"], r["form"], r["filed"], r["period_start"])

MC = {}
with open(os.path.join(DATA, "marketcap_latest.csv")) as f:
    for r in csv.DictReader(f):
        v = num(r["marketcap_usd"])
        if v:
            MC[r["symbol"]] = (v, r["as_of_date"])
PX = {}
with open(os.path.join(DATA, "prices_meta.csv")) as f:
    for r in csv.DictReader(f):
        v = num(r.get("regular_market_price"))
        if v:
            PX[r["symbol"]] = (v, r.get("last_trade_date_exchange_tz", ""))

def b(v, d=1):
    return "–" if v is None else f"{v / 1e9:,.{d}f}"

def p(v, d=0):
    return "–" if v is None else f"{100 * v:.{d}f}%"

def g(d, k):
    x = d.get(k)
    return x[0] if x else None

# ---------------------------------------------------------------- annual tables
HIST = ["IBM", "INTC", "MSFT", "AAPL", "HPQ", "ORCL", "CSCO", "AMZN", "GOOGL", "QCOM", "NOK", "BB", "TSM",
        "META", "NFLX", "SNAP", "NVDA", "YHOO", "TWTR", "EBAY", "AVGO", "AMD", "MU", "CRM", "ADBE", "NOW",
        "PLTR", "CRWV", "DELL", "ANET", "VRT", "VST", "CEG", "GEV", "ASML", "SMCI", "APP", "SNOW", "TSLA"]
with open(os.path.join(DATA, "fundamentals_annual.md"), "w") as f:
    f.write("# Annual fundamentals by company (SEC XBRL)\n\n")
    f.write("Source: SEC EDGAR XBRL company-facts API (`data.sec.gov`), as tagged in each company's 10-K / 20-F; "
            "accession number of each fact is in `fundamentals_annual.csv`. Amounts in billions of the reporting currency. "
            "Margins, growth and FCF (operating cash flow − capex) are computed. Fiscal year = calendar year of the period end.\n\n")
    for s in HIST:
        if s not in A:
            continue
        yrs = sorted(A[s])
        cur = next((A[s][y]["revenue"][1] for y in yrs if "revenue" in A[s][y]), "USD")
        f.write(f"## {s} ({cur} bn)\n\n")
        f.write("| FY end | Revenue | YoY | Gross margin | Op. margin | Net income | Net margin | Op. cash flow | Capex | FCF | Capex/OCF | R&D % rev |\n")
        f.write("|---|---|---|---|---|---|---|---|---|---|---|---|\n")
        prev = None
        for y in yrs:
            d = A[s][y]
            rev, gp, oi, ni = g(d, "revenue"), g(d, "gross_profit"), g(d, "operating_income"), g(d, "net_income")
            ocf, cx, rd = g(d, "ocf"), g(d, "capex"), g(d, "rd")
            if rev is None:
                continue
            yoy = (rev / prev - 1) if prev else None
            fcf = (ocf - cx) if (ocf is not None and cx is not None) else None
            f.write(f"| {y} | {b(rev)} | {p(yoy)} | {p(gp / rev) if gp is not None else '–'} | {p(oi / rev) if oi is not None else '–'} | "
                    f"{b(ni)} | {p(ni / rev) if ni is not None else '–'} | {b(ocf)} | {b(cx)} | {b(fcf)} | "
                    f"{p(cx / ocf) if (cx is not None and ocf and ocf > 0) else '–'} | {p(rd / rev) if rd is not None else '–'} |\n")
            prev = rev
        f.write("\n")

# ---------------------------------------------------------------- TTM helpers
FLOW = ["revenue", "gross_profit", "operating_income", "net_income", "ocf", "capex", "da", "sbc", "buybacks", "dividends", "rd"]

def last4(s, upto=None):
    ends = sorted(e for e in Q[s] if "revenue" in Q[s][e] and (upto is None or e <= upto))
    return ends[-4:] if len(ends) >= 4 else None

def ttm(s, upto=None):
    q4 = last4(s, upto)
    if not q4:
        return None
    out = {"end": q4[-1], "quarters": q4}
    for m in FLOW:
        vals = [g(Q[s][e], m) for e in q4]
        out[m] = sum(vals) if all(v is not None for v in vals) else None
    return out

def same_q_year_ago(s, end):
    ends = sorted(e for e in Q[s] if "revenue" in Q[s][e])
    y, rest = int(end[:4]) - 1, end[4:]
    target = f"{y}{rest}"
    best = min(ends, key=lambda e: abs((int(e[:4]) - int(target[:4])) * 372 + (int(e[5:7]) - int(target[5:7])) * 31 + int(e[8:10]) - int(target[8:10])))
    gap = abs((int(best[:4]) - int(target[:4])) * 372 + (int(best[5:7]) - int(target[5:7])) * 31 + int(best[8:10]) - int(target[8:10]))
    return best if gap <= 12 else None

def latest_bs(s, metric):
    for e in sorted(Q[s], reverse=True):
        if metric in Q[s][e]:
            return Q[s][e][metric][0], e
    for e in sorted(A[s], reverse=True):
        if metric in A[s][e]:
            return A[s][e][metric][0], e
    return None, None

CHAIN = [("Chips / equipment", ["NVDA", "AVGO", "AMD", "MU", "INTC", "ASML"]),
         ("Networking / servers / electrical", ["CSCO", "ANET", "DELL", "SMCI", "VRT", "GEV"]),
         ("Power", ["VST", "CEG"]),
         ("Hyperscalers / cloud", ["MSFT", "GOOGL", "AMZN", "META", "ORCL", "CRWV"]),
         ("Devices / other platforms", ["AAPL", "TSLA", "IBM"]),
         ("Applications / software", ["CRM", "NOW", "ADBE", "PLTR", "APP", "SNOW"])]

rows = []
for layer, syms in CHAIN:
    for s in syms:
        t = ttm(s)
        if not t:
            continue
        end = t["end"]
        prior_end = same_q_year_ago(s, end)
        t0 = ttm(s, prior_end) if prior_end else None
        qrev = g(Q[s][end], "revenue")
        qrev0 = g(Q[s][prior_end], "revenue") if prior_end else None
        two = same_q_year_ago(s, prior_end) if prior_end else None
        t2 = ttm(s, two) if two else None
        cash, _ = latest_bs(s, "cash")
        sti, _ = latest_bs(s, "st_investments")
        ltm, _ = latest_bs(s, "lt_marketable_securities")
        debt, debt_end = latest_bs(s, "total_debt")
        rpo, rpo_end = latest_bs(s, "rpo")
        rpo0 = g(Q[s][same_q_year_ago(s, rpo_end)], "rpo") if (rpo_end and rpo_end in Q[s] and same_q_year_ago(s, rpo_end)) else None
        mc = MC.get(s, (None, None))[0]
        fcf = (t["ocf"] - t["capex"]) if (t["ocf"] is not None and t["capex"] is not None) else None
        fcf0 = (t0["ocf"] - t0["capex"]) if (t0 and t0["ocf"] is not None and t0["capex"] is not None) else None
        liquid = sum(x for x in (cash, sti, ltm) if x is not None) if cash is not None else None
        acc = Q[s][end]["revenue"]
        rows.append({
            "layer": layer, "symbol": s, "latest_q_end": end, "form": acc[3], "accn": acc[2], "filed": acc[4],
            "q_rev": qrev, "q_rev_yoy": (qrev / qrev0 - 1) if (qrev and qrev0) else None,
            "ttm_rev": t["revenue"], "ttm_rev_yoy": (t["revenue"] / t0["revenue"] - 1) if (t0 and t["revenue"] and t0["revenue"]) else None,
            "ttm_gm": (t["gross_profit"] / t["revenue"]) if (t["gross_profit"] is not None and t["revenue"]) else None,
            "ttm_oi": t["operating_income"], "ttm_om": (t["operating_income"] / t["revenue"]) if (t["operating_income"] is not None and t["revenue"]) else None,
            "ttm_ni": t["net_income"], "ttm_ocf": t["ocf"], "ttm_capex": t["capex"], "ttm_fcf": fcf, "ttm_fcf_prior": fcf0,
            "capex_to_ocf": (t["capex"] / t["ocf"]) if (t["capex"] is not None and t["ocf"] and t["ocf"] > 0) else None,
            "capex_to_ocf_2y_ago": (t2["capex"] / t2["ocf"]) if (t2 and t2["capex"] is not None and t2["ocf"] and t2["ocf"] > 0) else None,
            "capex_to_rev": (t["capex"] / t["revenue"]) if (t["capex"] is not None and t["revenue"]) else None,
            "ttm_da": t["da"], "ttm_sbc": t["sbc"], "ttm_buybacks": t["buybacks"], "ttm_dividends": t["dividends"],
            "liquid": liquid, "debt": debt, "net_cash": (liquid - debt) if (liquid is not None and debt is not None) else None,
            "rpo": rpo, "rpo_end": rpo_end, "rpo_yoy": (rpo / rpo0 - 1) if (rpo and rpo0) else None,
            "mcap": mc, "pe_ttm": (mc / t["net_income"]) if (mc and t["net_income"] and t["net_income"] > 0) else None,
            "p_fcf": (mc / fcf) if (mc and fcf and fcf > 0) else None,
            "fcf_yield": (fcf / mc) if (mc and fcf is not None) else None,
            "ps_ttm": (mc / t["revenue"]) if (mc and t["revenue"]) else None,
            "sbc_to_rev": (t["sbc"] / t["revenue"]) if (t["sbc"] is not None and t["revenue"]) else None,
        })

with open(os.path.join(DATA, "ai_chain_latest.csv"), "w", newline="") as f:
    w = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
    w.writeheader()
    for r in rows:
        w.writerow({k: (round(v, 6) if isinstance(v, float) and abs(v) < 1e4 else v) for k, v in r.items()})

mc_date = next(iter(MC.values()))[1] if MC else "?"
with open(os.path.join(DATA, "ai_chain_latest.md"), "w") as f:
    f.write("# AI chain: who earns cash and who spends it (latest filings)\n\n")
    f.write("Source: SEC XBRL facts from each company's latest 10-Q/10-K (accession numbers below). TTM = sum of the last four "
            "reported quarters [INFERENCE: arithmetic]. FCF = operating cash flow − capex (cash purchases of property and "
            "equipment; finance leases are NOT included, which understates spending at Microsoft, Meta, Oracle and CoreWeave). "
            f"Market cap: companiesmarketcap.com as of {mc_date} [secondary]. Valuation ratios are computed on TTM figures [INFERENCE]. USD bn.\n\n")
    f.write("## 1. Cash table (TTM)\n\n")
    f.write("| Layer | Co. | Latest qtr end | Qtr rev YoY | TTM revenue | TTM rev YoY | Op. margin | Net income | Op. cash flow | Capex | FCF | FCF a year earlier | Capex/OCF | Capex/OCF 2y ago | Buybacks+div. |\n")
    f.write("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|\n")
    for r in rows:
        ret = (r["ttm_buybacks"] or 0) + (r["ttm_dividends"] or 0) if (r["ttm_buybacks"] is not None or r["ttm_dividends"] is not None) else None
        f.write(f"| {r['layer']} | {r['symbol']} | {r['latest_q_end']} | {p(r['q_rev_yoy'])} | {b(r['ttm_rev'])} | {p(r['ttm_rev_yoy'])} | {p(r['ttm_om'])} | "
                f"{b(r['ttm_ni'])} | {b(r['ttm_ocf'])} | {b(r['ttm_capex'])} | {b(r['ttm_fcf'])} | {b(r['ttm_fcf_prior'])} | {p(r['capex_to_ocf'])} | "
                f"{p(r['capex_to_ocf_2y_ago'])} | {b(ret)} |\n")
    f.write("\n## 2. Balance sheet, backlog and valuation\n\n")
    f.write("| Co. | Cash + securities | Total debt | Net cash | RPO (backlog) | RPO YoY | D&A (TTM) | SBC % rev | Market cap | P/E (TTM) | P/FCF | FCF yield | P/S | Filing (accession, filed) |\n")
    f.write("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|\n")
    for r in rows:
        f.write(f"| {r['symbol']} | {b(r['liquid'])} | {b(r['debt'])} | {b(r['net_cash'])} | {b(r['rpo'])} | {p(r['rpo_yoy'])} | {b(r['ttm_da'])} | {p(r['sbc_to_rev'])} | "
                f"{b(r['mcap'], 0)} | {'–' if r['pe_ttm'] is None else f'{r_pe:.1f}' if (r_pe := r['pe_ttm']) else '–'} | "
                f"{'–' if r['p_fcf'] is None else f'{r_pf:.0f}' if (r_pf := r['p_fcf']) else '–'} | {p(r['fcf_yield'], 1)} | "
                f"{'–' if r['ps_ttm'] is None else f'{r_ps:.1f}' if (r_ps := r['ps_ttm']) else '–'} | {r['form']} {r['accn']}, {r['filed']} |\n")

    # quarterly capex / OCF / FCF for the big spenders
    big = ["MSFT", "GOOGL", "AMZN", "META", "ORCL", "CRWV"]
    f.write("\n## 3. Quarterly capex, operating cash flow and FCF: the big spenders (USD bn)\n\n")
    f.write("Quarters are each company's fiscal quarters, grouped by the calendar quarter in which they end (Oracle's quarters end one month earlier/later than the others').\n\n")
    def cq(e):
        y, m = int(e[:4]), int(e[5:7])
        return f"{y}Q{(m - 1) // 3 + 1}"
    for metric, title in (("capex", "Capex"), ("ocf", "Operating cash flow"), ("fcf", "FCF = OCF − capex")):
        table = defaultdict(dict)
        for s in big:
            for e in Q[s]:
                d = Q[s][e]
                if metric == "fcf":
                    v = (g(d, "ocf") - g(d, "capex")) if (g(d, "ocf") is not None and g(d, "capex") is not None) else None
                else:
                    v = g(d, metric)
                if v is not None:
                    table[cq(e)][s] = v
        qs = sorted(table)[-13:]
        f.write(f"### {title}\n\n| Calendar qtr | " + " | ".join(big) + " | Sum MSFT+GOOGL+AMZN+META | Sum of all six |\n|---|" + "---|" * (len(big) + 2) + "\n")
        for qn in qs:
            vals = [table[qn].get(s) for s in big]
            s4 = sum(v for v in vals[:4]) if all(v is not None for v in vals[:4]) else None
            s6 = sum(v for v in vals if v is not None) if all(v is not None for v in vals[:5]) else None
            f.write(f"| {qn} | " + " | ".join(b(v) for v in vals) + f" | {b(s4)} | {b(s6)} |\n")
        f.write("\n")

    # capex intensity by year
    f.write("## 4. Capex intensity by fiscal year: the cloud build-out versus now\n\n")
    f.write("Capex ÷ revenue and capex ÷ operating cash flow, by fiscal year, then TTM. [INFERENCE: arithmetic on XBRL facts]\n\n")
    for s in ["MSFT", "GOOGL", "AMZN", "META", "ORCL", "NVDA", "AAPL", "INTC", "CSCO"]:
        yrs = [y for y in sorted(A[s]) if g(A[s][y], "revenue") and g(A[s][y], "capex") is not None and g(A[s][y], "ocf")]
        f.write(f"**{s}** capex/revenue: " + ", ".join(f"{y[:4]} {p(g(A[s][y], 'capex') / g(A[s][y], 'revenue'))}" for y in yrs))
        t = ttm(s)
        if t and t["capex"] is not None and t["revenue"]:
            f.write(f", TTM to {t['end']} {p(t['capex'] / t['revenue'])}")
        f.write("  \n")
        f.write(f"**{s}** capex/OCF: " + ", ".join(f"{y[:4]} {p(g(A[s][y], 'capex') / g(A[s][y], 'ocf'))}" for y in yrs if g(A[s][y], 'ocf') > 0))
        if t and t["capex"] is not None and t["ocf"] and t["ocf"] > 0:
            f.write(f", TTM {p(t['capex'] / t['ocf'])}")
        f.write("\n\n")
print("ok:", len(rows), "TTM rows;", sum(1 for s in HIST if s in A), "annual tables")
