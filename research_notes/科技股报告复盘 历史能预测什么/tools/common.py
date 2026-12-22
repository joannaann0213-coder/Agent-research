"""Shared loading and small statistics helpers for the review's tests (no downloads here)."""
import collections, csv, gzip, os, statistics as st
HERE = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.join(HERE, "..", "data")
OLD1 = os.path.join(HERE, "..", "..", "Tech waves and AI agent profits", "data")
OLD2 = os.path.join(HERE, "..", "..", "中美科技浪潮的新公司与老公司", "data")
METRICS = ["revenue", "operating_income", "net_income", "ocf", "capex", "buybacks", "issuance", "dividends", "da", "diluted_shares"]
# computers, chips, telecom equipment, electronics, chip equipment, instruments, software, internet, online retail, video rental (Netflix)
TECH_SIC = {"3570", "3571", "3572", "3575", "3576", "3577", "3578", "3579", "3661", "3663", "3669", "3670", "3672", "3674", "3677",
            "3678", "3679", "3559", "3825", "3827", "7370", "7371", "7372", "7373", "7374", "5961", "7841"}


# Data points the SEC frames service returned wrongly, replaced with the value in the company's own filing.
# Salesforce, year to 2013-01-31: the frame held 6,667,216,000 (the figure for the year to 2016-01-31); the 10-K filed 2013-03-08 says 3,050,195,000
# (checked on 2026-12-22 in data.sec.gov/api/xbrl/companyconcept/CIK0001108524/us-gaap/Revenues.json).
KNOWN_BAD = {(1108524, 2012): {"revenue": 3050195000.0}}


def m2i(m):
    return int(m[:4]) * 12 + int(m[5:7]) - 1


def i2m(i):
    return f"{i // 12:04d}-{i % 12 + 1:02d}"


def panel():
    """{(cik, year): {metric: value, 'end': fiscal year-end, 'shyear': year the share count was filed}}, {cik: name}, {cik: location}"""
    P, name, loc = {}, {}, {}
    for r in csv.DictReader(gzip.open(os.path.join(DATA, "panel_large_filers.csv.gz"), "rt")):
        c, y = int(r["cik"]), int(r["year"])
        d = {m: float(r[m]) for m in METRICS if r[m]}
        d["end"], d["shyear"] = r["end"], r["shares_filed_year"]
        P[(c, y)] = d; name[c] = r["entity"]; loc[c] = r["loc"]
    for k, fix in KNOWN_BAD.items():
        if k in P: P[k].update(fix)
    return P, name, loc


def prices(broad=False):
    """Month-end prices: adjusted for dividends and splits (PX), for splits only (CL); S&P 500 with dividends; splits."""
    PX, CL = collections.defaultdict(dict), collections.defaultdict(dict)
    files = [os.path.join(OLD1, "prices_monthly.csv"), os.path.join(OLD2, "prices_monthly.csv"), os.path.join(OLD2, "listings_monthly.csv")]
    if broad:
        files.append(os.path.join(DATA, "prices_monthly_broad.csv"))
    for p in files:
        for r in csv.DictReader(open(p)):
            if r["adjclose"]:
                PX[r["symbol"]].setdefault(m2i(r["month"]), float(r["adjclose"]))
                CL[r["symbol"]].setdefault(m2i(r["month"]), float(r["close"]))
    SPX = {m2i(r["month"]): float(r["level"]) for r in csv.DictReader(open(os.path.join(OLD1, "spxtr_spliced_monthly.csv")))}
    SPL = collections.defaultdict(list)
    sp = [os.path.join(OLD1, "splits.csv"), os.path.join(OLD2, "splits.csv")] + ([os.path.join(DATA, "splits_broad.csv")] if broad else [])
    for p in sp:
        for r in csv.DictReader(open(p)):
            k = (r["date"], float(r["numerator"]) / float(r["denominator"]))
            if k not in SPL[r["symbol"]]:
                SPL[r["symbol"]].append(k)
    return PX, CL, SPX, SPL


def yearend_caps(CL):
    """Vendor year-end market values; Alphabet before 2014 is computed from the share count, as in the first study."""
    MC = collections.defaultdict(dict)
    for r in csv.DictReader(open(os.path.join(OLD1, "marketcap_yearend.csv"))):
        if r["marketcap_usd"]:
            MC[int(r["year"])][r["symbol"]] = float(r["marketcap_usd"])
    for y in range(2004, 2014):
        MC[y].setdefault("GOOGL", CL["GOOGL"][m2i(f"{y}-12")] * 664_610_000 * 20)
    return MC


def growth(series, i, n):
    a, b = series.get(i), series.get(i + n)
    return b / a if a and b else None


def worst_fall(series, i, n):
    peak, dd = 0.0, 0.0
    for k in range(i, i + n + 1):
        v = series.get(k)
        if v is None:
            return None
        peak = max(peak, v); dd = min(dd, v / peak - 1)
    return dd


def cagr(a, b, n):
    return (b / a) ** (1 / n) - 1 if b > 0 else -1.0


def rank(x):
    s = sorted(range(len(x)), key=lambda i: x[i]); r = [0.0] * len(x); i = 0
    while i < len(s):
        j = i
        while j + 1 < len(s) and x[s[j + 1]] == x[s[i]]:
            j += 1
        for k in range(i, j + 1):
            r[s[k]] = (i + j) / 2
        i = j + 1
    return r


def spearman(a, b):
    a, b = rank(a), rank(b); ma, mb = st.mean(a), st.mean(b)
    return sum((x - ma) * (y - mb) for x, y in zip(a, b)) / (sum((x - ma) ** 2 for x in a) * sum((y - mb) ** 2 for y in b)) ** 0.5


def share(x, f):
    x = list(x)
    return sum(1 for v in x if f(v)) / len(x)
