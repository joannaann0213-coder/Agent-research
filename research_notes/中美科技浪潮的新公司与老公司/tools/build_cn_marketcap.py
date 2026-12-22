#!/usr/bin/env python3
"""Year-end market values and price/earnings ratios of the Chinese names from saved companiesmarketcap.com pages.

Usage: python3 build_cn_marketcap.py FOLDER_WITH_MARKETCAP_PAGES FOLDER_WITH_LENOVO_SOHU_PAGES FOLDER_WITH_PE_PAGES
The pages were fetched on 2026-12-21 and 2026-12-22 (see tools/ACCESS.md for the fetch helper).
Writes data/cn_marketcap_yearend.csv and data/pe_history.csv.  Secondary source: the vendor converts local currency
at its own rates, its 2026 row is the value on the fetch date, and its P/E uses reported trailing earnings.
Tencent's vendor values before 2012 are left out: they do not match its share count.
"""
import csv
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "data")
CAPS = {"0700.HK": (0, "tencent"), "BABA": (0, "alibaba"), "PDD": (0, "pinduoduo"), "3690.HK": (0, "meituan-dianping"),
        "JD": (0, "jd"), "1810.HK": (0, "xiaomi"), "1024.HK": (0, "kuaishou-technology"), "BIDU": (0, "baidu"),
        "NTES": (0, "netease"), "BILI": (0, "bilibili"), "DIDIY": (0, "didi"), "WB": (0, "weibo"),
        "0992.HK": (1, "cmc_lenovo"), "SOHU": (1, "cmc_sohu")}
SLUG = {"jd": "jingdong-mall", "cmc_lenovo": "lenovo", "cmc_sohu": "sohu"}
PES = {"0700.HK": "tencent", "BABA": "alibaba", "PDD": "pinduoduo", "NTES": "netease", "BIDU": "baidu", "JD": "jd",
       "1810.HK": "xiaomi", "META": "meta-platforms"}   # current ratio is in the page heading, year-ends in its table
UNIT = {"T": 1e12, "B": 1e9, "M": 1e6}


def rows(path, pattern):
    with open(path, errors="replace") as fh:
        return re.findall(pattern, fh.read())


def main():
    folders = sys.argv[1:4]
    out = []
    for sym, (i, name) in CAPS.items():
        got = rows(os.path.join(folders[i], name + ".html"),
                   r"<tr>\s*<td[^>]*>\s*((?:19|20)\d\d)\s*</td>\s*<td[^>]*>\s*\$([0-9.,]+) ?([TBM])")
        if not got:
            raise SystemExit(f"no rows for {sym}")
        for year, num, unit in got:
            if sym == "0700.HK" and int(year) < 2012:
                continue
            out.append([sym, year, f"{float(num.replace(',', '')) * UNIT[unit]:.4g}",
                        f"https://companiesmarketcap.com/{SLUG.get(name, name)}/marketcap/"])
    with open(os.path.join(OUT, "cn_marketcap_yearend.csv"), "w", newline="") as fh:
        w = csv.writer(fh, lineterminator="\n")
        w.writerow(["symbol", "year", "marketcap_usd", "source_url"])
        w.writerows(out)
    pe = []
    for sym, name in PES.items():
        got = rows(os.path.join(folders[2], name + ".html"),
                   r"<tr>\s*<td[^>]*>\s*((?:19|20)\d\d)[^<]*</td>\s*<td[^>]*>\s*(-?[0-9.,]+)")
        now = rows(os.path.join(folders[2], name + ".html"), r"price-to-earnings ratio \(TTM\) is (?:<[^>]+>)*(-?[0-9.]+)")
        if not got or not now:
            raise SystemExit(f"no P/E rows for {sym}")
        pe += [[sym, y, v.replace(",", ""), f"https://companiesmarketcap.com/{SLUG.get(name, name)}/pe-ratio/"]
               for y, v in [("2026", f"{float(now[0]):.1f}")] + got]
    with open(os.path.join(OUT, "pe_history.csv"), "w", newline="") as fh:
        w = csv.writer(fh, lineterminator="\n")
        w.writerow(["symbol", "year", "trailing_pe", "source_url"])
        w.writerows(pe)
    print(len(out), "market values,", len(pe), "P/E values")


if __name__ == "__main__":
    main()
