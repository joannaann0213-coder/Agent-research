#!/usr/bin/env python3
"""Look up the industry code (SIC), current tickers and former names of every SEC filer
that had revenue of at least MINREV in any year 2009-2021 (from panel_large_filers.csv.gz).

  python3 -I fetch_sic.py CACHE_DIR [MINREV]

Source: https://data.sec.gov/submissions/CIK##########.json (at most about 7 a second).
Writes CACHE_DIR/sic.csv, outside the repository; build_panel.py keeps the few fields needed
in ../data/filer_codes.csv.
"""
import concurrent.futures as cf, csv, json, os, subprocess, sys, threading, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from common import panel
CACHE = sys.argv[1]
MINREV = float(sys.argv[2]) if len(sys.argv) > 2 else 1e9
P, name, _ = panel()
want = sorted({c for (c, y), m in P.items() if 2009 <= y <= 2021 and m.get("revenue", 0) >= MINREV})
out = os.path.join(CACHE, "sic.csv")
done = set()
if os.path.exists(out):
    done = {int(r["cik"]) for r in csv.DictReader(open(out))}
todo = [c for c in want if c not in done]
if len(sys.argv) > 3:          # optional: "reverse" lets a second copy start from the other end
    todo = todo[::-1][:int(sys.argv[3])]
lock, nxt = threading.Lock(), [0.0]
def one(c):
    with lock:
        now = time.time(); w = max(0, nxt[0] - now); nxt[0] = max(now, nxt[0]) + 0.14
    time.sleep(w)
    for a in range(3):
        r = subprocess.run(["curl", "-sS", "--compressed", "-m", "60", "-A", "agent-research-script/1.0",
                            f"https://data.sec.gov/submissions/CIK{c:010d}.json"], capture_output=True)
        try:
            d = json.loads(r.stdout)
            f = d["filings"]["recent"]["filingDate"]
            return [c, d["name"], d.get("sic", ""), d.get("sicDescription", ""), "|".join(d.get("tickers") or []),
                    "|".join(x or "" for x in (d.get("exchanges") or [])), f[0] if f else "",
                    "|".join(x["name"] for x in d.get("formerNames") or []), d.get("stateOfIncorporation", "")]
        except Exception:
            time.sleep(2 * (a + 1))
    return [c, name[c], "ERR", "", "", "", "", "", ""]
t0 = time.time()
new = not os.path.exists(out)
with open(out, "a", newline="") as fh, cf.ThreadPoolExecutor(6) as ex:
    w = csv.writer(fh)
    if new:
        w.writerow(["cik", "name", "sic", "sic_description", "tickers", "exchanges", "last_filing", "former_names", "state"])
    for i, row in enumerate(ex.map(one, todo)):
        w.writerow(row)
        if i % 200 == 0:
            fh.flush()
print(f"{len(want)} filers wanted, {len(todo)} fetched, {time.time()-t0:.0f}s")
