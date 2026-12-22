#!/usr/bin/env python3
"""Turn the downloaded frames into one small table of large US filers, 2008-2025.

  python3 -I build_panel.py CACHE_DIR      -> ../data/panel_large_filers.csv.gz, ../data/filer_codes.csv

Keeps every filer with revenue or operating income of at least $1bn in any year, including
companies that have since disappeared.  When a filer uses several tags for one item, the first
tag in the list wins (for revenue: the largest value).  Filers that carried on under a new
number are joined.  Values are US$; "end" is the last day of the fiscal year.
"""
import collections, csv, gzip, os, sys
CACHE = sys.argv[1]
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "data")
M = ["revenue", "operating_income", "net_income", "ocf", "capex", "buybacks", "issuance", "dividends", "da", "diluted_shares"]
ORDER = {"net_income": ["NetIncomeLoss", "ProfitLoss"],
         "ocf": ["NetCashProvidedByUsedInOperatingActivities", "NetCashProvidedByUsedInOperatingActivitiesContinuingOperations"],
         "capex": ["PaymentsToAcquirePropertyPlantAndEquipment", "PaymentsToAcquireProductiveAssets"],
         "dividends": ["PaymentsOfDividendsCommonStock", "PaymentsOfDividends"],
         "da": ["DepreciationDepletionAndAmortization", "DepreciationAndAmortization", "DepreciationAmortizationAndAccretionNet", "Depreciation"]}
# the same business under an older filer number -> today's number
JOIN = {1288776: 1652044,                       # Google -> Alphabet
        1441634: 1730168, 1649338: 1730168,     # Avago, Broadcom Ltd -> Broadcom Inc
        1058057: 1835632}                       # Marvell (Bermuda) -> Marvell (Delaware)
raw, name, loc = collections.defaultdict(dict), {}, {}
for r in csv.DictReader(open(os.path.join(CACHE, "frames_compact.csv"))):
    if r["metric"] in M:
        raw[(int(r["cik"]), int(r["year"]), r["metric"])][r["tag"]] = (float(r["value"]), r["end"], r["accn"])
        name[int(r["cik"])] = r["entity"]; loc[int(r["cik"])] = r["loc"]
P = collections.defaultdict(dict)
for (c, y, m), d in raw.items():
    P[(c, y)][m] = max(d.values(), key=lambda t: t[0]) if m == "revenue" else next((d[t] for t in ORDER.get(m, list(d)) if t in d), None)
for (c, y) in list(P):
    if c in JOIN:
        for m, v in P.pop((c, y)).items():
            P[(JOIN[c], y)].setdefault(m, v)
big = {c for (c, y), d in P.items() if (d.get("revenue") or (0,))[0] >= 1e9 or (d.get("operating_income") or (0,))[0] >= 1e9}
rows = 0
with gzip.GzipFile(os.path.join(OUT, "panel_large_filers.csv.gz"), "wb", mtime=0) as gz:
    out = ["cik,entity,loc,year,end,shares_filed_year," + ",".join(M) + "\n"]
    for (c, y) in sorted(P):
        if c not in big:
            continue
        d = P[(c, y)]; ref = d.get("revenue") or d.get("operating_income") or next(v for v in d.values() if v)
        sh = d.get("diluted_shares")
        vals = [f"{d[m][0]:.0f}" if d.get(m) else "" for m in M]
        out.append(f"{c},\"{name.get(c, '').replace(chr(34), '')}\",{loc.get(c, '')},{y},{ref[1]},{2000 + int(sh[2].split('-')[1]) if sh else ''}," + ",".join(vals) + "\n")
        rows += 1
    gz.write("".join(out).encode())
print(len(big), "filers", rows, "company-years")
sic = os.path.join(CACHE, "sic_all.csv")
if os.path.exists(sic):
    with open(os.path.join(OUT, "filer_codes.csv"), "w", newline="") as fh:
        w = csv.writer(fh, lineterminator="\n"); w.writerow(["cik", "name", "sic", "sic_description", "tickers", "last_filing"])
        for r in csv.DictReader(open(sic)):
            w.writerow([r["cik"], r["name"], r["sic"], r["sic_description"], r["tickers"], r["last_filing"]])
