#!/usr/bin/env python3
"""Part 4 - "dead money" episodes: long or deep drawdowns from a month-end all-time high.

Method (applied separately to the total-return basis `adjclose` and to the price basis `close`)
  * Walk the monthly series. A month that sets (or equals) the all-time high is a peak candidate.
  * An episode opens at the first month-end below the standing all-time high and stays open until the first
    month-end at or above that peak value (= recovery). So episodes never overlap: everything that happens
    while the old peak is not regained (several troughs, failed rallies) belongs to ONE episode.
  * trough = lowest month-end inside the episode; max drawdown = trough / peak - 1.
  * Dead money = max drawdown <= -50%  OR  peak -> recovery >= 60 months
    (not recovered yet: peak -> last trade date >= 5.0 years).
  * S&P 500 total return over the same span = SPXTR_SPLICED[end] / SPXTR_SPLICED[peak], end = recovery month or latest.
Month-end data only: intra-month highs and lows are not seen, so drawdowns are somewhat smaller than on daily data.
The first bar of a series counts as an all-time high (flag peak_is_first_bar): for an IPO this is the first
month-end close, not the IPO price or the first-day high.

Needs data/prices_monthly.csv, data/prices_meta.csv, data/spxtr_spliced_monthly.csv.

Rows asked for by name (REQUESTED below): for each "symbol + year" the script takes the highest month-end of that
calendar year (both bases) and measures the drawdown and the recovery FROM THAT MONTH, whether or not it was an
all-time high and whether or not it meets the thresholds; the row says which of the two applies.

Outputs: data/dead_money_episodes.csv, data/dead_money_episodes.md, data/drawdown_episodes_all.csv,
         data/dead_money_requested_peaks.csv
"""
import datetime as dt
import os

from px_common import (DATA_DIR, SPLICED, STOCK_SYMBOLS, fmt, load_meta, load_prices, load_spliced, m2i,
                       month_end_date, write_csv)

DD_THRESHOLD = -0.50
MONTHS_THRESHOLD = 60
CATALOGUE_DD = -0.20          # drawdown_episodes_all.csv keeps every episode at least this deep (or >= 3 years long)
REQUESTED = [  # symbol, peak named in the brief, first and last month searched for the month-end high
    ("MSFT", "1999-12", "1999-01", "1999-12"), ("CSCO", "2000-03", "2000-01", "2000-12"),
    ("INTC", "2000-08", "2000-01", "2000-12"), ("ORCL", "2000-08", "2000-01", "2000-12"),
    ("QCOM", "1999-12", "1999-01", "1999-12"), ("NOK", "2000", "2000-01", "2000-12"),
    ("AMZN", "1999-12", "1999-01", "1999-12"), ("AMZN", "1999-12 (that exact month)", "1999-12", "1999-12"),
    ("IBM", "1973 (Nifty Fifty)", "1972-07", "1973-12"),
    ("IBM", "1987", "1987-01", "1987-12"), ("IBM", "2013", "2013-01", "2013-12"),
    ("AAPL", "1991 (searched 1991-92)", "1991-01", "1992-12"), ("AAPL", "2000", "2000-01", "2000-12"),
    ("AAPL", "2012", "2012-01", "2012-12"),
    ("NVDA", "2001/2002", "2001-01", "2002-12"), ("NVDA", "2007", "2007-01", "2007-12"), ("NVDA", "2021", "2021-01", "2021-12"),
    ("META", "2021", "2021-01", "2021-12"), ("NFLX", "2011", "2011-01", "2011-12"), ("NFLX", "2021", "2021-01", "2021-12"),
    ("GLW", "2000", "2000-01", "2000-12"), ("ERIC", "2000", "2000-01", "2000-12"), ("BB", "2008", "2008-01", "2008-12"),
    ("SNAP", "2021", "2021-01", "2021-12"), ("HPQ", "2000", "2000-01", "2000-12"), ("TXN", "2000", "2000-01", "2000-12"),
    ("AMD", "2000", "2000-01", "2000-12"), ("AMD", "2006", "2006-01", "2006-12"), ("MU", "2000", "2000-01", "2000-12"),
]
REQ_HEADER = ["symbol", "requested_peak", "basis", "peak_month", "peak_value", "is_all_time_high", "prior_ath_month",
              "pct_below_prior_ath", "trough_month", "max_drawdown_pct", "recovery_month", "pct_below_peak_latest",
              "end_month", "years_peak_to_end", "spx_tr_multiple_same_span", "meets_dead_money_rule", "qualifies_by", "as_of_date"]
HEADER = ["symbol", "kind", "basis", "peak_month", "peak_value", "trough_month", "trough_value", "max_drawdown_pct",
          "months_peak_to_trough", "status", "recovery_month", "pct_below_peak_latest", "end_month",
          "months_peak_to_end", "years_peak_to_end", "dead_money", "qualifies_by", "spx_tr_multiple_same_span",
          "spx_tr_cagr_pct_same_span", "own_multiple_same_span", "peak_is_first_bar", "as_of_date"]


def find_episodes(values):
    """[(peak_index, trough_index, recovery_index or None)] for a list of month-end values."""
    eps, peak, cur = [], 0, None
    for i in range(1, len(values)):
        v = values[i]
        if cur is None:
            if v < values[peak]:
                cur = [peak, i]
            else:
                peak = i                      # new (or equal) all-time high
        elif v >= values[cur[0]]:
            eps.append((cur[0], cur[1], i))   # old peak regained
            cur, peak = None, i
        elif v < values[cur[1]]:
            cur[1] = i
    if cur is not None:
        eps.append((cur[0], cur[1], None))
    return eps


def build():
    px, meta, spx = load_prices(), load_meta(), load_spliced()
    latest = max(spx)
    jobs = [(s, "stock", "total_return", {m: v[1] for m, v in px[s].items()}) for s in STOCK_SYMBOLS if s in px]
    jobs += [(s, "stock", "price", {m: v[0] for m, v in px[s].items()}) for s in STOCK_SYMBOLS if s in px]
    jobs += [(SPLICED, "index", "total_return", spx)]
    jobs += [(s, "index", "price", {m: v[0] for m, v in px[s].items()}) for s in ("^GSPC", "^IXIC", "^NDX")]
    rows = []
    for sym, kind, basis, ser in jobs:
        months = sorted(ser)
        assert [m2i(m) for m in months] == list(range(m2i(months[0]), m2i(months[-1]) + 1)), f"gap in {sym}"
        vals = [ser[m] for m in months]
        asof = meta[sym if sym != SPLICED else "^SP500TR"]["last_trade_date_exchange_tz"]
        for p, t, r in find_episodes(vals):
            end = r if r is not None else len(vals) - 1
            dd = vals[t] / vals[p] - 1
            d0 = month_end_date(months[p])
            d1 = dt.date.fromisoformat(asof) if months[end] == latest else month_end_date(months[end])
            years = (d1 - d0).days / 365.25
            n_months = end - p
            long_enough = n_months >= MONTHS_THRESHOLD if r is not None else years >= 5.0
            why = [w for w, ok in (("drawdown>=50%", dd <= DD_THRESHOLD), ("duration>=5y", long_enough)) if ok]
            if not why and dd > CATALOGUE_DD and n_months < 36:
                continue
            smult = spx[months[end]] / spx[months[p]] if months[p] in spx and months[end] in spx else None
            rows.append({
                "symbol": sym, "kind": kind, "basis": basis, "peak_month": months[p], "peak_value": fmt(vals[p], 8),
                "trough_month": months[t], "trough_value": fmt(vals[t], 8), "max_drawdown_pct": f"{dd * 100:.1f}",
                "months_peak_to_trough": t - p, "status": "recovered" if r is not None else "not recovered",
                "recovery_month": months[r] if r is not None else "not recovered",
                "pct_below_peak_latest": "" if r is not None else f"{(vals[-1] / vals[p] - 1) * 100:.1f}",
                "end_month": months[end], "months_peak_to_end": n_months, "years_peak_to_end": f"{years:.2f}",
                "dead_money": "yes" if why else "no", "qualifies_by": " + ".join(why),
                "spx_tr_multiple_same_span": fmt(smult, 6) if smult else "",
                "spx_tr_cagr_pct_same_span": f"{(smult ** (1 / years) - 1) * 100:.2f}" if smult and years > 0 else "",
                "own_multiple_same_span": fmt(vals[end] / vals[p], 6), "peak_is_first_bar": "yes" if p == 0 else "",
                "as_of_date": asof,
            })
    return rows, latest


def build_requested():
    """Drawdown and recovery measured from the highest month-end of the year named in the brief."""
    px, meta, spx = load_prices(), load_meta(), load_spliced()
    latest = max(spx)
    out = []
    for sym, label, w0, w1 in REQUESTED:
        asof = meta[sym]["last_trade_date_exchange_tz"]
        for basis, k in (("total_return", 1), ("price", 0)):
            months = sorted(px[sym])
            vals = [px[sym][m][k] for m in months]
            cand = [i for i, m in enumerate(months) if w0 <= m <= w1]
            if not cand:
                continue
            p = max(cand, key=lambda i: vals[i])
            t, r = p, None
            for i in range(p + 1, len(vals)):
                if vals[i] >= vals[p]:
                    r = i
                    break
                if vals[i] < vals[t]:
                    t = i
            end = r if r is not None else len(vals) - 1
            prior = max(range(p + 1), key=lambda i: vals[i])
            is_ath = vals[p] >= vals[prior]
            dd = vals[t] / vals[p] - 1
            d1 = dt.date.fromisoformat(asof) if months[end] == latest else month_end_date(months[end])
            years = (d1 - month_end_date(months[p])).days / 365.25
            long_enough = (end - p) >= MONTHS_THRESHOLD if r is not None else years >= 5.0
            why = [w for w, ok in (("drawdown>=50%", dd <= DD_THRESHOLD), ("duration>=5y", long_enough)) if ok]
            smult = spx[months[end]] / spx[months[p]] if months[p] in spx else None
            out.append({
                "symbol": sym, "requested_peak": label, "basis": basis, "peak_month": months[p], "peak_value": fmt(vals[p], 8),
                "is_all_time_high": "yes" if is_ath else "no", "prior_ath_month": "" if is_ath else months[prior],
                "pct_below_prior_ath": "" if is_ath else f"{(vals[p] / vals[prior] - 1) * 100:.1f}",
                "trough_month": months[t], "max_drawdown_pct": f"{dd * 100:.1f}",
                "recovery_month": months[r] if r is not None else "not recovered",
                "pct_below_peak_latest": "" if r is not None else f"{(vals[-1] / vals[p] - 1) * 100:.1f}",
                "end_month": months[end], "years_peak_to_end": f"{years:.2f}",
                "spx_tr_multiple_same_span": fmt(smult, 6) if smult else "",
                "meets_dead_money_rule": "yes" if why else "no", "qualifies_by": " + ".join(why), "as_of_date": asof})
    return out


def md_requested(req):
    out = ["| Symbol | Peak asked for | Basis | Month-end high found | All-time high then? | Trough month | Max drawdown | Recovery month | Years | Now vs peak | S&P 500 TR multiple, same span | Meets the rule? |",
           "|---|---|---|---|---|---|---:|---|---:|---:|---:|---|"]
    for r in req:
        ath = "yes" if r["is_all_time_high"] == "yes" else f"no ({r['pct_below_prior_ath']}% vs {r['prior_ath_month']})"
        out.append(f"| {r['symbol']} | {r['requested_peak']} | {'TR' if r['basis'] == 'total_return' else 'price'} | {r['peak_month']} | {ath} | "
                   f"{r['trough_month']} | {float(r['max_drawdown_pct']):.1f}% | {r['recovery_month']} | {float(r['years_peak_to_end']):.1f} | "
                   f"{r['pct_below_peak_latest'] + '%' if r['pct_below_peak_latest'] else ''} | {fx(r['spx_tr_multiple_same_span'])} | "
                   f"{'yes: ' + r['qualifies_by'] if r['meets_dead_money_rule'] == 'yes' else 'no'} |")
    return out


def fx(x):
    if x in ("", None):
        return ""
    x = float(x)
    return f"{x:,.0f}x" if x >= 1000 else f"{x:.1f}x" if x >= 10 else f"{x:.2f}x"


def md_table(rows):
    out = ["| Symbol | Peak month | Trough month | Max drawdown | Recovery month | Years peak -> recovery (or latest) | Now vs peak | S&P 500 TR multiple, same span | Qualifies by | Note |",
           "|---|---|---|---:|---|---:|---:|---:|---|---|"]
    for r in rows:
        out.append(f"| {r['symbol']} | {r['peak_month']} | {r['trough_month']} | {float(r['max_drawdown_pct']):.1f}% | {r['recovery_month']} | "
                   f"{float(r['years_peak_to_end']):.1f} | {r['pct_below_peak_latest'] + '%' if r['pct_below_peak_latest'] else ''} | "
                   f"{fx(r['spx_tr_multiple_same_span'])} | {r['qualifies_by']} | {'peak = first bar of the series' if r['peak_is_first_bar'] else ''} |")
    return out


def main():
    rows, latest = build()
    asof = rows[0]["as_of_date"]
    dead = [r for r in rows if r["dead_money"] == "yes"]
    write_csv(os.path.join(DATA_DIR, "dead_money_episodes.csv"), HEADER, [[r[h] for h in HEADER] for r in dead])
    write_csv(os.path.join(DATA_DIR, "drawdown_episodes_all.csv"), HEADER, [[r[h] for h in HEADER] for r in rows])
    src = (f"Source: Yahoo Finance chart API monthly bars; S&P 500 TR = `SPXTR_SPLICED`. Latest bar {latest}, **as of the {asof} close**. "
           "[INFERENCE: computed from Yahoo adjusted prices].")
    out = ["# Dead-money episodes - deep or long drawdowns from a month-end all-time high", "",
           src + " Generated by `tools/build_dead_money.py`; full detail (peak/trough values, months, S&P CAGR) in `dead_money_episodes.csv`; "
           "every drawdown of 20% or more (also those below the thresholds) in `drawdown_episodes_all.csv`.", "",
           "Rule: an episode runs from a month-end all-time high until the first month-end at or above that value. It is listed when the "
           "maximum drawdown was 50% or more OR peak-to-recovery took 5 years or more (not recovered: 5 years or more so far). "
           "Month-end closes only (intra-month extremes are not seen). 'Now vs peak' is filled only for episodes that have not recovered.", ""]
    for basis, title in (("total_return", "Total-return basis (`adjclose`: dividends reinvested)"), ("price", "Price basis (`close`: no dividends)")):
        for kind, label in (("stock", "stocks"), ("index", "indexes, for reference")):
            sel = [r for r in dead if r["basis"] == basis and r["kind"] == kind]
            if not sel:
                continue
            out += [f"## {title} - {label} ({len(sel)} episodes)", "", src, ""] + md_table(sel) + [""]
    req = build_requested()
    write_csv(os.path.join(DATA_DIR, "dead_money_requested_peaks.csv"), REQ_HEADER, [[r[h] for h in REQ_HEADER] for r in req])
    out += ["## Rows asked for by name - measured from the highest month-end of the year that was named", "",
            src + " Each row starts at the highest month-end close of the named year, whether or not that month was an all-time high "
            "and whether or not the episode meets the rule (last column). Where 'All-time high then?' is 'no', the month sits inside a "
            "longer episode of the tables above (the percentage is the gap to the earlier, still unrecovered all-time high). "
            "ADBE, CRM and EBAY were named without a year: all their qualifying episodes are in the tables above.", ""] + md_requested(req) + [""]
    with open(os.path.join(DATA_DIR, "dead_money_episodes.md"), "w") as f:
        f.write("\n".join(out) + "\n")
    for basis in ("total_return", "price"):
        sel = [r for r in dead if r["basis"] == basis and r["kind"] == "stock"]
        print(f"{basis:12s}: {len(sel)} dead-money episodes for {len({r['symbol'] for r in sel})} stocks; "
              f"not recovered: {sum(1 for r in sel if r['status'] != 'recovered')}")
    print(f"requested peaks: {len(req)} rows; not an all-time high: "
          f"{sorted({(r['symbol'], r['requested_peak'], r['basis'][:5]) for r in req if r['is_all_time_high'] == 'no'})}")
    print(f"catalogue (all drawdowns >=20% or >=3y): {len(rows)} rows; md lines: {len(out)}; as of {asof}")


if __name__ == "__main__":
    main()
