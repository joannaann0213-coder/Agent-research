#!/usr/bin/env python3
"""Part 1 - monthly price history from the Yahoo Finance chart API.

  python3 build_prices.py               download every file that is not cached yet, then parse
  python3 build_prices.py --parse-only  only re-build the CSV files from the cache (no network)

Two kinds of download per symbol
  1mo   .../v8/finance/chart/<SYM>?period1=-315619200&period2=1900000000&interval=1mo&events=div%2Csplits
        One bar per month; the bar is labelled by its calendar month (exchange time zone).
  1d    .../v8/finance/chart/<SYM>?period1=-315619200&period2=478483200&interval=1d&events=div%2Csplits
        ONLY for symbols whose 1mo series starts later than their first trade date. Observed on 2026-12-21:
        the 1mo interval returns nothing before 1985-01 for most old symbols (IBM is an exception), while daily
        bars go back to the first trade date. For these symbols the months before the first 1mo bar are built
        from the daily bars 1960-01-01..1985-02-28: month value = close / adjclose of the last trading day of
        the month. The overlap months 1985-01 and 1985-02 are compared with the 1mo bars (see prices_meta.csv).

Network rules built into this script (the API rate-limits hard):
  * one call at a time, at least MIN_SPACING seconds between calls (never parallel);
  * HTTP 429 / other transport error / non-JSON body -> wait RETRY_WAIT seconds, retry, max MAX_TRIES per file;
  * a JSON body that carries an API error (e.g. unknown symbol) is final: no retry;
  * every good response is cached in PRICES_CACHE_DIR and a cached file is never downloaded again.

Outputs (in ../data):
  prices_monthly.csv   symbol,month,close,adjclose,currency,source_interval
                       close    = last close of the month, split-adjusted, NOT dividend-adjusted
                       adjclose = split- and dividend-adjusted close (total-return basis); its level is relative
                                  to the download date, only ratios are meaningful
                       source_interval = 1mo (monthly bar) or 1d (last daily bar of the month, pre-1985 backfill)
  prices_meta.csv      one row per symbol: currency, first/last month, exact time of the last trade, checks
  dividends.csv        symbol,ex_date,amount            (events as returned by the API)
  splits.csv           symbol,date,numerator,denominator,split_ratio
"""
import datetime as dt
import json
import os
import subprocess
import sys
import time
import urllib.parse
from zoneinfo import ZoneInfo

from px_common import ALL_SYMBOLS, CACHE_DIR, DATA_DIR, USER_AGENT, fmt, i2m, m2i, write_csv

BASE = "https://query1.finance.yahoo.com/v8/finance/chart/{sym}"
URLS = {
    "1mo": BASE + "?period1=-315619200&period2=1900000000&interval=1mo&events=div%2Csplits",
    "1d": BASE + "?period1=-315619200&period2=478483200&interval=1d&events=div%2Csplits",   # 1960-01-01 .. 1985-03-01
}
MIN_SPACING = 8.0    # seconds between calls (brief: at least 6)
RETRY_WAIT = 90.0    # seconds to wait after HTTP 429 / non-JSON body
MAX_TRIES = 4

_last_call = [0.0]


def cache_path(symbol, kind="1mo"):
    return os.path.join(CACHE_DIR, "yahoo_" + symbol.replace("^", "IDX_") + ("" if kind == "1mo" else "_daily_pre1985") + ".json")


def classify(path):
    """Return ('ok', None) | ('api_error', text) | ('bad', text) for a downloaded body."""
    try:
        with open(path, "rb") as f:
            d = json.load(f)
    except Exception as e:  # not JSON (e.g. the plain text "Too Many Requests")
        return "bad", f"non-JSON body ({type(e).__name__})"
    ch = d.get("chart") if isinstance(d, dict) else None
    if not isinstance(ch, dict):
        return "bad", "JSON without 'chart'"
    if ch.get("error"):
        return "api_error", json.dumps(ch["error"])[:200]
    res = ch.get("result") or []
    if not res or not res[0].get("timestamp"):
        return "api_error", "empty result"
    return "ok", None


def is_cached(symbol, kind="1mo"):
    p = cache_path(symbol, kind)
    return os.path.exists(p) and classify(p)[0] == "ok"


def log(line):
    stamp = dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    with open(os.path.join(CACHE_DIR, "download_log.csv"), "a") as f:
        f.write(f"{stamp},{line}\n")
    print(f"{stamp} {line}", flush=True)


def download(symbol, kind="1mo"):
    """Download one file into the cache. Returns True on success."""
    out = cache_path(symbol, kind)
    if is_cached(symbol, kind):
        print(f"cached   {symbol} {kind}", flush=True)
        return True
    url = URLS[kind].format(sym=urllib.parse.quote(symbol, safe=""))
    tmp = out + ".tmp"
    for attempt in range(1, MAX_TRIES + 1):
        wait = MIN_SPACING - (time.time() - _last_call[0])
        if wait > 0:
            time.sleep(wait)
        p = subprocess.run(["curl", "-sS", "-m", "90", "-A", USER_AGENT, "-o", tmp, "-w", "%{http_code}", url],
                           capture_output=True, text=True)
        _last_call[0] = time.time()
        code = (p.stdout or "").strip() or "curl_error"
        size = os.path.getsize(tmp) if os.path.exists(tmp) else 0
        status, why = classify(tmp) if os.path.exists(tmp) else ("bad", "no body")
        tag = symbol if kind == "1mo" else f"{symbol}[{kind} pre-1985]"
        if code == "200" and status == "ok":
            os.replace(tmp, out)
            with open(out + ".fetchinfo", "w") as f:
                json.dump({"symbol": symbol, "url": url, "http_code": code, "tries": attempt,
                           "fetched_at_utc": dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")}, f)
            log(f"{tag},{attempt},{code},{size},ok")
            return True
        if status == "api_error":   # definitive answer from the API: do not retry
            log(f"{tag},{attempt},{code},{size},api_error {why}")
            os.replace(tmp, out + ".error")
            return False
        log(f"{tag},{attempt},{code},{size},retryable {why}")
        if attempt < MAX_TRIES:
            time.sleep(RETRY_WAIT)
    return False


def load_result(symbol, kind="1mo"):
    with open(cache_path(symbol, kind), "rb") as f:
        return json.load(f)["chart"]["result"][0]


def needs_backfill(symbol):
    """True when the 1mo series starts in a later month than the first trade date reported by the API."""
    r = load_result(symbol)
    tz = ZoneInfo(r["meta"].get("exchangeTimezoneName") or "America/New_York")
    ftd = r["meta"].get("firstTradeDate")
    first_bar = next(t for t, c in zip(r["timestamp"], r["indicators"]["quote"][0]["close"]) if c is not None)
    return ftd is not None and (dt.datetime.fromtimestamp(ftd, tz).strftime("%Y-%m")
                                < dt.datetime.fromtimestamp(first_bar, tz).strftime("%Y-%m"))


def events_of(r, tz):
    ev = r.get("events") or {}
    divs = {(dt.datetime.fromtimestamp(v["date"], tz).date().isoformat(), v["amount"]) for v in (ev.get("dividends") or {}).values()}
    spl = {(dt.datetime.fromtimestamp(v["date"], tz).date().isoformat(), v.get("numerator"), v.get("denominator"), v.get("splitRatio"))
           for v in (ev.get("splits") or {}).values()}
    return divs, spl


def parse(symbol):
    """Parse the cached response(s) of one symbol -> (rows, meta_row, dividends, splits, warnings)."""
    r = load_result(symbol)
    meta = r["meta"]
    tz = ZoneInfo(meta.get("exchangeTimezoneName") or "America/New_York")
    ts = r["timestamp"]
    q = r["indicators"]["quote"][0]
    adj = (r["indicators"].get("adjclose") or [{}])[0].get("adjclose") or q["close"]
    warnings, bars, nulls = [], {}, 0
    for i, t in enumerate(ts):
        c, a = q["close"][i], adj[i]
        if c is None or a is None:
            nulls += 1
            continue
        local = dt.datetime.fromtimestamp(t, tz)
        month = local.strftime("%Y-%m")
        if i < len(ts) - 1 and local.day != 1:
            warnings.append(f"bar {i} not stamped on day 1 ({local.date()})")
        if month in bars and abs(bars[month][0] / c - 1) > 1e-6:
            warnings.append(f"two bars for {month} with different close ({bars[month][0]:.4f} vs {c:.4f}); kept the later")
        bars[month] = (c, a, "1mo")          # a later bar for the same month replaces the earlier one
    first_1mo = min(bars)
    divs, spl = events_of(r, tz)
    # ---- pre-1985 backfill from daily bars (only where the 1mo series is truncated)
    backfill = ""
    if is_cached(symbol, "1d"):
        rd = load_result(symbol, "1d")
        qd = rd["indicators"]["quote"][0]["close"]
        ad = (rd["indicators"].get("adjclose") or [{}])[0].get("adjclose") or qd
        daily = {}
        for t, c, a in zip(rd["timestamp"], qd, ad):
            if c is None or a is None:
                continue
            local = dt.datetime.fromtimestamp(t, tz)
            daily[local.strftime("%Y-%m")] = (c, a, local.date())      # timestamps ascend: the last day of the month wins
        overlap = sorted(m for m in daily if m in bars)
        checks = [(m, daily[m][0] / bars[m][0], daily[m][1] / bars[m][1]) for m in overlap]
        worst = max((max(abs(c - 1), abs(a - 1)) for _, c, a in checks), default=None)
        added = sorted(m for m in daily if m < first_1mo)
        for m in added:
            bars[m] = (daily[m][0], daily[m][1], "1d")
        d2, s2 = events_of(rd, tz)
        divs |= {x for x in d2 if x[0][:7] < first_1mo}
        spl |= {x for x in s2 if x[0][:7] < first_1mo}
        backfill = (f"{added[0]}..{added[-1]} ({len(added)} months) from daily bars; overlap "
                    + ", ".join(f"{m}: close ratio {c:.6f} adjclose ratio {a:.6f}" for m, c, a in checks)) if added else "daily file had no earlier months"
        if worst is None:
            warnings.append("daily backfill: no overlap month to check against")
        elif worst > 1e-3:
            warnings.append(f"daily backfill differs from 1mo bars in the overlap by up to {worst:.4%}")
    elif needs_backfill(symbol):
        warnings.append("1mo series starts after the first trade date and no daily backfill file is cached")
    months = sorted(bars)
    missing = [i2m(i) for i in range(m2i(months[0]), m2i(months[-1]) + 1) if i2m(i) not in bars]
    if nulls:
        warnings.append(f"{nulls} bars with null close dropped")
    if missing:
        warnings.append(f"{len(missing)} missing months: {' '.join(missing[:12])}{' ...' if len(missing) > 12 else ''}")
    nonpos = [m for m in months if bars[m][0] <= 0 or bars[m][1] <= 0]
    if nonpos:
        warnings.append(f"{len(nonpos)} non-positive values, first {nonpos[0]}")
    rmt = meta.get("regularMarketTime")
    rmp = meta.get("regularMarketPrice")
    last_utc = dt.datetime.fromtimestamp(rmt, dt.timezone.utc) if rmt else None
    last_local = dt.datetime.fromtimestamp(rmt, tz) if rmt else None
    last_close = bars[months[-1]][0]
    if rmp and abs(last_close / rmp - 1) > 1e-3:
        warnings.append(f"last bar close {last_close:.4f} != regularMarketPrice {rmp}")
    if last_local and last_local.strftime("%Y-%m") != months[-1]:
        warnings.append(f"last trade month {last_local:%Y-%m} != last bar month {months[-1]}")
    currency = meta.get("currency") or ""
    rows = [[symbol, m, fmt(bars[m][0]), fmt(bars[m][1]), currency, bars[m][2]] for m in months]
    info = {}
    if os.path.exists(cache_path(symbol) + ".fetchinfo"):
        info = json.load(open(cache_path(symbol) + ".fetchinfo"))
    ftd = meta.get("firstTradeDate")
    meta_row = [
        symbol, meta.get("longName") or meta.get("shortName") or "", meta.get("instrumentType") or "",
        meta.get("fullExchangeName") or meta.get("exchangeName") or "", currency,
        dt.datetime.fromtimestamp(ftd, tz).date().isoformat() if ftd is not None else "",
        months[0], months[-1], len(months), len(missing),
        last_local.date().isoformat() if last_local else "",
        last_utc.strftime("%Y-%m-%dT%H:%M:%SZ") if last_utc else "",
        fmt(rmp), fmt(last_close), fmt(bars[months[-1]][1]),
        len(divs), len(spl), info.get("fetched_at_utc", ""), info.get("tries", ""), first_1mo, backfill, "; ".join(warnings),
    ]
    return (rows, meta_row, [[symbol, d, fmt(a)] for d, a in sorted(divs)],
            [[symbol, d, n, de, sr] for d, n, de, sr in sorted(spl, key=lambda x: x[0])], warnings)


def main():
    os.makedirs(CACHE_DIR, exist_ok=True)
    os.makedirs(DATA_DIR, exist_ok=True)
    failed = []
    if "--parse-only" not in sys.argv:
        for s in ALL_SYMBOLS:
            if not download(s):
                failed.append(s)
        for s in ALL_SYMBOLS:          # second pass: daily bars before 1985 where the 1mo series is truncated
            if is_cached(s) and needs_backfill(s) and not download(s, "1d"):
                failed.append(f"{s}[1d pre-1985]")
    price_rows, meta_rows, div_rows, split_rows = [], [], [], []
    for s in ALL_SYMBOLS:
        if not is_cached(s):
            if s not in failed:
                failed.append(s)
            meta_rows.append([s] + [""] * 20 + ["DOWNLOAD FAILED - no data"])
            continue
        rows, meta_row, divs, spl, warnings = parse(s)
        price_rows += rows
        meta_rows.append(meta_row)
        div_rows += divs
        split_rows += spl
        print(f"parsed   {s:9s} {rows[0][1]}..{rows[-1][1]} n={len(rows):4d} (1mo from {meta_row[19]}) last_trade={meta_row[10]} "
              f"close={float(rows[-1][2]):.2f}" + (f"  WARN: {'; '.join(warnings)}" if warnings else ""), flush=True)
    write_csv(os.path.join(DATA_DIR, "prices_monthly.csv"), ["symbol", "month", "close", "adjclose", "currency", "source_interval"], price_rows)
    write_csv(os.path.join(DATA_DIR, "prices_meta.csv"),
              ["symbol", "name", "instrument_type", "exchange", "currency", "first_trade_date", "first_month", "last_month",
               "n_months", "n_missing_months", "last_trade_date_exchange_tz", "last_trade_time_utc", "regular_market_price",
               "last_bar_close", "last_bar_adjclose", "n_dividends", "n_splits", "downloaded_at_utc", "download_tries",
               "first_month_1mo_bars", "pre1985_backfill", "warnings"], meta_rows)
    write_csv(os.path.join(DATA_DIR, "dividends.csv"), ["symbol", "ex_date", "amount"], div_rows)
    write_csv(os.path.join(DATA_DIR, "splits.csv"), ["symbol", "date", "numerator", "denominator", "split_ratio"], split_rows)
    print(f"\nsymbols ok: {len(ALL_SYMBOLS) - len([f for f in failed if '[' not in f])} / {len(ALL_SYMBOLS)}; failed: {failed or 'none'}")
    print(f"rows written: prices={len(price_rows)} dividends={len(div_rows)} splits={len(split_rows)}")


if __name__ == "__main__":
    main()
