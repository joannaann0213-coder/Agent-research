#!/usr/bin/env python3
"""Part 5 - year-end market cap, P/E and P/S history from companiesmarketcap.com (SECONDARY source, a data vendor).

  python3 build_marketcap.py               fetch pages that are not cached yet (>= PAUSE s between calls), then parse
  python3 build_marketcap.py --parse-only  only re-build the CSV files from the cached pages (no network)

Pages per company:  https://companiesmarketcap.com/<slug>/marketcap/   "End of year Market Cap" table + current value
                    https://companiesmarketcap.com/<slug>/pe-ratio/    "PE ratio at the end of each year" table
                    https://companiesmarketcap.com/<slug>/ps-ratio/    "PS ratio at the end of each year" table
Each page also embeds the series behind its chart (`data = [{"d": unix_time, "m"|"v": value}, ...]`); it is saved too.

Outputs (in ../data):
  marketcap_yearend.csv          symbol,year,marketcap_usd,source_url,note
  marketcap_latest.csv           symbol,marketcap_usd,as_of_date,source_url,...
  valuation_yearend.csv          symbol,year,pe,ps,pe_source_url,ps_source_url,note,
                                 yahoo_close_over_adjclose_dec,pe_restated_on_unadjusted_price
                                 (pe, ps = exactly as published by the vendor; the last two columns are added here when
                                  data/prices_monthly.csv exists: the vendor's historical P/E uses dividend-adjusted
                                  prices, the restated column multiplies it by close/adjclose of that December)
  valuation_latest.csv           symbol, current P/E and P/S as printed in the page heading and in its first sentence
                                 (the two often disagree for P/S - see the *_differ columns)
  marketcap_history_points.csv   symbol,date,marketcap_usd        (chart series: monthly, later weekly points)
  valuation_history_points.csv   symbol,metric,date,value         (chart series: quarterly points)
  marketcap_fetch_log.csv        one row per page: slug, URL, HTTP code, parse status
"""
import csv
import datetime as dt
import html
import json
import os
import re
import subprocess
import sys
import time

from px_common import CACHE_DIR, DATA_DIR, STOCK_SYMBOLS, USER_AGENT, fmt, write_csv

BASE = "https://companiesmarketcap.com"
PAUSE = 2.0   # seconds between calls (brief: at least 1.5)
CMC_DIR = os.path.join(CACHE_DIR, "cmc")

# first slug = the obvious form; the others are fall-backs tried only if the first one fails
SLUGS = {
    "IBM": ["ibm"], "INTC": ["intel"], "MSFT": ["microsoft"], "AAPL": ["apple"], "HPQ": ["hp", "hp-inc"],
    "ORCL": ["oracle"], "CSCO": ["cisco"], "AMZN": ["amazon"], "GOOGL": ["alphabet-google", "alphabet"],
    "QCOM": ["qualcomm"], "NOK": ["nokia"], "BB": ["blackberry"], "TSM": ["tsmc"],
    "META": ["meta-platforms", "facebook"], "NFLX": ["netflix"], "SNAP": ["snap", "snapchat"], "NVDA": ["nvidia"],
    "AVGO": ["broadcom"], "AMD": ["amd"], "MU": ["micron-technology", "micron"], "CRM": ["salesforce"],
    "ADBE": ["adobe"], "NOW": ["servicenow"], "PLTR": ["palantir", "palantir-technologies"], "CRWV": ["coreweave"],
    "VST": ["vistra", "vistra-energy"], "CEG": ["constellation-energy", "constellation-energy-group"],
    "GEV": ["ge-vernova"], "VRT": ["vertiv", "vertiv-holdings"], "ANET": ["arista-networks", "arista"],
    "DELL": ["dell", "dell-technologies"], "ASML": ["asml"], "GLW": ["corning"], "ERIC": ["ericsson"],
    "EBAY": ["ebay"], "TXN": ["texas-instruments"], "SMCI": ["super-micro-computer", "supermicro"],
    "ARM": ["arm-holdings", "arm"], "APP": ["applovin"],
}
TICKER_ALIASES = {"GOOGL": {"GOOGL", "GOOG"}}   # tickers accepted in the page title
MONTHS = {m: i + 1 for i, m in enumerate(["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"])}
UNIT = {"T": 1e12, "B": 1e9, "M": 1e6, "K": 1e3, "TRILLION": 1e12, "BILLION": 1e9, "MILLION": 1e6, "THOUSAND": 1e3}
_last_call = [0.0]


def text_of(fragment):
    return re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]+>", " ", fragment))).strip()


def fetch(url, out):
    """GET url -> out (cached). Returns (http_code, effective_url, from_cache)."""
    info_path = out + ".fetchinfo"
    if os.path.exists(out) and os.path.exists(info_path):
        info = json.load(open(info_path))
        return info["http_code"], info["effective_url"], True
    wait = PAUSE - (time.time() - _last_call[0])
    if wait > 0:
        time.sleep(wait)
    p = subprocess.run(["curl", "-sS", "-L", "-m", "60", "-A", USER_AGENT, "-o", out, "-w", "%{http_code} %{url_effective}", url],
                       capture_output=True, text=True)
    _last_call[0] = time.time()
    parts = (p.stdout or "").split()
    code = parts[0] if parts else "curl_error"
    eff = parts[1] if len(parts) > 1 else ""
    if code != "curl_error":   # cache every definite answer (also 404) so that we never ask twice
        json.dump({"url": url, "http_code": code, "effective_url": eff,
                   "fetched_at_utc": dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")}, open(info_path, "w"))
    return code, eff, False


def page_title(t):
    m = re.search(r"<title>(.*?)</title>", t, re.S)
    return text_of(m.group(1)) if m else ""


def money(s):
    """'$516.34 B' / '$1.2 Trillion' -> float USD (None if it cannot be read)."""
    m = re.search(r"(-?)\$\s*([\d,]+(?:\.\d+)?)\s*([A-Za-z]+)?", s)
    if not m:
        return None
    unit = UNIT.get((m.group(3) or "").upper(), 1.0 if not m.group(3) else None)
    if unit is None:
        return None
    return (-1 if m.group(1) else 1) * float(m.group(2).replace(",", "")) * unit


def number(s):
    s = s.strip().replace(",", "")
    try:
        return float(s)
    except ValueError:
        return None


def year_table(t, heading_regex):
    """Rows [(year, raw_value_text)] of the first table that follows the given heading."""
    m = re.search(heading_regex + r".*?<table.*?</table>", t, re.S | re.I)
    if not m:
        return None
    return [(int(y), text_of(v)) for y, v in re.findall(r"<tr[^>]*>\s*<td[^>]*>\s*(\d{4})\s*</td>\s*<td[^>]*>(.*?)</td>", m.group(0), re.S)]


def chart_series(t, key):
    """The series embedded for the page chart: [(date, value)]."""
    m = re.search(r"data\s*=\s*(\[\{.*?\}\])\s*;", t, re.S)
    if not m:
        return []
    try:
        arr = json.loads(m.group(1))
    except ValueError:
        return []
    return [(dt.datetime.fromtimestamp(x["d"], dt.timezone.utc).date().isoformat(), x.get(key))
            for x in arr if x.get(key) is not None and "d" in x]


def stated_date(t):
    """'On Dec 20th, 2026 the market cap of X was reported to be' -> '2026-12-20' (None if absent)."""
    m = re.search(r"On ([A-Z][a-z]{2})[a-z]* (\d{1,2})(?:st|nd|rd|th)?,? (\d{4}) the market cap", text_of(t))
    if m and m.group(1) in MONTHS:
        return f"{int(m.group(3)):04d}-{MONTHS[m.group(1)]:02d}-{int(m.group(2)):02d}"
    return None


def main():
    os.makedirs(CMC_DIR, exist_ok=True)
    parse_only = "--parse-only" in sys.argv
    log, cap_rows, latest_rows, val_rows, val_latest, cap_pts, val_pts = [], [], [], [], [], [], []
    for sym in STOCK_SYMBOLS:
        ok_slug, mc_text, title = None, None, ""
        for slug in SLUGS[sym]:
            url = f"{BASE}/{slug}/marketcap/"
            out = os.path.join(CMC_DIR, f"{slug}__marketcap.html")
            if parse_only and not os.path.exists(out):
                continue
            code, eff, cached = fetch(url, out)
            t = open(out, errors="ignore").read() if os.path.exists(out) else ""
            title = page_title(t)
            tick = re.search(r"\(([A-Z0-9.\-]+)\)\s*-\s*Market cap", title)
            good = (code == "200" and f"/{slug}/" in eff and tick is not None
                    and tick.group(1) in TICKER_ALIASES.get(sym, {sym}))
            log.append([sym, "marketcap", slug, url, code, "ok" if good else f"rejected (title: {title[:60]!r})", ""])
            if good:
                ok_slug, mc_text = slug, t
                break
        if not ok_slug:
            print(f"{sym:6s} FAILED: no working slug among {SLUGS[sym]}", flush=True)
            continue
        src = f"{BASE}/{ok_slug}/marketcap/"
        info = json.load(open(os.path.join(CMC_DIR, f"{ok_slug}__marketcap.html.fetchinfo")))
        # --- market cap page
        rows = year_table(mc_text, r"End of year Market Cap") or []
        m = re.search(r"Market cap:\s*(-?\$\s*[\d.,]+\s*[A-Za-z]+)\s*USD", text_of(mc_text))
        current = money(m.group(1)) if m else None
        asof = stated_date(mc_text)
        m2 = re.search(r"As of ([A-Z][a-z]+ \d{4})", text_of(mc_text))
        asof_month = m2.group(1) if m2 else ""
        pts = chart_series(mc_text, "m")
        unit_ok = ""
        if pts and current:
            unit_ok = "yes" if abs(pts[-1][1] * 1e5 / current - 1) < 0.02 else f"NO (last chart point {pts[-1][1] * 1e5:.4g})"
        cur_year = int((asof or info["fetched_at_utc"])[:4])
        n_ok = 0
        for y, raw in rows:
            v = money(raw)
            note = f"current year, not a year-end value: as of {asof or asof_month}" if y == cur_year else ""
            if v is None:
                note = (note + "; " if note else "") + f"unreadable value {raw!r}"
            else:
                n_ok += 1
            cap_rows.append([sym, y, fmt(v, 6), src, note])
        cap_pts += [[sym, d, fmt(v * 1e5, 8)] for d, v in pts]
        log[-1][6] = f"year rows={n_ok} chart points={len(pts)} unit check={unit_ok}"
        # --- P/E and P/S pages
        ratios, cur_ratio, ratio_src = {}, {}, {}
        for metric, path, head in (("pe", "pe-ratio", r"PE ratio at the end of each year"),
                                   ("ps", "ps-ratio", r"PS ratio at the end of each year")):
            url = f"{BASE}/{ok_slug}/{path}/"
            out = os.path.join(CMC_DIR, f"{ok_slug}__{path}.html")
            if parse_only and not os.path.exists(out):
                log.append([sym, path, ok_slug, url, "", "not fetched", ""])
                continue
            code, eff, cached = fetch(url, out)
            t = open(out, errors="ignore").read() if os.path.exists(out) else ""
            if code != "200" or f"/{path}/" not in eff:
                log.append([sym, path, ok_slug, url, code, "failed (HTTP status or redirect)", ""])
                continue
            tab = year_table(t, head)
            series = chart_series(t, "v")
            tx = text_of(t)
            mh = re.search(r"P/[ES] ratio as of ([A-Z][a-z]+ \d{4}) \(TTM\):\s*(\S+)", tx)      # value in the page heading
            ms = re.search(r"current price-to-(?:earnings|sales) ratio \(TTM\) is\s*(\S+)", tx)    # value in the first sentence
            cur_ratio[metric] = (number(mh.group(2)) if mh else None, mh.group(1) if mh else "", number(ms.group(1)) if ms else None)
            if tab is None:
                log.append([sym, path, ok_slug, url, code, "no year-end table on page", f"chart points={len(series)}"])
            else:
                bad = 0
                for y, raw in tab:
                    v = number(raw)
                    bad += v is None
                    ratios.setdefault(y, {})[metric] = v
                    if v is None:                       # the vendor prints '> 1000', '< -1000' or 'N/A'
                        ratios[y].setdefault("notes", []).append(f"{metric} shown as '{raw}'")
                ratio_src[metric] = url
                log.append([sym, path, ok_slug, url, code, "ok", f"year rows={len(tab)} not numeric={bad} chart points={len(series)}"])
            val_pts += [[sym, metric, d, fmt(v, 6)] for d, v in series]
        for y in sorted(ratios, reverse=True):
            notes = list(ratios[y].get("notes", []))
            if y == cur_year:
                notes.append("current year: latest data point so far, not a year-end value")
            val_rows.append([sym, y, fmt(ratios[y].get("pe"), 6), fmt(ratios[y].get("ps"), 6),
                             ratio_src.get("pe", ""), ratio_src.get("ps", ""), "; ".join(notes)])
        pe, ps = cur_ratio.get("pe", (None, "", None)), cur_ratio.get("ps", (None, "", None))
        differ = lambda a, b: "yes" if a and b and abs(a / b - 1) > 0.05 else ""
        val_latest.append([sym, fmt(pe[0], 6), fmt(pe[2], 6), fmt(ps[0], 6), fmt(ps[2], 6), pe[1] or ps[1],
                           differ(pe[0], pe[2]), differ(ps[0], ps[2]), info["fetched_at_utc"]])
        latest_rows.append([sym, fmt(current, 6), asof or "", src, asof_month, title.split(" - ")[0], unit_ok, info["fetched_at_utc"]])
        print(f"{sym:6s} {ok_slug:22s} cap rows={n_ok:3d} current={current / 1e9 if current else float('nan'):9.2f} B as of {asof} "
              f"pe rows={sum(1 for y in ratios if ratios[y].get('pe') is not None):3d} "
              f"ps rows={sum(1 for y in ratios if ratios[y].get('ps') is not None):3d}", flush=True)
    # The vendor's historical P/E is built on dividend-ADJUSTED prices (shown by check_vendor_pe_bias.py against SEC EPS), so it
    # is too low for past years of dividend payers. Restated here on the actual price: P/E x (close / adjclose) of that December.
    factor = {}
    prices_path = os.path.join(DATA_DIR, "prices_monthly.csv")
    if os.path.exists(prices_path):
        for r in csv.DictReader(open(prices_path)):
            if r["month"].endswith("-12"):
                factor[(r["symbol"], int(r["month"][:4]))] = float(r["close"]) / float(r["adjclose"])
    for row in val_rows:
        f = factor.get((row[0], row[1]))
        row += [fmt(f, 6) if f else "", fmt(float(row[2]) * f, 4) if (f and row[2] != "") else ""]
    write_csv(os.path.join(DATA_DIR, "marketcap_yearend.csv"), ["symbol", "year", "marketcap_usd", "source_url", "note"], cap_rows)
    write_csv(os.path.join(DATA_DIR, "marketcap_latest.csv"),
              ["symbol", "marketcap_usd", "as_of_date", "source_url", "as_of_month_on_page", "name_on_page",
               "chart_unit_check", "fetched_at_utc"], latest_rows)
    write_csv(os.path.join(DATA_DIR, "valuation_yearend.csv"),
              ["symbol", "year", "pe", "ps", "pe_source_url", "ps_source_url", "note",
               "yahoo_close_over_adjclose_dec", "pe_restated_on_unadjusted_price"], val_rows)
    write_csv(os.path.join(DATA_DIR, "valuation_latest.csv"),
              ["symbol", "pe_ttm_heading", "pe_ttm_sentence", "ps_ttm_heading", "ps_ttm_sentence", "heading_as_of",
               "pe_heading_vs_sentence_differ", "ps_heading_vs_sentence_differ", "fetched_at_utc"], val_latest)
    write_csv(os.path.join(DATA_DIR, "marketcap_history_points.csv"), ["symbol", "date", "marketcap_usd"], cap_pts)
    write_csv(os.path.join(DATA_DIR, "valuation_history_points.csv"), ["symbol", "metric", "date", "value"], val_pts)
    write_csv(os.path.join(DATA_DIR, "marketcap_fetch_log.csv"), ["symbol", "page", "slug", "url", "http_code", "status", "detail"], log)
    bad = [r for r in log if r[5] != "ok"]
    print(f"\ncompanies with market-cap data: {len(latest_rows)} / {len(STOCK_SYMBOLS)}; pages not ok: {len(bad)}")
    for r in bad:
        print("  ", r[0], r[1], r[2], r[4], r[5])


if __name__ == "__main__":
    main()
