#!/usr/bin/env python3
"""Part 2 - one monthly S&P 500 total-return index, SPXTR_SPLICED.

  1988-01 onward : level of ^SP500TR (Yahoo), unchanged.
  before 1988    : ^GSPC month-end price changes, scaled inside each calendar year so that the calendar-year
                   total return equals Damodaran's annual "S&P 500 (includes dividends)" figure.
                   For year Y, with P = ^GSPC month-end close and R_d = Damodaran's return:
                       f_Y      = ((1 + R_d) / (P[Y-12] / P[(Y-1)-12])) ** (1/12)        (monthly dividend factor)
                       TR[Y-m]  = TR[(Y-1)-12] * (P[Y-m] / P[(Y-1)-12]) * f_Y ** m       (m = 1..12)
                   i.e. the year's dividend return is spread evenly over its 12 months.
                   => pre-1988 MONTHLY values are an approximation; only December-to-December ratios are exact
                      to Damodaran.
  bridge         : January 1988 (1987-12 -> 1988-01) uses the same formula with f_1988, because ^SP500TR has
                   no 1987-12 value on Yahoo.

Needs data/prices_monthly.csv (run build_prices.py first). One network call (cached): the Damodaran page.

Outputs (in ../data):
  sp500_annual_total_return_damodaran.csv   year,return             (decimal: 0.4381 = +43.81%)
  spxtr_spliced_monthly.csv                 month,level,segment,gspc_close,sp500tr_close
  spxtr_splice_diagnostics.csv              per-year comparison of Damodaran, ^GSPC price return and ^SP500TR
  spxtr_crosscheck.csv                      multi-year multiples: ^SP500TR vs product of Damodaran annual returns
"""
import datetime as dt
import html
import os
import re
import subprocess

from px_common import CACHE_DIR, DATA_DIR, USER_AGENT, fmt, i2m, load_prices, m2i, write_csv

DAMODARAN_URL = "https://pages.stern.nyu.edu/~adamodar/New_Home_Page/datafile/histretSP.html"
DAMODARAN_FILE = os.path.join(CACHE_DIR, "damodaran", "histretSP.html")
SPLICE_YEAR = 1988   # first calendar year taken from ^SP500TR


def fetch_damodaran():
    if os.path.exists(DAMODARAN_FILE) and os.path.getsize(DAMODARAN_FILE) > 100000:
        return
    os.makedirs(os.path.dirname(DAMODARAN_FILE), exist_ok=True)
    p = subprocess.run(["curl", "-sS", "-L", "-m", "90", "-A", USER_AGENT, "-o", DAMODARAN_FILE, "-w", "%{http_code}", DAMODARAN_URL],
                       capture_output=True, text=True)
    if p.stdout.strip() != "200":
        raise SystemExit(f"Damodaran page: HTTP {p.stdout.strip()}")
    with open(DAMODARAN_FILE + ".fetched_at", "w") as f:
        f.write(dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ\n"))


def parse_damodaran():
    """{year: return} from the column 'S&P 500 (includes dividends)' of the annual-returns table."""
    t = open(DAMODARAN_FILE, errors="ignore").read()
    cell = lambda c: re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]+>", "", c))).strip()
    col, out = None, {}
    for row in re.findall(r"<tr.*?</tr>", t, re.S | re.I):
        cells = [cell(c) for c in re.findall(r"<t[dh][^>]*>(.*?)</t[dh]>", row, re.S | re.I)]
        if col is None:
            if cells and cells[0] == "Year":
                col = next(i for i, c in enumerate(cells) if c.startswith("S&P 500 (includes dividends)"))
            continue
        if cells and re.fullmatch(r"(19|20)\d\d", cells[0]) and len(cells) > col:
            m = re.fullmatch(r"(-?[\d.]+)%", cells[col])
            if m and int(cells[0]) not in out:
                out[int(cells[0])] = float(m.group(1)) / 100.0
    years = sorted(out)
    if not years or years[0] != 1928 or years != list(range(1928, years[-1] + 1)):
        raise SystemExit(f"Damodaran table: unexpected years {years[:3]}..{years[-3:]}")
    return out


def main():
    fetch_damodaran()
    dam = parse_damodaran()
    write_csv(os.path.join(DATA_DIR, "sp500_annual_total_return_damodaran.csv"), ["year", "return"],
              [[y, f"{dam[y]:.4f}"] for y in sorted(dam)])
    px = load_prices()
    gspc = {m: v[0] for m, v in px["^GSPC"].items()}
    trx = {m: v[0] for m, v in px["^SP500TR"].items()}
    first_tr = min(trx)
    assert first_tr == f"{SPLICE_YEAR}-01", f"^SP500TR starts {first_tr}, expected {SPLICE_YEAR}-01"

    def f_year(y):   # monthly dividend factor of year y
        return ((1 + dam[y]) / (gspc[f"{y}-12"] / gspc[f"{y - 1}-12"])) ** (1 / 12)

    level, segment = {}, {}
    for m, v in trx.items():
        level[m], segment[m] = v, "sp500tr"
    # bridge: 1987-12 from the January 1988 price change and the 1988 monthly dividend factor
    dec = f"{SPLICE_YEAR - 1}-12"
    level[dec] = trx[first_tr] / ((gspc[first_tr] / gspc[dec]) * f_year(SPLICE_YEAR))
    segment[dec] = "gspc_scaled_to_damodaran"
    y = SPLICE_YEAR - 1
    while f"{y - 1}-12" in gspc and y in dam:
        prev_dec = f"{y - 1}-12"
        level[prev_dec] = level[f"{y}-12"] / (1 + dam[y])
        segment[prev_dec] = "gspc_scaled_to_damodaran"
        f = f_year(y)
        for mth in range(1, 12):
            m = f"{y}-{mth:02d}"
            level[m] = level[prev_dec] * (gspc[m] / gspc[prev_dec]) * f ** mth
            segment[m] = "gspc_scaled_to_damodaran"
        y -= 1
    months = sorted(level)
    assert [m2i(m) for m in months] == list(range(m2i(months[0]), m2i(months[-1]) + 1)), "gap in spliced index"
    write_csv(os.path.join(DATA_DIR, "spxtr_spliced_monthly.csv"), ["month", "level", "segment", "gspc_close", "sp500tr_close"],
              [[m, fmt(level[m]), segment[m], fmt(gspc.get(m)), fmt(trx.get(m))] for m in months])

    # ---- diagnostics per calendar year
    diag = []
    last_full = max(yy for yy in dam if f"{yy}-12" in gspc)
    for yy in range(int(months[0][:4]) + 1, last_full + 1):
        a, b = f"{yy - 1}-12", f"{yy}-12"
        if a not in gspc or b not in gspc or yy not in dam:
            continue
        rp = gspc[b] / gspc[a] - 1
        rtr = trx[b] / trx[a] - 1 if a in trx and b in trx else None
        rs = level[b] / level[a] - 1
        diag.append([yy, f"{dam[yy]:.4f}", f"{rp:.4f}", f"{(1 + dam[yy]) / (1 + rp) - 1:.4f}",
                     f"{rtr:.4f}" if rtr is not None else "", f"{rs:.4f}",
                     f"{(rtr - dam[yy]) * 100:.2f}" if rtr is not None else "", segment[b]])
    write_csv(os.path.join(DATA_DIR, "spxtr_splice_diagnostics.csv"),
              ["year", "damodaran_total_return", "gspc_price_return", "implied_dividend_return",
               "sp500tr_calendar_return", "spliced_calendar_return", "sp500tr_minus_damodaran_pp", "segment_at_year_end"], diag)

    # ---- cross-checks: ^SP500TR multiple vs product of Damodaran's annual returns
    def prod(y0, y1):
        p = 1.0
        for yy in range(y0, y1 + 1):
            p *= 1 + dam[yy]
        return p
    checks = []
    for a, b in (("1989-12", "1999-12"), ("1999-12", "2009-12"), ("2009-12", "2019-12"), ("1988-12", f"{last_full}-12")):
        mtr = trx[b] / trx[a]
        mdm = prod(int(a[:4]) + 1, int(b[:4]))
        checks.append([a, b, fmt(mtr, 6), fmt(mdm, 6), f"{(mtr / mdm - 1) * 100:.2f}"])
    write_csv(os.path.join(DATA_DIR, "spxtr_crosscheck.csv"),
              ["start_month", "end_month", "sp500tr_multiple", "damodaran_product_multiple", "sp500tr_vs_damodaran_pct"], checks)

    print(f"Damodaran annual returns: {min(dam)}-{max(dam)} ({len(dam)} years); e.g. 1928 {dam[1928]:+.2%}, 1987 {dam[1987]:+.2%}, "
          f"1988 {dam[1988]:+.2%}, 2008 {dam[2008]:+.2%}, {max(dam)} {dam[max(dam)]:+.2%}")
    print(f"SPXTR_SPLICED: {months[0]} .. {months[-1]} ({len(months)} months); scaled-^GSPC segment {months[0]}..{dec}")
    print(f"bridge: spliced level 1987-12 = {level[dec]:.4f} vs ^GSPC close 1987-12 = {gspc[dec]:.4f} (ratio {level[dec] / gspc[dec]:.5f})")
    print(f"        spliced calendar-1988 return = {level['1988-12'] / level[dec] - 1:+.4%} vs Damodaran 1988 = {dam[1988]:+.4%}")
    divs = [float(r[3]) for r in diag if r[7] != "sp500tr" or int(r[0]) < SPLICE_YEAR]
    print(f"implied dividend return per year, pre-1988: min {min(divs):.2%} max {max(divs):.2%}")
    for c in checks:
        print(f"cross-check {c[0]}->{c[1]}: ^SP500TR x{float(c[2]):.4f} vs Damodaran product x{float(c[3]):.4f} (difference {c[4]}%)")
    d2 = [float(r[6]) for r in diag if r[6]]
    print(f"calendar years 1989-{last_full}: ^SP500TR minus Damodaran, mean {sum(d2) / len(d2):+.2f} pp, min {min(d2):+.2f}, max {max(d2):+.2f}")


if __name__ == "__main__":
    main()
