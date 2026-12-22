#!/usr/bin/env python3
"""Daily closing prices of the five shares the report waits for, reduced to one row per month.

Source: Yahoo Finance chart service, whole history, interval=1d.  The field used is `close`, which is adjusted for
splits but not for dividends: a price level that a buyer waits for is reached by the traded price, whatever was
paid out.  One call at a time, at least 7 seconds apart; HTTP 429 waits 90 seconds and tries again.  The raw
answers are cached outside the repository; the file written here keeps, for each share and month, the last, the
lowest and the highest daily close, with their days.

The daily closes of 2026 are also kept as they are.

  python3 -I download_daily_lows.py [cache_dir]   ->  ../data/monthly_low_closes.csv, ../data/daily_closes_2026_five.csv
"""
import csv, datetime as dt, json, os, subprocess, sys, tempfile, time

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = sys.argv[1] if len(sys.argv) > 1 else os.path.join(tempfile.gettempdir(), "agent-research-cache", "daily_history")
SYMS = ["MSFT", "TSM", "NVDA", "META", "AVGO"]
LAST_DAY = "2026-12-21"
UA = "Mozilla/5.0 (compatible; research-script/1.0)"
END = int(dt.datetime(2026, 12, 23, tzinfo=dt.timezone.utc).timestamp())


def load(path):
    try:
        res = json.load(open(path))["chart"]["result"][0]
        ts, cl = res["timestamp"], res["indicators"]["quote"][0]["close"]
        off = res["meta"].get("gmtoffset", 0)
        days = [(dt.datetime.fromtimestamp(t + off, dt.timezone.utc).strftime("%Y-%m-%d"), c) for t, c in zip(ts, cl) if c is not None]
        return [(d, c) for d, c in days if d <= LAST_DAY]
    except Exception:
        return None


def main():
    os.makedirs(CACHE, exist_ok=True)
    last, rows, daily = 0.0, [], []
    for s in SYMS:
        out = os.path.join(CACHE, s + ".json")
        if load(out) is None:
            url = f"https://query1.finance.yahoo.com/v8/finance/chart/{s}?period1=0&period2={END}&interval=1d"
            for attempt in range(1, 4):
                wait = 7 - (time.time() - last)
                if wait > 0:
                    time.sleep(wait)
                p = subprocess.run(["curl", "-sS", "-m", "120", "-A", UA, "-o", out + ".tmp", "-w", "%{http_code}", url], capture_output=True, text=True)
                last = time.time()
                if p.stdout.strip() == "200" and load(out + ".tmp") is not None:
                    os.replace(out + ".tmp", out)
                    break
                print("retry" if attempt < 3 else "FAILED", s, p.stdout.strip(), p.stderr.strip()[:100], flush=True)
                if p.stdout.strip() == "404":
                    break
                time.sleep(90 if attempt < 3 else 0)
        days = load(out)
        if days is None:
            continue
        by = {}
        for d, c in days:
            by.setdefault(d[:7], []).append((d, c))
        for m in sorted(by):
            v = by[m]
            lo, hi = min(v, key=lambda x: x[1]), max(v, key=lambda x: x[1])
            rows.append([s, m, v[-1][0], f"{v[-1][1]:.4f}", lo[0], f"{lo[1]:.4f}", hi[0], f"{hi[1]:.4f}", len(v)])
        daily += [[d, s, f"{c:.4f}"] for d, c in days if d >= "2026-01-01"]
        print(s, days[0][0], "to", days[-1][0], len(days), "days", flush=True)
    with open(os.path.join(HERE, "..", "data", "monthly_low_closes.csv"), "w", newline="") as fh:
        w = csv.writer(fh)
        w.writerow(["symbol", "month", "last_day", "last_close", "lowest_day", "lowest_close", "highest_day", "highest_close", "trading_days"])
        w.writerows(rows)
    with open(os.path.join(HERE, "..", "data", "daily_closes_2026_five.csv"), "w", newline="") as fh:
        w = csv.writer(fh)
        w.writerow(["date", "symbol", "close"])
        w.writerows(daily)


if __name__ == "__main__":
    main()
