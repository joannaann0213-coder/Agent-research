#!/usr/bin/env python3
"""Closing prices of 18 and 21 December 2026 for every stock the summary report names.

Source: Yahoo Finance chart service, range=1mo, interval=1d (unadjusted closes). One call at a time, at least
7 seconds apart; HTTP 429 waits 90 seconds and tries again. The cache lives outside the repository.

  python3 -I download_closes.py [cache_dir]   ->  ../data/closes_2026-12-21.csv
"""
import csv, datetime as dt, json, os, subprocess, sys, tempfile, time, urllib.parse

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = sys.argv[1] if len(sys.argv) > 1 else os.path.join(tempfile.gettempdir(), "agent-research-cache", "closes_dec21")
SYMS = ["^GSPC", "MSFT", "GOOGL", "AMZN", "TSM", "META", "NVDA", "CRM", "ADBE", "TCEHY", "0700.HK", "NTES", "BABA",
        "ANT", "SPCX", "AVGO", "MU", "ORCL", "CRWV", "PLTR", "AAPL", "GEV", "PDD", "JD", "BIDU", "NOW",
        "AMD", "TSLA", "INTC", "CSCO", "ANET", "DELL", "APP", "IBM", "VRT", "VST", "CEG"]
DAYS = ("2026-12-18", "2026-12-21")
UA = "Mozilla/5.0 (compatible; research-script/1.0)"


def load(path):
    try:
        res = json.load(open(path))["chart"]["result"][0]
        ts, cl = res["timestamp"], res["indicators"]["quote"][0]["close"]
        off = res["meta"].get("gmtoffset", 0)
        return {dt.datetime.fromtimestamp(t + off, dt.timezone.utc).strftime("%Y-%m-%d"): c for t, c in zip(ts, cl) if c is not None}, res["meta"].get("currency", "")
    except Exception:
        return None, ""


def main():
    os.makedirs(CACHE, exist_ok=True)
    last, rows = 0.0, []
    for s in SYMS:
        out = os.path.join(CACHE, s.replace("^", "IDX_") + ".json")
        if load(out)[0] is None:
            url = f"https://query1.finance.yahoo.com/v8/finance/chart/{urllib.parse.quote(s, safe='')}?range=1mo&interval=1d"
            for attempt in range(1, 4):
                wait = 7 - (time.time() - last)
                if wait > 0:
                    time.sleep(wait)
                p = subprocess.run(["curl", "-sS", "-m", "60", "-A", UA, "-o", out + ".tmp", "-w", "%{http_code}", url], capture_output=True, text=True)
                last = time.time()
                if p.stdout.strip() == "200" and load(out + ".tmp")[0] is not None:
                    os.replace(out + ".tmp", out)
                    break
                print("retry" if attempt < 3 else "FAILED", s, p.stdout.strip(), p.stderr.strip()[:100], flush=True)
                if p.stdout.strip() == "404":
                    break
                time.sleep(90 if attempt < 3 else 0)
        closes, cur = load(out)
        if closes is None:
            continue
        rows.append([s, cur] + [f"{closes[d]:.4f}" if d in closes else "" for d in DAYS] + [max(closes)])
        print(rows[-1], flush=True)
    with open(os.path.join(HERE, "..", "data", "closes_2026-12-21.csv"), "w", newline="") as fh:
        w = csv.writer(fh)
        w.writerow(["symbol", "currency", "close_2026-12-18", "close_2026-12-21", "last_day_in_file"])
        w.writerows(rows)


if __name__ == "__main__":
    main()
