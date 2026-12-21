#!/usr/bin/env python3
"""Data-quality check of the vendor's (companiesmarketcap.com) year-end P/E and P/S history against PRIMARY data.

Question: which price does the vendor use for its historical P/E?
Test:     year-end P/E recomputed from SEC XBRL diluted EPS (data.sec.gov) and the Yahoo December close, once with
          the plain split-adjusted `close` and once with the dividend-adjusted `adjclose`.
Result (2026-12-21): the vendor's P/E matches adjclose / EPS, i.e. it is built on dividend-ADJUSTED prices and is
          therefore too low for every past year of a dividend payer (by the factor adjclose / close of that date).
          The vendor's P/S equals its market cap / 10-K revenue (no such bias).

Companies: INTC (fiscal year = calendar year: annual EPS from the 10-K) and MSFT (fiscal year ends June:
           TTM EPS at December = FY EPS - first-half EPS of that FY + first-half EPS of the next FY).
Neither had a stock split in the years tested, so EPS needs no split adjustment.

Needs data/prices_monthly.csv, data/valuation_yearend.csv, data/marketcap_yearend.csv. Network: 5 calls to
data.sec.gov (cached). Output: data/vendor_pe_bias_check.csv
"""
import csv
import datetime as dt
import json
import os
import subprocess
import time

from px_common import CACHE_DIR, DATA_DIR, USER_AGENT, load_prices, write_csv

SEC = "https://data.sec.gov/api/xbrl/companyconcept/CIK{cik}/us-gaap/{tag}.json"
FILES = {  # local name -> (CIK, tag)
    "INTC_eps_diluted": ("0000050863", "EarningsPerShareDiluted"),
    "MSFT_eps_diluted": ("0000789019", "EarningsPerShareDiluted"),
    "INTC_SalesRevenueNet": ("0000050863", "SalesRevenueNet"),
    "INTC_RevenueFromContract": ("0000050863", "RevenueFromContractWithCustomerExcludingAssessedTax"),
}


def sec_facts(name):
    path = os.path.join(CACHE_DIR, "sec", name + ".json")
    if not os.path.exists(path):
        os.makedirs(os.path.dirname(path), exist_ok=True)
        cik, tag = FILES[name]
        time.sleep(1.0)
        subprocess.run(["curl", "-sS", "-m", "60", "-A", USER_AGENT, "-o", path, SEC.format(cik=cik, tag=tag)], check=True)
    d = json.load(open(path))
    out = []
    for unit, arr in d["units"].items():
        for f in arr:
            if "start" in f:
                days = (dt.date.fromisoformat(f["end"]) - dt.date.fromisoformat(f["start"])).days
                out.append({"start": f["start"], "end": f["end"], "days": days, "val": f["val"], "form": f["form"],
                            "filed": f["filed"], "accn": f["accn"]})
    return sorted(out, key=lambda x: x["filed"])   # first filed = as originally reported


def main():
    px = load_prices()
    pe, ps, mc = {}, {}, {}
    for r in csv.DictReader(open(os.path.join(DATA_DIR, "valuation_yearend.csv"))):
        if r["pe"]:
            pe[(r["symbol"], int(r["year"]))] = float(r["pe"])
        if r["ps"]:
            ps[(r["symbol"], int(r["year"]))] = float(r["ps"])
    for r in csv.DictReader(open(os.path.join(DATA_DIR, "marketcap_yearend.csv"))):
        mc[(r["symbol"], int(r["year"]))] = float(r["marketcap_usd"])
    rows = []
    # ---- INTC: annual EPS and revenue from the 10-K
    eps, rev = {}, {}
    for f in sec_facts("INTC_eps_diluted"):
        if 350 <= f["days"] <= 380 and f["end"][5:7] == "12" and f["form"].startswith("10-K"):
            eps.setdefault(int(f["end"][:4]), f)
    for name in ("INTC_SalesRevenueNet", "INTC_RevenueFromContract"):
        for f in sec_facts(name):
            if 350 <= f["days"] <= 380 and f["end"][5:7] == "12" and f["form"].startswith("10-K"):
                rev.setdefault(int(f["end"][:4]), f)
    for y in sorted(eps):
        m = f"{y}-12"
        if m not in px["INTC"] or ("INTC", y) not in pe:
            continue
        c, a = px["INTC"][m]
        e = eps[y]["val"]
        psr = ""
        if y in rev and ("INTC", y) in mc and ("INTC", y) in ps:
            psr = f"{ps[('INTC', y)] / (mc[('INTC', y)] / rev[y]['val']):.3f}"
        rows.append(["INTC", y, f"{e:.2f}", f"10-K filed {eps[y]['filed']}, accn {eps[y]['accn']}", f"{c:.2f}", f"{a:.2f}",
                     f"{c / e:.2f}", f"{a / e:.2f}", pe[("INTC", y)], f"{pe[('INTC', y)] / (c / e):.3f}", f"{a / c:.3f}", psr])
    # ---- MSFT: TTM EPS at December from fiscal-year and half-year facts
    ann, six = {}, {}
    for f in sec_facts("MSFT_eps_diluted"):
        if 350 <= f["days"] <= 380 and f["end"][5:7] == "06":
            ann.setdefault(int(f["end"][:4]), f)
        if 175 <= f["days"] <= 190 and f["end"][5:7] == "12" and f["start"][5:7] == "07":
            six.setdefault(int(f["end"][:4]), f)
    for y in sorted(ann):
        if y in six and y - 1 in six and ("MSFT", y) in pe and f"{y}-12" in px["MSFT"]:
            ttm = ann[y]["val"] - six[y - 1]["val"] + six[y]["val"]
            c, a = px["MSFT"][f"{y}-12"]
            src = (f"FY{y} {ann[y]['val']} (accn {ann[y]['accn']}) - H1 {six[y - 1]['val']} (accn {six[y - 1]['accn']}) "
                   f"+ H1 {six[y]['val']} (accn {six[y]['accn']})")
            rows.append(["MSFT", y, f"{ttm:.2f}", src, f"{c:.2f}", f"{a:.2f}", f"{c / ttm:.2f}", f"{a / ttm:.2f}",
                         pe[("MSFT", y)], f"{pe[('MSFT', y)] / (c / ttm):.3f}", f"{a / c:.3f}", ""])
    write_csv(os.path.join(DATA_DIR, "vendor_pe_bias_check.csv"),
              ["symbol", "year", "ttm_diluted_eps_sec", "eps_source", "yahoo_close_dec", "yahoo_adjclose_dec",
               "pe_from_close", "pe_from_adjclose", "vendor_pe", "vendor_pe_over_pe_from_close", "adjclose_over_close",
               "vendor_ps_over_vendor_mcap_div_10k_revenue"], rows)
    ok = [r for r in rows if abs(float(r[9]) - float(r[10])) < 0.03]
    print(f"vendor P/E bias check: {len(rows)} company-years; in {len(ok)} the vendor/true P/E ratio is within 0.03 of adjclose/close")
    for r in rows:
        if r[1] in (2012, 2016, 2020, 2024):
            print(f"  {r[0]} {r[1]}: EPS {r[2]}  P/E from close {r[6]}  from adjclose {r[7]}  vendor {r[8]}  (vendor/true {r[9]}, adjclose/close {r[10]})")


if __name__ == "__main__":
    main()
