#!/usr/bin/env python3
"""China's internet leaders: business against stock since the 2020-2021 peak, and what today's price assumes.

Reads data/cn_marketcap_yearend.csv, data/pe_history.csv, data/cn_fundamentals_annual.csv, data/dividends.csv,
data/prices_monthly.csv.  Numbers that are not in those files are typed below with their source.
Writes data/cn_business_vs_stock.csv, data/cn_valuation.csv and data/cn_valuation.md.  No network.

Required growth = yearly growth in earnings over five years that gives the buyer the target return if the shares then
trade at the end multiple: ((1 + target) / (1 + yield))^5 x P/E now / P/E end, to the power 1/5, minus 1.
Yield = dividends of the last twelve months / price.  Buybacks are left out because most of these companies cut them in
2026.  The second target adds a yearly chance of 2% that the holding becomes worthless for a US investor (forced sale,
frozen receipts): 1.10 / 0.98 - 1 = 12.2%.
"""
import csv
import os

HERE = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.join(HERE, "..", "data")
# Tencent files in Hong Kong, not with the SEC. 2020: annual results of 24 March 2021; 2025: results of 18 March 2026.
# Non-IFRS profit attributable to shareholders, billions of yuan.
TENCENT = {"rev": (482.1, 751.8), "ni": (122.7, 259.6)}
ROWS = [  # symbol, price symbol, name, first and last fiscal year end in the XBRL file
    ("0700.HK", "TCEHY", "Tencent", None, None), ("BABA", "BABA", "Alibaba", "2021-03-31", "2026-03-31"),
    ("PDD", "PDD", "PDD", "2020-12-31", "2025-12-31"), ("NTES", "NTES", "NetEase", "2020-12-31", "2025-12-31"),
    ("JD", "JD", "JD.com", "2020-12-31", "2025-12-31"), ("BIDU", "BIDU", "Baidu", "2020-12-31", "2025-12-31")]
# Net cash at 30 September 2026, billions of yuan. NetEase and Baidu: their Q3 2026 calls. Alibaba: 32.9 billion dollars,
# its call. Tencent: net debt 13.7, Q3 results. PDD: cash and short-term investments at end 2025 (20-F, XBRL), gross of
# what it owes merchants. JD: cash and short-term investments, Q3 call, gross.
NET_CASH = {"0700.HK": -13.7, "BABA": 32.9 * 6.7052, "PDD": 108.9 + 313.41, "NTES": 175.2, "JD": 214.7, "BIDU": 133.0}
GROSS = {"PDD", "JD"}
CNY = 6.7052        # yuan per dollar, 2026-12-18, data/prices_monthly.csv


def table(name, key, val, idx="symbol"):
    out = {}
    with open(os.path.join(DATA, name), newline="") as fh:
        for r in csv.DictReader(fh):
            if r[val] not in ("", None):
                out[(r[idx], r[key])] = float(r[val])
    return out


def main():
    cap = table("cn_marketcap_yearend.csv", "year", "marketcap_usd")
    pe = table("pe_history.csv", "year", "trailing_pe")
    fund = {}
    with open(os.path.join(DATA, "cn_fundamentals_annual.csv"), newline="") as fh:
        for r in csv.DictReader(fh):
            if r["value"]:
                fund[(r["symbol"], r["fiscal_year_end"], r["metric"])] = float(r["value"]) / 1e9
    price, div = {}, {}
    with open(os.path.join(DATA, "prices_monthly.csv"), newline="") as fh:
        for r in csv.DictReader(fh):
            if r["month"] == "2026-12":
                price[r["symbol"]] = float(r["close"])
    with open(os.path.join(DATA, "dividends.csv"), newline="") as fh:
        for r in csv.DictReader(fh):
            if "2025-12-18" < r["ex_date"] <= "2026-12-18":
                div[r["symbol"]] = div.get(r["symbol"], 0.0) + float(r["amount"])

    biz = [["symbol", "company", "revenue_start_cny_bn", "revenue_latest_cny_bn", "revenue_multiple", "profit_start_cny_bn",
            "profit_latest_cny_bn", "market_value_end_2020_usd_bn", "market_value_dec_2026_usd_bn", "market_value_change_pct"]]
    val = [["symbol", "company", "market_value_usd_bn", "trailing_pe", "dividend_yield_pct", "net_cash_usd_bn",
            "net_cash_pct_of_value", "growth_needed_10pct_end15", "growth_needed_10pct_end20", "growth_needed_12pct_end15"]]
    for sym, px, name, a, b in ROWS:
        if a:
            rev = tuple(fund[(sym, d, "revenue")] for d in (a, b))
            ni = tuple(fund[(sym, d, "net_income")] for d in (a, b))
        else:
            rev, ni = TENCENT["rev"], TENCENT["ni"]
        v0, v1 = cap[(sym, "2020")] / 1e9, cap[(sym, "2026")] / 1e9
        biz.append([sym, name, f"{rev[0]:.1f}", f"{rev[1]:.1f}", f"{rev[1] / rev[0]:.2f}", f"{ni[0]:.1f}", f"{ni[1]:.1f}",
                    f"{v0:.1f}", f"{v1:.1f}", f"{100 * (v1 / v0 - 1):.0f}"])
        p, y = pe[(sym, "2026")], div.get(px, 0.0) / price[px]
        need = lambda target, end: 100 * (((((1 + target) / (1 + y)) ** 5) * p / end) ** 0.2 - 1)
        nc = NET_CASH[sym] / CNY
        val.append([sym, name, f"{v1:.1f}", f"{p:.1f}", f"{100 * y:.1f}", f"{nc:.1f}", f"{100 * nc / v1:.0f}",
                    f"{need(0.10, 15):+.0f}", f"{need(0.10, 20):+.0f}", f"{need(1.10 / 0.98 - 1, 15):+.0f}"])
    for fname, rows in (("cn_business_vs_stock.csv", biz), ("cn_valuation.csv", val)):
        with open(os.path.join(DATA, fname), "w", newline="") as fh:
            csv.writer(fh, lineterminator="\n").writerows(rows)

    md = ["# China's internet leaders: business against stock, and what the price assumes", "",
          "Generated by `tools/build_cn_valuation.py`. Market values and price/earnings ratios: companiesmarketcap.com, "
          "secondary, December 2026. Revenue and profit: SEC XBRL (20-F, 10-K), Tencent from its results announcements "
          "(non-IFRS profit). Alibaba's years end on 31 March (fiscal 2021 and 2026). Arithmetic is mine.", "",
          "## Since the end of 2020", "",
          "| Company | Revenue, billion yuan | Multiple | Profit, billion yuan | Market value end 2020, billion dollars | "
          "December 2026 | Change |", "|---|---|---:|---|---:|---:|---:|"]
    for r in biz[1:]:
        md.append(f"| {r[1]} | {r[2]} to {r[3]} | {r[4]}x | {r[5]} to {r[6]} | {r[7]} | {r[8]} | {int(r[9]):+d}% |")
    md += ["", "## What the price assumes", "",
           "Growth in earnings needed each year for five years. The last column adds a 2% yearly chance of losing "
           "everything, so the target is 12.2% a year.", "",
           "| Company | Market value, billion dollars | Trailing P/E | Dividend yield | Net cash, billion dollars | Net cash / "
           "value | For 10% a year, end P/E 15 | For 10%, end P/E 20 | For 12.2%, end P/E 15 |",
           "|---|---:|---:|---:|---:|---:|---:|---:|---:|"]
    for r in val[1:]:
        gross = " (gross)" if r[0] in GROSS else ""
        md.append(f"| {r[1]} | {r[2]} | {r[3]} | {r[4]}% | {r[5]}{gross} | {r[6]}% | {r[7]}% | {r[8]}% | {r[9]}% |")
    md += ["", "Alibaba's reported earnings contain large investment gains. On its non-GAAP net income for fiscal 2026 "
               f"(60.7 billion yuan, company release) the ratio is {cap[('BABA', '2026')] / 1e9 / (60.658 / CNY):.0f}.", ""]
    with open(os.path.join(DATA, "cn_valuation.md"), "w") as fh:
        fh.write("\n".join(md))
    print("\n".join(md))


if __name__ == "__main__":
    main()
