#!/usr/bin/env python3
"""Turn the raw Yahoo files of the wider technology list into two small tables.

  python3 -I build_prices_broad.py RAW_DIR   -> ../data/prices_monthly_broad.csv, ../data/splits_broad.csv

One row per ticker and month: closing price adjusted for splits (close) and also for dividends
(adjclose).  A month's bar is stamped with its first trading day; the current month holds the
latest price.
"""
import csv, datetime as dt, glob, json, os, sys
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "data")
rows, sp = [], []
day = lambda t: dt.datetime.fromtimestamp(t, dt.timezone.utc)
for p in sorted(glob.glob(os.path.join(sys.argv[1], "*.json"))):
    s = os.path.basename(p)[:-5]; r = json.load(open(p))["chart"]["result"][0]
    months = {}
    for t, c, a in zip(r["timestamp"], r["indicators"]["quote"][0]["close"], r["indicators"]["adjclose"][0]["adjclose"]):
        if c is not None and a is not None:
            months[day(t + 5 * 86400).strftime("%Y-%m")] = (c, a)      # +5 days: some bars are stamped on the last day of the month before
    rows += [[s, m, f"{a:.6g}", f"{c:.6g}"] for m, (c, a) in sorted(months.items())]
    for e in ((r.get("events") or {}).get("splits") or {}).values():
        sp.append([s, day(e["date"]).date().isoformat(), f"{e['numerator']:g}", f"{e['denominator']:g}"])
with open(os.path.join(OUT, "prices_monthly_broad.csv"), "w", newline="") as fh:
    w = csv.writer(fh, lineterminator="\n"); w.writerow(["symbol", "month", "adjclose", "close"]); w.writerows(rows)
with open(os.path.join(OUT, "splits_broad.csv"), "w", newline="") as fh:
    w = csv.writer(fh, lineterminator="\n"); w.writerow(["symbol", "date", "numerator", "denominator"]); w.writerows(sorted(sp))
print(len({r[0] for r in rows}), "tickers", len(rows), "rows", len(sp), "splits")
