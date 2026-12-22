# Network access and sourcing rules for this research run (tested 2026-12-21)

All outbound traffic goes through a proxy with an allow-list. **Only the hosts listed here respond.**
Do not probe other hosts: the proxy refuses them and each try wastes time. Never disable TLS
verification, never unset `HTTPS_PROXY`, never use a relay/cache/reader service to reach a refused host.
A site's own refusal (bot check, login, paywall, 403, 429) means no: do not try to get round it.
Send no personal details (names, emails, account ids) to any outside service.

Helper scripts (shared with the earlier report):
`research_notes/Tech waves and AI agent profits/tools/`

- `fetch.sh URL OUTFILE [pause_seconds]` — polite curl wrapper (generic client name, pause before each call).
  Prints `HTTP_CODE BYTES OUTFILE`. Trust the file only on 200.
- `html2text.py FILE [max_chars] [regex]` — strip HTML to text; with a regex, print only matching lines (+1 line of context).
  Always save pages to a scratch file and grep/trim them. **Never print a whole page or JSON file into your context.**

Downloads go to a scratch folder outside the repo. Do not download into the repo.

## A. Works with `curl` through Bash (use `fetch.sh`)

| Host | What it gives | Notes |
|---|---|---|
| `en.wikipedia.org` | Company and event history. Raw text: `https://en.wikipedia.org/w/index.php?title=<Page_Title>&action=raw` | **Secondary source**: label it so and prefer the reference it cites. Good pages: Tencent, Alibaba_Group, Baidu, NetEase, Sina_Corp, Sohu, Lenovo, Huawei, ZTE, Xiaomi, ByteDance, Pinduoduo, Meituan, Kuaishou, DiDi, Ant_Group, DeepSeek, Cambricon_Technologies, Semiconductor_Manufacturing_International_Corporation, Meta_Platforms. |
| `companiesmarketcap.com` | Year-end market value history `https://companiesmarketcap.com/<slug>/marketcap/`; also `/revenue/`, `/earnings/`, `/pe-ratio/`, `/operating-margin/`. Slugs: `tencent`, `alibaba`, `baidu`, `netease`, `pinduoduo`, `jd-com`, `meituan`, `xiaomi`, `lenovo`, `smic`, `kuaishou`, `meta-platforms`, `oracle`, `ibm` ... (guess the slug; a wrong one returns 404) | **Secondary source** (data vendor), values in US dollars. Its pre-2009 "earnings" are pre-tax. |
| `www.fool.com` | Earnings-call transcripts (management statements are primary; the page is the carrier). Latest calls found on 2026-12-21: Alibaba `https://www.fool.com/earnings/call-transcripts/2026/11/19/alibaba-baba-q2-2027-earnings-call-transcript/` and `.../2026/08/27/alibaba-baba-q1-2027-earnings-call-transcript/`; Baidu `.../2026/11/16/baidu-bidu-q3-2026-earnings-call-transcript/`; PDD `.../2026/11/19/pdd-pdd-q3-2026-earnings-call-transcript/`; JD `.../2026/11/17/jdcom-jd-q3-2026-earnings-call-transcript/`; NetEase `.../2026/11/19/netease-ntes-q3-2026-earnings-call-transcript/`; Bilibili `.../2026/11/24/bilibili-bili-q3-2026-earnings-call-transcript/`; Tencent Music `.../2026/11/17/tencent-music-tme-q3-2026-earnings-call-transcript/`; Meta `.../2026/10/21/meta-meta-q3-2026-earnings-call-transcript/` and `.../2026/08/07/meta-meta-q2-2026-earnings-call-transcript/`; IBM `.../2026/10/21/ibm-ibm-q3-2026-earnings-call-transcript/`; Oracle `.../2026/12/15/oracle-orcl-q2-2027-earnings-call-transcript/`. Tencent Holdings: the newest transcript there is `.../2025/03/19/tencent-tcehy-q4-2024-earnings-call-transcript/` (nothing later was listed). A company's list of transcripts: `https://www.fool.com/quote/<exchange>/<ticker>/` (e.g. `nyse/baba`, `nasdaq/meta`, `otc/tcehy`); grep it for `earnings/call-transcripts/`. | Pages are ~0.5–1 MB of HTML: always pipe through `html2text.py` with a regex. |
| `data.sec.gov` | SEC XBRL APIs (primary). `https://data.sec.gov/api/xbrl/companyfacts/CIK##########.json` (10-digit CIK). Chinese ADR filers (form 20-F) are covered: Alibaba CIK 1577552, Baidu 1329099, JD.com 1549802, PDD 1737806, NetEase 1110646. | The series are built by `build_cn_fundamentals.py`. |
| Chinese news and portals: `finance.sina.com.cn`, `finance.sina.cn`, `www.yicai.com`, `www.tmtpost.com`, `tech.ifeng.com`, `i.ifeng.com`, `www.ithome.com`, `news.qq.com`, `www.sohu.com`, `www.163.com`, `c.m.163.com`, `www.chinanews.com.cn`, `www.stdaily.com`, `mp.weixin.qq.com` | Chinese-language reporting of company results (Tencent, ByteDance, Huawei, Xiaomi, Meituan, SMIC, Cambricon...), policy and industry data. | Secondary (press). Results articles usually quote the company's announcement: say so. Some article pages need JavaScript; if the text is empty, treat the search summary as the source and mark it. |
| English tech press: `technode.com`, `techcrunch.com`, `the-decoder.com`, `www.theregister.com`, `thenextweb.com`, `www.techrepublic.com` | China tech and AI news. | Secondary (press). |
| `pages.stern.nyu.edu`, `openai.com`, `www.anthropic.com` | Damodaran data; company posts. | |

## B. WebFetch tool only (curl is refused by the site)

`www.cnbc.com`, `www.tipranks.com`. WebFetch also works for the hosts in A that are news sites.

## C. Does not work — do not try

- `query1.finance.yahoo.com` / `query2.finance.yahoo.com`: hard rate limit. Used only by the price scripts in this folder, one request at a time with long pauses; every return comes from the two price files.
- `www.sec.gov` (document archive), `efts.sec.gov`, `stooq.com`, `www.eia.gov`, `www.iea.org`: refuse automated clients.
- Any host not listed in A or B is refused by the proxy (company investor-relations sites, HKEX, Reuters, Bloomberg, FT, Caixin, SCMP, 36kr, zh.wikipedia.org...). For those, the WebSearch tool's result summaries are the only route — when you rely on a search summary, record the URL and mark the fact `[search summary — not read in full]`.

## Search budget

WebSearch calls are capped for the whole run and shared by everyone. **Your budget is the number given in your task prompt (25–35 searches).** Count them and stop at your number.
If WebSearch starts to fail with a limit message, stop searching at once and finish from pages you can fetch.
Use `mode: "standard"` by default; `"extended"` only for very recent facts (second half of 2026) that standard search misses.
Send several searches in one turn when you can. Prefer reading an allowed page in full (curl) over another search.

## Sourcing rules

- **No number without a source.** Every figure needs: source name, document (form type + period, or article title), date, and URL.
- Mark every statement as **[FACT]** (directly from a source), **[INFERENCE]** (your arithmetic or reasoning from facts — show the arithmetic), or **[OPINION]**.
- Prefer primary sources: company announcements and filings, earnings-call statements, regulators' releases. Label secondary sources (press, Wikipedia, data vendors) as secondary.
- Give the date of every data point ("as of"). Today is 2026-12-21. Use the latest data.
- Money: give the amount in the currency of the source (RMB, HK$, US$). If you convert, show the rate and its date and mark the result [INFERENCE].
- Names: give a Chinese company or product its Chinese name in characters on first mention (for example Tencent 腾讯, WeChat 微信).
- If two sources disagree, record both and say which you trust and why.
- If you could not verify something, say so plainly; do not fill gaps from memory. Your training data may be out of date for 2025–2026: check before asserting anything about those years.
- Write the notes in English (quotes from Chinese sources: give the original and an English gloss).
