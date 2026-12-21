#!/usr/bin/env python3
"""Part 6 - verification of the price / return dataset. Writes data/verification_report.md (no network).

A. Spot checks recomputed from the RAW cached Yahoo responses with separate, minimal code (UTC month labels, no
   shared helpers) and compared with data/returns_by_window.csv.
B. Total-return reconstruction: chain monthly `close` changes plus the dividends of dividends.csv and compare with
   the `adjclose` ratio (tests that adjclose really is a total-return series).
C. Series checks: gaps, non-positive values, month-over-month jumps above 5x, adjclose > close, adjclose/close
   ratio going down, biggest monthly moves, large cash distributions, non-integer "splits" (spin-off adjustments).
D. "As of" date of the latest price for every symbol.
E. Cross-source check: Yahoo price change vs the vendor's market-cap change (companiesmarketcap.com).
"""
import csv
import datetime as dt
import json
import os
from collections import defaultdict

from px_common import ALL_SYMBOLS, CACHE_DIR, DATA_DIR, STOCK_SYMBOLS, load_prices, m2i

OUT = []


def w(line=""):
    OUT.append(line)


# ---------- A. independent re-computation from the raw JSON ----------
def raw_series(symbol):
    """{month: (close, adjclose)} straight from the cached JSON; month = UTC calendar month of the bar."""
    out = {}
    base = os.path.join(CACHE_DIR, "yahoo_" + symbol.replace("^", "IDX_"))
    for suffix in ("_daily_pre1985.json", ".json"):        # daily first, so that monthly bars win where both exist
        if not os.path.exists(base + suffix):
            continue
        r = json.load(open(base + suffix))["chart"]["result"][0]
        q = r["indicators"]["quote"][0]["close"]
        a = r["indicators"]["adjclose"][0]["adjclose"]
        for t, c, ac in zip(r["timestamp"], q, a):
            if c is not None and ac is not None:
                out[dt.datetime.fromtimestamp(t, dt.timezone.utc).strftime("%Y-%m")] = (c, ac)
    return out


SPOT = [  # symbol, start, end, field (1 = adjclose / total return, 0 = close / price), window id in the CSV, expectation in the brief
    ("MSFT", "1999-12", "2009-12", 1, "D2000s", "clearly negative"),
    ("CSCO", "2000-03", "2002-09", 1, "NETBUST", "roughly -85%"),
    ("AAPL", "2007-06", "2015-12", 1, "MOBILE", ""),
    ("NVDA", "2022-11", "latest", 1, "AI", ""),
    ("^SP500TR", "1999-12", "2009-12", 0, "D2000s", "slightly negative, about -9%"),
    ("IBM", "1972-12", "1982-12", 1, "NIFTY", ""),
    ("IBM", "1972-12", "1982-12", 0, "NIFTY", "price only"),
    ("AMZN", "1999-12", "2009-12", 1, "D2000s", ""),
    ("META", "2021-12", "2022-11", 1, "RESET2022", ""),
    ("TXN", "1979-12", "1989-12", 1, "D1980s", "start month comes from the daily backfill"),
    ("INTC", "2019-12", "latest", 1, "D2020s", ""),
    ("^SP500TR", "1989-12", "1999-12", 0, "D1990s", ""),
]


def spot_checks(latest):
    rows = list(csv.DictReader(open(os.path.join(DATA_DIR, "returns_by_window.csv"))))
    pipe = {(r["window_id"], r["symbol"]): r for r in rows}
    w("## A. Spot checks recomputed from the raw Yahoo responses")
    w()
    w("Each line: values read directly from the cached JSON (separate code path), ratio computed here, and the value in "
      "`returns_by_window.csv`. [INFERENCE: computed from Yahoo adjusted prices]")
    w()
    w("| # | Symbol | Basis | Start month | Start value | End month | End value | Multiple = end / start | Return | Value in returns_by_window.csv | Match | Expectation in the brief |")
    w("|---:|---|---|---|---:|---|---:|---:|---:|---:|---|---|")
    ok_all = True
    for i, (sym, a, b, k, wid, expect) in enumerate(SPOT, 1):
        b2 = latest if b == "latest" else b
        ser = raw_series(sym)
        v0, v1 = ser[a][k], ser[b2][k]
        mult = v1 / v0
        csv_sym = "SPXTR_SPLICED" if sym == "^SP500TR" else sym
        r = pipe[(wid, csv_sym)]
        ref = float(r["tr_multiple"] if (k == 1 or sym == "^SP500TR") else r["price_multiple"])
        ok = abs(ref / mult - 1) < 1e-5
        ok_all &= ok
        w(f"| {i} | {sym} | {'adjclose (total return)' if k else 'close (price)'} | {a} | {v0:.6g} | {b2} | {v1:.6g} | {mult:.4f}x | "
          f"{(mult - 1) * 100:+.1f}% | {ref:.4f}x | {'yes' if ok else 'NO'} | {expect} |")
    w()
    return ok_all


# ---------- B. total-return reconstruction from close + dividends ----------
def reconstruction(px):
    divs = defaultdict(lambda: defaultdict(float))
    for r in csv.DictReader(open(os.path.join(DATA_DIR, "dividends.csv"))):
        divs[r["symbol"]][r["ex_date"][:7]] += float(r["amount"])
    w("## B. Is `adjclose` a total-return series? Reconstruction from `close` + dividends")
    w()
    w("Chain of monthly factors `(close_t + dividends with ex-date in month t) / close_(t-1)` (dividend reinvested at the month-end "
      "close instead of the ex-date close, hence small differences) against `adjclose_end / adjclose_start`. "
      "[INFERENCE: computed from Yahoo prices and dividend events]")
    w()
    w("| Symbol | Window | Price-only multiple | Dividends in window (count, sum per share) | Reconstructed TR multiple | adjclose multiple | Difference |")
    w("|---|---|---:|---|---:|---:|---:|")
    worst = 0.0
    for sym, a, b in (("MSFT", "1999-12", "2009-12"), ("IBM", "1972-12", "1982-12"), ("IBM", "2013-03", "2022-11"),
                      ("INTC", "2000-08", "2018-03"), ("CSCO", "2000-03", "2021-08"), ("HPQ", "1999-12", "2009-12"),
                      ("TXN", "1979-12", "1989-12"), ("AAPL", "2012-05", "2021-12")):
        s = px[sym]
        tr, n, tot = 1.0, 0, 0.0
        for i in range(m2i(a) + 1, m2i(b) + 1):
            m, pm = f"{i // 12:04d}-{i % 12 + 1:02d}", f"{(i - 1) // 12:04d}-{(i - 1) % 12 + 1:02d}"
            d = divs[sym].get(m, 0.0)
            n += d > 0
            tot += d
            tr *= (s[m][0] + d) / s[pm][0]
        adj = s[b][1] / s[a][1]
        worst = max(worst, abs(tr / adj - 1))
        w(f"| {sym} | {a} -> {b} | {s[b][0] / s[a][0]:.4f}x | {n} months with dividends, {tot:.4f} | {tr:.4f}x | {adj:.4f}x | {(tr / adj - 1) * 100:+.2f}% |")
    w()
    return worst


# ---------- C. series checks ----------
def series_checks(px):
    w("## C. Series checks")
    w()
    problems = []
    moves = []
    for sym in ALL_SYMBOLS:
        s = px[sym]
        months = sorted(s)
        gaps = [m for i, m in zip(range(m2i(months[0]), m2i(months[-1]) + 1), months) if m2i(m) != i]
        if len(months) != m2i(months[-1]) - m2i(months[0]) + 1:
            problems.append(f"{sym}: missing months ({len(months)} of {m2i(months[-1]) - m2i(months[0]) + 1}), first gap near {gaps[:1]}")
        for m in months:
            if s[m][0] <= 0 or s[m][1] <= 0:
                problems.append(f"{sym} {m}: non-positive value")
            if s[m][1] > s[m][0] * 1.0001:
                problems.append(f"{sym} {m}: adjclose {s[m][1]:.4f} above close {s[m][0]:.4f}")
        prev_ratio = None
        for m0, m1 in zip(months, months[1:]):
            for k, name in ((0, "close"), (1, "adjclose")):
                ch = s[m1][k] / s[m0][k]
                if ch > 5 or ch < 0.2:
                    problems.append(f"{sym} {m1}: {name} changed {ch:.2f}x in one month")
            moves.append((s[m1][0] / s[m0][0] - 1, sym, m1, s[m0][0], s[m1][0]))
        for m in months:
            ratio = s[m][1] / s[m][0]
            if prev_ratio is not None and ratio < prev_ratio * (1 - 2e-3):
                problems.append(f"{sym} {m}: adjclose/close ratio fell from {prev_ratio:.4f} to {ratio:.4f} (should only rise)")
            prev_ratio = ratio
    w(f"Checked {len(ALL_SYMBOLS)} series ({sum(len(px[s]) for s in ALL_SYMBOLS)} monthly values) for: missing months, zero or negative "
      "values, a month-over-month change above 5x or below 0.2x in `close` or `adjclose`, `adjclose` above `close`, and an "
      "`adjclose / close` ratio that falls over time (it should only rise as dividends accumulate).")
    w()
    if problems:
        w(f"**{len(problems)} findings:**")
        w()
        for p in problems:
            w(f"- {p}")
    else:
        w("**No finding**: no gap, no non-positive value, no monthly change above 5x / below 0.2x, no adjclose anomaly.")
    w()
    w("Largest one-month moves in `close` (all symbols, all years) - real or not, these are what the source says:")
    w()
    w("| Rank | Symbol | Month | Previous month-end close | Month-end close | Change |")
    w("|---:|---|---|---:|---:|---:|")
    ups = sorted(moves, reverse=True)[:12]
    downs = sorted(moves)[:8]
    for i, (ch, sym, m, a, b) in enumerate(ups + downs, 1):
        w(f"| {i} | {sym} | {m} | {a:.4g} | {b:.4g} | {ch * 100:+.1f}% |")
    w()
    y26 = sorted((x for x in moves if x[2] >= "2026-01"), key=lambda x: -abs(x[0]))[:12]
    w("Largest one-month moves in 2026 (the part of the data that is newest and least cross-checked):")
    w()
    w("| Symbol | Month | Previous month-end close | Month-end close | Change |")
    w("|---|---|---:|---:|---:|")
    for ch, sym, m, a, b in y26:
        w(f"| {sym} | {m} | {a:.2f} | {b:.2f} | {ch * 100:+.1f}% |")
    w()
    # large distributions and non-integer splits
    w("Cash distributions above 5% of the previous month-end close (special dividends, or spin-offs booked as dividends):")
    w()
    w("| Symbol | Ex-date | Amount per share (split-adjusted) | Previous month-end close | Amount / close |")
    w("|---|---|---:|---:|---:|")
    n_big = 0
    for r in csv.DictReader(open(os.path.join(DATA_DIR, "dividends.csv"))):
        s = px.get(r["symbol"], {})
        i = m2i(r["ex_date"][:7]) - 1
        pm = f"{i // 12:04d}-{i % 12 + 1:02d}"
        if pm in s and float(r["amount"]) / s[pm][0] > 0.05:
            n_big += 1
            w(f"| {r['symbol']} | {r['ex_date']} | {float(r['amount']):.4f} | {s[pm][0]:.4f} | {float(r['amount']) / s[pm][0] * 100:.1f}% |")
    if not n_big:
        w("| (none) | | | | |")
    w()
    w("Split events with ratios such as 1046:1000 (the source adjusts `close` AND `adjclose` for these; they are spin-offs or share "
      "exchanges, not ordinary splits):")
    w()
    w("| Symbol | Date | Ratio |")
    w("|---|---|---|")
    for r in csv.DictReader(open(os.path.join(DATA_DIR, "splits.csv"))):
        num, den = float(r["numerator"]), float(r["denominator"])
        if num > 20 and den > 20:     # e.g. 1046:1000 - ordinary splits are small integers such as 2:1 or 3:2
            w(f"| {r['symbol']} | {r['date']} | {r['split_ratio']} |")
    w()
    return problems


# ---------- D. as-of dates ----------
def as_of():
    meta = list(csv.DictReader(open(os.path.join(DATA_DIR, "prices_meta.csv"))))
    dates = sorted({m["last_trade_date_exchange_tz"] for m in meta})
    w("## D. \"As of\" date of the latest prices")
    w()
    w(f"Last trade date (exchange time zone) per symbol: {', '.join(dates)} for all {len(meta)} symbols. "
      f"Last trade times (UTC): {min(m['last_trade_time_utc'] for m in meta)} to {max(m['last_trade_time_utc'] for m in meta)}. "
      f"Downloads ran {min(m['downloaded_at_utc'] for m in meta)} to {max(m['downloaded_at_utc'] for m in meta)} "
      "(before the US market opened on Monday 2026-12-21), so the last bar (labelled 2026-12) is the Friday 2026-12-18 close.")
    bad = [m["symbol"] for m in meta if abs(float(m["last_bar_close"]) / float(m["regular_market_price"]) - 1) > 1e-3]
    w(f"Last bar close equals `meta.regularMarketPrice` for {len(meta) - len(bad)} of {len(meta)} symbols" + (f"; differs for {bad}." if bad else "."))
    warn = [(m["symbol"], m["warnings"]) for m in meta if m["warnings"]]
    w(f"Parser warnings: {warn if warn else 'none'}.")
    w()
    return dates


# ---------- E. cross-source check ----------
def cross_source(px, latest):
    path = os.path.join(DATA_DIR, "marketcap_yearend.csv")
    if not os.path.exists(path):
        return []
    mc = defaultdict(dict)
    for r in csv.DictReader(open(path)):
        if r["marketcap_usd"]:
            mc[r["symbol"]][int(r["year"])] = float(r["marketcap_usd"])
    w("## E. Cross-source check: Yahoo price change vs vendor market-cap change")
    w()
    w("Vendor = companiesmarketcap.com (secondary). Market cap also moves with the share count (buybacks, issuance), so the two "
      "columns need not match; a gap above 15 percentage points is listed as something to look at before quoting either number.")
    w()
    w("| Symbol | Yahoo close 2024-12 -> 2025-12 | Vendor market cap end-2024 -> end-2025 | Gap (pp) | Yahoo close 2025-12 -> latest | Vendor market cap end-2025 -> current | Gap (pp) |")
    w("|---|---:|---:|---:|---:|---:|---:|")
    flagged = []
    for sym in STOCK_SYMBOLS:
        s, c = px[sym], mc.get(sym, {})
        cells = []
        for a, b, ya, yb in (("2024-12", "2025-12", 2024, 2025), ("2025-12", latest, 2025, 2026)):
            if a in s and b in s and ya in c and yb in c:
                p, m = (s[b][0] / s[a][0] - 1) * 100, (c[yb] / c[ya] - 1) * 100
                cells += [f"{p:+.1f}%", f"{m:+.1f}%", f"{m - p:+.1f}"]
                if abs(m - p) > 15:
                    flagged.append(f"{sym} {ya}->{yb}: price {p:+.1f}% vs market cap {m:+.1f}%")
            else:
                cells += ["", "", ""]
        w(f"| {sym} | " + " | ".join(cells) + " |")
    w()
    w(f"Gaps above 15 pp: {'; '.join(flagged) if flagged else 'none'}.")
    w()
    return flagged


def main():
    px = load_prices()
    latest = max(px["^SP500TR"])
    w("# Verification report - price / total-return dataset")
    w()
    w(f"Generated by `tools/verify_dataset.py` from the files in `data/` and the raw download cache. Latest bar: {latest}.")
    w()
    ok = spot_checks(latest)
    worst = reconstruction(px)
    problems = series_checks(px)
    dates = as_of()
    flagged = cross_source(px, latest)
    with open(os.path.join(DATA_DIR, "verification_report.md"), "w") as f:
        f.write("\n".join(OUT) + "\n")
    print(f"spot checks match pipeline: {ok}; worst TR-reconstruction difference: {worst:.2%}; series findings: {len(problems)}; "
          f"as-of dates: {dates}; cross-source gaps >15pp: {len(flagged)}; report lines: {len(OUT)}")
    for p in problems[:20]:
        print("  finding:", p)
    for f_ in flagged[:20]:
        print("  cross-source:", f_)


if __name__ == "__main__":
    main()
