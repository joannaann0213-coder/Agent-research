#!/usr/bin/env python3
"""Build the company-fundamentals dataset from cached SEC XBRL `companyfacts` files.

  python3 fetch_xbrl.py           # 1. download (data.sec.gov only) into the scratch cache
  python3 build_fundamentals.py   # 2. this script -> data/fundamentals_annual.csv, data/fundamentals_quarterly.csv,
                                  #    data/fundamentals_restatements.csv, data/fundamentals_tagmap.csv, data/fundamentals_qa.json
  python3 make_tables.py          # 3. markdown tables + summary note
  python3 verify_fundamentals.py  # 4. independent checks

All selection rules are in xbrl_lib.py (facts are placed in time by start/end only; the most
recently filed fact wins; year-to-date values are differenced inside the fiscal year).
Values are in native currency units (USD; EUR for Nokia and ASML; TWD for TSMC), never converted.

`derived` column: 0 = value as tagged in a filing; 1 = single quarter obtained by differencing
year-to-date / full-year facts; 2 = computed from other rows by a formula given in `tag`.
"""
import csv
import json
import os
import sys
from collections import defaultdict

from xbrl_companies import AI_CHAIN, COMPANIES, DATA, HISTORY
from xbrl_lib import ANNUAL_FORMS, Facts, d, fiscal_calendar, kind, next_day

# ---------------------------------------------------------------------------
# Tag configuration
# ---------------------------------------------------------------------------
# Revenue: tags that all mean "total revenue". For a fiscal YEAR the most recently filed fact among
# these wins (ties: listed order) so that a recast year is recast in every metric of the row.
# For single quarters the listed order is used (same-tag differencing first).
REV_POOL = ["RevenueFromContractWithCustomerExcludingAssessedTax", "Revenues", "SalesRevenueNet",
            "RevenueFromContractWithCustomerIncludingAssessedTax",
            "Revenue", "RevenueFromContractsWithCustomers"]          # last two: ifrs-full
REV_LAST_RESORT = ["SalesRevenueGoodsNet"]
# Companies whose contract-revenue tag is only PART of total revenue (hedging, leasing, other
# revenue sits outside it): the income-statement total `Revenues` goes first.
REV_ORDER = {
    "VST": ["Revenues", "RevenueFromContractWithCustomerExcludingAssessedTax"],
    "CEG": ["Revenues", "RevenueFromContractWithCustomerExcludingAssessedTax"],
    "TSLA": ["Revenues", "RevenueFromContractWithCustomerExcludingAssessedTax", "SalesRevenueNet"],
}

SIMPLE = {
    "cost_of_revenue": ["CostOfRevenue", "CostOfGoodsAndServicesSold", "CostOfSales"],
    "gross_profit_tagged": ["GrossProfit"],
    "operating_income": ["OperatingIncomeLoss", "ProfitLossFromOperatingActivities"],
    "pretax_income": ["IncomeLossFromContinuingOperationsBeforeIncomeTaxesExtraordinaryItemsNoncontrollingInterest",
                      "IncomeLossFromContinuingOperationsBeforeIncomeTaxesMinorityInterestAndIncomeLossFromEquityMethodInvestments",
                      "ProfitLossBeforeTax"],
    "net_income": ["NetIncomeLoss", "ProfitLossAttributableToOwnersOfParent", "ProfitLoss",
                   "NetIncomeLossAvailableToCommonStockholdersBasic"],
    "rd": ["ResearchAndDevelopmentExpense", "ResearchAndDevelopmentExpenseExcludingAcquiredInProcessCost",
           "ResearchAndDevelopmentExpenseSoftwareExcludingAcquiredInProcessCost"],
    "sbc": ["ShareBasedCompensation", "AllocatedShareBasedCompensationExpense",
            "AdjustmentsForSharebasedPayments", "ExpenseFromSharebasedPaymentTransactionsWithEmployees"],
    "ocf": ["NetCashProvidedByUsedInOperatingActivities",
            "NetCashProvidedByUsedInOperatingActivitiesContinuingOperations",
            "CashFlowsFromUsedInOperatingActivities"],
    "capex": ["PaymentsToAcquirePropertyPlantAndEquipment", "PaymentsToAcquireProductiveAssets",
              "PurchaseOfPropertyPlantAndEquipmentClassifiedAsInvestingActivities",
              "PurchaseOfPropertyPlantAndEquipmentIntangibleAssetsOtherThanGoodwillInvestmentPropertyAndOtherNoncurrentAssets"],
    "buybacks": ["PaymentsForRepurchaseOfCommonStock", "PaymentsForRepurchaseOfEquity",
                 "PaymentsToAcquireOrRedeemEntitysShares", "PurchaseOfTreasuryShares"],
    "dividends": ["PaymentsOfDividends", "PaymentsOfDividendsCommonStock", "PaymentsOfOrdinaryDividends",
                  "DividendsPaidClassifiedAsFinancingActivities",
                  "DividendsPaidToEquityHoldersOfParentClassifiedAsFinancingActivities"],
    "finance_lease_additions": ["RightOfUseAssetObtainedInExchangeForFinanceLeaseLiability"],
    "finance_lease_principal_payments": ["FinanceLeasePrincipalPayments"],
}
# Oracle tagged us-gaap:GrossProfit only in filings made 2016-2018 and it is not a line of its
# income statement (which has no cost-of-revenue subtotal); the implied ~62% margin is some other
# measure, so it is not used. Oracle gross profit is reported as a gap.
GROSS_PROFIT_SKIP = {"ORCL"}

# Depreciation & amortization: ordered alternatives; every tag of an alternative must exist for
# the period and the values are summed.
DA_DEFAULT = [("DepreciationDepletionAndAmortization",), ("DepreciationAndAmortization",),
              ("DepreciationAmortizationAndAccretionNet",),
              ("AdjustmentsForDepreciationAndAmortisationExpense",), ("DepreciationAndAmortisationExpense",),
              ("Depreciation", "AmortizationOfIntangibleAssets"),
              ("DepreciationExpense", "AmortisationExpense")]
_DEP_AMORT = [("Depreciation", "AmortizationOfIntangibleAssets")]
DA_RECIPE = {
    "IBM": _DEP_AMORT, "INTC": _DEP_AMORT, "MSFT": _DEP_AMORT, "ORCL": _DEP_AMORT, "GEV": _DEP_AMORT,
    "AVGO": _DEP_AMORT,
    "CSCO": [("DepreciationDepletionAndAmortization", "AmortizationOfIntangibleAssets")],
    "GOOGL": [("Depreciation", "AmortizationOfIntangibleAssets"), ("Depreciation",)],
    # AMD: see DA_BASIS_SWITCH below (the cash-flow line changed meaning between filings).
    "AMD": [("DepreciationDepletionAndAmortization",), ("DepreciationAndAmortization",)],
    "TSLA": [("DepreciationAndAmortization",), ("Depreciation",)],
    "CRM": [("DepreciationAndAmortization",)],
    "TWTR": [("DepreciationAndAmortization",)],
    "YHOO": [("DepreciationAndAmortization",), ("Depreciation", "AmortizationOfIntangibleAssets")],
}

# A cash-flow tag whose meaning changed between filings. AMD tagged its whole "Depreciation and
# amortization" line as OtherDepreciationAndAmortization until the FY2024 10-K (filed 2025-02-05);
# from that filing on the line excludes "Amortization of acquisition-related intangibles", which is
# tagged AdjustmentForAmortization (10-K) / AmortizationOfIntangibleAssets (10-Q), and prior periods
# shown as comparatives were re-tagged on the new, narrower basis. Rule: a version of `tag` filed
# before `switch_filed` is total D&A; otherwise total D&A = latest `tag` + first existing `add` tag.
DA_BASIS_SWITCH = {
    "AMD": dict(tag="OtherDepreciationAndAmortization", switch_filed="2025-02-05",
                add=["AdjustmentForAmortization", "AmortizationOfIntangibleAssets"]),
}
# First fiscal year kept (earlier XBRL facts belong to a shell / predecessor registrant).
MIN_FY = {"VRT": 2018}   # CIK 1674101 was the GS Acquisition Holdings SPAC before the Feb-2020 merger

# Balance sheet (instant) items
INSTANT = {
    "cash": ["CashAndCashEquivalentsAtCarryingValue", "CashAndCashEquivalents",
             "CashCashEquivalentsRestrictedCashAndRestrictedCashEquivalents"],
    "st_investments": ["ShortTermInvestments", "MarketableSecuritiesCurrent",
                       "AvailableForSaleSecuritiesDebtSecuritiesCurrent",
                       "DebtSecuritiesAvailableForSaleExcludingAccruedInterestCurrent",
                       "AvailableForSaleSecuritiesCurrent", "DebtSecuritiesCurrent", "CurrentInvestments"],
    "lt_marketable_securities": ["MarketableSecuritiesNoncurrent",
                                 "AvailableForSaleSecuritiesDebtSecuritiesNoncurrent",
                                 "AvailableForSaleSecuritiesNoncurrent"],
    "total_assets": ["Assets"],
    "ppe_net": ["PropertyPlantAndEquipmentNet",
                "PropertyPlantAndEquipmentAndFinanceLeaseRightOfUseAssetAfterAccumulatedDepreciationAndAmortization",
                "PropertyPlantAndEquipment"],
    "rpo": ["RevenueRemainingPerformanceObligation", "TransactionPriceAllocatedToRemainingPerformanceObligations"],
    "unconditional_purchase_obligations": ["UnrecordedUnconditionalPurchaseObligationBalanceSheetAmount"],
    "purchase_obligations": ["PurchaseObligation"],
    "lt_purchase_commitments": ["LongTermPurchaseCommitmentAmount", "PurchaseCommitmentRemainingMinimumAmountCommitted"],
    "contractual_obligations_total": ["ContractualObligation"],
    "shares_outstanding_bs": ["CommonStockSharesOutstanding", "NumberOfSharesOutstanding"],
}
# TSMC: current financial assets (IFRS 9 buckets) are summed as its short-term investments.
ST_INV_SUM = {"TSM": ["CurrentFinancialAssetsAtFairValueThroughProfitOrLoss",
                      "CurrentFinancialAssetsAtFairValueThroughOtherComprehensiveIncome",
                      "CurrentFinancialAssetsAtAmortisedCost"]}
LEASES = {
    "finance_lease_liabilities": ("FinanceLeaseLiability", "FinanceLeaseLiabilityCurrent", "FinanceLeaseLiabilityNoncurrent"),
    "operating_lease_liabilities": ("OperatingLeaseLiability", "OperatingLeaseLiabilityCurrent", "OperatingLeaseLiabilityNoncurrent"),
}
SHARE_UNIT_METRICS = {"shares_outstanding_bs", "diluted_shares", "shares_outstanding_cover"}
DILUTED = ["WeightedAverageNumberOfDilutedSharesOutstanding", "AdjustedWeightedAverageShares"]

# Total debt: per-company alternatives tried first (an alternative matches when every tag without
# a trailing '?' exists at the date; 'A|B' = first of A, B that exists), then the generic ladder
# in debt_generic().
DEBT_RECIPE = {
    "ORCL": [["LongTermNotesAndLoans", "NotesPayableCurrent|DebtCurrent|NotesAndLoansPayableCurrent?"],
             ["LongTermNotesPayable", "NotesPayableCurrent|DebtCurrent|NotesAndLoansPayableCurrent?"]],
    "ASML": [["LongTermDebtAndCapitalLeaseObligations", "LongTermDebtAndCapitalLeaseObligationsCurrent?"],
             ["LongTermDebt"]],
    "ADBE": [["LongTermDebt", "DebtCurrent"]],
    "TSLA": [["LongTermDebt", "DebtCurrent"]],
    "NOW": [["LongTermDebt", "ShortTermBorrowings?"],
            ["ConvertibleLongTermNotesPayable", "ConvertibleNotesPayableCurrent?"]],
    "SMCI": [["ConvertibleLongTermNotesPayable", "DebtLongtermAndShorttermCombinedAmount?"],
             ["DebtLongtermAndShorttermCombinedAmount"]],
    "SNOW": [["ConvertibleDebtNoncurrent", "ConvertibleDebtCurrent?"]],
    "EBAY": [["DebtLongtermAndShorttermCombinedAmount"],
             ["LongTermDebtAndCapitalLeaseObligations", "DebtCurrent?"],
             ["DebtAndCapitalLeaseObligations"]],
    "TWTR": [["ConvertibleLongTermNotesPayable|ConvertibleNotesPayableNoncurrent", "SeniorLongTermNotes?",
              "ConvertibleNotesPayableCurrent?"]],
    "TSM": [["NoncurrentPortionOfNoncurrentBondsIssued", "LongtermBorrowings?",
             "CurrentPortionOfLongtermBorrowings?", "ShorttermBorrowings?"]],
    "NOK": [["LongtermBorrowings", "CurrentBorrowingsAndCurrentPortionOfNoncurrentBorrowings?"], ["Borrowings"]],
}

FLOW_METRICS = ["revenue", "cost_of_revenue", "gross_profit", "operating_income", "pretax_income",
                "net_income", "rd", "sbc", "ocf", "capex", "da", "buybacks", "dividends",
                "finance_lease_additions", "finance_lease_principal_payments"]
INSTANT_METRICS = ["cash", "st_investments", "lt_marketable_securities", "total_debt", "total_assets",
                   "ppe_net", "finance_lease_liabilities", "operating_lease_liabilities", "rpo",
                   "unconditional_purchase_obligations", "purchase_obligations", "lt_purchase_commitments",
                   "contractual_obligations_total", "shares_outstanding_bs"]
TTM_METRICS = ["revenue", "gross_profit", "operating_income", "pretax_income", "net_income", "rd", "sbc",
               "ocf", "capex", "da", "buybacks", "dividends", "finance_lease_additions"]
N_QUARTERS = 20          # single quarters written per AI-chain company (latest first is not implied)
N_QUARTERS_CALC = 28     # computed (extra ones feed year-over-year and TTM-two-years-earlier)


# ---------------------------------------------------------------------------
# Value container
# ---------------------------------------------------------------------------
def V(value, tag, fact=None, derived=0, note="", first=None):
    out = dict(value=value, tag=tag, derived=derived, note=note,
               form=(fact or {}).get("form", ""), accn=(fact or {}).get("accn", ""),
               filed=(fact or {}).get("filed", ""),
               first_value=None, first_accn="", first_filed="", first_form="")
    if first is not None:
        out.update(first_value=first["val"], first_accn=first.get("accn", ""),
                   first_filed=first.get("filed", ""), first_form=first.get("form", ""))
    return out


def from_pair(tag, pair, derived=0):
    lat, ear = pair
    return V(lat["val"], tag, lat, derived, first=ear)


def later(a, b):
    """The value (dict) with the later filing date, for provenance of a combination."""
    return a if (a["filed"], a["accn"]) >= (b["filed"], b["accn"]) else b


def combine(parts, signs, tagstr, derived=2):
    """Sum of parts with signs; provenance = latest-filed part; first_value if all parts have one."""
    val = sum(s * p["value"] for p, s in zip(parts, signs))
    prov = parts[0]
    for p in parts[1:]:
        prov = later(prov, p)
    out = V(val, tagstr, dict(form=prov["form"], accn=prov["accn"], filed=prov["filed"]), derived)
    if all(p["first_value"] is not None for p in parts):
        out["first_value"] = sum(s * p["first_value"] for p, s in zip(parts, signs))
        ear = min(parts, key=lambda p: (p["first_filed"], p["first_accn"]))
        out["first_accn"], out["first_filed"], out["first_form"] = ear["first_accn"], ear["first_filed"], ear["first_form"]
    accns = sorted({p["accn"] for p in parts if p["accn"]})
    if len(accns) > 1:
        out["note"] = "parts from " + " & ".join(accns)
    return out


# ---------------------------------------------------------------------------
# Annual lookups
# ---------------------------------------------------------------------------
def annual_fact(F, tag, fy_end, unit=None):
    return F.annual(tag, fy_end, unit) or F.annual(tag, fy_end, unit, tol=3)


def annual_simple(F, tags, fy_end, unit=None):
    for t in tags:
        p = annual_fact(F, t, fy_end, unit)
        if p:
            return from_pair(t, p)
    return None


def rev_order(sym):
    return REV_ORDER.get(sym, []) + [t for t in REV_POOL if t not in REV_ORDER.get(sym, [])]


def annual_revenue(F, sym, fy_end):
    """Most recently filed fact among the total-revenue tags (ties: listed order).
    Also returns the strict listed-order pick so differences can be logged."""
    order = rev_order(sym)
    cands = [(t, annual_fact(F, t, fy_end)) for t in order]
    cands = [(t, p) for t, p in cands if p]
    if not cands:
        v = annual_simple(F, REV_LAST_RESORT, fy_end)
        return v, v
    strict = from_pair(*cands[0])
    best_i = max(range(len(cands)), key=lambda i: (cands[i][1][0]["filed"], -i))
    best = from_pair(*cands[best_i])
    # first-filed = earliest filed fact among the pool (ties: listed order)
    ear_i = min(range(len(cands)), key=lambda i: (cands[i][1][1]["filed"], i))
    ear = cands[ear_i][1][1]
    best.update(first_value=ear["val"], first_accn=ear.get("accn", ""), first_filed=ear.get("filed", ""),
                first_form=ear.get("form", ""))
    if cands[ear_i][0] != best["tag"]:
        best["note"] = f"first-filed value is tagged {cands[ear_i][0]}"
    return best, strict


def da_switch_span(F, cfg, start, end, want):
    """Total D&A for the span start..end under a DA_BASIS_SWITCH config, or None."""
    vers = [f for f in F.span_versions(cfg["tag"], start, end) if kind(f["start"], f["end"]) == want]
    if not vers:
        return None
    old = [f for f in vers if f["filed"] < cfg["switch_filed"]]
    if old:
        v = V(old[-1]["val"], cfg["tag"], old[-1], 0, first=old[0])
        if len(old) < len(vers):
            v["note"] = (f"version filed before {cfg['switch_filed']} (line was total D&A); later "
                         f"narrower-basis fact {vers[-1]['accn']} ({vers[-1]['val']}) not used")
        return v
    base = V(vers[-1]["val"], cfg["tag"], vers[-1], 0, first=vers[0])
    for t in cfg["add"]:
        p = F.span(t, start, end)
        if p and kind(p[0]["start"], p[0]["end"]) == want:
            return combine([base, from_pair(t, p)], [1, 1], f"{cfg['tag']}+{t}", derived=2)
    return None


def annual_da(F, sym, y):
    fy_end = y["fy_end"]
    for alt in DA_RECIPE.get(sym, DA_DEFAULT):
        parts = [annual_simple(F, el.split("|"), fy_end) for el in alt]
        if all(parts):
            if len(parts) == 1:
                return parts[0]
            return combine(parts, [1] * len(parts), "+".join(p["tag"] for p in parts), derived=2)
    if sym in DA_BASIS_SWITCH:
        return da_switch_span(F, DA_BASIS_SWITCH[sym], y["fy_start"], fy_end, "Y")
    return None


# ---------------------------------------------------------------------------
# Balance sheet lookups
# ---------------------------------------------------------------------------
def inst(F, tag, date, unit=None):
    p = F.instant(tag, date, unit)
    return from_pair(tag, p) if p else None


def instant_simple(F, tags, date, unit=None):
    for t in tags:
        v = inst(F, t, date, unit)
        if v:
            return v
    return None


def lease_liab(F, tags, date):
    total, cur, non = tags
    v = inst(F, total, date)
    if v:
        return v
    c, n = inst(F, cur, date), inst(F, non, date)
    if c and n:
        return combine([c, n], [1, 1], f"{cur}+{non}")
    return None


def ppe_net_fallback(F, date):
    """PP&E net = gross - accumulated depreciation, for filers whose balance-sheet PP&E line is a
    custom tag (GE Vernova: its line also includes operating-lease right-of-use assets, which this
    derived figure excludes)."""
    g, a = inst(F, "PropertyPlantAndEquipmentGross", date), inst(
        F, "AccumulatedDepreciationDepletionAndAmortizationPropertyPlantAndEquipment", date)
    if g and a:
        return combine([g, a], [1, -1], "PropertyPlantAndEquipmentGross-AccumulatedDepreciationDepletionAndAmortizationPropertyPlantAndEquipment")
    return None


def debt_generic(F, date):
    g = lambda t: inst(F, t, date)
    lt_nc, dc, ltc = g("LongTermDebtNoncurrent"), g("DebtCurrent"), g("LongTermDebtCurrent")
    stb = g("ShortTermBorrowings") or g("CommercialPaper")
    lt_clo, lt_clo_c = g("LongTermDebtAndCapitalLeaseObligations"), g("LongTermDebtAndCapitalLeaseObligationsCurrent")
    ltd = g("LongTermDebt")

    def add_short(parts, cur):
        """append current LTD and other short-term borrowings without double counting"""
        if cur:
            parts.append(cur)
        if stb and not (cur and cur["value"] > 0 and abs(stb["value"] - cur["value"]) <= 0.02 * cur["value"]):
            parts.append(stb)

    if lt_nc and dc:
        # guard: a few early filings tagged TOTAL debt as DebtCurrent (e.g. Cisco FY2010-11)
        if ltc and lt_nc["value"] > 0 and abs(dc["value"] - (lt_nc["value"] + ltc["value"])) <= 0.005 * dc["value"]:
            return [dc]
        return [lt_nc, dc]
    if lt_nc:
        parts = [lt_nc]
        add_short(parts, ltc)
        return parts
    if lt_clo:
        parts = [lt_clo]
        if dc:
            parts.append(dc)
        else:
            add_short(parts, lt_clo_c or ltc)
        return parts
    if ltd:
        parts = [ltd]
        cdc = g("ConvertibleDebtCurrent")
        if dc and ltc is not None and dc["value"] - ltc["value"] > 0:
            parts.append(dc)
            if ltc["value"]:
                ltc = dict(ltc)
                ltc["_neg"] = True
                parts.append(ltc)
        elif stb:
            parts.append(stb)
        elif cdc and cdc["value"]:
            parts.append(cdc)
        return parts
    for t in ("DebtLongtermAndShorttermCombinedAmount", "DebtAndCapitalLeaseObligations",
              "LongTermDebtAndCapitalLeaseObligationsIncludingCurrentMaturities"):
        v = g(t)
        if v:
            return [v]
    # convertible / senior notes only
    parts = []
    conv = g("ConvertibleNotesPayable")
    if conv:
        parts.append(conv)
    else:
        for nc, c in (("ConvertibleNotesPayableNoncurrent", "ConvertibleNotesPayableCurrent"),
                      ("ConvertibleDebtNoncurrent", "ConvertibleDebtCurrent"),
                      ("ConvertibleLongTermNotesPayable", "ConvertibleNotesPayableCurrent")):
            a, b = g(nc), g(c)
            if a or (b and b["value"]):
                parts += [x for x in (a, b) if x]
                break
    sn = g("SeniorLongTermNotes") or g("SeniorNotes")
    if sn:
        parts.append(sn)
    if parts:
        return parts
    v = g("DebtInstrumentCarryingAmount")
    return [v] if v else None


def total_debt(F, sym, date):
    g = lambda t: inst(F, t, date)
    for alt in DEBT_RECIPE.get(sym, []):
        parts, ok = [], True
        for el in alt:
            optional = el.endswith("?")
            found = None
            for t in el.rstrip("?").split("|"):
                found = g(t)
                if found:
                    break
            if found:
                parts.append(found)
            elif not optional:
                ok = False
                break
        if ok and parts:
            return _debt_val(parts)
    parts = debt_generic(F, date)
    return _debt_val(parts) if parts else None


def _debt_val(parts):
    signs = [-1 if p.get("_neg") else 1 for p in parts]
    if len(parts) == 1:
        return parts[0]
    tagstr = "".join(("-" if s < 0 else "+") + p["tag"] for p, s in zip(parts, signs)).lstrip("+")
    return combine(parts, signs, tagstr)


def cover_shares(F, period_end, max_days):
    """dei:EntityCommonStockSharesOutstanding whose cover date falls in (period_end-5d, period_end+max_days]."""
    best = None
    for e, (lat, ear) in F.instants("EntityCommonStockSharesOutstanding", "shares").items():
        dd = (d(e) - d(period_end)).days
        if -5 <= dd <= max_days:
            if best is None or e < best[0]:   # the first cover date after the period end = that period's own filing
                best = (e, ear)
    if not best:
        return None
    v = V(best[1]["val"], "dei:EntityCommonStockSharesOutstanding", best[1])
    v["note"] = f"cover date {best[0]}"
    return v


# ---------------------------------------------------------------------------
# Single quarters
# ---------------------------------------------------------------------------
KINDS = ["Q", "H", "N", "Y"]


def quarters_tags(F, tags, y, unit=None, additive=True):
    """{k: value-dict} for fiscal quarters k=0..3 of fiscal-year record y.
    `tags` is a list: for every period the first tag that carries a fact is used, so with one
    tag the differencing is same-tag, with several it may cross tags (recorded as 'A|B')."""
    S, E = y["fy_start"], y["q_end"]

    def look(start, end, want):
        for t in tags:
            p = F.span(t, start, end, unit)
            if p and kind(p[0]["start"], p[0]["end"]) == want:
                return t, p
        return None

    ytd, disc = {}, {}
    for k in range(4):
        if not E[k]:
            continue
        r = look(S, E[k], KINDS[k])
        if r:
            ytd[k] = r
        if k == 0:
            if 0 in ytd:
                disc[0] = ytd[0]
        elif E[k - 1]:
            r = look(next_day(E[k - 1]), E[k], "Q")
            if r:
                disc[k] = r
    out, cum, cum_desc, cum_filed, cum_tag = {}, None, "", None, None
    for k in range(4):
        if k in disc:
            out[k] = from_pair(disc[k][0], disc[k][1], 0)
        elif additive and k in ytd and cum is not None:
            t, (lat, _) = ytd[k]
            extra = ""
            # Same-basis rule: the subtrahend (e.g. nine-month YTD) is last re-reported as a
            # comparative one year later; if the minuend (e.g. full year) was recast in an even
            # later filing, use the version of the minuend filed within 200 days of the
            # subtrahend so both sides are on the same basis.
            if cum_filed and (d(lat["filed"]) - d(cum_filed)).days > 200:
                near = [f for f in F.span_versions(t, S, E[k], unit)
                        if -30 <= (d(f["filed"]) - d(cum_filed)).days <= 200]
                if near and abs(near[-1]["val"] - lat["val"]) > 0.001 * max(abs(lat["val"]), 1):
                    extra = f"; later recast {lat['accn']} ({lat['val']}) not used"
                    lat = near[-1]
            v = V(lat["val"] - cum, t if t == cum_tag else f"{t}|{cum_tag}", lat, 1)
            v["note"] = f"{KINDS[k]}YTD {lat['accn']} minus {cum_desc}{extra}"
            out[k] = v
        if not additive:
            continue
        if k in ytd:
            t, (lat, _) = ytd[k]
            cum, cum_desc, cum_filed, cum_tag = lat["val"], f"{KINDS[k]}YTD {lat['accn']}", lat["filed"], t
        elif cum is not None and k in out:
            cum, cum_desc = cum + out[k]["value"], f"({cum_desc} + Q{k+1} {out[k]['accn']})"
            cum_filed = max(cum_filed or "", out[k]["filed"])
        else:
            cum, cum_filed, cum_tag = None, None, None
        # Q1 back-solve: if the half-year YTD and the discrete Q2 were both re-reported (recast)
        # after the discrete Q1 was last reported, and Q1 + Q2 no longer equals the half-year
        # figure, Q1 is re-derived as half-year minus Q2 so the three are on one basis.
        if k == 1 and additive and 1 in ytd and 0 in out and 1 in disc and out[0]["derived"] == 0:
            h = ytd[1][1][0]
            q1, q2 = out[0], out[1]
            if (h["filed"] > q1["filed"] and q2["filed"] >= h["filed"]
                    and abs(q1["value"] + q2["value"] - h["val"]) > 0.02 * max(abs(h["val"]), 1)):
                v = V(h["val"] - q2["value"], ytd[1][0], h, 1)
                v["note"] = (f"HYTD {h['accn']} minus Q2 {q2['accn']} (both recast); the Q1 fact "
                             f"{q1['accn']} ({q1['value']}) is on the earlier basis and not used")
                out[0] = v
    return out


def quarters_simple(F, tags, y, unit=None, additive=True):
    """Listed-order tag choice per quarter: same-tag differencing first, then (for quarters still
    missing) differencing across the listed tags, e.g. when the 10-K and the 10-Qs use different
    tags for the same cash-flow line."""
    out = {}
    for t in tags:
        got = quarters_tags(F, [t], y, unit, additive)
        for k, v in got.items():
            out.setdefault(k, v)
        if len(out) == 4:
            return out
    if additive and len(tags) > 1:
        for k, v in quarters_tags(F, tags, y, unit, additive).items():
            out.setdefault(k, v)
    return out


def quarters_da(F, sym, y):
    out = {}
    for alt in DA_RECIPE.get(sym, DA_DEFAULT):
        series = [quarters_tags(F, el.split("|"), y) for el in alt]
        for k in range(4):
            if k in out or not all(k in s for s in series):
                continue
            parts = [s[k] for s in series]
            if len(parts) == 1:
                out[k] = parts[0]
            else:
                v = combine(parts, [1] * len(parts), "+".join(p["tag"] for p in parts), derived=2)
                v["note"] = "; ".join(p["note"] for p in parts if p["note"])
                out[k] = v
    cfg = DA_BASIS_SWITCH.get(sym)
    if cfg:
        # year-to-date totals first (each on its own basis rule), then differenced
        S, E, prev = y["fy_start"], y["q_end"], None
        for k in range(4):
            cur = da_switch_span(F, cfg, S, E[k], KINDS[k]) if E[k] else None
            if cur and k not in out:
                if k == 0:
                    out[0] = cur
                elif prev:
                    single = cur["derived"] == 0 and prev["derived"] == 0
                    tagstr = cur["tag"] if cur["tag"] == prev["tag"] else f"({cur['tag']})-({prev['tag']})"
                    v = combine([cur, prev], [1, -1], tagstr, derived=1 if single else 2)
                    v["first_value"] = None
                    v["note"] = f"{KINDS[k]}YTD total D&A {cur['accn']} minus {KINDS[k-1]}YTD total D&A {prev['accn']}"
                    out[k] = v
            prev = cur
    return out


# ---------------------------------------------------------------------------
# Company build
# ---------------------------------------------------------------------------
def build_company(sym):
    c = COMPANIES[sym]
    cur = c.get("currency", "USD")
    annual_only = c.get("annual_only", False)
    F = Facts(c["cik"], cur)
    cal = fiscal_calendar(F, annual_only)
    cal = [y for y in cal if y["label"] >= MIN_FY.get(sym, 0)]
    done = [y for y in cal if y["fy_end"]]
    qa = dict(symbol=sym, notes=[])
    annual_rows, quarter_rows, restate = [], [], []

    def emit_a(y, metric, v, unit=None):
        if v is None:
            return
        annual_rows.append(dict(symbol=sym, period_end=y["fy_end"], fiscal_year=y["label"], metric=metric,
                                value=v["value"], currency=unit or (cur if metric not in SHARE_UNIT_METRICS else "shares"),
                                tag=v["tag"], form=v["form"], accn=v["accn"], filed=v["filed"],
                                derived=v["derived"], first_value=v["first_value"], first_form=v["first_form"],
                                first_accn=v["first_accn"], first_filed=v["first_filed"], note=v["note"]))

    # ---- annual -----------------------------------------------------------
    ann = {}   # label -> metric -> value dict
    for y in done:
        m = {}
        rev, strict = annual_revenue(F, sym, y["fy_end"])
        m["revenue"] = rev
        if rev and strict and rev["value"] != strict["value"]:
            qa["notes"].append(f"FY{y['label']} revenue: latest-filed {rev['tag']}={rev['value']/1e9:.3f}bn "
                               f"({rev['form']} {rev['filed']}) used instead of listed-order {strict['tag']}="
                               f"{strict['value']/1e9:.3f}bn ({strict['form']} {strict['filed']})")
        for metric, tags in SIMPLE.items():
            m[metric] = annual_simple(F, tags, y["fy_end"])
        gp = None if sym in GROSS_PROFIT_SKIP else m.pop("gross_profit_tagged")
        m.pop("gross_profit_tagged", None)
        if gp is None and sym not in GROSS_PROFIT_SKIP and rev and m["cost_of_revenue"]:
            gp = combine([rev, m["cost_of_revenue"]], [1, -1], f"{rev['tag']}-{m['cost_of_revenue']['tag']}")
        m["gross_profit"] = gp
        m["da"] = annual_da(F, sym, y)
        m["diluted_shares"] = annual_simple(F, DILUTED, y["fy_end"], "shares")
        # balance sheet at fiscal year end
        for metric, tags in INSTANT.items():
            unit = "shares" if metric in SHARE_UNIT_METRICS else None
            m[metric] = instant_simple(F, tags, y["fy_end"], unit)
        if m["ppe_net"] is None:
            m["ppe_net"] = ppe_net_fallback(F, y["fy_end"])
        if sym in ST_INV_SUM:
            parts = [inst(F, t, y["fy_end"]) for t in ST_INV_SUM[sym]]
            parts = [p for p in parts if p]
            if parts:
                m["st_investments"] = combine(parts, [1] * len(parts), "+".join(p["tag"] for p in parts)) if len(parts) > 1 else parts[0]
        m["total_debt"] = total_debt(F, sym, y["fy_end"])
        for metric, tags in LEASES.items():
            m[metric] = lease_liab(F, tags, y["fy_end"])
        m["shares_outstanding_cover"] = cover_shares(F, y["fy_end"], 120)
        ann[y["label"]] = m
        for metric, v in m.items():
            emit_a(y, metric, v)
            if v and v["first_value"] is not None and v["value"] not in (None, 0) and metric in (
                    "revenue", "gross_profit", "operating_income", "net_income", "ocf", "capex", "rd", "total_assets", "total_debt"):
                diff = v["value"] - v["first_value"]
                if abs(diff) > 0.005 * max(abs(v["value"]), abs(v["first_value"])):
                    restate.append(dict(symbol=sym, fiscal_year=y["label"], period_end=y["fy_end"], metric=metric,
                                        currency=cur, value_latest=v["value"], tag=v["tag"], form=v["form"],
                                        accn=v["accn"], filed=v["filed"], value_first=v["first_value"],
                                        first_form=v["first_form"], first_accn=v["first_accn"],
                                        first_filed=v["first_filed"],
                                        pct_change=round(100 * diff / abs(v["first_value"]), 2) if v["first_value"] else ""))
    # derived annual ratios
    labels = [y["label"] for y in done]
    for i, y in enumerate(done):
        m = ann[y["label"]]
        prev = ann.get(y["label"] - 1)
        for metric, v in derived_ratios(m, prev).items():
            emit_a(y, metric, v, unit="ratio" if metric != "fcf" else None)

    # ---- quarterly --------------------------------------------------------
    qrecs = []   # chronological list of dict(period_end, period_start, fy label, k, metrics)
    if not annual_only:
        for y in cal:
            for k in range(4):
                if y["q_end"][k]:
                    start = y["fy_start"] if k == 0 else (next_day(y["q_end"][k - 1]) if y["q_end"][k - 1] else None)
                    qrecs.append(dict(y=y, k=k, period_end=y["q_end"][k], period_start=start, m={}))
        qrecs = qrecs[-N_QUARTERS_CALC:]
        ycache = {}
        for q in qrecs:
            y = q["y"]
            key = y["fy_start"]
            if key not in ycache:
                yc = {}
                order = rev_order(sym) + REV_LAST_RESORT
                yc["revenue"] = quarters_simple(F, order, y)
                for metric, tags in SIMPLE.items():
                    yc[metric] = quarters_simple(F, tags, y)
                gp = {} if sym in GROSS_PROFIT_SKIP else yc.pop("gross_profit_tagged")
                yc.pop("gross_profit_tagged", None)
                if sym not in GROSS_PROFIT_SKIP:
                    for k in range(4):
                        if k not in gp and k in yc["revenue"] and k in yc["cost_of_revenue"]:
                            r, cst = yc["revenue"][k], yc["cost_of_revenue"][k]
                            gp[k] = combine([r, cst], [1, -1], f"{r['tag']}-{cst['tag']}",
                                            derived=2)
                yc["gross_profit"] = gp
                yc["da"] = quarters_da(F, sym, y)
                yc["diluted_shares"] = quarters_simple(F, DILUTED, y, "shares", additive=False)
                ycache[key] = yc
            yc = ycache[key]
            for metric, series in yc.items():
                if q["k"] in series:
                    q["m"][metric] = series[q["k"]]
            pe = q["period_end"]
            for metric, tags in INSTANT.items():
                unit = "shares" if metric in SHARE_UNIT_METRICS else None
                v = instant_simple(F, tags, pe, unit)
                if v:
                    q["m"][metric] = v
            if "ppe_net" not in q["m"]:
                v = ppe_net_fallback(F, pe)
                if v:
                    q["m"]["ppe_net"] = v
            v = total_debt(F, sym, pe)
            if v:
                q["m"]["total_debt"] = v
            for metric, tags in LEASES.items():
                v = lease_liab(F, tags, pe)
                if v:
                    q["m"][metric] = v
            v = cover_shares(F, pe, 110 if q["k"] == 3 else 75)
            if v:
                q["m"]["shares_outstanding_cover"] = v
        # drop leading quarters that have no revenue at all (pre-coverage)
        while qrecs and "revenue" not in qrecs[0]["m"] and "net_income" not in qrecs[0]["m"]:
            qrecs.pop(0)
        # derived: TTM, ratios, YoY
        bykey = {(q["y"]["label"], q["k"]): q for q in qrecs}
        for i, q in enumerate(qrecs):
            m = q["m"]
            last4 = qrecs[max(0, i - 3): i + 1]
            if len(last4) == 4 and (d(last4[3]["period_end"]) - d(last4[0]["period_end"])).days > 290:
                last4 = []       # a quarter is missing in between: no trailing-twelve-month sum
            for metric in TTM_METRICS:
                if len(last4) == 4 and all(metric in x["m"] for x in last4):
                    parts = [x["m"][metric] for x in last4]
                    v = combine(parts, [1, 1, 1, 1], f"sum of 4 quarters of {metric}")
                    v["note"] = ""
                    m[metric + "_ttm"] = v
            if "ocf_ttm" in m and "capex_ttm" in m:
                m["fcf_ttm"] = combine([m["ocf_ttm"], m["capex_ttm"]], [1, -1], "ocf_ttm-capex_ttm")
                m["fcf_ttm"]["note"] = ""
                if m["ocf_ttm"]["value"]:
                    m["capex_to_ocf_ttm"] = ratio(m["capex_ttm"], m["ocf_ttm"], "capex_ttm/ocf_ttm")
            prev = bykey.get((q["y"]["label"] - 1, q["k"]))
            for metric, v in derived_ratios(m, prev["m"] if prev else None).items():
                m[metric] = v
            if prev and "rpo" in m and "rpo" in prev["m"] and prev["m"]["rpo"]["value"]:
                m["rpo_yoy"] = ratio_growth(m["rpo"], prev["m"]["rpo"], "rpo/rpo(same quarter prior year)-1")
            if prev and "revenue_ttm" in m and "revenue_ttm" in prev["m"] and prev["m"]["revenue_ttm"]["value"]:
                m["revenue_ttm_yoy"] = ratio_growth(m["revenue_ttm"], prev["m"]["revenue_ttm"], "revenue_ttm/revenue_ttm(4 quarters earlier)-1")
        for q in qrecs[-N_QUARTERS:] if sym in AI_CHAIN else []:
            for metric, v in q["m"].items():
                isratio = metric.endswith(("_margin", "_yoy")) or "_to_" in metric
                quarter_rows.append(dict(
                    symbol=sym, period_start=q["period_start"] or "", period_end=q["period_end"],
                    fiscal_year=q["y"]["label"], fiscal_quarter=q["k"] + 1, metric=metric, value=v["value"],
                    currency="ratio" if isratio else ("shares" if metric in SHARE_UNIT_METRICS else cur),
                    tag=v["tag"], form=v["form"], accn=v["accn"], filed=v["filed"], derived=v["derived"],
                    note=v["note"]))
    qa["fiscal_years"] = [(y["label"], y["fy_end"]) for y in done]
    qa["quarters"] = [(q["y"]["label"], q["k"] + 1, q["period_end"]) for q in qrecs]
    return dict(sym=sym, annual=annual_rows, quarterly=quarter_rows, restate=restate, qa=qa,
                ann=ann, qrecs=qrecs, cal=cal, F=F)


def ratio(num, den, tagstr):
    v = combine([num, den], [1, 1], tagstr)
    v["value"] = num["value"] / den["value"]
    v["first_value"] = None
    v["note"] = ""
    return v


def ratio_growth(curv, prevv, tagstr):
    v = combine([curv, prevv], [1, 1], tagstr)
    v["value"] = curv["value"] / prevv["value"] - 1
    v["first_value"] = None
    v["note"] = ""
    return v


def derived_ratios(m, prev):
    """margins, FCF, capex ratios, R&D intensity, revenue growth for one period."""
    out = {}
    g = lambda k: m.get(k)
    rev = g("revenue")
    if rev and rev["value"]:
        for name, key in (("gross_margin", "gross_profit"), ("operating_margin", "operating_income"),
                          ("net_margin", "net_income"), ("capex_to_revenue", "capex"), ("rd_to_revenue", "rd")):
            if g(key):
                out[name] = ratio(g(key), rev, f"{key}/revenue")
    if g("ocf") and g("capex"):
        out["fcf"] = combine([g("ocf"), g("capex")], [1, -1], "ocf-capex")
        out["fcf"]["note"] = ""
        if g("ocf")["value"]:
            out["capex_to_ocf"] = ratio(g("capex"), g("ocf"), "capex/ocf")
    if rev and prev and prev.get("revenue") and prev["revenue"]["value"]:
        out["revenue_yoy"] = ratio_growth(rev, prev["revenue"], "revenue/revenue(prior year period)-1")
    return out


# ---------------------------------------------------------------------------
A_COLS = ["symbol", "period_end", "fiscal_year", "metric", "value", "currency", "tag", "form", "accn", "filed",
          "derived", "first_value", "first_form", "first_accn", "first_filed", "note"]
Q_COLS = ["symbol", "period_start", "period_end", "fiscal_year", "fiscal_quarter", "metric", "value", "currency",
          "tag", "form", "accn", "filed", "derived", "note"]
R_COLS = ["symbol", "fiscal_year", "period_end", "metric", "currency", "value_latest", "tag", "form", "accn",
          "filed", "value_first", "first_form", "first_accn", "first_filed", "pct_change"]


def fmt(v):
    if v is None:
        return ""
    if isinstance(v, float):
        if abs(v) < 1000 and v != int(v):
            return f"{v:.6f}"
        return str(int(round(v))) if v == int(v) else f"{v:.2f}"
    return str(v)


def write_csv(path, cols, rows):
    with open(path, "w", newline="") as fh:
        w = csv.writer(fh, lineterminator="\n")
        w.writerow(cols)
        for r in rows:
            w.writerow([fmt(r.get(c)) for c in cols])


def main():
    os.makedirs(DATA, exist_ok=True)
    annual, quarterly, restate, qa = [], [], [], {}
    tagmap = defaultdict(lambda: defaultdict(list))
    for sym in COMPANIES:
        b = build_company(sym)
        annual += b["annual"]
        quarterly += b["quarterly"]
        restate += b["restate"]
        qa[sym] = b["qa"]
        for r in b["annual"]:
            if r["derived"] != 2 or r["metric"] in ("gross_profit", "da", "total_debt", "st_investments",
                                                    "finance_lease_liabilities", "operating_lease_liabilities", "ppe_net"):
                tagmap[(sym, r["metric"])][r["tag"]].append(r["fiscal_year"])
        print(f"{sym:6s} FY {b['qa']['fiscal_years'][0][0]}-{b['qa']['fiscal_years'][-1][0]} "
              f"annual rows {len(b['annual']):5d}  quarters {len(b['qrecs']):2d} "
              f"(last {b['qrecs'][-1]['period_end'] if b['qrecs'] else 'n/a'})  quarterly rows {len(b['quarterly']):5d}"
              + ("  NOTES: " + str(len(b['qa']['notes'])) if b['qa']['notes'] else ""))
    write_csv(os.path.join(DATA, "fundamentals_annual.csv"), A_COLS, annual)
    write_csv(os.path.join(DATA, "fundamentals_quarterly.csv"), Q_COLS, quarterly)
    write_csv(os.path.join(DATA, "fundamentals_restatements.csv"), R_COLS, restate)
    rows = []
    for (sym, metric), tags in tagmap.items():
        for tag, years in tags.items():
            rows.append(dict(symbol=sym, metric=metric, tag=tag, first_fy=min(years), last_fy=max(years), n_years=len(years)))
    write_csv(os.path.join(DATA, "fundamentals_tagmap.csv"),
              ["symbol", "metric", "tag", "first_fy", "last_fy", "n_years"], rows)
    with open(os.path.join(DATA, "fundamentals_qa.json"), "w") as fh:
        json.dump(qa, fh, indent=1)
    print(f"annual rows {len(annual)}, quarterly rows {len(quarterly)}, restatement rows {len(restate)}")


if __name__ == "__main__":
    main()
