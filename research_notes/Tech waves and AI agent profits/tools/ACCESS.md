# Network access for this research run (tested 2026-12-21)

All outbound traffic goes through a proxy with an allow-list. **Only the hosts listed here respond.**
Do not probe other hosts: the proxy refuses them and each try wastes time. Never disable TLS
verification, never unset `HTTPS_PROXY`, never use a relay/cache/reader service to reach a refused host.
A site's own refusal (bot check, login, paywall, 403, 429) means no: do not try to get round it.
Send no personal details (names, emails, account ids) to any outside service.

Tools dir: `/home/user/Agent-research/research_notes/Tech waves and AI agent profits/tools/`

- `fetch.sh URL OUTFILE [pause_seconds]` — polite curl wrapper (generic client name, pause before each call).
  Prints `HTTP_CODE BYTES OUTFILE`. Trust the file only on 200.
- `html2text.py FILE [max_chars] [regex]` — strip HTML to text; with a regex, print only matching lines (+1 line of context).
  Always save pages to a scratch file and grep/trim them. **Never print a whole page or JSON file into your context.**

Scratch space for downloads: `/tmp/claude-0/s/429345258559/scratchpad/<your-topic>/` (create it). Do not download into the repo.

## A. Works with `curl` through Bash (use `fetch.sh`). Do NOT use the WebFetch tool for these hosts — it fails on them.

| Host | What it gives | Notes |
|---|---|---|
| `data.sec.gov` | **SEC EDGAR APIs — primary source.** Filing index per company: `https://data.sec.gov/submissions/CIK##########.json` (10-digit zero-padded CIK; lists form type, filing date, report date, accession number, primary document, 8-K item numbers). One XBRL concept: `https://data.sec.gov/api/xbrl/companyconcept/CIK##########/us-gaap/<Tag>.json`. All XBRL facts for a company: `https://data.sec.gov/api/xbrl/companyfacts/CIK##########.json` (5–15 MB: save to disk, parse with Python). Cross-company frame: `https://data.sec.gov/api/xbrl/frames/us-gaap/<Tag>/USD/CY2025.json` | XBRL covers roughly FY2009 onward for US filers (20-F/IFRS filers: `ifrs-full` taxonomy, later years). Only consolidated (non-segment) facts are in these APIs. Each fact carries `accn` (accession number), `form`, `fy`, `fp`, `filed`, `start`, `end` — cite these. Pause ≥0.5 s between calls. |
| `www.fool.com` | Earnings-call transcripts (verbatim text of the call; treat management statements as primary, the page as the carrier). URL pattern: `https://www.fool.com/earnings/call-transcripts/YYYY/MM/DD/<company>-<ticker>-q<N>-<FY>-earnings-call-transcript/`. Find exact URLs with WebSearch (`fool.com <company> Q3 2026 earnings call transcript`). | Pages are ~0.5–1 MB of HTML: always pipe through `html2text.py` with a regex. |
| `en.wikipedia.org` | Background and pre-1993 history. Raw text: `https://en.wikipedia.org/w/index.php?title=<Page_Title>&action=raw` | **Secondary source** — label it so, and prefer the reference it cites. |
| `companiesmarketcap.com` | Year-end market cap history (`https://companiesmarketcap.com/<slug>/marketcap/`), also `/revenue/`, `/earnings/`, `/pe-ratio/`, `/operating-margin/`, `/shares-outstanding/`, `/total-debt/`. Slugs: `cisco`, `microsoft`, `intel`, `ibm`, `apple`, `amazon`, `alphabet-google`, `meta-platforms`, `nvidia`, `nokia`, `qualcomm`, `netflix`, `oracle`, `tsmc`, `broadcom`, ... | **Secondary source** (data vendor). Label it so. Market-cap series usually start 1996–2001. |
| `pages.stern.nyu.edu` | Damodaran (NYU Stern) datasets, e.g. annual S&P 500 total returns since 1928: `https://pages.stern.nyu.edu/~adamodar/New_Home_Page/datafile/histretSP.html` | Academic secondary source. |
| `openai.com`, `www.anthropic.com` | Company announcements (funding, revenue statements, product launches). | Primary for what the company itself states. |
| `query1.finance.yahoo.com` | Price history API. | **Reserved for the price-data builder only.** It rate-limits hard (HTTP 429). All other researchers must not call it; ask for price/return numbers from the dataset instead (see `data/` folder). |

## B. Works with the WebFetch tool only (hosts allowed when the session started)

`www.cnbc.com`, `techcrunch.com`, `www.tipranks.com`, `the-decoder.com`, `www.theregister.com`, `thenextweb.com`, `www.techrepublic.com`.
(curl gets a bot refusal on cnbc.com; use WebFetch.)

## C. Does not work — do not try

- `www.sec.gov` (the filing **documents** archive): refuses clients that do not declare a contact. Status may change during the run — if the coordinator sends you a message with a declared client string, use exactly that string for `www.sec.gov` and nothing else. Until then, use the `data.sec.gov` APIs above for numbers, and transcripts for management commentary.
- `efts.sec.gov`, `stooq.com`, `www.eia.gov`, `www.iea.org`: bot checks.
- Any host not listed in A or B: refused by the proxy (company IR sites, news sites, Reuters, Bloomberg, FT, etc.). For those, the WebSearch tool's result summaries are the only route — when you rely on a search summary, record the URL and mark the fact `[search summary — not read in full]`.

## Search budget

WebSearch calls are capped for the whole run and shared by everyone. Your brief gives your budget; do not exceed it.
Use `mode: "standard"` by default; `"extended"` only for very recent facts (Q4 2026) that standard search misses.
Send several searches in one turn when you can.

## Sourcing rules (the user's rules — they bind every note)

- **No number without a source.** Every figure needs: source name, document (form type + period, or article title), date, and URL or accession number.
- Mark every statement as **[FACT]** (directly from a source), **[INFERENCE]** (your arithmetic or reasoning from facts — show the arithmetic), or **[OPINION]**.
- Prefer primary sources: SEC filings (via XBRL API), company press releases, earnings-call statements. Label secondary sources as secondary.
- Give the date of every data point ("as of"). Today is 2026-12-21. The user wants the latest data.
- If two sources disagree, record both and say which you trust and why.
- If you could not verify something, say so plainly; do not fill gaps from memory. Your training data may be out of date for 2026 — check before asserting anything about 2026.
