#!/usr/bin/env python3
"""Download SEC EDGAR submissions + XBRL companyfacts JSON for every company in
xbrl_companies.COMPANIES into the scratch cache (never into the repo).

  python3 fetch_xbrl.py            # fetch what is missing
  python3 fetch_xbrl.py --refresh  # re-download everything

Source host: data.sec.gov only. One call per file, pause >= 0.8 s between calls
(via the polite fetch.sh helper). Prints one short line per company:
symbol, CIK, registrant name, tickers, fiscal-year-end, file sizes.
"""
import json
import os
import subprocess
import sys

from xbrl_companies import CACHE, HERE, all_ciks, cik10

FETCH = os.path.join(HERE, "fetch.sh")
PAUSE = "0.8"


def ok_json(path, min_bytes=500):
    if not os.path.exists(path) or os.path.getsize(path) < min_bytes:
        return False
    try:
        with open(path) as fh:
            json.load(fh)
        return True
    except Exception:
        return False


def fetch(url, out):
    r = subprocess.run([FETCH, url, out, PAUSE], capture_output=True, text=True)
    line = (r.stdout or "").strip()
    code = line.split(" ")[0] if line else "???"
    return code, line


def main():
    refresh = "--refresh" in sys.argv
    os.makedirs(os.path.join(CACHE, "sub"), exist_ok=True)
    os.makedirs(os.path.join(CACHE, "facts"), exist_ok=True)
    for sym, cik in all_ciks():
        c10 = cik10(cik)
        sub = os.path.join(CACHE, "sub", f"CIK{c10}.json")
        facts = os.path.join(CACHE, "facts", f"CIK{c10}.json")
        status = []
        for url, path in (
            (f"https://data.sec.gov/submissions/CIK{c10}.json", sub),
            (f"https://data.sec.gov/api/xbrl/companyfacts/CIK{c10}.json", facts),
        ):
            if refresh or not ok_json(path):
                code, line = fetch(url, path)
                if code != "200" or not ok_json(path):
                    status.append(f"FAIL({code})")
                    if os.path.exists(path) and code != "200":
                        os.replace(path, path + ".bad")
                    continue
                status.append("fetched")
            else:
                status.append("cached")
        name = tick = fye = "?"
        if ok_json(sub):
            with open(sub) as fh:
                d = json.load(fh)
            name, tick, fye = d.get("name"), ",".join(d.get("tickers") or []), d.get("fiscalYearEnd")
        fsz = os.path.getsize(facts) / 1e6 if os.path.exists(facts) else 0
        print(f"{sym:6s} CIK {cik:<8d} {name!s:45.45s} tickers={tick or '-':18s} FYE={fye} "
              f"facts={fsz:5.1f}MB  {'/'.join(status)}")


if __name__ == "__main__":
    main()
