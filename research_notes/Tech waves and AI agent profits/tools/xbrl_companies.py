#!/usr/bin/env python3
"""Company list for the SEC XBRL fundamentals dataset (shared by fetch_xbrl.py,
build_fundamentals.py and verify_fundamentals.py).

Each entry: symbol -> dict(cik=[...], name=..., sets={'history','ai'}, currency=..., annual_only=bool)
`cik` is a list because Alphabet is spliced from two registrants
(Alphabet Inc. 1652044 from FY2015, Google Inc. 1288776 before the 2015 reorganisation).
The first CIK in the list is the current registrant.
"""
import os
import tempfile

CACHE = os.environ.get("XBRL_CACHE", os.path.join(tempfile.gettempdir(), "agent-research-cache", "xbrl"))
HERE = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.normpath(os.path.join(HERE, "..", "data"))
NOTE_DIR = os.path.normpath(os.path.join(HERE, ".."))

H, A = "history", "ai"

COMPANIES = {
    # ---- History set -------------------------------------------------------
    "IBM":   dict(cik=[51143],   name="International Business Machines", sets={H, A}),
    "INTC":  dict(cik=[50863],   name="Intel", sets={H, A}),
    "MSFT":  dict(cik=[789019],  name="Microsoft", sets={H, A}),
    "AAPL":  dict(cik=[320193],  name="Apple", sets={H, A}),
    "HPQ":   dict(cik=[47217],   name="HP Inc. (Hewlett-Packard Co. before Nov 2015)", sets={H}),
    "ORCL":  dict(cik=[1341439], name="Oracle", sets={H, A}),
    "CSCO":  dict(cik=[858877],  name="Cisco Systems", sets={H, A}),
    "AMZN":  dict(cik=[1018724], name="Amazon.com", sets={H, A}),
    "GOOGL": dict(cik=[1652044, 1288776], name="Alphabet (Google Inc. before FY2015)", sets={H, A}),
    "QCOM":  dict(cik=[804328],  name="Qualcomm", sets={H}),
    "NOK":   dict(cik=[924613],  name="Nokia", sets={H}, currency="EUR", annual_only=True),
    "BB":    dict(cik=[1070235], name="BlackBerry (Research In Motion)", sets={H}),
    "TSM":   dict(cik=[1046179], name="Taiwan Semiconductor Manufacturing (TSMC)", sets={H}, currency="TWD", annual_only=True),
    "META":  dict(cik=[1326801], name="Meta Platforms (Facebook)", sets={H, A}),
    "NFLX":  dict(cik=[1065280], name="Netflix", sets={H}),
    "SNAP":  dict(cik=[1564408], name="Snap", sets={H}),
    "NVDA":  dict(cik=[1045810], name="NVIDIA", sets={H, A}),
    "YHOO":  dict(cik=[1011006], name="Yahoo! Inc. / Altaba", sets={H}),
    "TWTR":  dict(cik=[1418091], name="Twitter", sets={H}),
    "EBAY":  dict(cik=[1065088], name="eBay", sets={H}),
    # ---- AI-chain set (in addition to the ten above) -------------------------
    "AVGO":  dict(cik=[1730168], name="Broadcom", sets={A}),
    "AMD":   dict(cik=[2488],    name="Advanced Micro Devices", sets={A}),
    "MU":    dict(cik=[723125],  name="Micron Technology", sets={A}),
    "CRWV":  dict(cik=[1769628], name="CoreWeave", sets={A}),
    "DELL":  dict(cik=[1571996], name="Dell Technologies", sets={A}),
    "ANET":  dict(cik=[1596532], name="Arista Networks", sets={A}),
    "VRT":   dict(cik=[1674101], name="Vertiv Holdings", sets={A}),
    "VST":   dict(cik=[1692819], name="Vistra", sets={A}),
    "CEG":   dict(cik=[1868275], name="Constellation Energy", sets={A}),
    "GEV":   dict(cik=[1996810], name="GE Vernova", sets={A}),
    "CRM":   dict(cik=[1108524], name="Salesforce", sets={A}),
    "NOW":   dict(cik=[1373715], name="ServiceNow", sets={A}),
    "ADBE":  dict(cik=[796343],  name="Adobe", sets={A}),
    "PLTR":  dict(cik=[1321655], name="Palantir Technologies", sets={A}),
    "ASML":  dict(cik=[937966],  name="ASML Holding", sets={A}, currency="EUR", annual_only=True),
    "SMCI":  dict(cik=[1375365], name="Super Micro Computer", sets={A}),
    "APP":   dict(cik=[1751008], name="AppLovin", sets={A}),
    "SNOW":  dict(cik=[1640147], name="Snowflake", sets={A}),
    "TSLA":  dict(cik=[1318605], name="Tesla", sets={A}),
}

HISTORY = [s for s, c in COMPANIES.items() if H in c["sets"]]
AI_CHAIN = ["NVDA", "MSFT", "GOOGL", "AMZN", "META", "AAPL", "ORCL", "INTC", "IBM", "CSCO",
            "AVGO", "AMD", "MU", "CRWV", "DELL", "ANET", "VRT", "VST", "CEG", "GEV",
            "CRM", "NOW", "ADBE", "PLTR", "ASML", "SMCI", "APP", "SNOW", "TSLA"]


def cik10(cik):
    return f"{int(cik):010d}"


def all_ciks():
    out = []
    for sym, c in COMPANIES.items():
        for k in c["cik"]:
            out.append((sym, k))
    return out
