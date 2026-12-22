#!/usr/bin/env python3
"""Monthly price history (split- and dividend-adjusted) for the broad technology list.

  python3 -I fetch_prices_broad.py CACHE_DIR OUT_DIR TICKER [TICKER ...]

Source: Yahoo Finance chart API, one call at a time, at least 6.5 seconds apart (faster calls
are refused with HTTP 429).  Raw files stay in OUT_DIR, outside the repository.
"""
import json, os, subprocess, sys, time
cache, out, syms = sys.argv[1], sys.argv[2], sys.argv[3:]
os.makedirs(out, exist_ok=True)
def ok(p):
    try:
        return bool(json.load(open(p))["chart"]["result"][0].get("timestamp"))
    except Exception:
        return False
last = 0.0
for n, s in enumerate(syms):
    p = os.path.join(out, s + ".json")
    if ok(p):
        continue
    for attempt in range(3):
        time.sleep(max(0.0, 6.5 - (time.time() - last)))
        r = subprocess.run(["curl", "-sS", "-m", "60", "-A", "agent-research-script/1.0", "-o", p + ".part", "-w", "%{http_code}",
                            f"https://query1.finance.yahoo.com/v8/finance/chart/{s}?period1=1199145600&period2=1797984000&interval=1mo&events=div%2Csplits"],
                           capture_output=True, text=True)
        last = time.time()
        if r.stdout == "200" and ok(p + ".part"):
            os.replace(p + ".part", p); print("ok", n + 1, s, flush=True); break
        print("retry", s, r.stdout, flush=True)
        if r.stdout == "404":
            break
        time.sleep(60)
print("done", flush=True)
