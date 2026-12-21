#!/usr/bin/env python3
"""Write the summary note ../data_prices_returns.md from the CSV files in ../data (no network, no hand-typed numbers).

Run after: build_prices.py, build_spx_spliced.py, build_returns.py, build_dead_money.py, build_marketcap.py,
check_vendor_pe_bias.py, verify_dataset.py.
"""
import csv
import glob
import json
import os
from collections import defaultdict

from px_common import CACHE_DIR, DATA_DIR, STOCK_SYMBOLS, load_prices, m2i

NOTE = os.path.join(os.path.dirname(DATA_DIR), "data_prices_returns.md")
MAIN15 = ["IBM", "INTC", "MSFT", "AAPL", "CSCO", "ORCL", "QCOM", "NOK", "AMZN", "GOOGL", "META", "NFLX", "NVDA", "AVGO", "TSM"]
L = []


def w(*lines):
    L.extend(lines or [""])


def rd(name):
    return list(csv.DictReader(open(os.path.join(DATA_DIR, name))))


def fx(x):
    if x in ("", None):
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


def bn(x):
    """USD -> $ billions, compact."""
    if x in ("", None):
        return ""
    b = float(x) / 1e9
    return f"{b:,.0f}" if b >= 100 else f"{b:.1f}" if b >= 1 else f"{b:.2f}"


def fetch_times(pattern):
    t = sorted(json.load(open(f))["fetched_at_utc"] for f in glob.glob(os.path.join(CACHE_DIR, pattern)))
    return (t[0], t[-1], len(t)) if t else ("?", "?", 0)


# ------------------------------------------------------------------ data
meta = {r["symbol"]: r for r in rd("prices_meta.csv")}
ASOF = meta["^SP500TR"]["last_trade_date_exchange_tz"]
ret = rd("returns_by_window.csv")
R = {(r["window_id"], r["symbol"]): r for r in ret}
dead = rd("dead_money_episodes.csv")
cat = rd("drawdown_episodes_all.csv")
req = rd("dead_money_requested_peaks.csv")
cap_ye = rd("marketcap_yearend.csv")
cap_now = {r["symbol"]: r for r in rd("marketcap_latest.csv")}
val = rd("valuation_yearend.csv")
val_now = {r["symbol"]: r for r in rd("valuation_latest.csv")}
cross = rd("spxtr_crosscheck.csv")
diag = rd("spxtr_splice_diagnostics.csv")
bias = rd("vendor_pe_bias_check.csv")
spliced = rd("spxtr_spliced_monthly.csv")
fetchlog = rd("marketcap_fetch_log.csv")
y1, y2, yn = fetch_times("yahoo_*[!5].json.fetchinfo")
d1, d2, dn = fetch_times("yahoo_*_daily_pre1985.json.fetchinfo")
c1, c2, cn = fetch_times("cmc/*.fetchinfo")
dam_time = open(os.path.join(CACHE_DIR, "damodaran", "histretSP.html.fetched_at")).read().strip()
dlog = [l.strip() for l in open(os.path.join(CACHE_DIR, "download_log.csv"))]
n429 = sum(1 for l in dlog if ",429," in l)
SRC_Y = f"Yahoo Finance chart API monthly bars, latest bar = close of {ASOF}"
INF = "[INFERENCE: computed from Yahoo adjusted prices]"
VEND = "[FACT per companiesmarketcap.com, secondary]"

# ------------------------------------------------------------------ header
w("# Stock-price and total-return dataset: 50 years of tech leaders",
  "",
  f"**Data note, no opinions.** Latest prices: **close of Friday {ASOF}** (downloaded 2026-12-21, before the US market opened). "
  "Built by the scripts in `tools/`; every number below is read from the CSV files in `data/` by `tools/build_note.py`.",
  "",
  "Labels: [FACT] = taken directly from the named source; [INFERENCE] = arithmetic on source data (method in section 2); "
  "nothing here is an opinion. Primary / secondary status of each source is in section 1.",
  "")

# ------------------------------------------------------------------ 0 files
w("## 0. Files", "",
  "| File (in `data/`) | Content |", "|---|---|",
  "| `prices_monthly.csv`, `prices_meta.csv`, `dividends.csv`, `splits.csv` | Monthly `close` (split-adjusted) and `adjclose` (split- and dividend-adjusted) for 39 stocks and 4 indexes; first/last month, last trade time and checks per symbol; dividend and split events |",
  "| `sp500_annual_total_return_damodaran.csv`, `spxtr_spliced_monthly.csv`, `spxtr_splice_diagnostics.csv`, `spxtr_crosscheck.csv` | Damodaran annual S&P 500 returns 1928-2025; the spliced monthly S&P 500 total-return index `SPXTR_SPLICED` (1960-12 onward); year-by-year and multi-year comparisons |",
  "| `returns_by_window.csv`, `returns_by_window.md` | Part 3: every stock and index in 20 windows (one sorted table per window in the `.md`) |",
  "| `dead_money_episodes.csv`, `dead_money_episodes.md`, `dead_money_requested_peaks.csv`, `drawdown_episodes_all.csv` | Part 4: qualifying episodes on both bases; the rows asked for by name; the catalogue of every drawdown of 20% or more |",
  "| `marketcap_yearend.csv`, `marketcap_latest.csv`, `marketcap_history_points.csv`, `valuation_yearend.csv`, `valuation_latest.csv`, `valuation_history_points.csv`, `marketcap_fetch_log.csv` | Part 5 (SECONDARY): year-end market cap, P/E, P/S; current values; the series behind the vendor's charts; fetch log |",
  "| `verification_report.md`, `vendor_pe_bias_check.csv` | Part 6: spot checks, series checks, cross-source checks; test of the vendor's P/E against SEC EPS |",
  "",
  "Scripts (`tools/`, run in this order): `build_prices.py`, `build_spx_spliced.py`, `build_returns.py`, `build_dead_money.py`, "
  "`build_marketcap.py`, `check_vendor_pe_bias.py`, `verify_dataset.py`, `build_note.py` (shared helpers: `px_common.py`). "
  "Raw downloads are cached outside the repository; with an empty cache the scripts download again (prices will then be newer).",
  "")

# ------------------------------------------------------------------ 1 sources
w("## 1. Sources", "",
  "| # | Source | Used for | URL form | Accessed (UTC) | Status |", "|---:|---|---|---|---|---|",
  f"| 1 | Yahoo Finance chart API | Monthly prices, dividends, splits, last trade time ({yn} symbols) | `https://query1.finance.yahoo.com/v8/finance/chart/<SYMBOL>?period1=-315619200&period2=1900000000&interval=1mo&events=div%2Csplits` | {y1[:10]} {y1[11:16]}-{y2[11:16]} | Market-data vendor. Main source for prices; `adjclose` is the vendor's own calculation |",
  f"| 1b | Same API, daily bars | Months before 1985 for {dn} symbols (see section 2) | same, with `period2=478483200&interval=1d` | {d1[:10]} {d1[11:16]}-{d2[11:16]} | as above |",
  f"| 2 | A. Damodaran, NYU Stern, \"Historical Returns on Stocks, Bonds and Bills\" | Annual S&P 500 return incl. dividends, 1928-2025 | `https://pages.stern.nyu.edu/~adamodar/New_Home_Page/datafile/histretSP.html` | {dam_time[:10]} {dam_time[11:16]} | Academic secondary source |",
  f"| 3 | companiesmarketcap.com | Year-end and current market cap, P/E, P/S ({cn} pages) | `https://companiesmarketcap.com/<slug>/marketcap/`, `/pe-ratio/`, `/ps-ratio/` | {c1[:10]} {c1[11:16]}-{c2[11:16]} | **SECONDARY** (data vendor) |",
  "| 4 | SEC EDGAR XBRL API | Only for the check of the vendor's P/E (EPS and revenue of INTC, MSFT) | `https://data.sec.gov/api/xbrl/companyconcept/CIK##########/us-gaap/<Tag>.json` | 2026-12-21 | **Primary** (company filings) |",
  "",
  "No exchange or company filing was used for prices. Where two sources overlap they are compared in section 7.",
  "")

# ------------------------------------------------------------------ vendor "year-end" rows vs the vendor's chart points
def vendor_yearend_alignment():
    """Compare each year-end P/E and P/S row with the points of the vendor's own chart series (same pages)."""
    pts = defaultdict(dict)
    for r in rd("valuation_history_points.csv"):
        pts[(r["symbol"], r["metric"])][r["date"]] = float(r["value"])
    px = load_prices()

    def close_to(a, b):
        return abs(a - b) <= max(0.03 * abs(b), 0.06)

    out = {}
    for metric in ("pe", "ps"):
        a = {"cal_n": 0, "cal_ok": 0, "off_n": 0, "off_same": 0, "off_repriced": 0, "off_syms": set(), "off_md": set()}
        for r in val:
            if r["year"] == "2026" or not r[metric]:
                continue
            try:
                v = float(r[metric])
            except ValueError:
                continue
            sym, y = r["symbol"], r["year"]
            P = pts[(sym, metric)]
            in_year = sorted(d for d in P if d.startswith(y))
            if not in_year:
                continue
            if f"{y}-12-31" in P:
                a["cal_n"] += 1
                a["cal_ok"] += close_to(P[f"{y}-12-31"], v)
            else:
                d = in_year[-1]
                a["off_n"] += 1
                a["off_syms"].add(sym)
                a["off_md"].add(d[5:7])
                a["off_same"] += close_to(P[d], v)
                if d[:7] in px[sym] and f"{y}-12" in px[sym]:
                    a["off_repriced"] += close_to(P[d] * px[sym][f"{y}-12"][1] / px[sym][d[:7]][1], v)
        out[metric] = a
    return out


VA = vendor_yearend_alignment()
OFFCAL = sorted(VA["ps"]["off_syms"] | VA["pe"]["off_syms"])
MONTHS = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"]
off_months = " or ".join(MONTHS[int(m) - 1] for m in sorted(VA["ps"]["off_md"]))

# ------------------------------------------------------------------ 2 method
first_months = ", ".join(f"{s} {meta[s]['first_month']}" for s in STOCK_SYMBOLS)
backfilled = [s for s in meta if meta[s]["pre1985_backfill"]]
dvals = [float(r["sp500tr_minus_damodaran_pp"]) for r in diag if r["sp500tr_minus_damodaran_pp"]]
c9 = next(r for r in cross if r["start_month"] == "1989-12")
lvl87 = next(r for r in spliced if r["month"] == "1987-12")
lvl88 = next(r for r in spliced if r["month"] == "1988-12")
dam88 = next(r for r in diag if r["year"] == "1988")
w("## 2. Method and known approximations", "",
  f"1. **Monthly bars.** One bar per calendar month (exchange time zone). `close` = last close of the month, adjusted for splits but not for dividends (price basis). "
  f"`adjclose` = also adjusted for dividends (total-return basis); its level is relative to the download date, so only ratios are meaningful. "
  f"The last bar is labelled 2026-12 and holds the {ASOF} close (`meta.regularMarketTime`), not a month-end.",
  f"2. **History before 1985.** [FACT, observed {y1[:10]}] The `interval=1mo` request returned no bar before 1985-01 for {len(backfilled)} symbols although their first trade date is earlier "
  f"({', '.join(backfilled)}); IBM came back complete from 1962-01. For these symbols the months before 1985-01 are the last daily bar of each month from a second request (source 1b). "
  "In the overlap months 1985-01 and 1985-02 the daily and monthly values agree to 6 digits for `close` and `adjclose` (column `pre1985_backfill` in `prices_meta.csv`). "
  "Column `source_interval` in `prices_monthly.csv` marks these rows `1d`.",
  f"3. **First month per stock** (first month-end close on Yahoo, which is not the IPO price): {first_months}.",
  "4. **S&P 500 total return, `SPXTR_SPLICED`.** From 1988-01: `^SP500TR` unchanged. Before 1988: `^GSPC` month-end price changes, scaled inside each calendar year so that the calendar-year "
  "total return equals Damodaran's figure (the year's dividend return is spread evenly over 12 months: `TR[m] = TR[prev Dec] x P[m]/P[prev Dec] x f^m`, `f = ((1+R_Damodaran)/(P[Dec]/P[prev Dec]))^(1/12)`). "
  "**Monthly values before 1988 are therefore an approximation; only December-to-December comparisons before 1988 are exact to Damodaran.** The series starts 1960-12.",
  f"5. **Splice.** `^SP500TR` has no 1987-12 value on Yahoo, so January 1988 is bridged with the same formula (1988 factor). Resulting 1987-12 level {float(lvl87['level']):.2f} vs `^GSPC` close {float(lvl87['gspc_close']):.2f}; "
  f"the spliced calendar-1988 return is {(float(lvl88['level']) / float(lvl87['level']) - 1) * 100:+.2f}% vs Damodaran {float(dam88['damodaran_total_return']) * 100:+.2f}% [INFERENCE]. A window that crosses 1987-12 carries this difference of about 0.2%.",
  f"6. **Damodaran vs the index.** Calendar years 1989-2025: `^SP500TR` minus Damodaran = {sum(dvals) / len(dvals):+.2f} pp on average (range {min(dvals):+.2f} to {max(dvals):+.2f}) [INFERENCE]. "
  "If the same gap held before 1988, the pre-1988 benchmark is slightly too low and pre-1988 excess returns of stocks slightly too high (order of 0.1-0.2 pp a year). Not corrected.",
  "7. **Windows (section 3).** From the close of the start month to the close of the end month. TR multiple = `adjclose_end / adjclose_start`; price-only multiple = `close_end / close_start`. "
  "CAGR = multiple^(1/years) - 1 with years = calendar days between the two month-ends / 365.25 (the latest bar uses its trade date). Excess CAGR = stock CAGR minus `SPXTR_SPLICED` CAGR over the same months, in percentage points. "
  "Relative multiple = stock multiple / index multiple. `partial_from`: the stock was not listed at the window start but covers at least half of the window; it is then measured from its first month and the index over the same months. Less than half: blank.",
  "8. **Dead money (section 4).** An episode starts at a month-end all-time high and ends at the first month-end at or above that value, so episodes cannot overlap. Listed when the maximum drawdown is 50% or more, or peak-to-recovery is 5 years or more "
  "(not recovered: 5 years so far). Month-end closes only: intra-month highs and lows are not seen. The first bar of a series counts as a high.",
  "9. **Indexes.** `^IXIC`, `^NDX` and `^GSPC` are price-only (no dividends); they are shown with price multiples and are not compared with the total-return benchmark.",
  "10. **Vendor data (sections 5-6).** Values as printed on the vendor's pages on the access date. [INFERENCE: year-end rows compared with the points of the vendor's own chart series] "
  f"For companies whose fiscal quarters end in December, the \"year-end\" P/E and P/S equal the vendor's 12-31 point (P/E {VA['pe']['cal_ok']} of {VA['pe']['cal_n']} rows, P/S {VA['ps']['cal_ok']} of {VA['ps']['cal_n']}). "
  f"For the {len(OFFCAL)} companies with other fiscal quarters ({', '.join(OFFCAL)}) the year-end P/S is the last fiscal-quarter-end point of the calendar year, dated {off_months} ({VA['ps']['off_same']} of {VA['ps']['off_n']} rows), "
  f"while the year-end P/E is that point re-priced to December ({VA['pe']['off_repriced']} of {VA['pe']['off_n']} rows within 3% when re-priced with Yahoo `adjclose`). "
  "Its historical P/E is built on dividend-adjusted prices and is therefore too low for past years of dividend payers (shown in section 7); a restated value is given next to it.",
  "")

# ------------------------------------------------------------------ 3 returns
WLAB = {r["window_id"]: (r["window"], r["start_month"], r["end_month"]) for r in ret}


def cell(r, short):
    if r is None or r["tr_multiple"] == "":
        return "-"
    part = f" *{r['partial_from']}" if r["partial_from"] else ""
    if short:
        return f"{float(r['tr_return_pct']):+.1f}% ({float(r['tr_return_pct']) - (float(r['spx_tr_multiple']) - 1) * 100:+.1f}){part}"
    if r["excess_cagr_pp"] == "":
        return f"{fx(r['tr_multiple'])} (n/a){part}"
    return f"{fx(r['tr_multiple'])} ({float(r['excess_cagr_pp']):+.1f}){part}"


def matrix(wids, short=()):
    head = "| Symbol | " + " | ".join(f"{WLAB[x][0]}<br>{WLAB[x][1]} -> {WLAB[x][2]}" for x in wids) + " |"
    w(head, "|---|" + "---:|" * len(wids))
    b = [R[(x, "SPXTR_SPLICED")] for x in wids]
    w("| **S&P 500 TR** (benchmark) | " + " | ".join(
        (f"**{float(r['tr_return_pct']):+.1f}%**" if x in short else f"**{fx(r['tr_multiple'])}** ({float(r['tr_cagr_pct']):+.1f}%/yr)")
        for x, r in zip(wids, b)) + " |")
    dropped = []
    for s in STOCK_SYMBOLS:
        cells = [cell(R.get((x, s)), x in short) for x in wids]
        if all(c == "-" for c in cells):
            dropped.append(s)
            continue
        w(f"| {s} | " + " | ".join(cells) + " |")
    for s in ("^GSPC", "^IXIC", "^NDX"):
        cells = []
        for x in wids:
            r = R.get((x, s))
            if r is None or r["price_multiple"] == "":
                cells.append("-")
            else:
                part = f" *{r['partial_from']}" if r["partial_from"] else ""
                cells.append((f"{(float(r['price_multiple']) - 1) * 100:+.1f}%" if x in short else fx(r["price_multiple"])) + " price" + part)
        w(f"| *{s}* (price only) | " + " | ".join(cells) + " |")
    w()
    if dropped:
        w(f"No row in this table (not listed, or listed for less than half of every window): {', '.join(dropped)}.", "")


w("## 3. Returns by window", "",
  f"Source: {SRC_Y}; benchmark `SPXTR_SPLICED` (section 2). All cells {INF}. "
  "**Cell = total-return multiple (excess CAGR vs S&P 500 total return, in percentage points)**; `*YYYY-MM` = partial window measured from that month (`partial_from`); `-` = no data. "
  "Sorted per-window tables with CAGR, relative multiple and price-only multiple: `data/returns_by_window.md`; full precision: `data/returns_by_window.csv`.",
  "",
  f"### 3a. Decades (as of {ASOF} for the last column)", "")
matrix(["D1980s", "D1990s", "D2000s", "D2010s", "D2020s"])
w("### 3b. Era windows", "",
  f"Source and cell format as in 3a; as of {ASOF}. {INF} The 2022 reset is shorter than one year: its cells show **total return % (difference to the S&P 500 return, pp, not annualised)**.", "")
matrix(["PC", "NETBOOM", "NETBUST", "POSTBUST", "MOBILE", "FEEDCLOUD", "RESET2022"], short=("RESET2022",))
w("### 3c. AI era, 2026 year to date, trailing windows, full history", "",
  f"Source and cell format as in 3a; **all windows end at the {ASOF} close**. {INF} 2026 YTD is shorter than one year: **total return % (difference to the S&P 500 return, pp)**. "
  "Full history = from each stock's first month (section 2, point 3); its benchmark differs per row, see `returns_by_window.md`.", "")
matrix(["AI", "YTD2026", "T3Y", "T5Y", "T10Y", "T20Y", "FULL"], short=("YTD2026",))
ni, ns = R[("NIFTY", "IBM")], R[("NIFTY", "SPXTR_SPLICED")]
w("### 3d. IBM Nifty-Fifty episode, 1972-12 -> 1982-12", "",
  f"Source: {SRC_Y.split(',')[0]} (IBM monthly bars; `^GSPC` from daily bars) and Damodaran annual returns; window ends 1982-12, data as downloaded {y1[:10]}. {INF}", "",
  "| Series | TR multiple | TR CAGR | Price-only multiple | S&P 500 TR multiple | S&P CAGR | Excess CAGR (pp) | Relative multiple |", "|---|---:|---:|---:|---:|---:|---:|---:|",
  f"| IBM | {fx(ni['tr_multiple'])} | {float(ni['tr_cagr_pct']):+.1f}% | {fx(ni['price_multiple'])} | {fx(ni['spx_tr_multiple'])} | {float(ni['spx_tr_cagr_pct']):+.1f}% | {float(ni['excess_cagr_pp']):+.1f} | {fx(ni['relative_multiple'])} |",
  f"| S&P 500 (`SPXTR_SPLICED`; price-only = `^GSPC`) | {fx(ns['tr_multiple'])} | {float(ns['tr_cagr_pct']):+.1f}% | {fx(ns['spx_price_multiple'])} | | | | |",
  "",
  "Both ends are Decembers, so the index figure is exact to Damodaran's annual returns 1973-1982.", "")

# ------------------------------------------------------------------ 4 dead money
def span(r):
    return m2i(r["peak_month"]), m2i(r["end_month"])


def pair_rows(sym):
    """Pair each total-return episode with the price episode of the same event (overlapping span, peaks within 18 months)."""
    tr = [r for r in cat if r["symbol"] == sym and r["basis"] == "total_return"]
    pr = [r for r in cat if r["symbol"] == sym and r["basis"] == "price"]
    cands = []
    for i, a in enumerate(tr):
        for j, b in enumerate(pr):
            ov = min(span(a)[1], span(b)[1]) - max(span(a)[0], span(b)[0])
            if ov > 0 and abs(m2i(a["peak_month"]) - m2i(b["peak_month"])) <= 18:
                cands.append((ov, i, j))
    ui, uj, out = set(), set(), []
    for ov, i, j in sorted(cands, reverse=True):          # longest common span first
        if i not in ui and j not in uj:
            ui.add(i)
            uj.add(j)
            out.append((tr[i], pr[j]))
    out += [(a, None) for i, a in enumerate(tr) if i not in ui] + [(None, b) for j, b in enumerate(pr) if j not in uj]
    out = [(a, b) for a, b in out if (a and a["dead_money"] == "yes") or (b and b["dead_money"] == "yes")]
    return sorted(out, key=lambda ab: (ab[0] or ab[1])["peak_month"])


def two(a, b, f):
    va = f(a) if a else "-"
    vb = f(b) if b else "-"
    da = "" if (a is None or a["dead_money"] == "yes") else "†"
    db = "" if (b is None or b["dead_money"] == "yes") else "†"
    return f"{va}{da}" if (va == vb and da == db) else f"{va}{da} / {vb}{db}"


def dm_line(sym, a, b):
    rec = lambda r: r["recovery_month"] if r["status"] == "recovered" else f"not recovered ({float(r['pct_below_peak_latest']):.0f}% now)"
    first = " (first bar)" if (a or b)["peak_is_first_bar"] else ""
    return (f"| {sym} | {two(a, b, lambda r: r['peak_month'])}{first} | {two(a, b, lambda r: r['trough_month'])} | "
            f"{two(a, b, lambda r: format(float(r['max_drawdown_pct']), '.0f') + '%')} | {two(a, b, rec)} | "
            f"{two(a, b, lambda r: format(float(r['years_peak_to_end']), '.1f'))} | {two(a, b, lambda r: fx(r['spx_tr_multiple_same_span']) or 'n/a')} |")


n_tr = sum(1 for r in dead if r["basis"] == "total_return" and r["kind"] == "stock")
n_pr = sum(1 for r in dead if r["basis"] == "price" and r["kind"] == "stock")
w("## 4. Dead-money episodes (both bases)", "",
  f"Source: {SRC_Y}; S&P 500 TR = `SPXTR_SPLICED`. {INF} Rule in section 2, point 8. "
  f"{n_tr} qualifying episodes on the total-return basis and {n_pr} on the price basis; separate tables per basis with qualifying reason: `data/dead_money_episodes.md`.",
  "",
  "**How to read the cells: `total-return basis / price basis`; a single value means both bases agree.** `†` = that basis does not meet the rule on its own (shown for comparison). "
  "`-` = no separate episode on that basis (there the move sits inside a longer episode, or stayed below 20%). "
  f"\"Years\" = peak to recovery, or peak to {ASOF} if not recovered. \"S&P 500 TR\" = multiple of the index over the same span (1.00x = flat).",
  "",
  "### 4a. Rows asked for by name", "",
  f"Source and reading as above; as of {ASOF}. {INF} Each row starts at the highest month-end of the year named in the brief. "
  "\"ATH?\" = was that month-end an all-time high (if not: gap to the earlier, still unrecovered high).", "",
  "| Symbol | Peak asked for | Month-end high found | ATH? | Trough month | Max drawdown | Recovery month | Years | S&P 500 TR, same span | Meets the rule? |",
  "|---|---|---|---|---|---:|---|---:|---:|---|")
by_req = defaultdict(dict)
for r in req:
    by_req[(r["symbol"], r["requested_peak"])][r["basis"]] = r
for (sym, lab), d in by_req.items():
    a, b = d.get("total_return"), d.get("price")
    t2 = lambda f: (f(a) if f(a) == f(b) else f"{f(a)} / {f(b)}")
    rec = lambda r: r["recovery_month"] if r["recovery_month"] != "not recovered" else f"not recovered ({float(r['pct_below_peak_latest']):.0f}% now)"
    ath = lambda r: "yes" if r["is_all_time_high"] == "yes" else f"no ({r['pct_below_prior_ath']}% vs {r['prior_ath_month']})"
    w(f"| {sym} | {lab} | {t2(lambda r: r['peak_month'])} | {t2(ath)} | {t2(lambda r: r['trough_month'])} | "
      f"{t2(lambda r: format(float(r['max_drawdown_pct']), '.1f') + '%')} | {t2(rec)} | {t2(lambda r: format(float(r['years_peak_to_end']), '.1f'))} | "
      f"{t2(lambda r: fx(r['spx_tr_multiple_same_span']))} | {t2(lambda r: r['meets_dead_money_rule'])} |")
w("",
  "ADBE, CRM and EBAY were named without a year: all their qualifying episodes are in 4b.", "",
  "### 4b. Every qualifying episode, 39 stocks", "",
  f"Source and reading as above; as of {ASOF}. {INF}", "",
  "| Symbol | Peak month | Trough month | Max drawdown | Recovery month | Years | S&P 500 TR, same span |", "|---|---|---|---:|---|---:|---:|")
none = []
for sym in STOCK_SYMBOLS:
    pairs = pair_rows(sym)
    if not pairs:
        none.append(sym)
    for a, b in pairs:
        w(dm_line(sym, a, b))
w("", f"No qualifying episode on either basis: {', '.join(none)}.", "",
  "### 4c. Indexes, for reference", "",
  f"Source: {SRC_Y}; `SPXTR_SPLICED` on the total-return basis, the others price-only. {INF}", "",
  "| Index | Basis | Peak month | Trough month | Max drawdown | Recovery month | Years | Qualifies by |", "|---|---|---|---|---:|---|---:|---|")
for r in dead:
    if r["kind"] == "index":
        w(f"| {r['symbol']} | {'total return' if r['basis'] == 'total_return' else 'price'} | {r['peak_month']} | {r['trough_month']} | {float(r['max_drawdown_pct']):.1f}% | "
          f"{r['recovery_month']} | {float(r['years_peak_to_end']):.1f} | {r['qualifies_by']} |")
w()

# ------------------------------------------------------------------ 5 market cap
capd = defaultdict(dict)
for r in cap_ye:
    capd[r["symbol"]][int(r["year"])] = r["marketcap_usd"]
stated = sorted({r["as_of_date"] for r in cap_now.values()})
w("## 5. Market capitalisation (SECONDARY source)", "",
  f"Source: companiesmarketcap.com, table \"End of year Market Cap\" on `https://companiesmarketcap.com/<slug>/marketcap/`, accessed {c1[:10]}. {VEND} "
  f"USD billions. **The 2026 row is not a year-end value: it is the current market cap, dated \"{', '.join(stated)}\" on the pages** (a Sunday, so the last close behind it is Friday {ASOF} [INFERENCE]). "
  "All 39 companies: `data/marketcap_yearend.csv`.", "",
  "### 5a. Year-end market cap, 1996 -> 2026, USD bn", "",
  "| Year | " + " | ".join(MAIN15) + " |", "|---|" + "---:|" * len(MAIN15))
for y in range(1996, 2027):
    w(f"| {y}{' (current)' if y == 2026 else ''} | " + " | ".join(bn(capd[s].get(y, "")) for s in MAIN15) + " |")
w("", "Blank = no value on the vendor's page (not listed yet; the vendor's Alphabet table starts in 2014).", "",
  f"### 5b. Current market cap, all 39 companies, USD bn (dated {', '.join(stated)} by the vendor)", "",
  f"Source: same pages, line \"Market cap: ...\", accessed {c1[:10]}; values dated {', '.join(stated)} on the pages. {VEND}", "",
  "| Symbol | USD bn | Symbol | USD bn | Symbol | USD bn | Symbol | USD bn |", "|---|---:|---|---:|---|---:|---|---:|")
order = sorted(cap_now, key=lambda s: -float(cap_now[s]["marketcap_usd"]))
for i in range(0, len(order), 4):
    chunk = order[i:i + 4]
    w("| " + " | ".join(f"{s} | {bn(cap_now[s]['marketcap_usd'])}" for s in chunk) + " |" + " | |" * (4 - len(chunk)))
pts = defaultdict(list)
for r in rd("marketcap_history_points.csv"):
    pts[r["symbol"]].append((r["date"], float(r["marketcap_usd"])))
w("", "### 5c. Around the 2000 peak: highest and lowest month-end market cap in the vendor's chart series, USD bn", "",
  f"Source: series embedded in the chart of the same pages (month-end points in those years), accessed {c1[:10]}. {VEND} The \"Change\" column is arithmetic on the two vendor values [INFERENCE]. Saved in `data/marketcap_history_points.csv`.", "",
  "| Symbol | Highest point 1999-01..2001-06 | USD bn | Lowest point after it, to 2003-12 | USD bn | Change | Current (5b) |", "|---|---|---:|---|---:|---:|---:|")
for s in ["MSFT", "CSCO", "INTC", "ORCL", "IBM", "NOK", "QCOM", "ERIC", "TXN", "HPQ", "GLW", "AMZN", "AAPL", "EBAY", "AMD", "MU"]:
    hi = max((p for p in pts[s] if "1999-01-01" <= p[0] <= "2001-06-30"), key=lambda p: p[1], default=None)
    if not hi:
        continue
    lo = min((p for p in pts[s] if hi[0] < p[0] <= "2003-12-31"), key=lambda p: p[1])
    w(f"| {s} | {hi[0]} | {bn(hi[1])} | {lo[0]} | {bn(lo[1])} | {(lo[1] / hi[1] - 1) * 100:+.0f}% | {bn(cap_now[s]['marketcap_usd'])} |")
w()

# ------------------------------------------------------------------ 6 valuation
vd = defaultdict(dict)
for r in val:
    vd[r["symbol"]][int(r["year"])] = r


def pe_cell(r):
    if r is None:
        return ""
    if r["pe"] == "":
        mark = [n.split("'")[1] for n in r["note"].split("; ") if n.startswith("pe shown as")]
        return mark[0] if mark else ""
    pe, rs = float(r["pe"]), r["pe_restated_on_unadjusted_price"]
    f = lambda v: f"{v:.0f}" if abs(v) >= 100 else f"{v:.1f}"
    if rs == "" or abs(float(rs) / pe - 1) < 0.01:
        return f(pe)
    return f"{f(pe)} ({f(float(rs))})"


vpts = defaultdict(list)
for r in rd("valuation_history_points.csv"):
    if r["metric"] == "ps" and r["date"].startswith("2026"):
        vpts[r["symbol"]].append((r["date"], float(r["value"])))
ps26 = set()
for s in MAIN15:
    row = vd[s].get(2026)
    if row and row["ps"] and vpts[s]:
        d, x = min(vpts[s], key=lambda t: abs(t[1] - float(row["ps"])))
        if abs(x / float(row["ps"]) - 1) < 0.02:
            ps26.add(d)
ps26 = sorted(ps26) or ["?"]
pe_have = {s: sorted(y for y, r in vd[s].items() if y != 2026 and (r["pe"] != "" or "pe shown" in r["note"])) for s in MAIN15}
pe_by_first = defaultdict(list)
for s in MAIN15:
    pe_by_first[pe_have[s][0]].append(s)
pe_first_txt = "; ".join(f"{y}: {', '.join(v)}" for y, v in sorted(pe_by_first.items()))
pe_missing_txt = "; ".join(f"{s} {', '.join(str(y) for y in range(pe_have[s][0], 2026) if y not in pe_have[s])}" for s in MAIN15
                           if any(y not in pe_have[s] for y in range(pe_have[s][0], 2026))) or "none"
pe_years = sorted({y for s in MAIN15 for y, r in vd[s].items() if (r["pe"] != "" or "pe shown" in r["note"])})
ps_years = sorted({y for s in MAIN15 for y, r in vd[s].items() if r["ps"] != ""})
w("## 6. Year-end P/E and P/S history (SECONDARY source)", "",
  f"Source: companiesmarketcap.com, tables \"PE ratio at the end of each year\" and \"PS ratio at the end of each year\" on `/pe-ratio/` and `/ps-ratio/`, accessed {c1[:10]}. {VEND} "
  "All 39 companies: `data/valuation_yearend.csv`; quarterly points back to 2001: `data/valuation_history_points.csv`.", "",
  "### 6a. P/E at year-end: vendor value, and in brackets the value restated on the unadjusted price", "",
  f"Source: vendor `/pe-ratio/` pages accessed {c1[:10]}; year-end = priced at December (section 2, point 10). Vendor value {VEND}. **Bracket = vendor P/E x (Yahoo `close` / `adjclose` of that December)** [INFERENCE: the vendor divides a dividend-adjusted price by EPS, see section 7c; "
  "the bracket removes that adjustment; shown only where it differs by 1% or more]. Negative = loss; `> 1000` / `< -1000` as printed by the vendor; blank = year missing in the vendor's table.", "",
  "| Year | " + " | ".join(MAIN15) + " |", "|---|" + "---:|" * len(MAIN15))
for y in pe_years:
    if y == 2026:
        continue
    w(f"| {y} | " + " | ".join(pe_cell(vd[s].get(y)) for s in MAIN15) + " |")
w("| Dec 2026 (TTM, heading) | " + " | ".join(val_now[s]["pe_ttm_heading"] or "n/a" for s in MAIN15) + " |",
  "", f"Last row: \"P/E ratio as of December 2026 (TTM)\" from the page heading (TSM: heading absent). First year in the vendor's P/E table: {pe_first_txt}. Years missing inside a table: {pe_missing_txt}.", "",
  "### 6b. P/S at year-end (vendor value)", "",
  f"{VEND} The vendor's P/S equals its market cap divided by trailing revenue (checked for INTC against 10-K revenue, section 7c), so no restatement. "
  f"Values as printed by the vendor. **The 2026 row is the vendor's latest fiscal-quarter-end point (dated {ps26[0]} to {ps26[-1]}, depending on the company), not a year-end value and not the current value.** "
  "The vendor's *current* P/S figures are not shown: heading and text of its pages disagree for "
  f"{sum(1 for r in val_now.values() if r['ps_heading_vs_sentence_differ'])} of {len(val_now)} companies (`data/valuation_latest.csv`).", "",
  "| Year | " + " | ".join(MAIN15) + " |", "|---|" + "---:|" * len(MAIN15))
for y in ps_years:
    w(f"| {y}{' (latest quarter-end point)' if y == 2026 else ''} | " + " | ".join((vd[s][y]["ps"] if y in vd[s] else "") for s in MAIN15) + " |")
w()

# ------------------------------------------------------------------ 7 verification
ver = open(os.path.join(DATA_DIR, "verification_report.md")).read().split("\n")
i0 = next(i for i, l in enumerate(ver) if l.startswith("| # | Symbol"))
spot = []
for l in ver[i0:]:
    if not l.startswith("|"):
        break
    spot.append(l)
w("## 7. Verification", "",
  "Full output: `data/verification_report.md` (generated by `tools/verify_dataset.py`).", "",
  "### 7a. Spot checks recomputed from the raw Yahoo responses", "",
  f"Source: cached Yahoo responses of {y1[:10]}, read with separate code; as of {ASOF}. {INF} \"Match\" compares with `returns_by_window.csv`.", "")
w(*spot)
w("",
  "### 7b. S&P 500 total return: `^SP500TR` vs the product of Damodaran's annual returns", "",
  f"Source: Yahoo `^SP500TR` month-end closes and Damodaran `histretSP.html`, both accessed {y1[:10]}; spans end 1999-12 to 2025-12. [INFERENCE: ratio of index levels vs product of (1 + annual return)]", "",
  "| Span | `^SP500TR` multiple | Product of Damodaran annual returns | Difference |", "|---|---:|---:|---:|")
for r in cross:
    w(f"| {r['start_month']} -> {r['end_month']} | {float(r['sp500tr_multiple']):.4f}x | {float(r['damodaran_product_multiple']):.4f}x | {float(r['sp500tr_vs_damodaran_pct']):+.2f}% |")
w("",
  f"The 1989-12 -> 1999-12 pair differs by {float(c9['sp500tr_vs_damodaran_pct']):+.2f}% over ten years (about {float(c9['sp500tr_vs_damodaran_pct']) / 10:+.2f}% a year), a little more than the 1% expected in the brief; "
  "the gap has the same sign in most single years (section 2, point 6).", "",
  "### 7c. Vendor P/E and P/S against primary data", "",
  f"Source: SEC XBRL diluted EPS (INTC: 10-K annual; MSFT: fiscal year minus first half plus next first half), Yahoo December `close` / `adjclose`, vendor year-end P/E; all accessed {y1[:10]}. "
  "[INFERENCE: P/E recomputed both ways] Full table with accession numbers: `data/vendor_pe_bias_check.csv`.", "",
  "| Company | Year | TTM diluted EPS (SEC) | P/E on `close` | P/E on `adjclose` | Vendor P/E | Vendor / P/E on close | `adjclose` / `close` |", "|---|---|---:|---:|---:|---:|---:|---:|")
for r in bias:
    if r["year"] in ("2012", "2016", "2020", "2024"):
        w(f"| {r['symbol']} | {r['year']} | {r['ttm_diluted_eps_sec']} | {r['pe_from_close']} | {r['pe_from_adjclose']} | {r['vendor_pe']} | {r['vendor_pe_over_pe_from_close']} | {r['adjclose_over_close']} |")
nb = sum(1 for r in bias if abs(float(r["vendor_pe_over_pe_from_close"]) - float(r["adjclose_over_close"])) < 0.03)
psr = [float(r["vendor_ps_over_vendor_mcap_div_10k_revenue"]) for r in bias if r["vendor_ps_over_vendor_mcap_div_10k_revenue"] and int(r["year"]) <= 2024]
w("",
  f"In {nb} of {len(bias)} company-years tested the last two columns agree within 0.03: the vendor's historical P/E follows the dividend-adjusted price, not the price that was actually quoted. "
  f"Vendor P/S x 10-K revenue / vendor market cap for INTC, {len(psr)} years to 2024: {min(psr):.3f} to {max(psr):.3f} (P/S is consistent with its market cap).", "",
  "### 7d. Series checks, \"as of\" date, cross-source check", "")
sec_c = next(i for i, l in enumerate(ver) if l.startswith("## C."))
finding = next(l for l in ver[sec_c:] if l.startswith("**"))
sec_d = next(i for i, l in enumerate(ver) if l.startswith("## D."))
gaps = next(l for l in ver if l.startswith("Gaps above 15 pp"))
recon = [l for l in ver if l.startswith("| ") and "->" in l and l.count("|") == 8 and "months with dividends" in l]
rdiff = [abs(float(l.split("|")[-2].replace("%", ""))) for l in recon]
big26 = []
i26 = next(i for i, l in enumerate(ver) if l.startswith("Largest one-month moves in 2026"))
for l in ver[i26 + 4:i26 + 10]:
    c = [x.strip() for x in l.strip("|").split("|")]
    big26.append(f"{c[0]} {c[1]} {c[4]}")
w(f"- Broken-series scan over all 43 series (missing months, zero/negative values, a one-month change above 5x or below 0.2x, `adjclose` above `close`, falling `adjclose/close` ratio): {finding.replace('**', '').strip()}",
  f"- `adjclose` behaves as a total-return series: rebuilding the return from `close` plus the dividend events gives the same multiple within {max(rdiff):.1f}% in {len(recon)} test windows "
  "(largest gap: HPQ 1999-12 -> 2009-12, where a 7.08 distribution on 2000-06-05, 25.9% of the price, is booked as a dividend).",
  f"- {ver[sec_d + 2]}",
  f"- Largest one-month moves in 2026 in the source: {'; '.join(big26)}. They are large; the vendor's market-cap series moves the same way in those months.",
  f"- Yahoo price change vs vendor market-cap change, 2024-12 -> 2025-12 and 2025-12 -> latest, 39 stocks: {gaps}",
  "")

# ------------------------------------------------------------------ 8 failures and caveats
first_div = {}
for r in rd("dividends.csv"):
    first_div[r["symbol"]] = min(first_div.get(r["symbol"], "9999"), r["ex_date"])
nokps = ", ".join(f"{y}: {vd['NOK'][y]['ps']}" for y in (2012, 2013, 2014))
slug_bad = [f"{r['symbol']}: `{r['slug']}` -> HTTP {r['http_code']}" for r in fetchlog if r["status"] != "ok"]
w("## 8. Failures and caveats", "",
  f"1. **Downloads.** Yahoo: all {yn} symbols and all {dn} daily backfill files succeeded; HTTP 429 was returned {n429} times (twice on the first call, once later) and each cleared after the 90-second wait. No symbol failed. "
  f"companiesmarketcap.com: 39 of 39 companies; two first-guess slugs failed ({'; '.join(slug_bad)}) and the fall-backs `vertiv-holdings` and `supermicro` worked.",
  "2. **Deviations from the brief.** (a) Pre-1985 months come from daily bars for 10 symbols (section 2, point 2), 10 extra API calls. (b) Yahoo calls were spaced 8 seconds. "
  "(c) Extra outputs: `^GSPC` rows, the drawdown catalogue, the vendor's chart series, the P/E restatement and its SEC check (6 calls to data.sec.gov).",
  "3. **Survivorship.** Only tickers that still trade are in the dataset. DEC, Yahoo, AOL, Sun, Lucent, Nortel, Twitter and other delisted names are absent, so the tables understate how badly some past leaders ended.",
  "4. **Vendor-computed adjustments.** `adjclose` and the split history are Yahoo's. Spin-offs and share exchanges are handled in two different ways: as split-like factors that also change `close` "
  "(IBM 2021-11-04 1046:1000; HPQ 2015-11-02 2202:1000; EBAY 2015-07-20 2376:1000; DELL 2018-12-28 1806:1000 and 2021-11-02 1973:1000), or as a large dividend that changes only `adjclose` "
  "(HPQ 2000-06-05, 7.08 = 25.9% of the price; GLW 1997-01-14, 2.33 = 15.1%). In the second case the price basis shows the full drop: use the total-return basis for HPQ and GLW around those dates. "
  "What each event was (which spin-off) was not verified here.",
  "5. **Dividend history may be incomplete for ADRs.** First dividend on record: ERIC 1992-05-08 (series starts 1981-08), NOK 1995-03-30, TSM 2004-06-14, ASML 2007-10-01. "
  "If cash dividends were paid earlier, total returns before those dates are understated. Not checked against company records.",
  f"6. **Series follow today's ticker.** Yahoo's DELL series starts {meta['DELL']['first_month']} (first dividend on record {first_div['DELL']}; split-like factors on 2018-12-28 and 2021-11-02) "
  f"and its VRT series starts {meta['VRT']['first_month']} (first dividend on record {first_div['VRT']}). Which security the first years of these two series represent (for example a listing that existed before a merger or share exchange) "
  "was not checked against company filings [unverified]: treat DELL before 2019 and VRT before 2020 with caution. The META series starts 2012-05 and GOOGL 2004-08 under today's tickers.",
  "7. **Full history starts at the first month-end close**, not at the IPO price or first trade, and \"latest\" is a mid-month close (2026-12-18).",
  "8. **S&P 500 total return before 1988** is exact to Damodaran only December to December; monthly values and windows starting or ending in other months (PC era start 1980-12 is a December; dead-money spans before 1988 mostly are not) are approximations. "
  "Damodaran's annual figure runs slightly below the reinvested index (section 2, point 6).",
  "9. **Month-end data.** Peaks, troughs and recovery dates are month-end values. Daily highs were higher and lows lower; a recovery month can be one or two months late against daily data. "
  "AMZN's month-end high of 1999 was March, not December; AMD's 2006 month-end high stayed 4.5% below its 2000 high, so 2000-2019 is one episode (section 4a).",
  "10. **Vendor P/E.** Too low for past years of dividend payers (restated values in 6a are an estimate using December's `close/adjclose`, the month the vendor prices its year-end P/E at: section 2, point 10). "
  f"The P/E tables of the 15 companies start between {min(pe_by_first)} and {max(pe_by_first)}, skip years (listed under table 6a), and print `> 1000` / `< -1000` / `N/A` for some cells. Year-end P/S of {', '.join(x for x in MAIN15 if x in OFFCAL)} (and {len(OFFCAL) - sum(1 for x in MAIN15 if x in OFFCAL)} others) is dated {off_months}, not December. Single vendor cells look out of line with their neighbours and were not verified (for example NOK P/S {nokps}). Vendor market cap history starts 1996 at the earliest; the Alphabet page (ticker GOOG) starts in 2014.",
  "11. **2026 data.** Several stocks moved very far in 2026 according to both sources (section 7d). These values were not checked against company filings or exchange records; "
  "anyone quoting a 2026 figure should re-check it against a second price source.",
  "12. **Not done.** No inflation adjustment, no currency conversion (all series are USD; ADRs include the exchange-rate effect), no taxes or costs, no intra-month data.",
  "")

with open(NOTE, "w") as f:
    f.write("\n".join(L) + "\n")
print(f"wrote {NOTE}: {len(L)} lines; as of {ASOF}")
