#!/usr/bin/env python3
"""New companies versus old companies in each technology wave, United States and China.

Reads (no network):
  ../Tech waves and AI agent profits/data/prices_monthly.csv, spxtr_spliced_monthly.csv, marketcap_yearend.csv
  data/prices_monthly.csv, data/listings_monthly.csv, data/cn_marketcap_yearend.csv
Writes:
  data/returns_all_eras.csv      every symbol, every window: total return in USD against the S&P 500
  data/leaders_test.csv          the largest companies at the start of each wave, and how they did (US and China)
  data/large_listings_test.csv   the largest US technology listings of 2012-2021, from the first month-end
  data/listing_wait_test.csv     the same listings plus ten Chinese ones: did it pay to wait before buying?
  data/winners_wait_test.csv     what the same waiting rule would have missed among the eventual big winners
  data/value_gainers.csv         who added the most market value in each wave, and how old they were
  data/age_test.csv              young (under 15 years) against old companies in each wave, by founding year
  data/new_vs_old.md             readable tables of the above

Rules (they decide which names are tested, so that hindsight does not):
  * Total return = dividend-adjusted close, month end, in US dollars; the last point is 2026-12-18.
  * Hong Kong prices before 2001-08 use the 7.80 linked exchange rate.
  * A company listed after the start of a window is measured from its first month-end, against the S&P 500 over the
    same months (marked with *).
  * US leaders = the ten largest technology companies, by the vendor's market value at the last year-end before the
    wave, among companies traded in the United States (for the AI wave: year-end 2022, one month after ChatGPT).
    Chinese companies are ranked in their own test. Tesla is left out as a car maker. The vendor file has no Google
    value before 2014; it is estimated as price x diluted shares.
  * Leaders that later disappeared are missing from the price files. They are named in MISSING. The column
    "missing names at zero" adds them to the basket as total losses; that is harsher than what happened, because most
    were bought for cash or shares, so it is a lower bound.
  * Listings test = technology companies that raised more than 3 billion dollars in a US initial offering, 2012-2021.
    Palantir came to market by direct listing and raised nothing, so it is shown apart.
"""
import csv
import datetime as dt
import os
import statistics as st

HERE = os.path.dirname(os.path.abspath(__file__))
NEW = os.path.join(HERE, "..", "data")
OLD = os.path.join(HERE, "..", "..", "Tech waves and AI agent profits", "data")
LAST = "2026-12"
LAST_DAY = dt.date(2026, 12, 18)

US_WINDOWS = [
    ("PC", "1980-12", "1994-12"),
    ("Internet", "1994-12", "2007-06"),
    ("Internet (rankable)", "1996-12", "2007-06"),
    ("Since the 2000 peak", "2000-03", LAST),
    ("2000 peak, first 10 years", "2000-03", "2010-03"),
    ("2000 leaders bought 5.8 years after the peak, held 5 years", "2006-01", "2011-01"),
    ("Mobile", "2007-06", "2015-12"),
    ("Feeds and cloud", "2012-05", "2021-12"),
    ("AI", "2022-11", LAST),
    ("2026 so far", "2025-12", LAST),
    ("Bought four years into the internet wave, held 5 years", "1998-12", "2003-12"),
    ("Bought four years into the mobile wave, held 5 years", "2011-06", "2016-06"),
    ("Bought four years into the feeds and cloud wave, held 5 years", "2016-05", "2021-05"),
]
CN_WINDOWS = [
    ("Portals and search", "2000-06", "2010-12"),
    ("Mobile", "2010-12", "2018-12"),
    ("Algorithms", "2015-12", "2021-02"),
    ("Since the 2021 peak", "2021-02", LAST),
    ("2021 peak to trough", "2021-02", "2022-10"),
    ("AI", "2022-11", LAST),
    ("2026 so far", "2025-12", LAST),
    ("Since first month", "1990-01", LAST),
]
CN = ["0992.HK", "NTES", "SOHU", "TCOM", "0700.HK", "TCEHY", "BIDU", "EDU", "BABA", "9988.HK", "JD", "WB", "1810.HK",
      "PDD", "3690.HK", "BILI", "TME", "1024.HK", "DIDIY", "688981.SS", "688256.SS", "688041.SS", "2513.HK",
      "0100.HK", "KWEB", "CQQQ", "3033.HK"]

# (window label, rank year, leaders with prices but no vendor value, large leaders missing from the price files)
# 1996: Motorola has prices (MSI) but the vendor has no value for it before the 2011 split.
# 1999: the missing names were all worth more than the tenth name with prices (Texas Instruments, 78 billion dollars).
LEADERS = [
    ("Internet (rankable)", 1996, ["MSI"], ["Lucent", "Compaq"]),
    ("Since the 2000 peak", 1999, [], ["Lucent", "Nortel", "Sun", "EMC", "Dell (first listing)", "Yahoo", "AOL"]),
    ("2000 peak, first 10 years", 1999, [], ["Lucent", "Nortel", "Sun", "EMC", "Dell (first listing)", "Yahoo", "AOL"]),
    ("2000 leaders bought 5.8 years after the peak, held 5 years", 1999, [], []),
    ("Mobile", 2006, [], []),
    ("Feeds and cloud", 2011, [], []),
    ("AI", 2022, [], []),
    # The AI wave is four years old, so these are the closest match to a purchase today with a five-year holding period.
    ("Bought four years into the internet wave, held 5 years", 1998, [],
     ["Lucent", "Compaq", "Dell (first listing)", "Sun", "EMC", "Nortel", "AOL", "Yahoo"]),
    ("Bought four years into the mobile wave, held 5 years", 2010, [], []),
    ("Bought four years into the feeds and cloud wave, held 5 years", 2015, [], []),
]
CN_LEADERS = [  # window label, rank year, number of names
    ("Algorithms", 2015, 8),
    ("Since the 2021 peak", 2020, 9),
    ("AI", 2022, 10),
]
# Google before the vendor's series starts: split-adjusted month-end price x split-adjusted diluted shares.
# FY2012 10-K figure 664.61m (after the 2014 share-class split) x 20 (2022 split); used for every year-end from 2006 to
# 2012 as an approximation (the count changed by a few per cent).
GOOGLE_SHARES = 664_610_000 * 20
LISTINGS = ["BABA", "META", "RIVN", "UBER", "CPNG", "DIDIY", "SNOW", "ABNB", "DASH", "SNAP"]
DIRECT = ["PLTR"]
CN_LISTINGS = ["BABA", "JD", "WB", "1810.HK", "PDD", "3690.HK", "BILI", "TME", "1024.HK", "DIDIY"]   # 2014-2021
# Founding years: Wikipedia company pages, read 2026-12-21/22. Broadcom = the HP semiconductor unit of 1961 that became
# Avago; the company in its present form dates from 2005-2016. HP = Hewlett-Packard, 1939. Motorola Solutions = Motorola,
# 1928. Booking = Booking.com 1996 (Priceline 1997). Vertiv = 2016 as a company, an Emerson unit before; counted as old.
FOUNDED = {"AAPL": 1976, "ABNB": 2008, "ADBE": 1982, "AMAT": 1967, "AMD": 1969, "AMZN": 1994, "ANET": 2008, "APP": 2012,
           "ARM": 1990, "ASML": 1984, "AVGO": 1961, "BB": 1984, "BKNG": 1996, "CPNG": 2010, "CRM": 1999, "CRWV": 2017,
           "CSCO": 1984, "DASH": 2013, "DELL": 1984, "EBAY": 1995, "ERIC": 1876, "GLW": 1851, "GOOGL": 1998,
           "HPQ": 1939, "IBM": 1911, "INTC": 1968, "INTU": 1983, "LRCX": 1980, "LYFT": 2012, "META": 2004, "MSFT": 1975,
           "MSI": 1928, "MU": 1978, "NFLX": 1997, "NOK": 1865, "NOW": 2003, "NVDA": 1993, "ORCL": 1977, "PINS": 2009,
           "PLTR": 2003, "QCOM": 1985, "RDDT": 2005, "SAP": 1972, "SHOP": 2006, "SMCI": 1993, "SNAP": 2011,
           "SNOW": 2012, "SPOT": 2006, "STX": 1978, "TSM": 1987, "TXN": 1930, "UBER": 2009, "VRT": 1946, "WDC": 1970,
           "XRX": 1906}
RELISTED = {"STX", "DELL", "VRT", "TCEHY", "9988.HK"}     # came back to the market or a second line of the same company
FUNDS = {"SMH", "FXI", "MCHI", "KWEB", "CQQQ", "3033.HK"}
NOT_TECH = {"TSLA", "RIVN", "GEV", "CEG", "VST"}      # car makers and power companies: left out of the age test
AGE_WAVES = ["PC", "Internet", "Mobile", "Feeds and cloud", "AI"]
GAINERS = [("Internet", 1996, 2006), ("Mobile", 2006, 2015), ("Feeds and cloud", 2011, 2021), ("AI", 2022, 2026)]


def load(path):
    out = {}
    with open(path, newline="") as fh:
        for r in csv.DictReader(fh):
            out.setdefault(r["symbol"], {})[r["month"]] = (float(r["close"]), float(r["adjclose"]), r["currency"])
    return out


PX = load(os.path.join(OLD, "prices_monthly.csv"))
for path in ("prices_monthly.csv", "listings_monthly.csv"):
    for sym, series in load(os.path.join(NEW, path)).items():
        PX.setdefault(sym, series)
with open(os.path.join(OLD, "spxtr_spliced_monthly.csv"), newline="") as fh:
    SPX = {r["month"]: float(r["level"]) for r in csv.DictReader(fh)}


def day(month):
    if month == LAST:
        return LAST_DAY
    y, m = map(int, month.split("-"))
    return dt.date(y + (m == 12), m % 12 + 1, 1) - dt.timedelta(days=1)


def fx(cur, month):
    if cur == "USD":
        return 1.0
    if cur == "HKD":
        return PX["HKD=X"].get(month, (7.80,))[0]
    return PX["CNY=X"][month][0]


def usd(sym, month):
    close, adj, cur = PX[sym][month]
    return adj / fx(cur, month)


def measure(sym, start, end):
    """Total return of sym from start (or its first month if later) to end, against the S&P 500."""
    months = PX.get(sym)
    if not months or max(months) < end:
        return None
    a = max(start, min(months))
    if a >= end or a not in months or end not in months:
        return None
    years = (day(end) - day(a)).days / 365.25
    mult, idx = usd(sym, end) / usd(sym, a), SPX[end] / SPX[a]
    ann, iann = mult ** (1 / years) - 1, idx ** (1 / years) - 1
    return {"symbol": sym, "start": a, "end": end, "late": a != start, "years": years, "mult": mult, "spx": idx,
            "ann": 100 * ann, "excess": 100 * (ann - iann), "beat": mult > idx}


def market_values(path):
    out = {}
    with open(path, newline="") as fh:
        for r in csv.DictReader(fh):
            out.setdefault(int(r["year"]), {})[r["symbol"]] = float(r["marketcap_usd"]) / 1e9
    return out


def write(path, header, rows):
    with open(os.path.join(NEW, path), "w", newline="") as fh:
        w = csv.writer(fh, lineterminator="\n")
        w.writerow(header)
        w.writerows(rows)


def cell(r):
    return f"{r['symbol']}{'*' if r['late'] else ''} {r['mult']:.2f}x ({r['excess']:+.1f})"


def rank_and_measure(values, a, b, count):
    """The `count` largest names by market value that traded at the start of the window, with their returns."""
    res = []
    for sym, val in sorted(values.items(), key=lambda kv: -kv[1]):
        r = measure(sym, a, b)
        if r and not r["late"]:
            res.append((sym, val, r))
        if len(res) == count:
            break
    return res


def leaders_row(label, a, b, year, res, missing, rows_csv, region):
    for i, (sym, val, r) in enumerate(res, 1):
        rows_csv.append([region, label, a, b, year, i, sym, f"{val:.1f}" if val else "", f"{r['mult']:.4f}",
                         f"{r['spx']:.4f}", f"{r['excess']:.2f}", int(r["beat"])])
    mults = [r["mult"] for _, _, r in res]
    yes = ", ".join(f"{s} {r['mult']:.2f}x" for s, _, r in res if r["beat"]) or "none"
    no = ", ".join(f"{s} {r['mult']:.2f}x" for s, _, r in res if not r["beat"]) or "none"
    lower = f"{sum(mults) / (len(mults) + len(missing)):.2f}x" if missing else "-"
    return (f"| {label}, {a} to {b} | end {year} | {yes} | {no} | {sum(r['beat'] for _, _, r in res)} of {len(res)} | "
            f"{st.mean(mults):.2f}x | {(sum(mults) - max(mults)) / (len(mults) - 1):.2f}x | {st.median(mults):.2f}x | "
            f"{SPX[b] / SPX[a]:.2f}x | {', '.join(missing) or '-'} | {lower} |")


def main():
    skip = lambda s: s.startswith("^") or "=X" in s
    us = [s for s in PX if not skip(s) and not s.endswith((".HK", ".SS")) and s not in CN and s not in
          ("FXI", "MCHI", "SMH")]
    csv_rows, md = [], []
    md += ["# New companies and old companies, wave by wave", "",
           "Generated by `tools/build_new_vs_old.py`. Total return in US dollars, dividends included; last price "
           "2026-12-18. In brackets: percentage points a year against the S&P 500 with dividends over the same months. "
           "`*` = listed after the start of the window, measured from its first month-end. Source: Yahoo Finance chart "
           "API through the two price files. The company lists were drawn up knowing who mattered, so the tables of "
           "winners overstate the odds; the leaders tests and the listings test do not have that problem.", ""]
    for region, windows, names in (("United States and US-listed", US_WINDOWS, us), ("China", CN_WINDOWS, CN)):
        md += [f"## {region}", ""]
        for label, a, b in windows:
            rows = [r for r in (measure(s, a, b) for s in names) if r and (r["years"] >= 0.75 or label == "2026 so far")]
            rows.sort(key=lambda r: -r["excess"])
            for r in rows:
                csv_rows.append([region, label, r["symbol"], r["start"], r["end"], int(r["late"]), f"{r['years']:.2f}",
                                 f"{r['mult']:.4f}", f"{r['spx']:.4f}", f"{r['ann']:.2f}", f"{r['excess']:.2f}"])
            idx = f"S&P 500 {SPX[b] / SPX[a]:.2f}x" if label != "Since first month" else "S&P 500 differs by start"
            up = sum(r["beat"] for r in rows)
            md += [f"**{label}, {a} to {b}** ({idx}; {up} of {len(rows)} beat it)", ""]
            if label == "Since first month":
                md += ["; ".join(f"{r['symbol']} since {r['start']} {r['mult']:.2f}x vs {r['spx']:.2f}x "
                                 f"({r['excess']:+.1f})" for r in rows), ""]
            else:
                md += ["; ".join(cell(r) for r in rows), ""]
    write("returns_all_eras.csv", ["region", "window", "symbol", "start", "end", "listed_late", "years", "multiple",
                                   "spx_multiple", "annual_pct", "excess_pts"], csv_rows)

    # ---- leaders tests
    mv = market_values(os.path.join(OLD, "marketcap_yearend.csv"))
    for y in (2006, 2010, 2011, 2012):
        mv[y].setdefault("GOOGL", PX["GOOGL"][f"{y}-12"][0] * GOOGLE_SHARES / 1e9)
    cmv = market_values(os.path.join(NEW, "cn_marketcap_yearend.csv"))
    head = ["| Window | Rank date | Leaders that beat the index | Leaders that did not | Hit rate | Equal-weight basket | "
            "Basket without its best name | Median leader | S&P 500 | Large leaders missing from the price files | "
            "Basket with missing names at zero |",
            "|---|---|---|---|---:|---:|---:|---:|---:|---|---:|"]
    rows_csv = []
    first = len(md)
    md += ["## Leaders test, US-traded: the ten largest at the start", ""] + head
    windows = {lab: (a, b) for lab, a, b in US_WINDOWS}
    for label, year, extra, missing in LEADERS:
        a, b = windows[label]
        res = rank_and_measure(mv[year], a, b, 10)
        res += [(s, 0, measure(s, a, b)) for s in extra]
        md.append(leaders_row(label, a, b, year, res, missing, rows_csv, "US"))
    md += ["", f"Google at end 2006 and end 2011 is estimated (price x diluted shares): {mv[2006]['GOOGL']:.0f} and "
               f"{mv[2011]['GOOGL']:.0f} billion dollars. Motorola (MSI) is added to the 1996 list without a vendor value.", ""]
    for title, labs in (("bought at the start of the four waves", ["Internet (rankable)", "Mobile", "Feeds and cloud", "AI"]),
                        ("bought four years into a wave and held for five", [w[0] for w in LEADERS[-3:]])):
        sel = [r for r in rows_csv if r[1] in labs]
        old = [r for r in sel if int(r[2][:4]) - FOUNDED[r[6]] >= 15]
        md += [f"- Leaders {title}: {sum(r[11] for r in sel)} of {len(sel)} beat the index "
               f"({100 * sum(r[11] for r in sel) / len(sel):.0f}%). Counting only those founded at least 15 years before: "
               f"{sum(r[11] for r in old)} of {len(old)} ({100 * sum(r[11] for r in old) / len(old):.0f}%)."]
    md += [""]
    md += ["## Leaders test, China: the largest listed internet and IT names at the start", ""] + head
    windows = {lab: (a, b) for lab, a, b in CN_WINDOWS}
    for label, year, count in CN_LEADERS:
        a, b = windows[label]
        md.append(leaders_row(label, a, b, year, rank_and_measure(cmv[year], a, b, count), [], rows_csv, "China"))
    md.append("")
    write("leaders_test.csv", ["region", "window", "start", "end", "rank_year", "rank", "symbol", "market_value_bn",
                               "multiple", "spx_multiple", "excess_pts", "beat"], rows_csv)

    # ---- large listings test
    rows_csv = []
    md += ["## Technology listings that raised more than 3 billion dollars in the US, 2012-2021", "",
           "Bought at the first month-end, held to 2026-12-18.", "",
           "| Company | First month-end | Multiple | S&P 500 | Points a year | Beat? |", "|---|---|---:|---:|---:|---|"]
    res = [measure(s, "1990-01", LAST) for s in LISTINGS]
    for r in sorted(res, key=lambda r: -r["excess"]) + [measure(s, "1990-01", LAST) for s in DIRECT]:
        extra = " (direct listing, not counted)" if r["symbol"] in DIRECT else ""
        rows_csv.append([r["symbol"], r["start"], f"{r['mult']:.4f}", f"{r['spx']:.4f}", f"{r['excess']:.2f}",
                         int(r["beat"]), int(not extra)])
        md.append(f"| {r['symbol']}{extra} | {r['start']} | {r['mult']:.2f}x | {r['spx']:.2f}x | {r['excess']:+.1f} | "
                  f"{'yes' if r['beat'] else 'no'} |")
    ratio = [r["mult"] / r["spx"] for r in res]
    md += ["", f"{sum(r['beat'] for r in res)} of {len(res)} beat the index. One dollar in each ended as "
               f"{st.mean(r['mult'] for r in res):.2f} dollars against {st.mean(r['spx'] for r in res):.2f} in the index; "
               f"without Meta {st.mean(r['mult'] for r in res if r['symbol'] != 'META'):.2f} against "
               f"{st.mean(r['spx'] for r in res if r['symbol'] != 'META'):.2f}. The median listing ended with "
               f"{st.median(ratio):.2f} times what the index would have given.", ""]
    write("large_listings_test.csv", ["symbol", "start", "multiple", "spx_multiple", "excess_pts", "beat", "counted"], rows_csv)

    # ---- did waiting pay?
    rows_csv = []
    md += ["## Did it pay to wait before buying a large listing?", "",
           "The ten US listings above and ten Chinese internet listings of 2014-2021 (two are in both groups). Month-end "
           "total-return prices in US dollars, first month-end = 1.00.", "",
           "| Company | First month-end | Lowest month-end in the next 24 months | After 12 months | After 24 months |",
           "|---|---|---:|---:|---:|"]
    def plus(month, n):
        y, m = map(int, month.split("-"))
        return f"{y + (m - 1 + n) // 12}-{(m - 1 + n) % 12 + 1:02d}"
    got = []
    for s in LISTINGS + [x for x in CN_LISTINGS if x not in LISTINGS]:
        a = min(PX[s])
        path = {n: usd(s, plus(a, n)) / usd(s, a) for n in range(1, 25) if plus(a, n) in PX[s]}
        low = min(path, key=path.get)
        got.append((path[low], path[12], path[24]))
        rows_csv.append([s, a, f"{path[low]:.4f}", plus(a, low), f"{path[12]:.4f}", f"{path[24]:.4f}"])
        md.append(f"| {s} | {a} | {path[low]:.2f} ({plus(a, low)}) | {path[12]:.2f} | {path[24]:.2f} |")
    n = len(got)
    md += ["", f"{sum(g[0] <= 0.7 for g in got)} of {n} traded at least 30% below their first month-end within 24 months; "
               f"{sum(g[0] <= 0.5 for g in got)} of {n} at least 50% below. After 12 months {sum(g[1] < 1 for g in got)} of "
               f"{n} were cheaper than at the first month-end, after 24 months {sum(g[2] < 1 for g in got)} of {n}. The "
               f"median low was {st.median(g[0] for g in got):.2f}.", ""]
    write("listing_wait_test.csv", ["symbol", "first_month", "low_24m", "low_month", "after_12m", "after_24m"], rows_csv)

    # ---- the price of waiting: the eventual big winners
    rows_csv = []
    md += ["## What waiting would have missed: the eventual big winners", "",
           "Every tracked technology company that listed in December 1980 or later, returned at least ten times the money "
           "since its first month-end and beat the S&P 500 (relistings, second lines, car makers and power companies left "
           "out). This list is chosen by its outcome, so it shows only the cost of waiting, not the odds.", "",
           "| Company | First month-end | Lowest month-end in the next 24 months | After 12 months | After 24 months | "
           "To 2026-12-18 |", "|---|---|---:|---:|---:|---:|"]
    got = []
    for s in sorted((x for x in PX if not skip(x)), key=lambda x: min(PX[x])):
        if s in NOT_TECH | RELISTED | FUNDS or min(PX[s]) < "1980-12" or max(PX[s]) < LAST:
            continue
        a, r = min(PX[s]), measure(s, min(PX[s]), LAST)
        if not r or r["mult"] < 10 or not r["beat"]:
            continue
        path = {n: usd(s, plus(a, n)) / usd(s, a) for n in range(1, 25) if plus(a, n) in PX[s]}
        low = min(path, key=path.get)
        got.append((path[low], path[12], path[24]))
        rows_csv.append([s, a, f"{path[low]:.4f}", plus(a, low), f"{path[12]:.4f}", f"{path[24]:.4f}", f"{r['mult']:.2f}"])
        md.append(f"| {s} | {a} | {path[low]:.2f} ({plus(a, low)}) | {path[12]:.2f} | {path[24]:.2f} | {r['mult']:,.0f}x |")
    n = len(got)
    md += ["", f"{sum(g[0] <= 0.7 for g in got)} of {n} traded at least 30% below their first month-end within 24 months; "
               f"{n - sum(g[0] <= 0.7 for g in got)} never did, so a buyer who only waited for that price would have missed "
               f"them. {sum(g[0] >= 1 for g in got)} of {n} never closed a month below the first one. After 12 months the "
               f"median stood at {st.median(g[1] for g in got):.2f} times the first month-end, after 24 months at "
               f"{st.median(g[2] for g in got):.2f}.", ""]
    write("winners_wait_test.csv", ["symbol", "first_month", "low_24m", "low_month", "after_12m", "after_24m",
                                    "multiple_to_2026_12"], rows_csv)

    # ---- young companies against old companies
    rows_csv = []
    md += ["## Young companies against old companies", "",
           "Young = founded less than 15 years before the wave began; old = 15 years or more. All tracked technology names "
           "with prices, car makers and power companies left out. A company listed during the wave is measured from its "
           "first month-end. The list was drawn up knowing who mattered: young failures (and old ones such as DEC, "
           "Compaq, Lucent and Sun) are missing, so both hit rates are too high, the young one more so.", "",
           "| Wave | Group | Beat the index | Median company against the index | One dollar in each / the index | Best | "
           "Worst |", "|---|---|---:|---:|---:|---|---|"]
    pooled = {"young": [], "old": []}
    windows = {lab: (a, b) for lab, a, b in US_WINDOWS}
    for label in AGE_WAVES:
        a, b = windows[label]
        rows = [r for r in (measure(s, a, b) for s in us if s not in NOT_TECH) if r and r["years"] >= 0.75]
        for grp in ("young", "old"):
            sel = [r for r in rows if (int(a[:4]) - FOUNDED[r["symbol"]] < 15) == (grp == "young")]
            sel.sort(key=lambda r: -r["mult"])
            pooled[grp] += sel
            for r in sel:
                rows_csv.append([label, grp, r["symbol"], FOUNDED[r["symbol"]], r["start"], r["end"], f"{r['mult']:.4f}",
                                 f"{r['spx']:.4f}", int(r["beat"])])
            md.append(f"| {label} | {grp} | {sum(r['beat'] for r in sel)} of {len(sel)} | "
                      f"{st.median(r['mult'] / r['spx'] for r in sel):.2f} | {st.mean(r['mult'] for r in sel):.1f} / "
                      f"{st.mean(r['spx'] for r in sel):.1f} | {sel[0]['symbol']} {sel[0]['mult']:.1f}x | "
                      f"{sel[-1]['symbol']} {sel[-1]['mult']:.2f}x |")
    md.append("")
    for grp, sel in pooled.items():
        md.append(f"- {grp}: {sum(r['beat'] for r in sel)} of {len(sel)} company-waves beat the index "
                  f"({100 * sum(r['beat'] for r in sel) / len(sel):.0f}%); at least five times the index "
                  f"{sum(r['mult'] >= 5 * r['spx'] for r in sel)}; less than half the index "
                  f"{sum(r['mult'] < 0.5 * r['spx'] for r in sel)}; median {st.median(r['mult'] / r['spx'] for r in sel):.2f} "
                  f"times the index.")
    md.append("")
    write("age_test.csv", ["wave", "group", "symbol", "founded", "start", "end", "multiple", "spx_multiple", "beat"], rows_csv)

    # ---- who added the market value, and how old were they
    rows_csv = []
    md += ["## Who added the most market value in each wave, and how old they were at the start", "",
           "Change in the vendor's year-end market value (2026 = 20 December), not a return: it includes shares issued "
           "and bought back. Tracked names only, plus Google estimated before 2014. A company with no value at the "
           "start counts from zero.", "",
           "| Wave | Ten largest gains, billion dollars (founded, age at the start) | Share of the ten's gain by companies "
           "at least 15 years old at the start | Same, at least 25 years old |", "|---|---|---:|---:|"]
    for label, y0, y1 in GAINERS:
        gains = sorted(((v - mv[y0].get(s, 0.0), s) for s, v in mv[y1].items()), reverse=True)[:10]
        tot = sum(g for g, _ in gains)
        age = {s: y0 - FOUNDED[s] for _, s in gains}
        share = lambda n: 100 * sum(g for g, s in gains if age[s] >= n) / tot
        for g, s in gains:
            rows_csv.append([label, y0, y1, s, f"{g:.1f}", FOUNDED[s], age[s]])
        md.append(f"| {label}, end {y0} to {'Dec' if y1 == 2026 else 'end'} {y1} | "
                  + ", ".join(f"{s} +{g:,.0f} ({FOUNDED[s]}, {age[s]})" for g, s in gains)
                  + f" | {share(15):.0f}% | {share(25):.0f}% |")
    write("value_gainers.csv", ["wave", "start_year", "end_year", "symbol", "gain_bn", "founded", "age_at_start"], rows_csv)

    with open(os.path.join(NEW, "new_vs_old.md"), "w") as fh:
        fh.write("\n".join(md) + "\n")
    print("\n".join(md[first:]))


if __name__ == "__main__":
    main()
