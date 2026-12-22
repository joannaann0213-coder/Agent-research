#!/usr/bin/env python3
"""Daily history (since 2010) of the large US technology listings used in the "new companies" test, plus one chip ETF.

List rule: the largest US-listed technology IPOs of 2012-2021 by money raised, as named in the rankings of
Renaissance Capital, Kiplinger and CNBC (search summaries / page text, see `research notes`): Alibaba, Facebook,
Rivian, Uber, Coupang, DiDi, Snowflake, Airbnb, DoorDash, Snap, Lyft. BABA, META, UBER, DIDIY and SNAP are already
in the monthly dataset; this script fetches the other six. SMH is fetched as a sector reference.
Month values are built from daily bars up to 2026-12-18, so a download after that date does not change them.
  python3 -I download_listings.py [cache_dir]
Output: data/listings_monthly.csv  (symbol, month, close, adjclose, currency)
"""
import csv
import datetime as dt
import json
import os
import tempfile
import subprocess
import sys
import time
from zoneinfo import ZoneInfo

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "data", "listings_monthly.csv")
CACHE = sys.argv[1] if len(sys.argv) > 1 else os.path.join(tempfile.gettempdir(), "agent-research-cache", "listings")
SYMS = ["RIVN", "CPNG", "SNOW", "ABNB", "DASH", "LYFT", "SMH"]
AS_OF = "2026-12-18"
UA = "Mozilla/5.0 (compatible; research-script/1.0)"


def ok(path):
    try:
        with open(path) as fh:
            return bool(json.load(fh)["chart"]["result"][0].get("timestamp"))
    except Exception:
        return False


def main():
    os.makedirs(CACHE, exist_ok=True)
    last, rows = 0.0, []
    for s in SYMS:
        out = os.path.join(CACHE, s + ".json")
        for attempt in range(1, 5):
            if ok(out):
                break
            time.sleep(max(0.0, 9 - (time.time() - last)))
            url = (f"https://query1.finance.yahoo.com/v8/finance/chart/{s}?period1=1262304000&period2=1900000000"
                   "&interval=1d&events=div%2Csplits")
            p = subprocess.run(["curl", "-sS", "-m", "60", "-A", UA, "-o", out + ".tmp", "-w", "%{http_code}", url],
                               capture_output=True, text=True)
            last = time.time()
            if p.stdout.strip() == "200" and ok(out + ".tmp"):
                os.replace(out + ".tmp", out)
                print("ok", s, "try", attempt, flush=True)
            else:
                print("retry", s, p.stdout.strip(), flush=True)
                time.sleep(90)
        if not ok(out):
            print("FAILED", s, flush=True)
            continue
        with open(out) as fh:
            r = json.load(fh)["chart"]["result"][0]
        tz = ZoneInfo(r["meta"]["exchangeTimezoneName"])
        close = r["indicators"]["quote"][0]["close"]
        adj = r["indicators"]["adjclose"][0]["adjclose"]
        months = {}
        for t, c, a in zip(r["timestamp"], close, adj):
            day = dt.datetime.fromtimestamp(t, tz).date().isoformat()
            if c is None or a is None or day > AS_OF:
                continue
            months[day[:7]] = (c, a)
        for m in sorted(months):
            rows.append([s, m, f"{months[m][0]:.6g}", f"{months[m][1]:.8g}", r["meta"].get("currency", "")])
        print(s, min(months), max(months), round(months[max(months)][0], 2), flush=True)
    with open(OUT, "w", newline="") as fh:
        w = csv.writer(fh, lineterminator="\n")
        w.writerow(["symbol", "month", "close", "adjclose", "currency"])
        w.writerows(rows)
    print("rows", len(rows))


if __name__ == "__main__":
    main()
