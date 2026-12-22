#!/usr/bin/env python3
"""Shared helpers for the price / return dataset scripts (standard library only).

Folder layout (all paths can be overridden with environment variables):
  PRICES_CACHE_DIR  raw downloads (NOT in the repo)   default: <system temp folder>/agent-research-cache/prices
  PRICES_DATA_DIR   output CSV / MD files             default: ../data relative to this file
"""
import csv
import datetime as dt
import os
import tempfile

TOOLS_DIR = os.path.dirname(os.path.abspath(__file__))
DATA_DIR = os.environ.get("PRICES_DATA_DIR", os.path.join(os.path.dirname(TOOLS_DIR), "data"))
CACHE_DIR = os.environ.get("PRICES_CACHE_DIR", os.path.join(tempfile.gettempdir(), "agent-research-cache", "prices"))
USER_AGENT = "agent-research-script/1.0"

INDEX_SYMBOLS = ["^SP500TR", "^GSPC", "^IXIC", "^NDX"]
STOCK_SYMBOLS = [
    "IBM", "INTC", "MSFT", "AAPL", "HPQ", "ORCL", "CSCO", "AMZN", "GOOGL", "QCOM",
    "NOK", "BB", "TSM", "META", "NFLX", "SNAP", "NVDA", "AVGO", "AMD", "MU",
    "CRM", "ADBE", "NOW", "PLTR", "CRWV", "VST", "CEG", "GEV", "VRT", "ANET",
    "DELL", "ASML", "GLW", "ERIC", "EBAY", "TXN", "SMCI", "ARM", "APP",
]
ALL_SYMBOLS = INDEX_SYMBOLS + STOCK_SYMBOLS
SPLICED = "SPXTR_SPLICED"


# ---------- month arithmetic ("YYYY-MM" strings) ----------
def m2i(month):
    """'YYYY-MM' -> integer month index (year*12 + month-1)."""
    y, m = month.split("-")
    return int(y) * 12 + int(m) - 1


def i2m(i):
    return f"{i // 12:04d}-{i % 12 + 1:02d}"


def month_end_date(month):
    """Last calendar day of 'YYYY-MM'."""
    y, m = (int(x) for x in month.split("-"))
    first_next = dt.date(y + (m == 12), m % 12 + 1, 1)
    return first_next - dt.timedelta(days=1)


def fmt(x, nd=10):
    """Compact float formatting for CSV output ('' for None)."""
    if x is None:
        return ""
    return format(x, f".{nd}g")


# ---------- loaders ----------
def load_prices(path=None):
    """Return {symbol: {month: (close, adjclose)}} from data/prices_monthly.csv."""
    path = path or os.path.join(DATA_DIR, "prices_monthly.csv")
    out = {}
    with open(path, newline="") as f:
        for r in csv.DictReader(f):
            out.setdefault(r["symbol"], {})[r["month"]] = (float(r["close"]), float(r["adjclose"]))
    return out


def load_meta(path=None):
    """Return {symbol: row-dict} from data/prices_meta.csv."""
    path = path or os.path.join(DATA_DIR, "prices_meta.csv")
    with open(path, newline="") as f:
        return {r["symbol"]: r for r in csv.DictReader(f)}


def load_spliced(path=None):
    """Return {month: level} from data/spxtr_spliced_monthly.csv."""
    path = path or os.path.join(DATA_DIR, "spxtr_spliced_monthly.csv")
    with open(path, newline="") as f:
        return {r["month"]: float(r["level"]) for r in csv.DictReader(f)}


def write_csv(path, header, rows):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", newline="") as f:
        w = csv.writer(f, lineterminator="\n")
        w.writerow(header)
        w.writerows(rows)
