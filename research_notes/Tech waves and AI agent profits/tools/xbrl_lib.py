#!/usr/bin/env python3
"""Fact-selection helpers for SEC XBRL `companyfacts` JSON.

Rules implemented here (see data_fundamentals.md, section 1):
  * A fact is placed in time ONLY by its `start`/`end` dates, never by `fy`/`fp`
    (those two fields describe the filing that carried the fact, not the fact).
  * annual = 350..380 days, quarter = 80..100 days, half-year YTD = 170..195 days,
    nine-month YTD = 255..290 days.
  * Duplicates of the same (start, end): the most recently `filed` fact wins;
    its accn/form/filed are kept. The earliest-filed fact is kept too (for the
    restatement log and for verification).
  * Year-to-date values are differenced inside the fiscal year to get single
    quarters; fiscal Q4 = full year - nine-month YTD.
"""
import json
import os
from collections import Counter, defaultdict
from datetime import date, timedelta

from xbrl_companies import CACHE, cik10

ANNUAL_FORMS = {"10-K", "10-K/A", "10-KT", "10-KT/A", "10-K405", "20-F", "20-F/A", "40-F", "40-F/A"}

# Proxy statements (DEF 14A, PRE 14A, DEF 14C, PRE 14C ...) carry "pay versus performance"
# XBRL in which us-gaap:NetIncomeLoss is often tagged in millions without scaling
# (e.g. Arista FY2025 = 3511 instead of 3,511,400,000). They are filed after the 10-K, so a
# naive "latest filed wins" rule would pick them up. Facts from these forms are ignored.
EXCLUDED_FORM_PREFIXES = ("DEF", "PRE")


def form_ok(form):
    return not (form or "").startswith(EXCLUDED_FORM_PREFIXES)


def d(s):
    return date.fromisoformat(s)


def ndays(start, end):
    return (d(end) - d(start)).days + 1


def kind(start, end):
    n = ndays(start, end)
    if 80 <= n <= 100:
        return "Q"
    if 170 <= n <= 195:
        return "H"
    if 255 <= n <= 290:
        return "N"
    if 350 <= n <= 380:
        return "Y"
    return None


def load_company(ciks):
    """Load and merge companyfacts for one or more CIKs (Alphabet + Google Inc.).
    Returns {taxonomy: {tag: {unit: [fact, ...]}}}; every fact gets a `cik` key."""
    merged = defaultdict(lambda: defaultdict(lambda: defaultdict(list)))
    names = []
    for cik in ciks:
        with open(os.path.join(CACHE, "facts", f"CIK{cik10(cik)}.json")) as fh:
            j = json.load(fh)
        names.append(j.get("entityName"))
        for tax, tags in j["facts"].items():
            for tag, body in tags.items():
                for unit, arr in body.get("units", {}).items():
                    for f in arr:
                        if not form_ok(f.get("form")):
                            continue
                        f = dict(f)
                        f["cik"] = cik
                        merged[tax][tag][unit].append(f)
    return merged, names


class Facts:
    """Access layer for one company's merged facts."""

    def __init__(self, ciks, currency="USD", taxonomies=("us-gaap", "ifrs-full")):
        self.raw, self.names = load_company(ciks)
        self.currency = currency
        self.taxonomies = taxonomies
        self._cache = {}

    # -- raw access ---------------------------------------------------------
    def has(self, tag):
        return any(tag in self.raw.get(t, {}) for t in self.taxonomies + ("dei",))

    def tags(self, tax=None):
        out = []
        for t in ([tax] if tax else list(self.raw.keys())):
            out.extend(self.raw.get(t, {}).keys())
        return out

    def units(self, tag):
        u = set()
        for t in list(self.taxonomies) + ["dei"]:
            u |= set(self.raw.get(t, {}).get(tag, {}).keys())
        return u

    def series(self, tag, unit=None):
        """All facts of a tag in the wanted unit (default: company currency)."""
        unit = unit or self.currency
        key = (tag, unit)
        if key not in self._cache:
            out = []
            for t in list(self.taxonomies) + ["dei"]:
                out.extend(self.raw.get(t, {}).get(tag, {}).get(unit, []))
            self._cache[key] = out
        return self._cache[key]

    def versions(self, tag, unit=None):
        """{(start, end): [facts sorted by filing date]} - every filed version of a duration fact."""
        key = ("ver", tag, unit)
        if key not in self._cache:
            g = defaultdict(list)
            for f in self.series(tag, unit):
                if "start" in f and f.get("val") is not None:
                    g[(f["start"], f["end"])].append(f)
            self._cache[key] = {k: sorted(v, key=_filed_key) for k, v in g.items()}
        return self._cache[key]

    def durations(self, tag, unit=None):
        """{(start, end): (latest_fact, earliest_fact)} for duration facts."""
        key = ("dur", tag, unit)
        if key not in self._cache:
            self._cache[key] = {k: (v[-1], v[0]) for k, v in self.versions(tag, unit).items()}
        return self._cache[key]

    def instants(self, tag, unit=None):
        """{end: (latest_fact, earliest_fact)} for instant facts."""
        key = ("ins", tag, unit)
        if key not in self._cache:
            g = defaultdict(list)
            for f in self.series(tag, unit):
                if "start" not in f and f.get("val") is not None:
                    g[f["end"]].append(f)
            self._cache[key] = {k: (max(v, key=_filed_key), min(v, key=_filed_key)) for k, v in g.items()}
        return self._cache[key]

    # -- period lookups -----------------------------------------------------
    def annual(self, tag, fy_end, unit=None, tol=0):
        """Latest-filed annual-duration fact ending on fy_end (exact end date)."""
        best = None
        for (s, e), (lat, ear) in self.durations(tag, unit).items():
            if kind(s, e) == "Y" and abs((d(e) - d(fy_end)).days) <= tol:
                if best is None or _filed_key(lat) > _filed_key(best[0]):
                    best = (lat, ear)
        return best

    def span_key(self, tag, start, end, unit=None, tol=4):
        """Key (start, end) of the duration fact for start..end: exact match first, else the
        closest one with start and end both within +-tol days."""
        dur = self.durations(tag, unit)
        if (start, end) in dur:
            return (start, end)
        best = None
        for (s, e) in dur:
            if abs((d(s) - d(start)).days) <= tol and abs((d(e) - d(end)).days) <= tol:
                score = abs((d(s) - d(start)).days) + abs((d(e) - d(end)).days)
                if best is None or score < best[0]:
                    best = (score, (s, e))
        return best[1] if best else None

    def span(self, tag, start, end, unit=None, tol=4):
        """(latest_fact, earliest_fact) for start..end, or None."""
        k = self.span_key(tag, start, end, unit, tol)
        return self.durations(tag, unit)[k] if k else None

    def span_versions(self, tag, start, end, unit=None, tol=4):
        """Every filed version (oldest first) of the duration fact for start..end, or []."""
        k = self.span_key(tag, start, end, unit, tol)
        return self.versions(tag, unit)[k] if k else []

    def instant(self, tag, end, unit=None, tol=0):
        ins = self.instants(tag, unit)
        if end in ins:
            return ins[end]
        if tol:
            best = None
            for e, pair in ins.items():
                dd = abs((d(e) - d(end)).days)
                if dd <= tol and (best is None or dd < best[0]):
                    best = (dd, pair)
            return best[1] if best else None
        return None


def _filed_key(f):
    return (f.get("filed", ""), f.get("accn", ""))


# ---------------------------------------------------------------------------
# Fiscal calendar
# ---------------------------------------------------------------------------
ANCHOR_TAGS = [
    "Revenues", "RevenueFromContractWithCustomerExcludingAssessedTax", "SalesRevenueNet",
    "RevenueFromContractWithCustomerIncludingAssessedTax", "SalesRevenueGoodsNet",
    "NetIncomeLoss", "ProfitLoss", "NetCashProvidedByUsedInOperatingActivities",
    "NetCashProvidedByUsedInOperatingActivitiesContinuingOperations", "OperatingIncomeLoss",
    "IncomeTaxExpenseBenefit", "ShareBasedCompensation",
    # IFRS
    "Revenue", "ProfitLossAttributableToOwnersOfParent", "CashFlowsFromUsedInOperatingActivities",
    "ProfitLossFromOperatingActivities",
]


def fiscal_years(F):
    """List of (fy_start, fy_end) from annual-duration facts carried by annual forms."""
    votes = defaultdict(Counter)
    for tag in ANCHOR_TAGS:
        for (s, e), (lat, ear) in F.durations(tag).items():
            if kind(s, e) != "Y":
                continue
            forms = {lat.get("form"), ear.get("form")}
            if forms & ANNUAL_FORMS:
                votes[e][s] += 1
    years = []
    for e in sorted(votes):
        s = votes[e].most_common(1)[0][0]
        years.append((s, e, sum(votes[e].values())))
    # drop annual-duration spans that overlap a better-supported neighbour
    # (e.g. a stray 12-month span that is not a fiscal year)
    years.sort(key=lambda x: x[1])
    keep = []
    for y in years:
        if keep and (d(y[1]) - d(keep[-1][1])).days < 300:
            if y[2] > keep[-1][2]:
                keep[-1] = y
            continue
        keep.append(y)
    return [(s, e) for s, e, _ in keep]


def quarter_ends(F, fy_start, tags=ANCHOR_TAGS):
    """End dates of fiscal Q1, H1, 9M for the fiscal year starting at fy_start,
    voted from year-to-date facts whose start is within +-4 days of fy_start."""
    votes = {"Q": Counter(), "H": Counter(), "N": Counter()}
    for tag in tags:
        for (s, e), _ in F.durations(tag).items():
            if abs((d(s) - d(fy_start)).days) <= 4:
                k = kind(s, e)
                if k in votes:
                    votes[k][e] += 1
    return {k: (v.most_common(1)[0][0] if v else None) for k, v in votes.items()}


def next_day(s):
    return (d(s) + timedelta(days=1)).isoformat()


def fiscal_calendar(F, annual_only=False):
    """Returns list of dicts, one per fiscal year (complete years first, then the year
    in progress if any quarter has been reported):
      {fy_start, fy_end (None if in progress), label, q_end: [q1, q2, q3, q4]}"""
    fys = fiscal_years(F)
    cal = []
    for s, e in fys:
        q = quarter_ends(F, s) if not annual_only else {"Q": None, "H": None, "N": None}
        cal.append(dict(fy_start=s, fy_end=e, label=d(e).year, q_end=[q["Q"], q["H"], q["N"], e]))
    if fys and not annual_only:
        s = next_day(fys[-1][1])
        q = quarter_ends(F, s)
        if q["Q"]:
            cal.append(dict(fy_start=s, fy_end=None, label=d(fys[-1][1]).year + 1,
                            q_end=[q["Q"], q["H"], q["N"], None]))
    return cal
