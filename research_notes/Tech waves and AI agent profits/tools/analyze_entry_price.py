#!/usr/bin/env python3
"""Entry-price analysis on top of the price dataset.

Inputs (built by build_prices.py / build_spx_spliced.py / build_marketcap.py):
  data/prices_monthly.csv            symbol,month,close,adjclose   (Yahoo monthly; adjclose = total-return basis)
  data/spxtr_spliced_monthly.csv     month,level                   (S&P 500 total return, spliced)
  data/valuation_history_points.csv  symbol,metric,date,value      (companiesmarketcap.com P/E and P/S points; SECONDARY)

Outputs:
  data/base_rates_drawdowns.csv/.md   share of rolling 3y/5y windows that contained a >=40% / >=50% peak-to-trough fall
  data/entry_valuation_forward_returns.csv   one row per (symbol, year-end valuation point) with forward 3y/5y returns
  data/entry_valuation_buckets.md     forward returns bucketed by starting P/E and P/S

Everything here is [INFERENCE: computed]. Month-end data only, so intra-month extremes are missed
(drawdowns are understated). The sample is ~39 tech names that still trade today: survivorship bias
flatters forward returns, so read the bucket table as an optimistic bound.
"""
import csv, os, statistics, sys
from collections import defaultdict

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DATA = os.path.join(BASE, "data")

def ym_add(ym, n):
    y, m = int(ym[:4]), int(ym[5:7])
    t = y * 12 + (m - 1) + n
    return f"{t // 12:04d}-{t % 12 + 1:02d}"

def load_prices():
    px = defaultdict(dict)
    with open(os.path.join(DATA, "prices_monthly.csv")) as f:
        for r in csv.DictReader(f):
            try:
                v = float(r["adjclose"])
            except (ValueError, TypeError):
                continue
            if v > 0:
                px[r["symbol"]][r["month"]] = v
    return px

def load_spx():
    s = {}
    with open(os.path.join(DATA, "spxtr_spliced_monthly.csv")) as f:
        for r in csv.DictReader(f):
            try:
                s[r["month"]] = float(r["level"])
            except (ValueError, TypeError):
                pass
    return s

def max_drawdown(vals):
    peak, mdd = vals[0], 0.0
    for v in vals:
        if v > peak:
            peak = v
        dd = v / peak - 1.0
        if dd < mdd:
            mdd = dd
    return mdd

def window_stats(series, n):
    months = sorted(series)
    out = []
    for i, m in enumerate(months):
        end = ym_add(m, n)
        if end not in series:
            continue
        w = [series[x] for x in months[i:] if x <= end]
        if len(w) < n * 0.9:
            continue
        out.append((m, max_drawdown(w), series[end] / series[m]))
    return out

def pct(x):
    return f"{100 * x:.0f}%"

def main():
    px = load_prices()
    spx = load_spx()
    px["SPXTR_SPLICED"] = spx

    # ---------- 1. drawdown base rates ----------
    leaders = ["NVDA", "MSFT", "AAPL", "AMZN", "GOOGL", "META", "AVGO", "TSM", "CSCO", "INTC",
               "IBM", "ORCL", "QCOM", "NFLX", "AMD", "MU", "NOK", "SPXTR_SPLICED"]
    rows = []
    for sym in leaders:
        if sym not in px:
            continue
        s = px[sym]
        months = sorted(s)
        for n in (36, 60):
            ws = window_stats(s, n)
            if not ws:
                continue
            k = len(ws)
            rows.append({
                "symbol": sym, "window_months": n, "first_month": months[0], "last_month": months[-1],
                "n_windows": k,
                "share_dd_ge_30": sum(1 for w in ws if w[1] <= -0.30) / k,
                "share_dd_ge_40": sum(1 for w in ws if w[1] <= -0.40) / k,
                "share_dd_ge_50": sum(1 for w in ws if w[1] <= -0.50) / k,
                "median_max_dd": statistics.median(w[1] for w in ws),
                "share_negative_total_return": sum(1 for w in ws if w[2] < 1.0) / k,
                "median_multiple": statistics.median(w[2] for w in ws),
            })
    with open(os.path.join(DATA, "base_rates_drawdowns.csv"), "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        w.writeheader()
        for r in rows:
            w.writerow({k: (round(v, 4) if isinstance(v, float) else v) for k, v in r.items()})
    with open(os.path.join(DATA, "base_rates_drawdowns.md"), "w") as f:
        f.write("# Base rates: how often did a wave leader fall 40%+ inside a 3- or 5-year holding window?\n\n")
        f.write("[INFERENCE: computed from Yahoo month-end adjusted (total-return) prices; every start month with a full window; "
                "month-end data understates intra-month falls.]\n\n")
        for n in (36, 60):
            f.write(f"## {n // 12}-year windows\n\n")
            f.write("| Symbol | Data from | Windows | Fell >=30% at some point | >=40% | >=50% | Median max fall | Ended below start | Median end multiple |\n")
            f.write("|---|---|---|---|---|---|---|---|---|\n")
            for r in rows:
                if r["window_months"] != n:
                    continue
                f.write(f"| {r['symbol']} | {r['first_month']} | {r['n_windows']} | {pct(r['share_dd_ge_30'])} | {pct(r['share_dd_ge_40'])} | "
                        f"{pct(r['share_dd_ge_50'])} | {100 * r['median_max_dd']:.0f}% | {pct(r['share_negative_total_return'])} | {r['median_multiple']:.2f}x |\n")
            f.write("\n")

    # ---------- 2. entry valuation vs forward returns ----------
    val = defaultdict(lambda: defaultdict(dict))   # sym -> metric -> month -> value
    with open(os.path.join(DATA, "valuation_history_points.csv")) as f:
        for r in csv.DictReader(f):
            try:
                v = float(r["value"])
            except (ValueError, TypeError):
                continue
            val[r["symbol"]][r["metric"]][r["date"][:7]] = v
    out = []
    for sym, metrics in val.items():
        if sym not in px:
            continue
        s = px[sym]
        yrs = sorted({m[:4] for met in metrics.values() for m in met})
        for y in yrs:
            m0 = f"{y}-12"
            if m0 not in s or m0 not in spx:
                continue
            pe = metrics.get("pe", {}).get(m0)
            ps = metrics.get("ps", {}).get(m0)
            if pe is None and ps is None:
                continue
            row = {"symbol": sym, "entry_month": m0, "pe": pe, "ps": ps}
            for n in (36, 60):
                m1 = ym_add(m0, n)
                if m1 in s and m1 in spx:
                    mult = s[m1] / s[m0]
                    imult = spx[m1] / spx[m0]
                    yrs_n = n / 12
                    row[f"fwd{n // 12}y_multiple"] = mult
                    row[f"fwd{n // 12}y_cagr"] = mult ** (1 / yrs_n) - 1
                    row[f"fwd{n // 12}y_excess_cagr"] = mult ** (1 / yrs_n) - imult ** (1 / yrs_n)
                else:
                    row[f"fwd{n // 12}y_multiple"] = row[f"fwd{n // 12}y_cagr"] = row[f"fwd{n // 12}y_excess_cagr"] = None
            out.append(row)
    cols = ["symbol", "entry_month", "pe", "ps", "fwd3y_multiple", "fwd3y_cagr", "fwd3y_excess_cagr",
            "fwd5y_multiple", "fwd5y_cagr", "fwd5y_excess_cagr"]
    with open(os.path.join(DATA, "entry_valuation_forward_returns.csv"), "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=cols)
        w.writeheader()
        for r in out:
            w.writerow({k: (round(v, 4) if isinstance(v, float) else v) for k, v in r.items()})

    def bucket_table(metric, edges, labels, horizon):
        lines = [f"| Starting {metric.upper()} (year-end) | Cases | Median {horizon}y total return (CAGR) | Median excess vs S&P 500 TR (pp/yr) | "
                 f"Lost money | Lagged the index | Worst case | Best case |", "|---|---|---|---|---|---|---|---|"]
        for lo, hi, lab in zip(edges[:-1], edges[1:], labels):
            sel = [r for r in out if r[metric] is not None and lo <= r[metric] < hi and r[f"fwd{horizon}y_cagr"] is not None]
            if not sel:
                lines.append(f"| {lab} | 0 | – | – | – | – | – | – |")
                continue
            cg = [r[f"fwd{horizon}y_cagr"] for r in sel]
            ex = [r[f"fwd{horizon}y_excess_cagr"] for r in sel]
            worst = min(sel, key=lambda r: r[f"fwd{horizon}y_cagr"])
            best = max(sel, key=lambda r: r[f"fwd{horizon}y_cagr"])
            lines.append(
                f"| {lab} | {len(sel)} | {100 * statistics.median(cg):.1f}% | {100 * statistics.median(ex):+.1f} | "
                f"{pct(sum(1 for c in cg if c < 0) / len(cg))} | {pct(sum(1 for e in ex if e < 0) / len(ex))} | "
                f"{worst['symbol']} {worst['entry_month'][:4]} ({100 * worst[f'fwd{horizon}y_cagr']:.0f}%/yr) | "
                f"{best['symbol']} {best['entry_month'][:4]} ({100 * best[f'fwd{horizon}y_cagr']:.0f}%/yr) |")
        return "\n".join(lines)

    with open(os.path.join(DATA, "entry_valuation_buckets.md"), "w") as f:
        f.write("# Starting valuation vs. the next 3 and 5 years (tech names in this dataset)\n\n")
        f.write("[INFERENCE: computed. Valuation = companiesmarketcap.com year-end trailing P/E and P/S (SECONDARY source); "
                "returns = Yahoo adjusted prices; index = S&P 500 total return. Sample: the ~39 names in the dataset, all still listed "
                "today, so survivorship bias flatters the results. Negative P/E (loss-making) is its own bucket.]\n\n")
        pe_edges = [-1e9, 0, 15, 25, 40, 70, 1e9]
        pe_labels = ["negative (loss)", "0–15", "15–25", "25–40", "40–70", "70+"]
        ps_edges = [0, 3, 6, 10, 20, 1e9]
        ps_labels = ["under 3", "3–6", "6–10", "10–20", "20+"]
        for h in (5, 3):
            f.write(f"## Next {h} years by starting P/E\n\n{bucket_table('pe', pe_edges, pe_labels, h)}\n\n")
            f.write(f"## Next {h} years by starting P/S\n\n{bucket_table('ps', ps_edges, ps_labels, h)}\n\n")
        n_pe = sum(1 for r in out if r["pe"] is not None and r["fwd5y_cagr"] is not None)
        f.write(f"Cases with a P/E and a full 5-year forward window: {n_pe}. Symbols: {', '.join(sorted({r['symbol'] for r in out}))}.\n")
    print("ok", len(rows), "base-rate rows;", len(out), "valuation points")

if __name__ == "__main__":
    main()
