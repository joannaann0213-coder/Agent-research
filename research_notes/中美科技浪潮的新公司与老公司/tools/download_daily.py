#!/usr/bin/env python3
"""Daily bars (about two years) for Meta, the US-listed Chinese companies, some Hong Kong names and China funds.

Source: Yahoo Finance chart API, range=2y, interval=1d. One call at a time, at least 9 seconds apart; HTTP 429
waits 90 s and retries. Cached files are never downloaded again. The cache lives outside the repository:
  python3 -I download_daily.py [cache_dir]
`build_market_path_added.py` turns the cache into data/daily_closes_added.csv and data/market_path_added.md.
"""
import json
import os
import tempfile
import subprocess
import sys
import time
import urllib.parse

CACHE = sys.argv[1] if len(sys.argv) > 1 else os.path.join(tempfile.gettempdir(), "agent-research-cache", "daily_cn")
SYMS = ["META", "BABA", "TCEHY", "0700.HK", "PDD", "NTES", "BIDU", "JD", "KWEB", "^HSTECH", "3033.HK", "GOOGL", "MSFT",
        "AMZN", "TSM", "TCOM", "BILI", "9988.HK", "3690.HK", "1810.HK", "1024.HK", "0992.HK", "688256.SS", "2513.HK",
        "0100.HK", "SNAP", "PINS", "RDDT", "MU", "AVGO", "PLTR", "ORCL", "AAPL", "CRM", "ADBE", "0981.HK", "0763.HK"]
UA = "Mozilla/5.0 (compatible; research-script/1.0)"


def ok(path):
    try:
        with open(path) as fh:
            res = json.load(fh)["chart"]["result"][0]
        return bool(res.get("timestamp"))
    except Exception:
        return False


def main():
    os.makedirs(CACHE, exist_ok=True)
    last = 0.0
    for s in SYMS:
        out = os.path.join(CACHE, s.replace("^", "IDX_") + ".json")
        if ok(out):
            print("cached", s, flush=True)
            continue
        url = f"https://query1.finance.yahoo.com/v8/finance/chart/{urllib.parse.quote(s, safe='')}?range=2y&interval=1d"
        for attempt in range(1, 5):
            wait = 9 - (time.time() - last)
            if wait > 0:
                time.sleep(wait)
            p = subprocess.run(["curl", "-sS", "-m", "60", "-A", UA, "-o", out + ".tmp", "-w", "%{http_code}", url],
                               capture_output=True, text=True)
            last = time.time()
            if p.stdout.strip() == "200" and ok(out + ".tmp"):
                os.replace(out + ".tmp", out)
                print("ok", s, "try", attempt, flush=True)
                break
            print("retry" if attempt < 4 else "FAILED", s, p.stdout.strip(), p.stderr.strip()[:100], flush=True)
            if p.stdout.strip() == "404":
                break
            time.sleep(90 if attempt < 4 else 0)


if __name__ == "__main__":
    main()
