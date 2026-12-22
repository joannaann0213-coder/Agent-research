#!/usr/bin/env python3
"""Monthly price history for the symbols ADDED in this run (Chinese ADRs, Hong Kong and A-share
listings, China ETFs, FX rates, and extra US companies), from the Yahoo Finance chart API.

It reuses the downloader and parser of the earlier report
(`research_notes/Tech waves and AI agent profits/tools/build_prices.py`): one call at a time, at least
8 seconds apart, every good response cached outside the repo, cached files never downloaded again.

  python3 build_prices_added.py               download what is not cached, then parse
  python3 build_prices_added.py --parse-only  re-build the CSV files from the cache (no network)

Outputs (in ../data): prices_monthly.csv, prices_meta.csv, dividends.csv, splits.csv
(same column layout as the earlier dataset; these files hold ONLY the added symbols).
Prices are in the listing currency (see the `currency` column): USD, HKD or CNY. FX rows:
`HKD=X` and `CNY=X` are the number of HKD / CNY per 1 USD at the month's last quote.

As-of date: the files were downloaded on 2026-12-21 while US markets were open, so each response ends with a
live bar for that day. That bar is dropped here (see `drop_live_bar`), which leaves the monthly bar for
December 2026 = close of Friday 2026-12-18, the same as-of date as the earlier dataset.
"""
import datetime as dt
import os
import sys
from zoneinfo import ZoneInfo

HERE = os.path.dirname(os.path.abspath(__file__))
NOTES = os.path.dirname(os.path.dirname(HERE))
OLD_TOOLS = os.path.join(NOTES, "Tech waves and AI agent profits", "tools")
os.environ.setdefault("PRICES_DATA_DIR", os.path.join(os.path.dirname(HERE), "data"))
sys.path.insert(0, OLD_TOOLS)

import build_prices as bp          # noqa: E402
from px_common import DATA_DIR, write_csv   # noqa: E402

FX = ["HKD=X", "CNY=X"]
CHINA_US_LISTED = ["BABA", "BIDU", "NTES", "JD", "PDD", "TCEHY", "SOHU", "WB", "BILI", "TCOM", "DIDIY", "TME", "EDU"]
HONG_KONG = ["0700.HK", "9988.HK", "3690.HK", "1810.HK", "1024.HK", "0992.HK", "0981.HK", "0763.HK",
             "2513.HK", "0100.HK", "6082.HK", "3033.HK"]
A_SHARES = ["688256.SS", "688041.SS", "688981.SS", "688795.SS", "688802.SS"]
CHINA_FUNDS = ["KWEB", "FXI", "MCHI", "CQQQ", "^HSI"]
US_ADDED = ["MSI", "XRX", "PINS", "RDDT", "UBER", "BKNG", "TSLA", "SAP", "AMAT", "LRCX", "INTU", "SHOP", "SPOT", "STX", "WDC"]
TRY_ONLY = ["SINA"]   # delisted in 2021; kept in the list to record that the API has no data
SYMBOLS = FX + CHINA_US_LISTED + HONG_KONG + A_SHARES + CHINA_FUNDS + US_ADDED + TRY_ONLY
AS_OF = "2026-12-18"

_load_result = bp.load_result


def drop_live_bar(symbol, kind="1mo"):
    """load_result without the bars stamped after AS_OF (the live bar of the download day)."""
    r = _load_result(symbol, kind)
    tz = ZoneInfo(r["meta"].get("exchangeTimezoneName") or "America/New_York")
    keep = [i for i, t in enumerate(r["timestamp"]) if dt.datetime.fromtimestamp(t, tz).date().isoformat() <= AS_OF]
    if len(keep) == len(r["timestamp"]):
        return r
    r["timestamp"] = [r["timestamp"][i] for i in keep]
    for block in list(r["indicators"].get("quote") or []) + list(r["indicators"].get("adjclose") or []):
        for k, v in block.items():
            block[k] = [v[i] for i in keep]
    # the meta fields describe the live quote; replace them so that the checks in parse() stay meaningful
    closes = r["indicators"]["quote"][0]["close"]
    r["meta"]["regularMarketPrice"] = next(c for c in reversed(closes) if c is not None)
    r["meta"]["regularMarketTime"] = int(dt.datetime.fromisoformat(AS_OF + "T16:00:00").replace(tzinfo=tz).timestamp())
    return r


bp.load_result = drop_live_bar


def main():
    os.makedirs(bp.CACHE_DIR, exist_ok=True)
    os.makedirs(DATA_DIR, exist_ok=True)
    failed = []
    if "--parse-only" not in sys.argv:
        for s in SYMBOLS:
            if not bp.download(s):
                failed.append(s)
        for s in SYMBOLS:
            if bp.is_cached(s) and bp.needs_backfill(s) and not bp.download(s, "1d"):
                failed.append(f"{s}[1d pre-1985]")
    price_rows, meta_rows, div_rows, split_rows = [], [], [], []
    for s in SYMBOLS:
        if not bp.is_cached(s):
            if s not in failed:
                failed.append(s)
            meta_rows.append([s] + [""] * 20 + ["DOWNLOAD FAILED - no data"])
            continue
        rows, meta_row, divs, spl, warnings = bp.parse(s)
        price_rows += rows
        meta_rows.append(meta_row)
        div_rows += divs
        split_rows += spl
        print(f"parsed   {s:10s} {meta_row[1][:34]:34s} {meta_row[4]:3s} {rows[0][1]}..{rows[-1][1]} n={len(rows):4d} "
              f"last_trade={meta_row[10]} close={float(rows[-1][2]):.2f}" + (f"  WARN: {'; '.join(warnings)[:160]}" if warnings else ""),
              flush=True)
    write_csv(os.path.join(DATA_DIR, "prices_monthly.csv"), ["symbol", "month", "close", "adjclose", "currency", "source_interval"], price_rows)
    write_csv(os.path.join(DATA_DIR, "prices_meta.csv"),
              ["symbol", "name", "instrument_type", "exchange", "currency", "first_trade_date", "first_month", "last_month",
               "n_months", "n_missing_months", "last_trade_date_exchange_tz", "last_trade_time_utc", "regular_market_price",
               "last_bar_close", "last_bar_adjclose", "n_dividends", "n_splits", "downloaded_at_utc", "download_tries",
               "first_month_1mo_bars", "pre1985_backfill", "warnings"], meta_rows)
    write_csv(os.path.join(DATA_DIR, "dividends.csv"), ["symbol", "ex_date", "amount"], div_rows)
    write_csv(os.path.join(DATA_DIR, "splits.csv"), ["symbol", "date", "numerator", "denominator", "split_ratio"], split_rows)
    ok = len(SYMBOLS) - len([f for f in failed if "[" not in f])
    print(f"\nsymbols ok: {ok} / {len(SYMBOLS)}; failed: {failed or 'none'}")
    print(f"rows written: prices={len(price_rows)} dividends={len(div_rows)} splits={len(split_rows)}")


if __name__ == "__main__":
    main()
