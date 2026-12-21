# Stock-price and total-return dataset: 50 years of tech leaders

**Data note, no opinions.** Latest prices: **close of Friday 2026-12-18** (downloaded 2026-12-21, before the US market opened). Built by the scripts in `tools/`; every number below is read from the CSV files in `data/` by `tools/build_note.py`.

Labels: [FACT] = taken directly from the named source; [INFERENCE] = arithmetic on source data (method in section 2); nothing here is an opinion. Primary / secondary status of each source is in section 1.

## 0. Files

| File (in `data/`) | Content |
|---|---|
| `prices_monthly.csv`, `prices_meta.csv`, `dividends.csv`, `splits.csv` | Monthly `close` (split-adjusted) and `adjclose` (split- and dividend-adjusted) for 39 stocks and 4 indexes; first/last month, last trade time and checks per symbol; dividend and split events |
| `sp500_annual_total_return_damodaran.csv`, `spxtr_spliced_monthly.csv`, `spxtr_splice_diagnostics.csv`, `spxtr_crosscheck.csv` | Damodaran annual S&P 500 returns 1928-2025; the spliced monthly S&P 500 total-return index `SPXTR_SPLICED` (1960-12 onward); year-by-year and multi-year comparisons |
| `returns_by_window.csv`, `returns_by_window.md` | Part 3: every stock and index in 20 windows (one sorted table per window in the `.md`) |
| `dead_money_episodes.csv`, `dead_money_episodes.md`, `dead_money_requested_peaks.csv`, `drawdown_episodes_all.csv` | Part 4: qualifying episodes on both bases; the rows asked for by name; the catalogue of every drawdown of 20% or more |
| `marketcap_yearend.csv`, `marketcap_latest.csv`, `marketcap_history_points.csv`, `valuation_yearend.csv`, `valuation_latest.csv`, `valuation_history_points.csv`, `marketcap_fetch_log.csv` | Part 5 (SECONDARY): year-end market cap, P/E, P/S; current values; the series behind the vendor's charts; fetch log |
| `verification_report.md`, `vendor_pe_bias_check.csv` | Part 6: spot checks, series checks, cross-source checks; test of the vendor's P/E against SEC EPS |

Scripts (`tools/`, run in this order): `build_prices.py`, `build_spx_spliced.py`, `build_returns.py`, `build_dead_money.py`, `build_marketcap.py`, `check_vendor_pe_bias.py`, `verify_dataset.py`, `build_note.py` (shared helpers: `px_common.py`). Raw downloads are cached outside the repository; with an empty cache the scripts download again (prices will then be newer).

## 1. Sources

| # | Source | Used for | URL form | Accessed (UTC) | Status |
|---:|---|---|---|---|---|
| 1 | Yahoo Finance chart API | Monthly prices, dividends, splits, last trade time (43 symbols) | `https://query1.finance.yahoo.com/v8/finance/chart/<SYMBOL>?period1=-315619200&period2=1900000000&interval=1mo&events=div%2Csplits` | 2026-12-21 07:27-07:33 | Market-data vendor. Main source for prices; `adjclose` is the vendor's own calculation |
| 1b | Same API, daily bars | Months before 1985 for 10 symbols (see section 2) | same, with `period2=478483200&interval=1d` | 2026-12-21 07:36-07:39 | as above |
| 2 | A. Damodaran, NYU Stern, "Historical Returns on Stocks, Bonds and Bills" | Annual S&P 500 return incl. dividends, 1928-2025 | `https://pages.stern.nyu.edu/~adamodar/New_Home_Page/datafile/histretSP.html` | 2026-12-21 07:25 | Academic secondary source |
| 3 | companiesmarketcap.com | Year-end and current market cap, P/E, P/S (119 pages) | `https://companiesmarketcap.com/<slug>/marketcap/`, `/pe-ratio/`, `/ps-ratio/` | 2026-12-21 07:25-07:32 | **SECONDARY** (data vendor) |
| 4 | SEC EDGAR XBRL API | Only for the check of the vendor's P/E (EPS and revenue of INTC, MSFT) | `https://data.sec.gov/api/xbrl/companyconcept/CIK##########/us-gaap/<Tag>.json` | 2026-12-21 | **Primary** (company filings) |

No exchange or company filing was used for prices. Where two sources overlap they are compared in section 7.

## 2. Method and known approximations

1. **Monthly bars.** One bar per calendar month (exchange time zone). `close` = last close of the month, adjusted for splits but not for dividends (price basis). `adjclose` = also adjusted for dividends (total-return basis); its level is relative to the download date, so only ratios are meaningful. The last bar is labelled 2026-12 and holds the 2026-12-18 close (`meta.regularMarketTime`), not a month-end.
2. **History before 1985.** [FACT, observed 2026-12-21] The `interval=1mo` request returned no bar before 1985-01 for 10 symbols although their first trade date is earlier (^GSPC, ^IXIC, INTC, AAPL, HPQ, AMD, MU, GLW, ERIC, TXN); IBM came back complete from 1962-01. For these symbols the months before 1985-01 are the last daily bar of each month from a second request (source 1b). In the overlap months 1985-01 and 1985-02 the daily and monthly values agree to 6 digits for `close` and `adjclose` (column `pre1985_backfill` in `prices_meta.csv`). Column `source_interval` in `prices_monthly.csv` marks these rows `1d`.
3. **First month per stock** (first month-end close on Yahoo, which is not the IPO price): IBM 1962-01, INTC 1980-03, MSFT 1986-03, AAPL 1980-12, HPQ 1962-01, ORCL 1986-03, CSCO 1990-02, AMZN 1997-05, GOOGL 2004-08, QCOM 1991-12, NOK 1994-07, BB 1999-02, TSM 1997-10, META 2012-05, NFLX 2002-05, SNAP 2017-03, NVDA 1999-01, AVGO 2009-08, AMD 1980-03, MU 1984-06, CRM 2004-06, ADBE 1986-08, NOW 2012-06, PLTR 2020-09, CRWV 2025-03, VST 2016-10, CEG 2022-01, GEV 2024-03, VRT 2018-08, ANET 2014-06, DELL 2016-08, ASML 1995-03, GLW 1981-12, ERIC 1981-08, EBAY 1998-09, TXN 1972-06, SMCI 2007-03, ARM 2023-09, APP 2021-04.
4. **S&P 500 total return, `SPXTR_SPLICED`.** From 1988-01: `^SP500TR` unchanged. Before 1988: `^GSPC` month-end price changes, scaled inside each calendar year so that the calendar-year total return equals Damodaran's figure (the year's dividend return is spread evenly over 12 months: `TR[m] = TR[prev Dec] x P[m]/P[prev Dec] x f^m`, `f = ((1+R_Damodaran)/(P[Dec]/P[prev Dec]))^(1/12)`). **Monthly values before 1988 are therefore an approximation; only December-to-December comparisons before 1988 are exact to Damodaran.** The series starts 1960-12.
5. **Splice.** `^SP500TR` has no 1987-12 value on Yahoo, so January 1988 is bridged with the same formula (1988 factor). Resulting 1987-12 level 246.72 vs `^GSPC` close 247.08; the spliced calendar-1988 return is +16.78% vs Damodaran +16.54% [INFERENCE]. A window that crosses 1987-12 carries this difference of about 0.2%.
6. **Damodaran vs the index.** Calendar years 1989-2025: `^SP500TR` minus Damodaran = +0.13 pp on average (range -0.45 to +0.52) [INFERENCE]. If the same gap held before 1988, the pre-1988 benchmark is slightly too low and pre-1988 excess returns of stocks slightly too high (order of 0.1-0.2 pp a year). Not corrected.
7. **Windows (section 3).** From the close of the start month to the close of the end month. TR multiple = `adjclose_end / adjclose_start`; price-only multiple = `close_end / close_start`. CAGR = multiple^(1/years) - 1 with years = calendar days between the two month-ends / 365.25 (the latest bar uses its trade date). Excess CAGR = stock CAGR minus `SPXTR_SPLICED` CAGR over the same months, in percentage points. Relative multiple = stock multiple / index multiple. `partial_from`: the stock was not listed at the window start but covers at least half of the window; it is then measured from its first month and the index over the same months. Less than half: blank.
8. **Dead money (section 4).** An episode starts at a month-end all-time high and ends at the first month-end at or above that value, so episodes cannot overlap. Listed when the maximum drawdown is 50% or more, or peak-to-recovery is 5 years or more (not recovered: 5 years so far). Month-end closes only: intra-month highs and lows are not seen. The first bar of a series counts as a high.
9. **Indexes.** `^IXIC`, `^NDX` and `^GSPC` are price-only (no dividends); they are shown with price multiples and are not compared with the total-return benchmark.
10. **Vendor data (sections 5-6).** Values as printed on the vendor's pages on the access date. [INFERENCE: year-end rows compared with the points of the vendor's own chart series] For companies whose fiscal quarters end in December, the "year-end" P/E and P/S equal the vendor's 12-31 point (P/E 298 of 298 rows, P/S 465 of 465). For the 10 companies with other fiscal quarters (ADBE, AVGO, BB, CRM, CSCO, DELL, HPQ, MU, NVDA, ORCL) the year-end P/S is the last fiscal-quarter-end point of the calendar year, dated October or November (220 of 220 rows), while the year-end P/E is that point re-priced to December (114 of 122 rows within 3% when re-priced with Yahoo `adjclose`). Its historical P/E is built on dividend-adjusted prices and is therefore too low for past years of dividend payers (shown in section 7); a restated value is given next to it.

## 3. Returns by window

Source: Yahoo Finance chart API monthly bars, latest bar = close of 2026-12-18; benchmark `SPXTR_SPLICED` (section 2). All cells [INFERENCE: computed from Yahoo adjusted prices]. **Cell = total-return multiple (excess CAGR vs S&P 500 total return, in percentage points)**; `*YYYY-MM` = partial window measured from that month (`partial_from`); `-` = no data. Sorted per-window tables with CAGR, relative multiple and price-only multiple: `data/returns_by_window.md`; full precision: `data/returns_by_window.csv`.

### 3a. Decades (as of 2026-12-18 for the last column)

| Symbol | Decade 1980s<br>1979-12 -> 1989-12 | Decade 1990s<br>1989-12 -> 1999-12 | Decade 2000s<br>1999-12 -> 2009-12 | Decade 2010s<br>2009-12 -> 2019-12 | Decade 2020s to date<br>2019-12 -> 2026-12 |
|---|---:|---:|---:|---:|---:|
| **S&P 500 TR** (benchmark) | **4.97x** (+17.4%/yr) | **5.33x** (+18.2%/yr) | **0.91x** (-0.9%/yr) | **3.57x** (+13.6%/yr) | **2.51x** (+14.1%/yr) |
| IBM | 2.20x (-9.2) | 5.83x (+1.1) | 1.35x (+4.0) | 1.37x (-10.3) | 2.87x (+2.2) |
| INTC | 3.35x (-5.2) *1980-03 | 38.9x (+26.0) | 0.56x (-4.6) | 4.00x (+1.3) | 1.11x (-12.5) |
| MSFT | - | 96.6x (+39.7) | 0.64x (-3.4) | 6.57x (+7.2) | 3.04x (+3.2) |
| AAPL | 2.11x (-7.2) *1980-12 | 3.12x (-6.2) | 8.20x (+24.4) | 11.2x (+13.8) | 4.78x (+11.1) |
| HPQ | 3.37x (-4.5) | 10.7x (+8.5) | 1.30x (+3.6) | 1.12x (-12.4) | 1.87x (-4.7) |
| ORCL | - | 48.5x (+29.2) | 0.88x (-0.3) | 2.45x (-4.2) | 2.51x (+0.1) |
| CSCO | - | 663x (+74.3) *1990-02 | 0.45x (-6.8) | 2.57x (-3.7) | 3.33x (+4.8) |
| AMZN | - | - | 1.77x (+6.8) | 13.7x (+16.4) | 2.86x (+2.2) |
| GOOGL | - | - | 6.06x (+37.9) *2004-08 | 4.32x (+2.2) | 4.26x (+9.0) |
| QCOM | - | 116x (+61.5) *1991-12 | 0.57x (-4.6) | 2.50x (-4.0) | 2.23x (-1.9) |
| NOK | - | 33.3x (+64.5) *1994-07 | 0.33x (-9.6) | 0.44x (-21.5) | 2.51x (+0.0) |
| BB | - | - | 8.77x (+25.2) | 0.095x (-34.5) | 1.98x (-3.8) |
| TSM | - | - | 0.85x (-0.7) | 7.26x (+8.4) | 6.90x (+17.9) |
| META | - | - | - | 6.93x (+14.1) *2012-05 | 3.51x (+5.7) |
| NFLX | - | - | 7.31x (+27.4) *2002-05 | 41.1x (+31.5) | 1.90x (-4.4) |
| SNAP | - | - | - | - | 0.34x (-28.4) |
| NVDA | - | - | 4.78x (+17.9) | 13.7x (+16.3) | 24.2x (+43.9) |
| AVGO | - | - | - | 21.1x (+22.1) | 14.5x (+32.7) |
| AMD | 1.55x (-13.8) *1980-03 | 3.67x (-4.3) | 0.67x (-3.0) | 4.74x (+3.3) | 11.2x (+27.3) |
| MU | 0.38x (-36.7) *1984-06 | 40.9x (+26.7) | 0.27x (-11.3) | 5.09x (+4.1) | 15.4x (+34.0) |
| CRM | - | - | 4.59x (+30.2) *2004-06 | 8.82x (+10.8) | 0.99x (-14.2) |
| ADBE | - | 14.0x (+12.0) | 2.20x (+9.2) | 8.97x (+11.0) | 0.62x (-20.7) |
| NOW | - | - | - | 11.5x (+23.9) *2012-06 | 1.41x (-9.1) |
| PLTR | - | - | - | - | 21.5x (+48.9) *2020-09 |
| VST | - | - | - | - | 7.00x (+18.1) |
| CEG | - | - | - | - | 5.93x (+32.1) *2022-01 |
| VRT | - | - | - | - | 17.5x (+36.7) |
| ANET | - | - | - | 3.26x (+12.2) *2014-06 | 17.8x (+37.1) |
| DELL | - | - | - | - | 15.0x (+33.4) |
| ASML | - | - | 0.89x (-0.2) | 8.79x (+10.7) | 5.15x (+12.4) |
| GLW | 4.22x (+1.0) *1981-12 | 8.64x (+5.9) | 0.47x (-6.4) | 1.88x (-7.1) | 4.57x (+10.3) |
| ERIC | 5.75x (+5.2) *1981-08 | 18.7x (+15.8) | 0.13x (-17.6) | 1.21x (-11.6) | 1.47x (-8.4) |
| EBAY | - | - | 1.50x (+5.1) | 3.70x (+0.4) | 3.14x (+3.7) |
| TXN | 1.46x (-13.5) | 24.4x (+19.4) | 0.58x (-4.3) | 6.30x (+6.6) | 2.83x (+2.0) |
| SMCI | - | - | - | 2.16x (-5.6) | 10.8x (+26.7) |
| APP | - | - | - | - | 8.48x (+34.1) *2021-04 |
| *^GSPC* (price only) | 3.27x price | 4.16x price | 0.76x price | 2.90x price | 2.26x price |
| *^IXIC* (price only) | 3.01x price | 8.95x price | 0.56x price | 3.95x price | 2.77x price |
| *^NDX* (price only) | - | 16.6x price | 0.50x price | 4.69x price | 3.19x price |

No row in this table (not listed, or listed for less than half of every window): CRWV, GEV, ARM.

### 3b. Era windows

Source and cell format as in 3a; as of 2026-12-18. [INFERENCE: computed from Yahoo adjusted prices] The 2022 reset is shorter than one year: its cells show **total return % (difference to the S&P 500 return, pp, not annualised)**.

| Symbol | PC era<br>1980-12 -> 1994-12 | Internet boom<br>1994-12 -> 2000-03 | Internet bust<br>2000-03 -> 2002-09 | Post-bust to iPhone<br>2002-09 -> 2007-06 | Mobile era<br>2007-06 -> 2015-12 | Feed/cloud era<br>2012-05 -> 2021-12 | 2022 reset<br>2021-12 -> 2022-11 |
|---|---:|---:|---:|---:|---:|---:|---:|
| **S&P 500 TR** (benchmark) | **5.72x** (+13.3%/yr) | **3.59x** (+27.6%/yr) | **0.56x** (-20.6%/yr) | **2.01x** (+15.8%/yr) | **1.63x** (+6.0%/yr) | **4.40x** (+16.7%/yr) | **-13.1%** |
| IBM | 1.88x (-8.7) | 6.73x (+16.2) | 0.50x (-3.7) | 1.89x (-1.5) | 1.55x (-0.6) | 1.03x (-16.4) | +16.9% (+30.0) |
| INTC | 9.61x (+4.3) | 16.7x (+43.4) | 0.21x (-25.7) | 1.81x (-2.6) | 1.90x (+1.9) | 2.63x (-6.1) | -39.3% (-26.2) |
| MSFT | 40.0x (+41.0) *1986-03 | 13.9x (+37.5) | 0.41x (-9.3) | 1.57x (-5.9) | 2.31x (+4.4) | 14.0x (+15.0) | -23.4% (-10.3) |
| AAPL | 2.48x (-6.6) | 3.52x (-0.5) | 0.21x (-25.5) | 16.8x (+65.4) | 6.48x (+18.6) | 10.0x (+10.5) | -16.1% (-3.0) |
| HPQ | 4.96x (-1.1) | 5.57x (+11.1) | 0.23x (-23.6) | 4.07x (+18.6) | 0.67x (-10.5) | 4.83x (+1.1) | -18.5% (-5.4) |
| ORCL | 34.0x (+38.3) *1986-03 | 17.9x (+45.7) | 0.20x (-26.8) | 2.51x (+5.5) | 1.99x (+2.5) | 3.79x (-1.8) | -3.1% (+10.0) |
| CSCO | - | 39.6x (+74.0) | 0.14x (-34.5) | 2.66x (+7.0) | 1.10x (-4.8) | 5.20x (+2.1) | -19.1% (-6.0) |
| AMZN | - | 44.7x (+258.2) *1997-05 | 0.24x (-23.1) | 4.29x (+20.1) | 9.88x (+25.0) | 15.7x (+16.5) | -42.1% (-29.0) |
| GOOGL | - | - | - | 5.11x (+64.4) *2004-08 | 2.97x (+7.7) | 9.97x (+10.4) | -30.3% (-17.2) |
| QCOM | - | 50.9x (+83.8) | 0.18x (-28.5) | 3.26x (+12.4) | 1.35x (-2.4) | 4.19x (-0.6) | -29.3% (-16.2) |
| NOK | - | 25.4x (+57.6) | 0.24x (-22.6) | 2.37x (+4.1) | 0.35x (-17.6) | 2.94x (-4.8) | -19.7% (-6.6) |
| BB | - | - | 0.088x (-41.5) | 42.5x (+104.4) | 0.14x (-26.6) | 0.91x (-17.8) | -47.9% (-34.8) |
| TSM | - | - | 0.22x (-24.9) | 2.67x (+7.1) | 2.79x (+6.9) | 11.9x (+12.8) | -29.9% (-16.8) |
| META | - | - | - | - | - | 11.4x (+12.2) | -64.9% (-51.8) |
| NFLX | - | - | - | 4.00x (+18.1) | 41.3x (+48.9) | 66.5x (+38.2) | -49.3% (-36.2) |
| SNAP | - | - | - | - | - | - | -78.1% (-65.0) |
| NVDA | - | - | 0.41x (-9.8) | 9.65x (+45.4) | 1.27x (-3.1) | 103x (+45.5) | -42.4% (-29.3) |
| AVGO | - | - | - | - | 8.65x (+26.6) *2009-08 | 25.9x (+23.7) | -15.2% (-2.1) |
| AMD | 2.16x (-7.6) | 2.37x (-9.7) | 0.18x (-29.0) | 2.68x (+7.2) | 0.20x (-23.2) | 23.7x (+22.4) | -46.0% (-32.9) |
| MU | 4.40x (+0.3) *1984-06 | 5.75x (+12.0) | 0.20x (-27.3) | 1.01x (-15.6) | 1.13x (-4.5) | 16.0x (+16.8) | -37.8% (-24.7) |
| CRM | - | - | - | 2.67x (+27.0) *2004-06 | 7.32x (+20.4) | 7.33x (+6.4) | -36.9% (-23.8) |
| ADBE | 18.6x (+31.0) *1986-08 | 7.66x (+19.8) | 0.34x (-14.2) | 4.22x (+19.6) | 2.34x (+4.6) | 18.3x (+18.7) | -39.2% (-26.1) |
| NOW | - | - | - | - | - | 26.4x (+24.7) *2012-06 | -35.9% (-22.8) |
| PLTR | - | - | - | - | - | - | -58.8% (-45.7) |
| VST | - | - | - | - | - | 1.90x (-5.9) *2016-10 | +9.3% (+22.4) |
| CEG | - | - | - | - | - | - | +102.1% (+110.4) *2022-01 |
| VRT | - | - | - | - | - | - | -44.5% (-31.4) |
| ANET | - | - | - | - | - | 9.22x (+19.7) *2014-06 | -3.1% (+10.0) |
| DELL | - | - | - | - | - | 4.48x (+14.4) *2016-08 | -18.3% (-5.2) |
| ASML | - | 15.9x (+47.1) *1995-03 | 0.17x (-30.7) | 4.43x (+21.0) | 3.10x (+8.3) | 17.3x (+17.9) | -22.7% (-9.6) |
| GLW | 6.49x (+0.7) *1981-12 | 8.46x (+22.6) | 0.025x (-56.6) | 16.0x (+63.4) | 0.83x (-8.1) | 3.63x (-2.3) | -5.5% (+7.6) |
| ERIC | 11.2x (+5.3) *1981-08 | 13.8x (+37.3) | 0.016x (-60.5) | 11.6x (+51.8) | 0.60x (-11.8) | 1.62x (-11.6) | -39.4% (-26.2) |
| EBAY | - | - | 0.60x (+2.1) | 2.44x (+4.8) | 2.03x (+2.7) | 4.20x (-0.6) | -30.4% (-17.3) |
| TXN | 2.37x (-6.9) | 17.7x (+45.4) | 0.19x (-28.4) | 2.60x (+6.5) | 1.76x (+0.9) | 8.51x (+8.3) | -1.5% (+11.6) |
| SMCI | - | - | - | - | 2.45x (+5.2) | 2.76x (-5.5) | +105.3% (+118.4) |
| APP | - | - | - | - | - | - | -84.7% (-71.6) |
| *^GSPC* (price only) | 3.38x price | 3.26x price | 0.54x price | 1.84x price | 1.36x price | 3.64x price | -14.4% price |
| *^IXIC* (price only) | 3.72x price | 6.08x price | 0.26x price | 2.22x price | 1.92x price | 5.53x price | -26.7% price |
| *^NDX* (price only) | 3.50x price *1985-10 | 10.9x price | 0.19x price | 2.32x price | 2.37x price | 6.46x price | -26.3% price |

No row in this table (not listed, or listed for less than half of every window): CRWV, GEV, ARM.

### 3c. AI era, 2026 year to date, trailing windows, full history

Source and cell format as in 3a; **all windows end at the 2026-12-18 close**. [INFERENCE: computed from Yahoo adjusted prices] 2026 YTD is shorter than one year: **total return % (difference to the S&P 500 return, pp)**. Full history = from each stock's first month (section 2, point 3); its benchmark differs per row, see `returns_by_window.md`.

| Symbol | AI era (since ChatGPT launch)<br>2022-11 -> 2026-12 | 2026 year to date<br>2025-12 -> 2026-12 | Trailing 3 years<br>2023-12 -> 2026-12 | Trailing 5 years<br>2021-12 -> 2026-12 | Trailing 10 years<br>2016-12 -> 2026-12 | Trailing 20 years<br>2006-12 -> 2026-12 | Full history (first available month to latest)<br>first -> 2026-12 |
|---|---:|---:|---:|---:|---:|---:|---:|
| **S&P 500 TR** (benchmark) | **1.89x** (+17.1%/yr) | **+7.9%** | **1.59x** (+16.9%/yr) | **1.64x** (+10.5%/yr) | **3.84x** (+14.4%/yr) | **7.51x** (+10.6%/yr) | **802x** (+10.7%/yr) |
| IBM | 2.13x (+3.5) | -4.1% (-11.9) | 1.85x (+6.1) | 2.49x (+9.6) | 2.64x (-4.2) | 5.59x (-1.6) | 205x (-2.0) |
| INTC | 2.03x (+2.0) | +59.4% (+51.5) | 1.19x (-11.0) | 1.23x (-6.3) | 1.99x (-7.3) | 4.86x (-2.4) | 328x (+0.9) |
| MSFT | 1.83x (-1.0) | -5.7% (-13.6) | 1.23x (-9.7) | 1.40x (-3.5) | 8.16x (+9.0) | 21.6x (+6.0) | 7,816x (+13.5) |
| AAPL | 2.32x (+6.1) | +24.7% (+16.8) | 1.78x (+4.5) | 1.95x (+3.9) | 12.7x (+14.6) | 133x (+17.1) | 2,902x (+7.2) |
| HPQ | 1.18x (-12.9) | +40.5% (+32.7) | 1.12x (-12.9) | 0.96x (-11.4) | 2.83x (-3.5) | 2.68x (-5.6) | 812x (+0.4) |
| ORCL | 1.53x (-6.1) | -37.4% (-45.2) | 1.18x (-11.1) | 1.48x (-2.4) | 3.64x (-0.6) | 8.88x (+0.9) | 2,378x (+9.9) |
| CSCO | 2.93x (+13.3) | +73.2% (+65.3) | 2.80x (+24.5) | 2.37x (+8.4) | 5.81x (+4.9) | 7.50x (-0.0) | 2,540x (+12.8) |
| AMZN | 2.74x (+11.2) | +14.5% (+6.7) | 1.74x (+3.6) | 1.59x (-0.8) | 7.05x (+7.2) | 134x (+17.2) | 3,525x (+22.3) |
| GOOGL | 2.83x (+12.2) | -9.5% (-17.4) | 2.04x (+10.3) | 1.97x (+4.1) | 7.20x (+7.5) | 24.8x (+6.8) | 111x (+12.6) |
| QCOM | 1.46x (-7.3) | +0.8% (-7.1) | 1.24x (-9.3) | 1.03x (-9.9) | 3.38x (-1.4) | 7.13x (-0.3) | 368x (+7.8) |
| NOK | 1.86x (-0.5) | +29.1% (+21.2) | 2.60x (+21.1) | 1.49x (-2.1) | 2.11x (-6.7) | 0.76x (-12.0) | 12.0x (-3.0) |
| BB | 2.61x (+9.7) | +235.6% (+227.7) | 3.59x (+37.0) | 1.36x (-4.1) | 1.85x (-8.1) | 0.30x (-16.5) | 8.60x (-0.5) |
| TSM | 4.56x (+28.4) | +18.1% (+10.2) | 3.55x (+36.4) | 3.19x (+15.8) | 15.6x (+17.3) | 60.7x (+12.2) | 172x (+10.0) |
| META | 6.10x (+39.2) | +8.3% (+0.4) | 2.03x (+10.1) | 2.14x (+6.0) | 6.26x (+5.8) | 24.3x (+10.0) *2012-05 | 24.3x (+10.0) |
| NFLX | 2.01x (+1.8) | -34.4% (-42.3) | 1.26x (-8.7) | 1.02x (-10.1) | 4.97x (+3.0) | 167x (+18.6) | 572x (+19.3) |
| SNAP | 0.54x (-31.2) | -31.1% (-39.0) | 0.33x (-48.2) | 0.12x (-45.5) | 0.25x (-27.6) *2017-03 | - | 0.25x (-27.6) |
| NVDA | 8.39x (+52.0) | -24.0% (-31.9) | 2.86x (+25.7) | 4.83x (+26.8) | 53.9x (+34.8) | 251x (+21.2) | 3,907x (+26.1) |
| AVGO | 7.53x (+47.6) | +13.6% (+5.7) | 3.60x (+37.1) | 6.38x (+34.7) | 28.7x (+25.6) | 307x (+25.1) *2009-08 | 307x (+25.1) |
| AMD | 6.61x (+42.4) | +139.5% (+131.6) | 3.48x (+35.4) | 3.56x (+18.6) | 45.2x (+32.1) | 25.2x (+6.9) | 202x (-0.3) |
| MU | 14.2x (+75.6) | +182.7% (+174.9) | 9.53x (+97.0) | 8.86x (+44.6) | 37.7x (+29.5) | 59.2x (+12.1) | 332x (+2.7) |
| CRM | 1.01x (-16.9) | -39.9% (-47.8) | 0.61x (-32.2) | 0.63x (-19.3) | 2.35x (-5.5) | 17.7x (+4.8) | 40.1x (+7.2) |
| ADBE | 0.59x (-29.1) | -41.4% (-49.3) | 0.34x (-47.2) | 0.36x (-29.1) | 1.99x (-7.3) | 4.99x (-2.2) | 1,055x (+7.8) |
| NOW | 0.95x (-18.2) | -48.1% (-56.0) | 0.56x (-34.6) | 0.61x (-19.9) | 5.35x (+3.9) | 16.2x (+6.9) *2012-06 | 16.2x (+6.9) |
| PLTR | 27.2x (+109.1) | +14.9% (+7.0) | 11.9x (+113.6) | 11.2x (+52.2) | 21.5x (+48.9) *2020-09 | - | 21.5x (+48.9) |
| CRWV | - | -22.5% (-30.4) | 1.50x (+8.5) *2025-03 | - | - | - | 1.50x (+8.5) |
| VST | 6.08x (+39.1) | -12.9% (-20.8) | 3.70x (+38.6) | 6.64x (+35.9) | 10.6x (+12.3) | 12.6x (+13.6) *2016-10 | 12.6x (+13.6) |
| CEG | 2.94x (+13.4) | -22.1% (-29.9) | 2.38x (+17.1) | 5.93x (+32.1) *2022-01 | - | - | 5.93x (+32.1) |
| GEV | 6.01x (+79.2) *2024-03 | +25.4% (+17.5) | 6.01x (+79.2) *2024-03 | 6.01x (+79.2) *2024-03 | - | - | 6.01x (+79.2) |
| VRT | 13.9x (+74.5) | +18.5% (+10.7) | 4.01x (+42.8) | 7.72x (+40.4) | 19.8x (+29.8) *2018-08 | - | 19.8x (+29.8) |
| ANET | 6.50x (+41.7) | +72.6% (+64.8) | 3.84x (+40.5) | 6.29x (+34.3) | 37.4x (+29.4) | 58.0x (+25.4) *2014-06 | 58.0x (+25.4) |
| DELL | 8.51x (+52.6) | +184.4% (+176.5) | 4.84x (+53.3) | 6.95x (+37.3) | 25.3x (+23.9) | 31.1x (+25.3) *2016-08 | 31.1x (+25.3) |
| ASML | 2.44x (+7.6) | +34.9% (+27.0) | 1.94x (+8.1) | 1.89x (+3.1) | 14.1x (+15.9) | 62.1x (+12.3) | 653x (+11.9) |
| GLW | 3.58x (+20.0) | +28.4% (+20.6) | 3.87x (+41.0) | 3.38x (+17.3) | 5.89x (+5.0) | 9.13x (+1.1) | 146x (-0.4) |
| ERIC | 1.89x (-0.0) | +10.1% (+2.2) | 1.82x (+5.4) | 1.15x (-7.7) | 2.33x (-5.6) | 0.89x (-11.2) | 24.7x (-4.7) |
| EBAY | 2.38x (+6.9) | +17.5% (+9.6) | 2.43x (+17.9) | 1.66x (+0.2) | 3.87x (+0.1) | 9.08x (+1.1) | 145x (+10.1) |
| TXN | 1.86x (-0.5) | +76.6% (+68.8) | 1.91x (+7.4) | 1.83x (+2.4) | 5.39x (+4.0) | 17.0x (+4.6) | 427x (+0.7) |
| SMCI | 2.89x (+12.9) | -11.0% (-18.8) | 0.92x (-19.8) | 5.93x (+32.6) | 9.29x (+10.6) | 29.0x (+7.9) *2007-03 | 29.0x (+7.9) |
| ARM | 3.65x (+30.0) *2023-09 | +78.6% (+70.7) | 2.60x (+21.1) | 3.65x (+30.0) *2023-09 | - | - | 3.65x (+30.0) |
| APP | 34.1x (+122.1) | -27.0% (-34.9) | 12.3x (+116.5) | 5.22x (+28.9) | 8.48x (+34.1) *2021-04 | - | 8.48x (+34.1) |
| *^GSPC* (price only) | 1.79x price | +6.7% price | 1.53x price | 1.53x price | 3.26x price | 5.15x price | 131x price |
| *^IXIC* (price only) | 2.17x price | +7.1% price | 1.66x price | 1.59x price | 4.62x price | 10.3x price | 246x price |
| *^NDX* (price only) | 2.31x price | +10.2% price | 1.65x price | 1.71x price | 5.72x price | 15.8x price | 241x price |

### 3d. IBM Nifty-Fifty episode, 1972-12 -> 1982-12

Source: Yahoo Finance chart API monthly bars (IBM monthly bars; `^GSPC` from daily bars) and Damodaran annual returns; window ends 1982-12, data as downloaded 2026-12-21. [INFERENCE: computed from Yahoo adjusted prices]

| Series | TR multiple | TR CAGR | Price-only multiple | S&P 500 TR multiple | S&P CAGR | Excess CAGR (pp) | Relative multiple |
|---|---:|---:|---:|---:|---:|---:|---:|
| IBM | 1.78x | +5.9% | 1.20x | 1.91x | +6.7% | -0.8 | 0.93x |
| S&P 500 (`SPXTR_SPLICED`; price-only = `^GSPC`) | 1.91x | +6.7% | 1.19x | | | | |

Both ends are Decembers, so the index figure is exact to Damodaran's annual returns 1973-1982.

## 4. Dead-money episodes (both bases)

Source: Yahoo Finance chart API monthly bars, latest bar = close of 2026-12-18; S&P 500 TR = `SPXTR_SPLICED`. [INFERENCE: computed from Yahoo adjusted prices] Rule in section 2, point 8. 89 qualifying episodes on the total-return basis and 91 on the price basis; separate tables per basis with qualifying reason: `data/dead_money_episodes.md`.

**How to read the cells: `total-return basis / price basis`; a single value means both bases agree.** `†` = that basis does not meet the rule on its own (shown for comparison). `-` = no separate episode on that basis (there the move sits inside a longer episode, or stayed below 20%). "Years" = peak to recovery, or peak to 2026-12-18 if not recovered. "S&P 500 TR" = multiple of the index over the same span (1.00x = flat).

### 4a. Rows asked for by name

Source and reading as above; as of 2026-12-18. [INFERENCE: computed from Yahoo adjusted prices] Each row starts at the highest month-end of the year named in the brief. "ATH?" = was that month-end an all-time high (if not: gap to the earlier, still unrecovered high).

| Symbol | Peak asked for | Month-end high found | ATH? | Trough month | Max drawdown | Recovery month | Years | S&P 500 TR, same span | Meets the rule? |
|---|---|---|---|---|---:|---|---:|---:|---|
| MSFT | 1999-12 | 1999-12 | yes | 2009-02 | -66.7% / -72.3% | 2014-07 / 2016-10 | 14.6 / 16.8 | 1.73x / 2.00x | yes |
| CSCO | 2000-03 | 2000-03 | yes | 2002-09 | -86.4% | 2021-08 / 2026-01 | 21.4 / 25.8 | 4.56x / 7.47x | yes |
| INTC | 2000-08 | 2000-08 | yes | 2002-09 / 2009-02 | -81.3% / -83.0% | 2018-03 / 2026-04 | 17.6 / 25.7 | 2.46x / 7.65x | yes |
| ORCL | 2000-08 | 2000-08 | yes | 2002-09 | -82.7% | 2014-12 / 2017-06 | 14.3 / 16.8 | 1.79x / 2.22x | yes |
| QCOM | 1999-12 | 1999-12 | yes | 2002-07 | -84.4% | 2014-03 / 2019-12 | 14.2 / 20.0 | 1.67x / 3.24x | yes |
| NOK | 2000 | 2000-04 | yes | 2012-06 | -94.6% / -96.3% | not recovered (-69% now) / not recovered (-85% now) | 26.6 | 8.19x | yes |
| AMZN | 1999-12 | 1999-03 | yes | 2001-09 | -93.1% | 2007-09 | 8.5 | 1.36x | yes |
| AMZN | 1999-12 (that exact month) | 1999-12 | no (-11.6% vs 1999-03) | 2001-09 | -92.2% | 2007-07 | 7.6 | 1.12x | yes |
| IBM | 1973 (Nifty Fifty) | 1973-01 | yes | 1974-09 | -52.9% / -54.4% | 1978-12 / 1982-12 | 5.9 / 9.9 | 1.08x / 1.94x | yes |
| IBM | 1987 | 1987-08 | yes | 1993-09 | -67.5% / -75.1% | 1996-09 / 1997-05 | 9.1 / 9.8 | 2.76x / 3.46x | yes |
| IBM | 2013 | 2013-03 | yes | 2016-01 / 2020-03 | -37.2% / -48.0% | 2022-11 / 2024-09 | 9.7 / 11.5 | 3.13x / 4.55x | yes |
| AAPL | 1991 (searched 1991-92) | 1992-02 / 1991-03 | yes | 1997-12 | -79.7% / -80.7% | 1999-08 / 1999-10 | 7.5 / 8.6 | 3.79x / 4.44x | yes |
| AAPL | 2000 | 2000-03 | yes | 2003-03 | -79.2% | 2005-01 | 4.8 | 0.85x | yes |
| AAPL | 2012 | 2012-09 | yes | 2013-06 | -39.5% / -40.6% | 2014-06 / 2014-07 | 1.8 | 1.41x / 1.39x | no |
| NVDA | 2001/2002 | 2001-12 | yes | 2002-09 | -87.2% | 2006-10 | 4.8 | 1.31x | yes |
| NVDA | 2007 | 2007-09 | yes | 2008-11 | -79.4% | 2016-03 / 2016-05 | 8.5 / 8.7 | 1.62x / 1.66x | yes |
| NVDA | 2021 | 2021-11 | yes | 2022-09 | -62.8% / -62.9% | 2023-05 | 1.5 | 0.94x | yes |
| META | 2021 | 2021-08 | yes | 2022-10 | -75.4% | 2024-01 | 2.4 | 1.11x | yes |
| NFLX | 2011 | 2011-05 | yes | 2012-09 | -79.9% | 2013-08 | 2.2 | 1.28x | yes |
| NFLX | 2021 | 2021-10 | yes | 2022-06 | -74.7% | 2024-08 | 2.8 | 1.28x | yes |
| GLW | 2000 | 2000-08 | yes | 2002-07 | -98.5% | 2025-09 / 2026-02 | 25.1 / 25.5 | 7.05x / 7.28x | yes |
| ERIC | 2000 | 2000-02 | yes | 2002-09 | -98.5% | not recovered (-84% now) / not recovered (-91% now) | 26.8 | 8.72x | yes |
| BB | 2008 | 2008-05 | yes | 2024-10 | -98.4% | not recovered (-91% now) | 18.6 | 7.40x | yes |
| SNAP | 2021 | 2021-08 | yes | 2026-06 | -94.2% | not recovered (-93% now) | 5.3 | 1.74x | yes |
| HPQ | 2000 | 2000-06 / 2000-04 | yes | 2002-09 | -80.7% / -82.7% | 2017-10 / 2021-03 | 17.3 / 20.9 | 2.49x / 4.11x | yes |
| TXN | 2000 | 2000-02 | yes | 2002-09 / 2009-02 | -82.1% / -82.7% | 2016-07 / 2017-09 | 16.4 / 17.6 | 2.18x / 2.60x | yes |
| AMD | 2000 | 2000-04 | yes | 2015-09 | -96.1% | 2019-12 | 19.7 | 3.27x | yes |
| AMD | 2006 | 2006-01 | no (-4.5% vs 2000-04) | 2015-09 | -95.9% | 2019-12 | 13.9 | 3.38x | yes |
| MU | 2000 | 2000-06 | yes | 2008-12 | -97.0% | 2021-02 | 20.7 | 3.92x | yes |

ADBE, CRM and EBAY were named without a year: all their qualifying episodes are in 4b.

### 4b. Every qualifying episode, 39 stocks

Source and reading as above; as of 2026-12-18. [INFERENCE: computed from Yahoo adjusted prices]

| Symbol | Peak month | Trough month | Max drawdown | Recovery month | Years | S&P 500 TR, same span |
|---|---|---|---:|---|---:|---:|
| IBM | 1973-01 | 1974-09 | -53% / -54% | 1978-12 / 1982-12 | 5.9 / 9.9 | 1.08x / 1.94x |
| IBM | 1987-08 | 1993-09 | -68% / -75% | 1996-09 / 1997-05 | 9.1 / 9.8 | 2.76x / 3.46x |
| IBM | 2000-08 | 2002-09 | -55% / -56% | 2008-05 / 2010-09 | 7.8 / 10.1 | 1.05x / 0.91x |
| IBM | 2013-03 | 2016-01 / 2020-03 | -37% / -48% | 2022-11 / 2024-09 | 9.7 / 11.5 | 3.13x / 4.55x |
| INTC | 1980-11 | 1981-12 | -52% | 1983-02 | 2.2 | 1.18x |
| INTC | 1983-12 | 1986-07 | -56% | 1987-04 | 3.3 | 1.99x |
| INTC | 2000-08 | 2002-09 / 2009-02 | -81% / -83% | 2018-03 / 2026-04 | 17.6 / 25.7 | 2.46x / 7.65x |
| INTC | 2021-03 / - | 2025-01 / - | -67% / - | 2026-04 / - | 5.1 / - | 1.95x / - |
| INTC | 2026-06 | 2026-12 | -58% | not recovered (-58% now) | 0.5 | 0.98x |
| MSFT | 1999-12 | 2009-02 | -67% / -72% | 2014-07 / 2016-10 | 14.6 / 16.8 | 1.73x / 2.00x |
| AAPL | 1980-12 (first bar) | 1982-06 | -63% | 1983-01 | 2.1 | 1.19x |
| AAPL | 1983-05 | 1985-08 | -74% | 1987-02 | 3.8 | 2.03x |
| AAPL | 1992-02 / 1991-03 | 1997-12 | -80% / -81% | 1999-08 / 1999-10 | 7.5 / 8.6 | 3.79x / 4.44x |
| AAPL | 2000-03 | 2003-03 | -79% | 2005-01 | 4.8 | 0.85x |
| AAPL | 2007-12 | 2008-12 | -57% | 2009-11 | 1.9 | 0.78x |
| HPQ | 1969-10 | 1970-07 | -58% | 1972-02 | 2.3 | 1.18x |
| HPQ | 1987-09 | 1990-10 | -62% / -63% | 1992-02 | 4.4 | 1.50x |
| HPQ | 2000-06 / 2000-04 | 2002-09 | -81% / -83% | 2017-10 / 2021-03 | 17.3 / 20.9 | 2.49x / 4.11x |
| HPQ | 2022-05† / 2022-05 | 2022-09† / 2026-02 | -35%† / -51% | 2024-05† / not recovered (-23% now) | 2.0† / 4.5 | 1.32x† / 1.88x |
| ORCL | 1989-11 | 1990-10 | -78% | 1992-12 | 3.1 | 1.39x |
| ORCL | 2000-08 | 2002-09 | -83% | 2014-12 / 2017-06 | 14.3 / 16.8 | 1.79x / 2.22x |
| ORCL | 2025-09 | 2026-11 | -60% / -61% | not recovered (-56% now) / not recovered (-57% now) | 1.2 | 1.11x |
| CSCO | 2000-03 | 2002-09 | -86% | 2021-08 / 2026-01 | 21.4 / 25.8 | 4.56x / 7.47x |
| AMZN | 1999-03 | 2001-09 | -93% | 2007-09 | 8.5 | 1.36x |
| AMZN | 2007-09 | 2008-11 | -54% | 2009-09 | 2.0 | 0.73x |
| AMZN | 2021-11 | 2022-12 | -52% | 2024-02 | 2.2 | 1.16x |
| GOOGL | 2007-10 | 2008-11 | -59% | 2012-09 | 4.9 | 1.04x |
| QCOM | 1993-09 | 1994-06 | -61% | 1995-07 | 1.8 | 1.29x |
| QCOM | 1999-12 | 2002-07 | -84% | 2014-03 / 2019-12 | 14.2 / 20.0 | 1.67x / 3.24x |
| NOK | 1995-09 | 1996-03 | -51% | 1997-06 | 1.8 | 1.57x |
| NOK | 2000-04 | 2012-06 | -95% / -96% | not recovered (-69% now) / not recovered (-85% now) | 26.6 | 8.19x |
| BB | 2000-02 | 2002-09 | -93% | 2004-06 | 4.3 | 0.89x |
| BB | 2008-05 | 2024-10 | -98% | not recovered (-91% now) | 18.6 | 7.40x |
| TSM | 2000-02 | 2002-09 | -79% | 2012-10 / 2014-11 | 12.7 / 14.8 | 1.31x / 2.01x |
| TSM | 2021-02† / 2021-02 | 2022-10† / 2022-10 | -50%† / -51% | 2024-02† / 2024-02 | 3.0† / 3.0 | 1.40x† / 1.40x |
| META | 2021-08 | 2022-10 | -75% | 2024-01 | 2.4 | 1.11x |
| NFLX | 2004-01 | 2004-10 | -74% | 2009-03 | 5.2 | 0.78x |
| NFLX | 2011-05 | 2012-09 | -80% | 2013-08 | 2.2 | 1.28x |
| NFLX | 2021-10 | 2022-06 | -75% | 2024-08 | 2.8 | 1.28x |
| NFLX | 2025-06 | 2026-12 | -54% | not recovered (-54% now) | 1.5 | 1.20x |
| SNAP | 2017-04 | 2018-12 | -76% | 2020-06 | 3.2 | 1.39x |
| SNAP | 2021-08 | 2026-06 | -94% | not recovered (-93% now) | 5.3 | 1.74x |
| NVDA | 2000-09 | 2000-12 | -60% | 2001-04 | 0.6 | 0.88x |
| NVDA | 2001-12 | 2002-09 | -87% | 2006-10 | 4.8 | 1.31x |
| NVDA | 2007-09 | 2008-11 | -79% | 2016-03 / 2016-05 | 8.5 / 8.7 | 1.62x / 1.66x |
| NVDA | 2018-09 | 2018-12 | -52% | 2020-04 | 1.6 | 1.03x |
| NVDA | 2021-11 | 2022-09 | -63% | 2023-05 | 1.5 | 0.94x |
| AMD | 1980-11 | 1981-09 | -61% | 1983-01 | 2.2 | 1.15x |
| AMD | 1984-08 | 1990-10 | -90% | 1997-03 | 12.6 | 6.79x |
| AMD | 1997-04 | 1998-08 | -69% | 2000-03 | 2.9 | 1.95x |
| AMD | 2000-04 | 2015-09 | -96% | 2019-12 | 19.7 | 3.27x |
| AMD | 2021-11 | 2022-10 | -62% | 2024-01 | 2.2 | 1.10x |
| MU | 1984-08 | 1985-10 | -86% | 1993-06 | 8.8 | 3.68x |
| MU | 1995-09 | 1996-07 | -76% | 2000-02 | 4.4 | 2.52x |
| MU | 2000-06 | 2008-12 | -97% | 2021-02 | 20.7 | 3.92x |
| CRM | 2008-05 | 2009-01 | -63% | 2009-12 | 1.6 | 0.83x |
| CRM | 2021-10 | 2022-12 | -56% | 2024-02 | 2.3 | 1.15x |
| CRM | 2025-01 | 2026-06 | -54% | not recovered (-53% now) / not recovered (-54% now) | 1.9 | 1.24x |
| ADBE | 1987-04 | 1987-10 | -54% | 1988-12 | 1.7 | 1.03x |
| ADBE | 1990-04 | 1990-09 | -50% | 1991-02 | 0.8 | 1.15x |
| ADBE | 1991-12 | 1992-09 | -57% | 1993-05 | 1.4 | 1.13x |
| ADBE | 1995-11 | 1998-08 | -61% | 1999-05 | 3.5 | 2.29x |
| ADBE | 2000-09 | 2002-09 | -75% | 2006-01 | 5.3 | 0.97x |
| ADBE | 2007-10 | 2009-02 | -65% | 2013-09 | 5.9 | 1.24x |
| ADBE | 2021-11 | 2026-06 | -69% | not recovered (-69% now) | 5.0 | 1.72x |
| NOW | 2024-12 | 2026-12 | -62% | not recovered (-62% now) | 2.0 | 1.27x |
| PLTR | 2021-01 | 2022-12 | -82% | 2024-09 | 3.7 | 1.64x |
| CRWV | 2025-06 | 2026-11 | -71% | not recovered (-66% now) | 1.5 | 1.20x |
| VRT | 2021-08 | 2022-06 | -71% | 2023-08 | 2.0 | 1.03x |
| ASML | 1997-09 | 1998-09 | -68% | 1999-06 | 1.8 | 1.49x |
| ASML | 2000-06 | 2002-09 | -86% | 2011-03 / 2012-03 | 10.8 / 11.8 | 1.11x / 1.21x |
| ASML | 2021-08† / 2021-08 | 2022-09† / 2022-09 | -50%† / -50% | 2024-01† / 2024-01 | 2.4† / 2.4 | 1.11x† / 1.11x |
| GLW | 1997-07 | 1998-08 | -59% / -60% | 1999-03 / 1999-06 | 1.7 / 1.9 | 1.38x / 1.48x |
| GLW | 2000-08 | 2002-07 | -98% | 2025-09 / 2026-02 | 25.1 / 25.5 | 7.05x / 7.28x |
| GLW | 2026-06 | 2026-11 | -57% / -58% | not recovered (-56% now) | 0.5 | 0.98x |
| ERIC | 1983-04 | 1985-10 | -60% | 1989-02 | 5.8 | 2.20x |
| ERIC | 1990-07 | 1991-11 | -59% | 1993-08 / 1993-09 | 3.1 / 3.2 | 1.44x / 1.42x |
| ERIC | 2000-02 | 2002-09 | -98% | not recovered (-84% now) / not recovered (-91% now) | 26.8 | 8.72x |
| EBAY | 1999-04 | 2000-12 | -68% | 2003-07 | 4.2 | 0.79x |
| EBAY | 2004-12 | 2009-02 | -81% | 2014-02 | 9.2 | 1.86x |
| EBAY | 2021-08 | 2022-09 | -51% / -52% | 2025-05 / 2025-07 | 3.8 / 3.9 | 1.38x / 1.49x |
| TXN | 1973-10 | 1974-09 | -50% / -51% | 1976-03 | 2.4 | 1.06x |
| TXN | 1976-06 | 1978-02 | -51% / -52% | 1980-08 / 1980-09 | 4.2 | 1.44x / 1.48x |
| TXN | 1987-09 | 1990-10 | -66% / -68% | 1993-06 / 1993-08 | 5.8 / 5.9 | 1.70x / 1.76x |
| TXN | 2000-02 | 2002-09 / 2009-02 | -82% / -83% | 2016-07 / 2017-09 | 16.4 / 17.6 | 2.18x / 2.60x |
| SMCI | 2007-04 | 2009-02 | -56% | 2009-12 | 2.7 | 0.80x |
| SMCI | 2012-04 | 2012-10 | -55% | 2014-01 | 1.8 | 1.33x |
| SMCI | 2015-02 | 2018-10 | -67% | 2021-11 | 6.8 | 2.47x |
| SMCI | 2024-03 | 2026-03 | -78% | not recovered (-74% now) | 2.7 | 1.44x |
| ARM | 2026-06 | 2026-11 | -52% | not recovered (-45% now) | 0.5 | 0.98x |
| APP | 2021-10 | 2022-12 | -89% | 2024-09 | 2.9 | 1.31x |
| APP | 2025-09 | 2026-10 | -68% | not recovered (-32% now) | 1.2 | 1.11x |

No qualifying episode on either basis: AVGO, VST, CEG, GEV, ANET, DELL.

### 4c. Indexes, for reference

Source: Yahoo Finance chart API monthly bars, latest bar = close of 2026-12-18; `SPXTR_SPLICED` on the total-return basis, the others price-only. [INFERENCE: computed from Yahoo adjusted prices]

| Index | Basis | Peak month | Trough month | Max drawdown | Recovery month | Years | Qualifies by |
|---|---|---|---|---:|---|---:|---|
| SPXTR_SPLICED | total return | 2000-08 | 2002-09 | -44.7% | 2006-10 | 6.2 | duration>=5y |
| SPXTR_SPLICED | total return | 2007-10 | 2009-02 | -50.9% | 2012-03 | 4.4 | drawdown>=50% |
| ^GSPC | price | 1972-12 | 1974-09 | -46.2% | 1980-07 | 7.6 | duration>=5y |
| ^GSPC | price | 2000-08 | 2002-09 | -46.3% | 2007-05 | 6.8 | duration>=5y |
| ^GSPC | price | 2007-10 | 2009-02 | -52.6% | 2013-03 | 5.4 | drawdown>=50% + duration>=5y |
| ^IXIC | price | 1972-12 | 1974-09 | -58.4% | 1978-08 | 5.7 | drawdown>=50% + duration>=5y |
| ^IXIC | price | 2000-02 | 2002-09 | -75.0% | 2014-11 | 14.8 | drawdown>=50% + duration>=5y |
| ^NDX | price | 2000-03 | 2002-09 | -81.1% | 2015-02 | 14.9 | drawdown>=50% + duration>=5y |

## 5. Market capitalisation (SECONDARY source)

Source: companiesmarketcap.com, table "End of year Market Cap" on `https://companiesmarketcap.com/<slug>/marketcap/`, accessed 2026-12-21. [FACT per companiesmarketcap.com, secondary] USD billions. **The 2026 row is not a year-end value: it is the current market cap, dated "2026-12-20" on the pages** (a Sunday, so the last close behind it is Friday 2026-12-18 [INFERENCE]). All 39 companies: `data/marketcap_yearend.csv`.

### 5a. Year-end market cap, 1996 -> 2026, USD bn

| Year | IBM | INTC | MSFT | AAPL | CSCO | ORCL | QCOM | NOK | AMZN | GOOGL | META | NFLX | NVDA | AVGO | TSM |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 1996 | 77.0 | 108 | 99.4 | 2.6 | 41.7 | 27.4 | 2.7 | 17.3 |  |  |  |  |  |  |  |
| 1997 | 100 | 114 | 157 | 1.7 | 56.0 | 21.9 | 3.5 | 21.2 | 1.4 |  |  |  |  |  | 14.8 |
| 1998 | 169 | 197 | 348 | 5.5 | 146 | 41.4 | 3.7 | 72.9 | 17.1 |  |  |  |  |  | 17.2 |
| 1999 | 192 | 274 | 604 | 16.6 | 355 | 158 | 125 | 222 | 26.3 |  |  |  | 0.96 |  | 69.0 |
| 2000 | 148 | 202 | 231 | 5.1 | 275 | 162 | 61.9 | 204 | 5.5 |  |  |  | 2.2 |  | 40.3 |
| 2001 | 208 | 210 | 358 | 7.7 | 133 | 75.9 | 38.7 | 116 | 4.0 |  |  |  | 6.4 |  | 57.8 |
| 2002 | 133 | 102 | 277 | 5.2 | 95.2 | 56.9 | 28.7 | 74.2 | 7.3 |  |  | 0.22 | 1.2 |  | 26.3 |
| 2003 | 157 | 208 | 295 | 7.9 | 167 | 69.2 | 43.3 | 81.5 | 21.2 |  |  | 1.1 | 2.5 |  | 41.5 |
| 2004 | 162 | 146 | 291 | 26.1 | 127 | 71.7 | 69.7 | 73.1 | 18.1 |  |  | 0.65 | 3.9 |  | 39.5 |
| 2005 | 129 | 148 | 272 | 60.8 | 105 | 63.0 | 71.1 | 81.1 | 19.6 |  |  | 1.5 | 6.2 |  | 49.0 |
| 2006 | 146 | 117 | 292 | 73.0 | 166 | 88.8 | 62.5 | 83.2 | 16.3 |  |  | 1.8 | 13.2 |  | 56.5 |
| 2007 | 150 | 154 | 332 | 174 | 164 | 116 | 64.1 | 152 | 38.5 |  |  | 1.7 | 18.9 |  | 51.0 |
| 2008 | 113 | 81.5 | 173 | 76.0 | 95.4 | 89.5 | 59.1 | 59.3 | 22.0 |  |  | 1.8 | 4.3 |  | 40.5 |
| 2009 | 171 | 113 | 269 | 191 | 138 | 123 | 77.4 | 47.9 | 59.7 |  |  | 2.9 | 10.4 | 4.3 | 52.2 |
| 2010 | 180 | 116 | 235 | 297 | 112 | 158 | 80.9 | 38.5 | 81.2 |  |  | 9.3 | 8.9 | 6.9 | 63.5 |
| 2011 | 217 | 123 | 218 | 378 | 97.2 | 129 | 92.3 | 18.1 | 78.7 |  |  | 3.6 | 8.5 | 7.0 | 65.3 |
| 2012 | 214 | 102 | 224 | 500 | 104 | 158 | 106 | 14.5 | 114 |  | 63.1 | 5.1 | 7.7 | 7.8 | 86.8 |
| 2013 | 198 | 129 | 310 | 501 | 120 | 172 | 125 | 30.1 | 183 |  | 139 | 21.9 | 9.1 | 13.2 | 91.4 |
| 2014 | 159 | 172 | 382 | 643 | 142 | 197 | 123 | 29.9 | 144 | 360 | 217 | 20.6 | 10.9 | 25.7 | 115 |
| 2015 | 133 | 163 | 440 | 584 | 138 | 153 | 74.7 | 28.8 | 318 | 528 | 297 | 48.9 | 17.7 | 40.1 | 110 |
| 2016 | 158 | 172 | 483 | 609 | 152 | 158 | 96.4 | 28.0 | 356 | 539 | 332 | 53.1 | 57.5 | 70.5 | 146 |
| 2017 | 142 | 216 | 660 | 861 | 189 | 196 | 94.7 | 26.0 | 564 | 729 | 513 | 83.1 | 117 | 105 | 199 |
| 2018 | 101 | 212 | 780 | 746 | 195 | 162 | 68.9 | 32.2 | 737 | 724 | 374 | 117 | 81.4 | 104 | 191 |
| 2019 | 119 | 257 | 1,200 | 1,287 | 203 | 170 | 101 | 20.7 | 920 | 921 | 585 | 142 | 144 | 126 | 287 |
| 2020 | 112 | 204 | 1,681 | 2,255 | 189 | 190 | 172 | 21.8 | 1,634 | 1,185 | 778 | 239 | 323 | 178 | 488 |
| 2021 | 120 | 210 | 2,522 | 2,901 | 267 | 233 | 206 | 35.5 | 1,691 | 1,917 | 922 | 267 | 735 | 275 | 576 |
| 2022 | 126 | 109 | 1,787 | 2,066 | 196 | 220 | 123 | 26.1 | 857 | 1,145 | 320 | 131 | 364 | 234 | 386 |
| 2023 | 149 | 212 | 2,794 | 2,994 | 205 | 290 | 161 | 19.2 | 1,570 | 1,756 | 910 | 213 | 1,223 | 461 | 539 |
| 2024 | 206 | 87.5 | 3,200 | 3,766 | 237 | 473 | 175 | 24.1 | 2,352 | 2,365 | 1,514 | 388 | 3,288 | 1,133 | 1,045 |
| 2025 | 285 | 173 | 3,625 | 3,997 | 309 | 569 | 189 | 37.5 | 2,485 | 3,802 | 1,671 | 400 | 4,638 | 1,669 | 1,570 |
| 2026 (current) | 261 | 313 | 3,357 | 4,908 | 516 | 378 | 181 | 47.2 | 2,858 | 3,425 | 1,821 | 253 | 3,389 | 1,870 | 1,841 |

Blank = no value on the vendor's page (not listed yet; the vendor's Alphabet table starts in 2014).

### 5b. Current market cap, all 39 companies, USD bn (dated 2026-12-20 by the vendor)

Source: same pages, line "Market cap: ...", accessed 2026-12-21; values dated 2026-12-20 on the pages. [FACT per companiesmarketcap.com, secondary]

| Symbol | USD bn | Symbol | USD bn | Symbol | USD bn | Symbol | USD bn |
|---|---:|---|---:|---|---:|---|---:|
| AAPL | 4,908 | GOOGL | 3,425 | NVDA | 3,389 | MSFT | 3,357 |
| AMZN | 2,858 | AVGO | 1,870 | TSM | 1,841 | META | 1,821 |
| MU | 912 | AMD | 849 | ASML | 553 | CSCO | 516 |
| PLTR | 492 | ORCL | 378 | INTC | 313 | ANET | 286 |
| TXN | 274 | IBM | 261 | NFLX | 253 | DELL | 221 |
| GEV | 216 | ARM | 209 | QCOM | 181 | APP | 163 |
| CRM | 125 | CEG | 96.2 | GLW | 96.1 | NOW | 82.5 |
| ADBE | 79.8 | VRT | 73.8 | VST | 47.5 | NOK | 47.2 |
| EBAY | 44.4 | ERIC | 33.3 | CRWV | 31.2 | HPQ | 26.4 |
| SMCI | 17.2 | SNAP | 9.6 | BB | 7.4 | | |

### 5c. Around the 2000 peak: highest and lowest month-end market cap in the vendor's chart series, USD bn

Source: series embedded in the chart of the same pages (month-end points in those years), accessed 2026-12-21. [FACT per companiesmarketcap.com, secondary] The "Change" column is arithmetic on the two vendor values [INFERENCE]. Saved in `data/marketcap_history_points.csv`.

| Symbol | Highest point 1999-01..2001-06 | USD bn | Lowest point after it, to 2003-12 | USD bn | Change | Current (5b) |
|---|---|---:|---|---:|---:|---:|
| MSFT | 1999-12-31 | 604 | 2000-12-29 | 231 | -62% | 3,357 |
| CSCO | 2000-03-31 | 536 | 2002-09-30 | 76.4 | -86% | 516 |
| INTC | 2000-08-31 | 503 | 2002-09-30 | 92.0 | -82% | 313 |
| ORCL | 2000-08-31 | 255 | 2002-09-30 | 42.1 | -83% | 378 |
| IBM | 1999-06-30 | 234 | 2002-09-30 | 98.5 | -58% | 261 |
| NOK | 2000-04-28 | 267 | 2002-07-31 | 58.9 | -78% | 47.2 |
| QCOM | 1999-12-31 | 125 | 2002-07-31 | 21.4 | -83% | 181 |
| ERIC | 2000-03-31 | 188 | 2002-09-30 | 5.7 | -97% | 33.3 |
| TXN | 2000-02-29 | 135 | 2002-09-30 | 25.6 | -81% | 274 |
| HPQ | 2000-04-28 | 135 | 2001-09-28 | 31.1 | -77% | 26.4 |
| GLW | 2000-08-31 | 96.4 | 2002-07-31 | 1.5 | -98% | 96.1 |
| AMZN | 1999-11-30 | 28.9 | 2001-09-28 | 2.2 | -92% | 2,858 |
| AAPL | 2000-03-31 | 22.1 | 2000-12-29 | 5.1 | -77% | 4,908 |
| EBAY | 1999-04-30 | 25.1 | 2000-12-29 | 8.9 | -65% | 44.4 |
| AMD | 2000-04-28 | 13.5 | 2003-01-31 | 1.8 | -87% | 849 |
| MU | 2000-06-30 | 48.7 | 2003-02-28 | 4.9 | -90% | 912 |

## 6. Year-end P/E and P/S history (SECONDARY source)

Source: companiesmarketcap.com, tables "PE ratio at the end of each year" and "PS ratio at the end of each year" on `/pe-ratio/` and `/ps-ratio/`, accessed 2026-12-21. [FACT per companiesmarketcap.com, secondary] All 39 companies: `data/valuation_yearend.csv`; quarterly points back to 2001: `data/valuation_history_points.csv`.

### 6a. P/E at year-end: vendor value, and in brackets the value restated on the unadjusted price

Source: vendor `/pe-ratio/` pages accessed 2026-12-21; year-end = priced at December (section 2, point 10). Vendor value [FACT per companiesmarketcap.com, secondary]. **Bracket = vendor P/E x (Yahoo `close` / `adjclose` of that December)** [INFERENCE: the vendor divides a dividend-adjusted price by EPS, see section 7c; the bracket removes that adjustment; shown only where it differs by 1% or more]. Negative = loss; `> 1000` / `< -1000` as printed by the vendor; blank = year missing in the vendor's table.

| Year | IBM | INTC | MSFT | AAPL | CSCO | ORCL | QCOM | NOK | AMZN | GOOGL | META | NFLX | NVDA | AVGO | TSM |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 2001 |  |  |  |  |  |  |  |  |  |  |  |  |  |  | 37.0 (75.4) |
| 2002 |  |  |  |  |  |  |  |  |  |  |  |  |  |  | 20.5 (41.8) |
| 2003 |  |  |  |  |  |  |  |  |  |  |  |  |  |  | 14.2 (28.9) |
| 2004 |  |  |  |  |  |  |  |  |  |  |  |  |  |  | 7.2 (14.4) |
| 2005 |  |  |  |  |  |  |  |  |  |  |  |  |  |  | 8.9 (17.3) |
| 2006 |  |  |  |  |  |  |  |  |  |  |  |  |  |  | 8.1 (15.1) |
| 2007 |  |  |  |  |  |  |  |  |  |  |  |  |  |  | 8.7 (15.5) |
| 2008 |  |  |  |  |  |  |  |  |  |  |  |  |  |  | 8.1 (13.8) |
| 2009 | 7.1 (12.8) |  |  | 20.2 (24.1) | 15.8 (24.7) |  |  |  | 65.0 | 29.8 (30.1) |  |  |  |  | 13.2 (21.3) |
| 2010 | 7.0 (12.3) |  |  |  | 9.6 (15.0) |  |  |  | 70.0 | 22.0 (22.2) |  |  |  |  | 7.3 (11.2) |
| 2011 | 7.9 (13.7) |  |  | 9.6 (11.4) | 10.4 (16.1) |  |  | -7.6 (-11.4) | 125 | 21.2 (21.4) |  | 15.8 |  |  | 10.1 (14.9) |
| 2012 | 7.7 (13.0) | 6.7 (9.4) | 11.7 (14.7) | 10.1 (12.0) | 8.6 (12.9) |  | 11.3 (16.4) |  | < -1000 | 21.3 (21.5) | < -1000 | 299 | 13.8 (15.0) |  | 11.7 (16.6) |
| 2013 | 7.4 (12.2) | 10.0 (13.4) | 11.4 (13.8) | 12.0 (13.9) | 8.4 (12.4) |  |  |  | 676 | 57.1 (57.7) | 89.1 (90.0) | 193 | 19.6 (20.9) | 17.7 (23.9) | 10.7 (14.8) |
| 2014 | 8.1 (13.2) | 11.6 (15.1) | 15.9 (18.8) | 13.1 (14.8) | 13.4 (19.1) |  |  | 4.8 (6.3) | -586 | 27.8 (28.1) | 69.3 (70.0) | 76.9 | 18.3 (19.1) | 72.6 (96.6) | 10.2 (13.8) |
| 2015 | 6.4 (10.1) | 11.3 (14.3) | 33.6 (38.7) | 10.0 (11.1) | 10.6 (14.7) | 14.8 (17.4) | 12.4 (16.8) | 7.5 (9.7) | 528 | 32.5 (32.8) | 79.5 (80.3) | 400 | 29.5 (30.4) | 21.5 (28.3) | 9.6 (12.6) |
| 2016 | 8.7 (13.2) | 13.6 (16.7) | 23.1 (25.9) | 12.7 (13.8) | 11.0 (14.7) | 15.8 (18.3) | 15.5 (20.3) | -23.9 (-29.1) | 150 | 27.1 (27.4) | 34.5 (34.9) | 281 | 47.4 (48.3) | -34.4 (-44.6) | 11.6 (14.7) |
| 2017 | 16.9 (24.6) | 19.0 (22.6) | 49.9 (54.7) | 16.2 (17.4) | 15.6 (20.2) | 17.5 (20.0) | -18.4 (-23.1) | -12.8 (-15.2) | 185 | 56.8 (57.4) | 32.0 (32.3) | 149 | 43.4 (44.1) | 46.1 (58.6) | 14.8 (18.1) |
| 2018 | 8.4 (11.7) | 8.8 (10.3) | 21.9 (23.6) | 12.2 (12.9) | 95.6 (120) | 38.1 (42.8) | 30.4 (36.8) | -70.3 (-79.9) | 72.7 | 23.3 (23.5) | 17.0 (17.2) | 96.3 | 17.1 (17.3) | 7.2 (8.7) | 14.2 (16.8) |
| 2019 | 9.4 (12.4) | 11.0 (12.5) | 25.9 (27.5) | 22.2 (23.1) | 15.8 (19.3) | 15.1 (16.7) | 21.9 (25.6) | < -1000 | 78.8 | 26.8 (27.1) | 31.5 (31.8) | 75.8 | 59.2 | 40.3 (47.1) | 23.5 (26.5) |
| 2020 | 15.7 (19.8) | 9.0 (10.0) | 31.5 (33.1) | 34.6 (35.7) | 15.7 (18.5) |  | 23.1 (26.3) | -6.6 (-7.4) | 76.5 | 29.4 (29.7) | 26.6 (26.9) | 86.4 | 84.0 | 59.8 (66.8) | 28.3 (31.1) |
| 2021 | 17.9 (21.5) | 9.8 (10.5) | 34.4 (35.9) | 28.6 (29.3) | 21.0 (24.1) | 23.2 (24.8) | 19.0 (21.2) | 16.7 (18.6) | 50.6 | 25.3 (25.6) | 23.9 (24.1) | 52.2 | 89.0 | 39.4 (42.8) | 27.2 (29.4) |
| 2022 | 70.2 (80.5) | 12.9 (13.4) | 26.0 (26.8) | 21.6 (22.0) | 15.8 (17.6) | 23.9 (25.1) |  | 5.3 (5.8) | -313 | 19.2 (19.4) | 13.9 (14.0) | 29.2 | 61.3 | 19.6 (20.6) | 11.2 (11.9) |
| 2023 | 18.8 (20.5) | 127 (129) | 33.4 (34.2) | 29.6 (30.0) | 14.4 (15.5) | 27.7 (28.7) | 20.0 (21.3) | 26.0 (27.7) | 51.3 | 23.9 (24.1) | 23.2 (23.4) | 39.8 | 65.1 | 32.3 (33.2) | 19.3 (20.1) |
| 2024 | 33.0 (34.8) | -4.6 | 33.6 (34.1) | 39.5 | 24.8 (25.9) | 39.4 (40.3) | 15.9 (16.6) | 17.7 (18.2) | 38.8 | 23.4 | 23.8 | 44.0 |  | 182 (185) | 28.8 (29.5) |
| 2025 | 26.1 (26.8) | -461 | 30.2 | 34.3 | 28.9 (29.4) |  | 34.8 (35.5) | 45.6 | 31.7 | 28.8 | 27.5 | 36.3 | 45.9 | 70.6 | 28.6 (28.9) |
| Dec 2026 (TTM, heading) | 24.4 | -26 | 23.5 | 37.1 | 34.5 | 20.1 | 13.3 | 53.3 | 21.2 | 14.5 | 24.2 | 18.5 | 28.2 | 48.9 | n/a |

Last row: "P/E ratio as of December 2026 (TTM)" from the page heading (TSM: heading absent). First year in the vendor's P/E table: 2001: TSM; 2009: IBM, AAPL, CSCO, AMZN, GOOGL; 2011: NOK, NFLX; 2012: INTC, MSFT, QCOM, META, NVDA; 2013: AVGO; 2015: ORCL. Years missing inside a table: AAPL 2010; ORCL 2020, 2025; QCOM 2013, 2014, 2022; NOK 2012, 2013; NVDA 2024.

### 6b. P/S at year-end (vendor value)

[FACT per companiesmarketcap.com, secondary] The vendor's P/S equals its market cap divided by trailing revenue (checked for INTC against 10-K revenue, section 7c), so no restatement. Values as printed by the vendor. **The 2026 row is the vendor's latest fiscal-quarter-end point (dated 2026-07-31 to 2026-10-31, depending on the company), not a year-end value and not the current value.** The vendor's *current* P/S figures are not shown: heading and text of its pages disagree for 35 of 39 companies (`data/valuation_latest.csv`).

| Year | IBM | INTC | MSFT | AAPL | CSCO | ORCL | QCOM | NOK | AMZN | GOOGL | META | NFLX | NVDA | AVGO | TSM |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 2001 | 2.47 | 7.93 | 13.4 | 1.35 | 6.13 | 7.3 | 14.4 | 4.42 | 1.29 |  |  |  | 3.8 |  | 14.6 |
| 2002 | 1.64 | 3.83 | 8.99 | 0.8841 | 4.19 | 6.78 | 8.35 | 2.53 | 1.86 |  |  |  | 0.6446 |  | 5.32 |
| 2003 | 1.76 | 6.9 | 8.62 | 1.17 | 7.56 | 6.47 | 10.7 | 2.37 | 4.03 |  |  | 4.15 | 1.05 |  | 6.56 |
| 2004 | 1.69 | 4.28 | 7.56 | 2.67 | 5.53 | 6.16 | 13.8 | 1.96 | 2.62 |  |  | 1.28 | 1.25 |  | 5.05 |
| 2005 | 1.41 | 3.81 | 6.57 | 3.75 | 4.23 | 5.03 | 11.8 | 1.96 | 2.31 |  |  | 2.18 | 2.49 |  | 5.83 |
| 2006 | 1.63 | 3.3 | 6.34 | 3.53 | 4.86 | 6.14 | 8.02 | 1.6 | 1.53 |  |  | 1.78 | 4.39 |  | 5.8 |
| 2007 | 1.51 | 4.03 | 5.74 | 6.57 | 5.54 | 5.15 | 6.9 | 2.13 | 2.6 |  |  | 1.43 | 5.21 |  | 5.13 |
| 2008 | 1.09 | 2.17 | 2.79 | 2.19 | 2.6 | 3.45 | 5.27 | 0.7823 | 1.15 |  |  | 1.29 | 1.13 |  | 3.99 |
| 2009 | 1.78 | 3.21 | 4.58 | 4.3 | 3.77 | 4.76 | 7.33 | 0.6758 | 2.44 |  |  | 1.76 | 2.32 |  | 5.64 |
| 2010 | 1.8 | 2.66 | 3.52 | 3.89 | 3.06 | 4.27 | 6.93 | 0.6852 | 2.37 |  |  | 4.29 | 1.9 | 2.82 | 4.4 |
| 2011 | 2.03 | 2.29 | 3.03 | 2.95 | 2.28 | 4.3 | 5.66 | 0.3398 | 1.64 |  |  | 1.14 | 2.27 | 3.56 | 4.51 |
| 2012 | 2.05 | 1.91 | 3.07 | 3.03 | 1.95 | 4.1 | 5.19 | 0.3691 | 1.86 |  | 12.4 | 1.43 | 1.8 | 3.43 | 4.97 |
| 2013 | 1.99 | 2.45 | 3.72 | 2.88 | 2.47 | 4.28 | 4.92 | 5.11 | 2.46 |  | 17.7 | 5.02 | 2.15 | 4.46 | 4.59 |
| 2014 | 1.71 | 3.08 | 4.08 | 3.22 | 2.64 | 4.84 | 4.56 | 1.84 | 1.62 | 5.45 | 17.4 | 3.75 | 2.31 | 5.11 | 4.64 |
| 2015 | 1.63 | 2.94 | 4.99 | 2.48 | 2.96 | 4.38 | 3.12 | 2.1 | 2.97 | 7.04 | 16.5 | 7.22 | 3.15 | 4.97 | 4.16 |
| 2016 | 1.97 | 2.89 | 5.43 | 2.79 | 3.15 | 4.43 | 4.05 | 1.07 | 2.62 | 5.97 | 12 | 6.02 | 6.2 | 5.12 | 4.99 |
| 2017 | 1.79 | 3.44 | 6.6 | 3.6 | 3.54 | 5.24 | 4.24 | 0.977 | 3.17 | 6.58 | 12.6 | 7.1 | 13.8 | 6.12 | 6.05 |
| 2018 | 1.27 | 2.99 | 6.59 | 2.85 | 4.11 | 4.46 | 3.21 | 1.22 | 3.17 | 5.29 | 6.7 | 7.4 | 10.3 | 4.43 | 5.66 |
| 2019 | 1.54 | 3.57 | 8.94 | 4.81 | 3.88 | 4.66 | 4.11 | 0.7945 | 3.28 | 5.69 | 8.28 | 7.04 | 12.3 | 5.14 | 8.05 |
| 2020 | 1.52 | 2.62 | 11 | 7.67 | 3.15 | 4.41 | 6.46 | 0.8568 | 4.23 | 6.49 | 9.05 | 9.56 | 21 | 5.92 | 10.2 |
| 2021 | 2.73 | 2.65 | 13.6 | 7.67 | 4.65 | 5.85 | 5.71 | 1.38 | 3.6 | 7.44 | 7.82 | 9.01 | 26.3 | 7.97 | 10 |
| 2022 | 2.09 | 1.73 | 8.76 | 5.33 | 3.57 | 4.88 | 2.87 | 0.9986 | 1.67 | 4.05 | 2.74 | 4.15 | 11.7 | 5.73 | 5.23 |
| 2023 | 2.41 | 3.91 | 12.3 | 7.76 | 3.6 | 6.22 | 4.44 | 0.8142 | 2.73 | 5.72 | 6.74 | 6.32 | 22.4 | 9.66 | 7.66 |
| 2024 | 3.28 | 1.65 | 12.2 | 9.52 | 4.18 | 9.32 | 4.29 | 1.17 | 3.69 | 6.76 | 9.2 | 9.95 | 28.7 | 15.3 | 11.8 |
| 2025 | 4.03 | 3.55 | 11.5 | 9.18 | 4.99 | 9.44 | 4.16 | 1.63 | 3.38 | 9.45 | 8.16 | 8.53 | 26.3 | 27.3 | 13.6 |
| 2026 (latest quarter-end point) | 3 | 10.5 | 11.1 | 10.2 | 6.15 | 6.05 | 4.58 | 2.5 | 3.49 | 8.84 | 7.68 | 5.61 | 16 | 20.8 |  |

## 7. Verification

Full output: `data/verification_report.md` (generated by `tools/verify_dataset.py`).

### 7a. Spot checks recomputed from the raw Yahoo responses

Source: cached Yahoo responses of 2026-12-21, read with separate code; as of 2026-12-18. [INFERENCE: computed from Yahoo adjusted prices] "Match" compares with `returns_by_window.csv`.

| # | Symbol | Basis | Start month | Start value | End month | End value | Multiple = end / start | Return | Value in returns_by_window.csv | Match | Expectation in the brief |
|---:|---|---|---|---:|---|---:|---:|---:|---:|---|---|
| 1 | MSFT | adjclose (total return) | 1999-12 | 35.3656 | 2009-12 | 22.5916 | 0.6388x | -36.1% | 0.6388x | yes | clearly negative |
| 2 | CSCO | adjclose (total return) | 2000-03 | 49.3787 | 2002-09 | 6.69346 | 0.1356x | -86.4% | 0.1356x | yes | roughly -85% |
| 3 | AAPL | adjclose (total return) | 2007-06 | 3.6474 | 2015-12 | 23.6505 | 6.4842x | +548.4% | 6.4842x | yes |  |
| 4 | NVDA | adjclose (total return) | 2022-11 | 16.8397 | 2026-12 | 141.22 | 8.3861x | +738.6% | 8.3861x | yes |  |
| 5 | ^SP500TR | close (price) | 1999-12 | 2021.4 | 2009-12 | 1837.5 | 0.9090x | -9.1% | 0.9090x | yes | slightly negative, about -9% |
| 6 | IBM | adjclose (total return) | 1972-12 | 4.01935 | 1982-12 | 7.1471 | 1.7782x | +77.8% | 1.7782x | yes |  |
| 7 | IBM | close (price) | 1972-12 | 19.2161 | 1982-12 | 23.0043 | 1.1971x | +19.7% | 1.1971x | yes | price only |
| 8 | AMZN | adjclose (total return) | 1999-12 | 3.80625 | 2009-12 | 6.726 | 1.7671x | +76.7% | 1.7671x | yes |  |
| 9 | META | adjclose (total return) | 2021-12 | 332.905 | 2022-11 | 116.89 | 0.3511x | -64.9% | 0.3511x | yes |  |
| 10 | TXN | adjclose (total return) | 1979-12 | 0.812548 | 1989-12 | 1.18893 | 1.4632x | +46.3% | 1.4632x | yes | start month comes from the daily backfill |
| 11 | INTC | adjclose (total return) | 2019-12 | 52.7932 | 2026-12 | 58.8 | 1.1138x | +11.4% | 1.1138x | yes |  |
| 12 | ^SP500TR | close (price) | 1989-12 | 379.41 | 1999-12 | 2021.4 | 5.3277x | +432.8% | 5.3277x | yes |  |

### 7b. S&P 500 total return: `^SP500TR` vs the product of Damodaran's annual returns

Source: Yahoo `^SP500TR` month-end closes and Damodaran `histretSP.html`, both accessed 2026-12-21; spans end 1999-12 to 2025-12. [INFERENCE: ratio of index levels vs product of (1 + annual return)]

| Span | `^SP500TR` multiple | Product of Damodaran annual returns | Difference |
|---|---:|---:|---:|
| 1989-12 -> 1999-12 | 5.3277x | 5.2560x | +1.37% |
| 1999-12 -> 2009-12 | 0.9090x | 0.9086x | +0.05% |
| 2009-12 -> 2019-12 | 3.5666x | 3.5292x | +1.06% |
| 1988-12 -> 2025-12 | 52.8268x | 51.0562x | +3.47% |

The 1989-12 -> 1999-12 pair differs by +1.37% over ten years (about +0.14% a year), a little more than the 1% expected in the brief; the gap has the same sign in most single years (section 2, point 6).

### 7c. Vendor P/E and P/S against primary data

Source: SEC XBRL diluted EPS (INTC: 10-K annual; MSFT: fiscal year minus first half plus next first half), Yahoo December `close` / `adjclose`, vendor year-end P/E; all accessed 2026-12-21. [INFERENCE: P/E recomputed both ways] Full table with accession numbers: `data/vendor_pe_bias_check.csv`.

| Company | Year | TTM diluted EPS (SEC) | P/E on `close` | P/E on `adjclose` | Vendor P/E | Vendor / P/E on close | `adjclose` / `close` |
|---|---|---:|---:|---:|---:|---:|---:|
| INTC | 2012 | 2.13 | 9.68 | 6.92 | 6.7 | 0.692 | 0.715 |
| INTC | 2016 | 2.12 | 17.11 | 13.97 | 13.6 | 0.795 | 0.816 |
| INTC | 2020 | 4.94 | 10.09 | 9.12 | 9.04 | 0.896 | 0.904 |
| INTC | 2024 | -4.38 | -4.58 | -4.58 | -4.58 | 1.001 | 1.000 |
| MSFT | 2012 | 1.82 | 14.68 | 11.72 | 11.7 | 0.797 | 0.799 |
| MSFT | 2016 | 2.16 | 28.77 | 25.67 | 23.1 | 0.803 | 0.892 |
| MSFT | 2020 | 6.71 | 33.15 | 31.54 | 31.5 | 0.950 | 0.952 |
| MSFT | 2024 | 12.41 | 33.96 | 33.44 | 33.6 | 0.989 | 0.985 |

In 25 of 28 company-years tested the last two columns agree within 0.03: the vendor's historical P/E follows the dividend-adjusted price, not the price that was actually quoted. Vendor P/S x 10-K revenue / vendor market cap for INTC, 13 years to 2024: 0.999 to 1.002 (P/S is consistent with its market cap).

### 7d. Series checks, "as of" date, cross-source check

- Broken-series scan over all 43 series (missing months, zero/negative values, a one-month change above 5x or below 0.2x, `adjclose` above `close`, falling `adjclose/close` ratio): No finding: no gap, no non-positive value, no monthly change above 5x / below 0.2x, no adjclose anomaly.
- `adjclose` behaves as a total-return series: rebuilding the return from `close` plus the dividend events gives the same multiple within 2.4% in 8 test windows (largest gap: HPQ 1999-12 -> 2009-12, where a 7.08 distribution on 2000-06-05, 25.9% of the price, is booked as a dividend).
- Last trade date (exchange time zone) per symbol: 2026-12-18 for all 43 symbols. Last trade times (UTC): 2026-12-18T21:00:00Z to 2026-12-18T22:15:59Z. Downloads ran 2026-12-21T07:27:57Z to 2026-12-21T07:33:47Z (before the US market opened on Monday 2026-12-21), so the last bar (labelled 2026-12) is the Friday 2026-12-18 close.
- Largest one-month moves in 2026 in the source: INTC 2026-04 +114.1%; DELL 2026-05 +101.4%; MU 2026-05 +87.8%; APP 2026-11 +78.9%; AMD 2026-04 +74.3%; SMCI 2026-05 +68.2%. They are large; the vendor's market-cap series moves the same way in those months.
- Yahoo price change vs vendor market-cap change, 2024-12 -> 2025-12 and 2025-12 -> latest, 39 stocks: Gaps above 15 pp: INTC 2025->2026: price +59.3% vs market cap +81.0%; BB 2025->2026: price +235.6% vs market cap +217.1%; DELL 2025->2026: price +181.4% vs market cap +155.0%.

## 8. Failures and caveats

1. **Downloads.** Yahoo: all 43 symbols and all 10 daily backfill files succeeded; HTTP 429 was returned 3 times (twice on the first call, once later) and each cleared after the 90-second wait. No symbol failed. companiesmarketcap.com: 39 of 39 companies; two first-guess slugs failed (VRT: `vertiv` -> HTTP 404; SMCI: `super-micro-computer` -> HTTP 404) and the fall-backs `vertiv-holdings` and `supermicro` worked.
2. **Deviations from the brief.** (a) Pre-1985 months come from daily bars for 10 symbols (section 2, point 2), 10 extra API calls. (b) Yahoo calls were spaced 8 seconds. (c) Extra outputs: `^GSPC` rows, the drawdown catalogue, the vendor's chart series, the P/E restatement and its SEC check (6 calls to data.sec.gov).
3. **Survivorship.** Only tickers that still trade are in the dataset. DEC, Yahoo, AOL, Sun, Lucent, Nortel, Twitter and other delisted names are absent, so the tables understate how badly some past leaders ended.
4. **Vendor-computed adjustments.** `adjclose` and the split history are Yahoo's. Spin-offs and share exchanges are handled in two different ways: as split-like factors that also change `close` (IBM 2021-11-04 1046:1000; HPQ 2015-11-02 2202:1000; EBAY 2015-07-20 2376:1000; DELL 2018-12-28 1806:1000 and 2021-11-02 1973:1000), or as a large dividend that changes only `adjclose` (HPQ 2000-06-05, 7.08 = 25.9% of the price; GLW 1997-01-14, 2.33 = 15.1%). In the second case the price basis shows the full drop: use the total-return basis for HPQ and GLW around those dates. What each event was (which spin-off) was not verified here.
5. **Dividend history may be incomplete for ADRs.** First dividend on record: ERIC 1992-05-08 (series starts 1981-08), NOK 1995-03-30, TSM 2004-06-14, ASML 2007-10-01. If cash dividends were paid earlier, total returns before those dates are understated. Not checked against company records.
6. **Series follow today's ticker.** Yahoo's DELL series starts 2016-08 (first dividend on record 2022-04-19; split-like factors on 2018-12-28 and 2021-11-02) and its VRT series starts 2018-08 (first dividend on record 2020-12-01). Which security the first years of these two series represent (for example a listing that existed before a merger or share exchange) was not checked against company filings [unverified]: treat DELL before 2019 and VRT before 2020 with caution. The META series starts 2012-05 and GOOGL 2004-08 under today's tickers.
7. **Full history starts at the first month-end close**, not at the IPO price or first trade, and "latest" is a mid-month close (2026-12-18).
8. **S&P 500 total return before 1988** is exact to Damodaran only December to December; monthly values and windows starting or ending in other months (PC era start 1980-12 is a December; dead-money spans before 1988 mostly are not) are approximations. Damodaran's annual figure runs slightly below the reinvested index (section 2, point 6).
9. **Month-end data.** Peaks, troughs and recovery dates are month-end values. Daily highs were higher and lows lower; a recovery month can be one or two months late against daily data. AMZN's month-end high of 1999 was March, not December; AMD's 2006 month-end high stayed 4.5% below its 2000 high, so 2000-2019 is one episode (section 4a).
10. **Vendor P/E.** Too low for past years of dividend payers (restated values in 6a are an estimate using December's `close/adjclose`, the month the vendor prices its year-end P/E at: section 2, point 10). The P/E tables of the 15 companies start between 2001 and 2015, skip years (listed under table 6a), and print `> 1000` / `< -1000` / `N/A` for some cells. Year-end P/S of CSCO, ORCL, NVDA, AVGO (and 6 others) is dated October or November, not December. Single vendor cells look out of line with their neighbours and were not verified (for example NOK P/S 2012: 0.3691, 2013: 5.11, 2014: 1.84). Vendor market cap history starts 1996 at the earliest; the Alphabet page (ticker GOOG) starts in 2014.
11. **2026 data.** Several stocks moved very far in 2026 according to both sources (section 7d). These values were not checked against company filings or exchange records; anyone quoting a 2026 figure should re-check it against a second price source.
12. **Not done.** No inflation adjustment, no currency conversion (all series are USD; ADRs include the exchange-rate effect), no taxes or costs, no intra-month data.

