#!/usr/bin/env python3
"""Download SEC XBRL "frames" (one fact per filer per year, every filer, including
companies that later disappeared) and keep them as one compact CSV per metric.

  python3 -I fetch_frames.py [CACHE_DIR]

Source: https://data.sec.gov/api/xbrl/frames/...  Generic client name, no contact
details, at most about 5 requests a second (the SEC asks for fewer than 10).
Nothing is written into the repository.
"""
import concurrent.futures as cf
import csv
import json
import os
import subprocess
import sys
import tempfile
import threading
import time

CACHE = sys.argv[1] if len(sys.argv) > 1 else os.path.join(
    tempfile.gettempdir(), "agent-research-cache", "frames")
YEARS = range(2008, 2026)
DUR = {
    "revenue": ["Revenues", "RevenueFromContractWithCustomerExcludingAssessedTax",
                "RevenueFromContractWithCustomerIncludingAssessedTax", "SalesRevenueNet",
                "SalesRevenueGoodsNet", "SalesRevenueServicesNet"],
    "operating_income": ["OperatingIncomeLoss"],
    "net_income": ["NetIncomeLoss", "ProfitLoss"],
    "ocf": ["NetCashProvidedByUsedInOperatingActivities",
            "NetCashProvidedByUsedInOperatingActivitiesContinuingOperations"],
    "capex": ["PaymentsToAcquirePropertyPlantAndEquipment", "PaymentsToAcquireProductiveAssets"],
    "buybacks": ["PaymentsForRepurchaseOfCommonStock"],
    "issuance": ["ProceedsFromIssuanceOfCommonStock"],
    "dividends": ["PaymentsOfDividendsCommonStock", "PaymentsOfDividends"],
    "da": ["DepreciationDepletionAndAmortization", "DepreciationAndAmortization",
           "DepreciationAmortizationAndAccretionNet", "Depreciation"],
}
SHARES = {"diluted_shares": ["WeightedAverageNumberOfDilutedSharesOutstanding"]}
INST = {"assets": ["Assets"]}
_lock, _next = threading.Lock(), [0.0]


def throttle(gap=0.2):
    with _lock:
        now = time.time()
        wait = max(0.0, _next[0] - now)
        _next[0] = max(now, _next[0]) + gap
    time.sleep(wait)


def get(tag, unit, period):
    path = os.path.join(CACHE, f"{tag}__{unit}__{period}.json")
    if os.path.exists(path) and os.path.getsize(path) > 200:
        return path, "cached"
    url = f"https://data.sec.gov/api/xbrl/frames/us-gaap/{tag}/{unit}/{period}.json"
    for attempt in range(3):
        throttle()
        r = subprocess.run(["curl", "-sS", "--compressed", "-m", "90", "-A", "agent-research-script/1.0",
                            "-o", path + ".part", "-w", "%{http_code}", url], capture_output=True, text=True)
        code = r.stdout.strip()
        if code == "200":
            os.replace(path + ".part", path)
            return path, "200"
        if code == "404":
            break
        time.sleep(3 * (attempt + 1))
    if os.path.exists(path + ".part"):
        os.remove(path + ".part")
    return None, code


def main():
    os.makedirs(CACHE, exist_ok=True)
    jobs = []
    for group, unit in ((DUR, "USD"), (SHARES, "shares")):
        for metric, tags in group.items():
            for tag in tags:
                for y in YEARS:
                    jobs.append((metric, tag, unit, f"CY{y}", y))
    for metric, tags in INST.items():
        for tag in tags:
            for y in YEARS:
                jobs.append((metric, tag, "USD", f"CY{y}Q4I", y))
    t0 = time.time()
    with cf.ThreadPoolExecutor(5) as ex:
        res = list(ex.map(lambda j: get(j[1], j[2], j[3]), jobs))
    bad = [(j[1], j[3], s) for j, (p, s) in zip(jobs, res) if not p]
    out = os.path.join(CACHE, "frames_compact.csv")
    n = 0
    with open(out, "w", newline="") as fh:
        w = csv.writer(fh)
        w.writerow(["cik", "entity", "loc", "metric", "tag", "year", "start", "end", "value", "accn"])
        for j, (p, s) in zip(jobs, res):
            if not p:
                continue
            for d in json.load(open(p))["data"]:
                w.writerow([d["cik"], d["entityName"], d.get("loc", ""), j[0], j[1], j[4],
                            d.get("start", ""), d["end"], d["val"], d["accn"]])
                n += 1
    print(f"{len(jobs)} frames, {len(bad)} not available, {n} facts, {time.time()-t0:.0f}s -> {out}")
    for b in bad:
        print("  missing", *b)


if __name__ == "__main__":
    main()
