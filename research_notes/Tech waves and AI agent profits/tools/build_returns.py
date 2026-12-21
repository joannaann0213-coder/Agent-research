#!/usr/bin/env python3
"""Part 3 - returns by window: every stock vs the S&P 500 total return (SPXTR_SPLICED).

Definitions
  window          close of the start month -> close of the end month ("latest" = last bar, as of the last trade date)
  tr_multiple     adjclose_end / adjclose_start          (total return: splits + dividends)
  price_multiple  close_end / close_start                (price only: splits, no dividends)
  years           (end date - start date) / 365.25, month-end calendar dates; the latest bar uses its last trade date
  cagr            multiple ** (1 / years) - 1
  excess_cagr_pp  stock TR CAGR - S&P 500 TR CAGR over the same months, in percentage points
  relative_multiple  stock TR multiple / S&P 500 TR multiple
  partial_from    the stock was not listed at the window start but covers at least half of the window: the row is
                  computed from its first month (and the index over those same months). Less than half -> blank row.
Index rows: SPXTR_SPLICED (total return); ^GSPC, ^IXIC, ^NDX are PRICE-ONLY (no tr_multiple, no excess CAGR).

Needs data/prices_monthly.csv, data/prices_meta.csv, data/spxtr_spliced_monthly.csv.
Outputs: data/returns_by_window.csv, data/returns_by_window.md
"""
import datetime as dt
import os

from px_common import (DATA_DIR, SPLICED, STOCK_SYMBOLS, fmt, load_meta, load_prices, load_spliced, m2i,
                       month_end_date, write_csv)

WINDOWS = [  # id, label, start month, end month, symbols (None = all)
    ("D1980s", "Decade 1980s", "1979-12", "1989-12", None),
    ("D1990s", "Decade 1990s", "1989-12", "1999-12", None),
    ("D2000s", "Decade 2000s", "1999-12", "2009-12", None),
    ("D2010s", "Decade 2010s", "2009-12", "2019-12", None),
    ("D2020s", "Decade 2020s to date", "2019-12", "latest", None),
    ("PC", "PC era", "1980-12", "1994-12", None),
    ("NETBOOM", "Internet boom", "1994-12", "2000-03", None),
    ("NETBUST", "Internet bust", "2000-03", "2002-09", None),
    ("POSTBUST", "Post-bust to iPhone", "2002-09", "2007-06", None),
    ("MOBILE", "Mobile era", "2007-06", "2015-12", None),
    ("FEEDCLOUD", "Feed/cloud era", "2012-05", "2021-12", None),
    ("RESET2022", "2022 reset", "2021-12", "2022-11", None),
    ("AI", "AI era (since ChatGPT launch)", "2022-11", "latest", None),
    ("YTD2026", "2026 year to date", "2025-12", "latest", None),
    ("T3Y", "Trailing 3 years", "2023-12", "latest", None),
    ("T5Y", "Trailing 5 years", "2021-12", "latest", None),
    ("T10Y", "Trailing 10 years", "2016-12", "latest", None),
    ("T20Y", "Trailing 20 years", "2006-12", "latest", None),
    ("FULL", "Full history (first available month to latest)", "first", "latest", None),
    ("NIFTY", "IBM Nifty-Fifty episode", "1972-12", "1982-12", ["IBM"]),
]
PRICE_ONLY_INDEXES = ["^GSPC", "^IXIC", "^NDX"]
HEADER = ["window_id", "window", "symbol", "kind", "start_month", "end_month", "start_used", "end_used", "partial_from",
          "years", "tr_multiple", "tr_cagr_pct", "tr_return_pct", "price_multiple", "price_cagr_pct",
          "spx_tr_multiple", "spx_tr_cagr_pct", "excess_cagr_pp", "relative_multiple", "spx_price_multiple",
          "adjclose_start", "adjclose_end", "close_start", "close_end", "end_as_of_date", "note"]


def cagr(mult, years):
    return (mult ** (1 / years) - 1) * 100 if mult and mult > 0 and years > 0 else None


def build():
    px, meta, spx = load_prices(), load_meta(), load_spliced()
    latest = max(spx)
    asof = {s: meta[s]["last_trade_date_exchange_tz"] for s in meta}
    asof[SPLICED] = asof["^SP500TR"]
    series = {s: {"tr": {m: v[1] for m, v in px[s].items()}, "px": {m: v[0] for m, v in px[s].items()}}
              for s in STOCK_SYMBOLS if s in px}
    for s in PRICE_ONLY_INDEXES:
        series[s] = {"tr": None, "px": {m: v[0] for m, v in px[s].items()}}
    series[SPLICED] = {"tr": spx, "px": None}
    gspc = series["^GSPC"]["px"]

    def d(month, sym):
        if month == latest and asof.get(sym):
            return dt.date.fromisoformat(asof[sym])
        return month_end_date(month)

    rows = []
    for wid, label, s0, e0, only in WINDOWS:
        end = latest if e0 == "latest" else e0
        symbols = (only or [s for s in STOCK_SYMBOLS if s in series]) + [SPLICED] + PRICE_ONLY_INDEXES
        for sym in symbols:
            ser = series[sym]
            base = ser["tr"] or ser["px"]
            first, last = min(base), max(base)
            kind = "stock" if sym in STOCK_SYMBOLS else ("index_total_return" if sym == SPLICED else "index_price_only")
            start = first if s0 == "first" else s0
            row = {h: "" for h in HEADER}
            row.update(window_id=wid, window=label, symbol=sym, kind=kind, start_month=start if s0 != "first" else "first",
                       end_month=end)
            partial = ""
            if end not in base:
                row["note"] = f"no data at window end (series {first}..{last})"
                rows.append(row)
                continue
            if start not in base:
                if first > start and (m2i(end) - m2i(first)) * 2 >= (m2i(end) - m2i(start)) and first < end:
                    partial, start = first, first
                else:
                    row["note"] = (f"first month {first}: less than half of the window" if first > start
                                   else f"no data for {start}")
                    rows.append(row)
                    continue
            years = (d(end, sym) - d(start, sym)).days / 365.25
            row.update(start_used=start, end_used=end, partial_from=partial, years=f"{years:.4f}",
                       end_as_of_date=d(end, sym).isoformat())
            if ser["tr"]:
                a, b = ser["tr"][start], ser["tr"][end]
                mult = b / a
                row.update(tr_multiple=fmt(mult, 6), tr_cagr_pct=f"{cagr(mult, years):.2f}", tr_return_pct=f"{(mult - 1) * 100:.2f}")
                if sym != SPLICED:
                    row.update(adjclose_start=fmt(a, 8), adjclose_end=fmt(b, 8))
            if ser["px"]:
                a, b = ser["px"][start], ser["px"][end]
                pm = b / a
                row.update(price_multiple=fmt(pm, 6), price_cagr_pct=f"{cagr(pm, years):.2f}", close_start=fmt(a, 8), close_end=fmt(b, 8))
            if start in spx and end in spx:
                sm = spx[end] / spx[start]
                row.update(spx_tr_multiple=fmt(sm, 6), spx_tr_cagr_pct=f"{cagr(sm, years):.2f}")
                if ser["tr"]:
                    row.update(excess_cagr_pp=f"{cagr(mult, years) - cagr(sm, years):.2f}", relative_multiple=fmt(mult / sm, 6))
            else:
                row["note"] = f"S&P 500 TR index not available at {start}"
            if start in gspc and end in gspc:
                row["spx_price_multiple"] = fmt(gspc[end] / gspc[start], 6)
            if kind == "index_price_only":
                row["note"] = (row["note"] + "; " if row["note"] else "") + "price-only index (no dividends): compare with spx_price_multiple"
            rows.append(row)
    return rows, latest, asof


def fx(x):
    """Format a multiple."""
    if x == "" or x is None:
        return ""
    x = float(x)
    if x >= 1000:
        return f"{x:,.0f}x"
    if x >= 100:
        return f"{x:.0f}x"
    if x >= 10:
        return f"{x:.1f}x"
    if x >= 0.1:
        return f"{x:.2f}x"
    return f"{x:.3f}x"


def pc(x, signed=True):
    if x == "" or x is None:
        return ""
    return f"{float(x):+.1f}%" if signed else f"{float(x):.1f}%"


def write_md(rows, latest, asof):
    out = ["# Returns by window - every stock vs the S&P 500 total return", "",
           f"Source: Yahoo Finance chart API, monthly bars (`adjclose` = total return, `close` = price only); S&P 500 total return = "
           f"`SPXTR_SPLICED` (^SP500TR from 1988-01, before that ^GSPC scaled to Damodaran's annual total returns). "
           f"Latest bar = {latest}, **as of the {asof['^SP500TR']} close**. All figures are "
           "[INFERENCE: computed from Yahoo adjusted prices]. Generated by `tools/build_returns.py`; full precision in `returns_by_window.csv`.", "",
           "Columns: TR multiple = `adjclose_end / adjclose_start`; CAGR uses actual days / 365.25; excess = stock CAGR minus S&P 500 TR CAGR "
           "(percentage points); relative = stock multiple / S&P multiple; price-only = `close_end / close_start`. "
           "`partial_from` = stock not yet listed at the window start, measured from its first month-end close (index over the same months). "
           "Windows shorter than one year show an annualised CAGR: read the total-return column instead.", ""]
    for wid, label, s0, e0, only in WINDOWS:
        wr = [r for r in rows if r["window_id"] == wid]
        end = latest if e0 == "latest" else e0
        stocks = [r for r in wr if r["kind"] == "stock" and r["tr_multiple"] != ""]
        stocks.sort(key=lambda r: -float(r["excess_cagr_pp"]) if r["excess_cagr_pp"] != "" else 1e9)
        blanks = [r["symbol"] for r in wr if r["kind"] == "stock" and r["tr_multiple"] == ""]
        span = f"{s0} -> {end}" if s0 != "first" else f"first available month -> {end}"
        out += [f"## {label}: {span}" + (f" (as of {asof['^SP500TR']})" if e0 == "latest" else ""), "",
                "| Symbol | From | Years | TR multiple | TR return | TR CAGR | S&P 500 TR multiple | S&P CAGR | Excess CAGR (pp) | Relative multiple | Price-only multiple | Flag |",
                "|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|"]
        for r in stocks:
            flag = f"partial_from={r['partial_from']}" if r["partial_from"] else ""
            if r["spx_tr_multiple"] == "":
                flag = (flag + "; " if flag else "") + "no S&P TR data that early"
            out.append(f"| {r['symbol']} | {r['start_used']} | {float(r['years']):.1f} | {fx(r['tr_multiple'])} | {pc(r['tr_return_pct'])} | "
                       f"{pc(r['tr_cagr_pct'])} | {fx(r['spx_tr_multiple'])} | {pc(r['spx_tr_cagr_pct'])} | "
                       f"{'' if r['excess_cagr_pp'] == '' else format(float(r['excess_cagr_pp']), '+.1f')} | {fx(r['relative_multiple'])} | "
                       f"{fx(r['price_multiple'])} | {flag} |")
        for r in wr:
            if r["kind"] == "stock" or (r["tr_multiple"] == "" and r["price_multiple"] == ""):
                continue
            if r["kind"] == "index_total_return":
                out.append(f"| *{r['symbol']} (S&P 500 total return)* | {r['start_used']} | {float(r['years']):.1f} | {fx(r['tr_multiple'])} | "
                           f"{pc(r['tr_return_pct'])} | {pc(r['tr_cagr_pct'])} | | | 0.0 | 1.00x | {fx(r['spx_price_multiple'])} (^GSPC) | benchmark |")
            else:
                flag = "price-only index" + (f"; partial_from={r['partial_from']}" if r["partial_from"] else "")
                out.append(f"| *{r['symbol']}* | {r['start_used']} | {float(r['years']):.1f} | | | | {fx(r['spx_tr_multiple'])} | "
                           f"{pc(r['spx_tr_cagr_pct'])} | | | {fx(r['price_multiple'])} ({pc(r['price_cagr_pct'])}/yr) | {flag} |")
        out.append("")
        if blanks and not only:
            out += [f"No row (not listed, or listed for less than half of the window): {', '.join(blanks)}.", ""]
    with open(os.path.join(DATA_DIR, "returns_by_window.md"), "w") as f:
        f.write("\n".join(out) + "\n")
    return len(out)


def main():
    rows, latest, asof = build()
    write_csv(os.path.join(DATA_DIR, "returns_by_window.csv"), HEADER, [[r[h] for h in HEADER] for r in rows])
    n = write_md(rows, latest, asof)
    filled = sum(1 for r in rows if r["tr_multiple"] != "" or r["price_multiple"] != "")
    dates = sorted({asof[s] for s in asof})
    print(f"returns_by_window: {len(rows)} rows ({filled} with numbers), {len(WINDOWS)} windows; latest month {latest}; "
          f"last trade dates in data: {dates}; md lines: {n}")


if __name__ == "__main__":
    main()
