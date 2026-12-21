# PC wave (1975–1995) and internet wave (1995–2005) through eight companies, plus the 1996–2002 telecom/fibre build-out — fact file

*Researcher notes, compiled 2026-12-21. Status: first full pass; 22/22 WebSearch calls used; gaps are listed at the end of each section (many pre-2009 cells could not be sourced from reachable hosts).*

**How to read the tags.** **[FACT]** = taken directly from the cited source; **[INFERENCE]** = my arithmetic/reasoning, arithmetic shown; **[OPINION]** = a judgement (mine or a quoted person's). Source labels: *primary* = company filing/press release/earnings-call statement; *secondary* = Wikipedia (read as raw wikitext 2026-12-21, URL pattern `https://en.wikipedia.org/w/index.php?title=<Page>&action=raw`), companiesmarketcap.com ("CMC", data vendor), press; **[search summary — not read in full]** = I saw only the search engine's summary of a page on a host this session cannot reach (www.sec.gov, company IR sites, news sites).

**Two data cautions for the writer.**
1. CMC's "earnings" column before 2009 is **pre-tax income, not net income** (checked: Microsoft FY2000 CMC "earnings" $14.27B vs. net income $9.421B reported by Microsoft; Cisco FY2000 $4.34B vs. $2.668B net). I label it "pre-tax (CMC)". CMC *revenue* matches company-reported revenue where I could cross-check (Microsoft FY2000 $22.95B; Cisco FY2000/01 $18.92B/$22.29B).
2. Stock-return/drawdown figures quoted below are copied from the existing dataset (`data/dead_money_episodes.csv`, `data/valuation_yearend.csv`, `data/marketcap_yearend.csv`); I did not compute any returns.

**Not covered here:** returns and post-2009 financial series — see `data_prices_returns.md` and `data/fundamentals_annual.csv`.

---

## 1. Pre-2009 benchmarks, peak market caps and peak multiples

### Takeaway
Revenue is well sourced for 1995–2008 (CMC + Wikipedia tables + Microsoft/Cisco reports); **net income/margin for the 1975–1994 markers, and Yahoo 2000/2001/2005, Google 2002, DEC FY1977/1990/1997 and the IBM mid-1980s market cap could not be sourced** (the pre-2009 10-Ks sit on www.sec.gov, which refuses this client). At the peaks, Microsoft (~80x trailing earnings), Cisco (~208x), Intel (~34–45x pre-tax, ~15–17x sales) were priced for perpetual growth; the arithmetic is below.

### Cited Findings

**IBM** (revenue = Wikipedia "gross income" table, secondary)
- 1975 revenue $14,430M; 1980 $26,210M; 1985 $50,050M; 1990 $69,010M; 1995 $71,940M [FACT, secondary] — [Wikipedia: History of IBM](https://en.wikipedia.org/w/index.php?title=History_of_IBM&action=raw). Employees 288,647 (1975) → 405,535 (1985) → 373,816 (1990) → 225,347 (1995) [FACT, same table].
- Loss of ~$8.1B: Wikipedia dates it FY1992 (announced 19 Jan 1993, "largest single-year corporate loss in US history to that point", after two years of >$1B losses) [FACT, secondary]; but Fortune (1994) and a Roanoke Times item (28 Jul 1993: Q2-1993 loss $8.04B, $14.10/share) put it in 1993 [search summary — not read in full] — [Fortune Oct 1994](https://money.cnn.com/magazines/fortune/fortune_archive/1994/10/03/79800/index.htm), [Roanoke Times 28 Jul 1993](https://scholar.lib.vt.edu/VA-news/ROA-Times/issues/1993/rt9307/930728/07280097.htm). **Conflict:** I trust 1993 (a Q2-1993 loss of $8.04B alone cannot be a 1992 number); IBM's own history page says 1992 [IBM history](https://www.ibm.com/history/e-business). The report should say "~$8B loss, 1992–93 depending on source" or verify in the 10-K.
- 1994: IBM "turned a profit of $3 billion" [FACT, secondary] (Wikipedia History of IBM). Revenue 1994 $64.05B, 1995 $71.94B, 2000 $88.39B; **pre-tax** income 1994 $5.15B, 1995 $7.81B, 2000 $11.53B [FACT, CMC secondary] — [CMC IBM revenue](https://companiesmarketcap.com/ibm/revenue/), [earnings](https://companiesmarketcap.com/ibm/earnings/). 2000 pre-tax margin = 11.53/88.39 = 13.0% [INFERENCE].
- Year-end market cap: 1996 $76.95B; 1998 $168.87B; 1999 $192.47B; 2000 $148.14B; 2001 $208.43B [FACT, CMC] — [CMC IBM marketcap](https://companiesmarketcap.com/ibm/marketcap/).

**DEC** (fiscal year ends June)
- FY1988: revenue ≈$11.48B (+22% from $9.39B); net income $1.31B (+15%) — Annual Report 1988 and Reuters Sep 1988 [search summary — not read in full] — [DEC AR 1988](https://joomla-accept.vaxbarn.com/pub/pdf/dec/corporate/DEC%20Annual%20Report%201988.pdf), [Reuters via tech-insider](https://tech-insider.org/vms/research/1988/0902.html). 10-K eleven-year summary: net income $1.306B (1988), $1.137B (1987) [search summary — not read in full] — [DEC 10-K FY1996](https://www.sec.gov/Archives/edgar/data/0000028887/000095013596004030/0000950135-96-004030.txt/seq-6). FY1988 net margin = 1.306/11.48 = 11.4% [INFERENCE]. (Note: the brief's "FY1988 = peak profit" holds on these numbers: $1.31B vs. $1.14B in FY1987.)
- "At its peak in the late 1980s, DEC had $14 billion in sales and ranked among the most profitable companies in the US" [FACT, secondary]; FY1993 revenue ≈$14B, service/maintenance >⅓ of it; employees peaked 130,000 (1980s), 53,500 at the Compaq announcement — [Wikipedia: DEC](https://en.wikipedia.org/w/index.php?title=Digital_Equipment_Corporation&action=raw).
- FY1992: "$2.8 billion in losses for its fiscal year 1992"; quarter to 30 Sep 1992 loss $260.5M; Olsen forced out July 1992 [FACT, secondary] (same page). 15 Apr 1994 quarter loss $183M, stock −$5.875 to $23 (−20%) [FACT, secondary].
- Compaq deal announced 26 Jan 1998: $30 cash + 0.945 Compaq shares per DEC share; headline $9.6B (priced on Compaq's 23 Jan 1998 close); ≈$57.41/share per CNN vs. DEC's $45.44 prior close; ~150M Compaq shares + $4.8B cash; closed June 1998 at an accounting purchase price of $9.1B [search summary — not read in full] — [CNN Money 26 Jan 1998](https://money.cnn.com/1998/01/26/technology/compaq/), [Nextgov](https://nextgov.com/digital-government/1998/02/compaq-acquires-digital-for-96b/257010), [Compaq SEC filing](https://www.sec.gov/Archives/edgar/data/714154/000101540299000214/0001015402-99-000214.txt). "Largest merger in computer industry to that time"; DEC employed ~65% more people than Compaq for ~half Compaq's sales; DEC SG&A = 24% of 1997 revenue vs. Compaq 12% [FACT, secondary, Wikipedia DEC].

**Intel**
- 1985 revenue fell 16% from the prior record $1.6B; 1985 net income ≈$1.5M [search summary — not read in full] — [Intel 1985 annual report page](https://intel.com/content/www/us/en/history/history-1985-annual-report.html). Implied 1985 revenue ≈ 1.6×0.84 = $1.34B [INFERENCE].
- 1986: net loss $173.165M; 7,200 job cuts; 1987 net income $248M [search summary — not read in full] — [Intel 1986 annual report page](https://intel.com/content/www/us/en/history/history-1986-annual-report.html). **Conflict:** one data site lists −$183.3M on $1.27B revenue; I trust Intel's own annual-report figure (−$173M).
- 1990: net income +66% y/y (absolute not retrieved) [search summary] — [Intel 1990 AR page](https://www.intel.fr/content/www/fr/fr/history/history-1990-annual-report.html).
- Revenue 1995 $16.20B; 1996 $20.84B; 1997 $25.07B; 1998 $26.27B; 1999 $29.38B; 2000 $33.72B; 2001 $26.53B; 2002 $26.76B; 2005 $38.82B; 2008 $37.58B. Pre-tax (CMC): 1995 $5.63B; 1999 $11.22B; 2000 $15.14B; 2001 $2.18B; 2005 $12.61B [FACT, CMC] — [CMC Intel revenue](https://companiesmarketcap.com/intel/revenue/), [earnings](https://companiesmarketcap.com/intel/earnings/). Year-end cap: 1996 $107.5B; 1999 $274.4B; 2000 $202.1B; 2001 $210.4B [CMC](https://companiesmarketcap.com/intel/marketcap/).
- Under Otellini revenue rose 34.2→53.3B and net income 7.5→11B (2005–2012) [FACT, secondary] — [Wikipedia Intel](https://en.wikipedia.org/w/index.php?title=Intel&action=raw).

**Microsoft** (fiscal year ends 30 June)
- FY1995: revenue $6,075M, net income $1,453M → net margin 23.9% [INFERENCE: 1,453/6,075]. FY1999: $19,747M / $7,785M → 39.4%. FY2000: $22,956M / $9,421M → 41.0% [FACT: Microsoft FY1999/FY2000 annual-report pages, search summary — not read in full] — [MS AR 2000 highlights](https://www.microsoft.com/Investor/reports/ar00/highlights.htm), [MS AR 1999](https://www.microsoft.com/Investor/reports/ar99/highlights.htm).
- FY2005 revenue $39.7B, net income $12.2B → 30.7% [FACT, secondary Wikipedia table citing boerse.de; INFERENCE margin] — [Wikipedia Microsoft](https://en.wikipedia.org/w/index.php?title=Microsoft&action=raw). CMC revenue: FY1995 $5.93B (differs slightly from $6.075B — different rounding/restatement), FY1996 $8.67B, FY1997 $11.35B, FY1998 $14.48B, FY2001 $25.29B, FY2002 $28.36B, FY2008 $60.42B [CMC](https://companiesmarketcap.com/microsoft/revenue/).
- FY2008: revenue $60,420M, operating income $22,271M, net income $17,681M [FACT, primary via SEC XBRL, `data/fundamentals_annual.csv`].
- FY1986 (IPO, March 1986) and FY1990: **not sourced** (see Gaps). Wikipedia: the IPO created three billionaires and ~12,000 millionaires among employees [FACT, secondary].
- Year-end caps: 1997 $157.4B; 1998 $348.1B; 1999 $604.4B; 2000 $230.8B; 2001 $358.1B; 2002 $276.6B; 2008 $172.9B [CMC](https://companiesmarketcap.com/microsoft/marketcap/).

**Cisco** (fiscal year ends late July)
- IPO 16 Feb 1990 at a market cap of $224M [FACT, secondary] — [Wikipedia Cisco](https://en.wikipedia.org/w/index.php?title=Cisco&action=raw).
- Revenue / net income ($M), Wikipedia table citing Cisco annual reports: FY2000 18,928 / 2,668; FY2001 22,293 / −1,014; FY2002 18,915 / 1,893; FY2003 18,878 / 3,578; FY2004 22,045 / 4,401; FY2005 24,801 / 5,741; FY2008 39,540 / 8,052 [FACT, secondary]. Net margins [INFERENCE]: FY2000 14.1% (2,668/18,928); FY2002 10.0%; FY2005 23.1%.
- FY1995 revenue $1.97B (pre-tax $0.67B); FY1996 $4.09B; FY1997 $6.44B; FY1998 $8.45B; FY1999 $12.15B [FACT, CMC] — [CMC Cisco revenue](https://companiesmarketcap.com/cisco/revenue/). FY1990 financials: not sourced.
- FY2001: 10-K says the excess-inventory charge was $2.25B in Q3 FY2001, later cut by a $187M Q4 benefit; FY2001 net loss ≈$1.01B (−$0.14/share) [search summary — not read in full] — [Cisco FY2001 10-K](https://www.sec.gov/Archives/edgar/data/0000858877/000109581101505065/f75710ex13.txt), [Fox/AP](https://www.foxnews.com/story/cisco-net-profit-tumbles-99-percent), [Cisco release](https://newsroom.cisco.com/c/r/newsroom/en/us/a/y2001/m08/cisco-systems-reports-fiscal-year-2001-and-fourth-quarter-earnings.html). FY2001 revenue still +18% (18.93→22.29B) [INFERENCE: 22.29/18.93 = 1.178]; FY2002 revenue −15.1% (22.293→18.915) [INFERENCE].
- Year-end caps: 1996 $41.7B; 1997 $56.0B; 1998 $146.0B; 1999 $355.1B; 2000 $275.3B; 2001 $132.8B; 2002 $95.2B; 2005 $105.2B [CMC](https://companiesmarketcap.com/cisco/marketcap/).

**Yahoo**
- IPO 12 Apr 1996 [search summary] (Yahoo 2012 10-K). Net revenue 1998 $203.3M; 1996 ≈$90.3M is *garbled in the summary — do not use*. 2008 revenue $7.22B [FACT, secondary — archived Wikipedia]. The same summary gives "operating income $4.13B (2008)", which is implausible against a $7.2B revenue base; **discard**. — [10-K FY1998](https://www.sec.gov/Archives/edgar/data/1011006/000104746999016912/0001047469-99-016912.txt), [archived Wikipedia 2008](https://webarchive.library.unt.edu/web/20081204185218/http://en.wikipedia.org/wiki/Yahoo!). 2000, 2001, 2005 revenue/net income: **not sourced**.
- Alibaba: 40% for $1B, Aug 2005 [FACT, secondary]; half of the Alibaba stake sold May 2012 for $7.1B cash + stock [FACT, secondary] — [Wikipedia History of Yahoo](https://en.wikipedia.org/w/index.php?title=History_of_Yahoo&action=raw).
- Verizon: announced 25 Jul 2016 at $4.83B [search summary — not read in full] ([PBS-era summary via TechSpot](https://www.techspot.com/article/2744-yahoo-what-went-wrong)); final price $4.48B after the breach disclosures, closed June 2017 [FACT, secondary Wikipedia]. Consistent: $4.83B → $4.48B.
- Peak market cap: a TechCrunch piece puts Yahoo near $100B at end-1999 [search summary]; the brief's "$125B, Jan 2000" was **not confirmed**.

**Amazon**
- Revenue ($B, CMC; rounded): 1997 0.14; 1998 0.60; 1999 1.63; 2000 2.76; 2001 3.12; 2002 3.93; 2005 8.49; 2008 19.16 [FACT, secondary] — [CMC Amazon revenue](https://companiesmarketcap.com/amazon/revenue/). Jassy 2022 letter: 1996 revenue $15M [search summary] ([Amazon letters](https://www.aboutamazon.com/news/company-news/2021-letter-to-shareholders)).
- 2008: revenue $19,166M, operating income $842M, net income $645M; 2009: $24,509M / $1,129M / $902M [FACT, primary via SEC XBRL, `data/fundamentals_annual.csv`]. (CMC lists 2008 "earnings" $0.90B = pre-tax.)
- Q4-2000: net loss $545M on revenue $972M; ~$3B cumulative loss over the 27 quarters from Q2-1997 to the first profitable year (2003) [search summary — not read in full] — [Commoncog](https://commoncog.com/c/cases/how-amazon-survived-dotcom-bust/). Full-year 2000 loss (~$1.4B) and 2002/2005 net income: **not sourced**.
- Year-end caps: 1998 $17.05B; 1999 $26.27B; 2000 $5.55B; 2001 $4.03B; 2002 $7.32B; 2008 $21.99B [CMC](https://companiesmarketcap.com/amazon/marketcap/).

**Google**
- IPO 19 Aug 2004: 19,605,052 shares at $85; raised $1.67B; market cap >$23B (172.85M shares outstanding at the time) [FACT, secondary] — [Wikipedia History of Google](https://en.wikipedia.org/w/index.php?title=History_of_Google&action=raw); [Crunchbase/TechCrunch](https://news.crunchbase.com/news/look-back-ipo-google-profit-machine/) says the same ($23B, $85).
- Revenue: 2004 $3.18B (pre-tax $0.65B); 2005 $6.13B; 2006 $10.60B; 2007 $16.59B [FACT, CMC] — [CMC Alphabet revenue](https://companiesmarketcap.com/alphabet-google/revenue/). 2008: revenue $21,796M, operating income $6,632M (30.4% = 6,632/21,796 [INFERENCE]), net income $4,227M (19.4%) [FACT, primary, SEC XBRL]. 2002 revenue: **not sourced**. H1-2004 revenue $1.351B vs. $559.8M H1-2003 [search summary] ([Crunchbase](https://news.crunchbase.com/news/look-back-ipo-google-profit-machine/)).

**Peak market caps and multiples**
- Microsoft: record $618.9B on 30 Dec 1999 [search summary — not read in full] — [Fortune 2015](https://fortune.com/2015/03/02/5-companies-nasdaq-5000/), [TechCrunch 2012](https://techcrunch.com/2012/08/20/give-the-money-back-to-the-shareholders). Multiples [INFERENCE]: on FY1999 (Jun-99) net income $7.785B → P/E = 618.9/7.785 = **79.5x**; P/S on FY1999 revenue $19.747B = 31.3x. On FY2000 (Jun-00, includes six months after the peak) 618.9/9.421 = 65.7x; 618.9/22.956 = 27.0x. True trailing-12-month at Dec 1999 not obtained.
- Cisco: close of Monday 27 Mar 2000 market value $555.5B (AP; Microsoft $541.6B) — Cisco briefly the most valuable company [search summary] — [wccftech/AP](https://wccftech.com/24-years-ago-cisco-beat-microsoft-became-worlds-most-valuable-company/), [Insider Monkey](https://insidermonkey.com/blog/cisco-systems-inc-csco-a-short-lived-battle-to-be-the-largest-tech-company-of-all-time-96630). Other sources give $579.2B vs $578.2B on 25 Mar (different share basis) — conflict noted; I use AP. Multiples [INFERENCE]: on FY2000 (Jul-00) net income $2.668B → P/E 555.5/2.668 = **208x**; P/S on FY2000 revenue 18.928B = 29.3x; on FY1999 revenue $12.15B = 45.7x. FY1999 net income not retrieved.
- Intel: ≈$509B, Aug 2000 [search summary] — [Fortune](https://fortune.com/2015/03/02/5-companies-nasdaq-5000/). Multiples [INFERENCE]: P/S = 509/29.38 (1999 revenue) = 17.3x; 509/33.72 (2000) = 15.1x. Net-income P/E not computable from sourced data; on CMC pre-tax: 509/11.22 (1999) = 45x; 509/15.14 (2000) = 34x (pre-tax, so understates the true P/E).
- Yahoo: ~$100B at end-1999 (TechCrunch snippet); Jan-2000 peak figure and Yahoo's 1999/2000 earnings not sourced → no multiple.
- IBM mid-1980s peak: **not sourced** (CMC starts 1996). Dataset: IBM price peaked 1987-08 ($40.24) and fell 75.1% to 1993-09 ($10.04) [FACT, `data/dead_money_episodes.csv`].

### Inferences
- [INFERENCE] The hardware winners' margins are not comparable to software winners': Microsoft's FY2000 net margin of 41% vs. Cisco's 14% and DEC FY1988's 11.4%.
- [INFERENCE] Cisco's FY2000 valuation implied ~208x trailing earnings; even ten years of 25% EPS growth would leave ~22x (208/1.25^10 = 22.4) — i.e., the price already assumed a decade of hyper-growth. Arithmetic only; not a forecast.
- [INFERENCE] Cisco revenue fell only 15% in FY2002 while the market value fell from $555B (Mar 2000) to $95B (end-2002): −83% = 95.15/555.5 − 1. The collapse was multiple compression, not collapse of the business.

### Gaps
- Net income/margin: IBM 1975/80/85/90/2000; DEC FY1977, FY1990, FY1997; Intel 1980, 1990, 1995–2000 net income; Microsoft FY1986, FY1990; Cisco FY1990, FY1995 net; Yahoo 1996/2000/2001/2005; Amazon 2000/2002/2005 net; Google 2002. Cause: pre-2009 10-Ks are on www.sec.gov (refused); the web-search budget was spent on other questions. Recommended: have a session with a declared SEC client string pull the 10-K "selected financial data" tables (DEC FY1996 10-K carries an eleven-year summary: accession 0000950135-96-004030).
- DEC's 1987 peak share price/market cap; IBM mid-1980s market cap; Yahoo Jan-2000 peak cap; true trailing-12-month P/Es at the peaks.
- DOJ "Microsoft at a glance" bar-graph reading (net income "~$90M by 1993") looks wrong against known FY1993 profits and was not used.

---

## 2. Why each company won its wave: the control point

### Takeaway
Each winner owned a *standard that others had to be compatible with*: IBM the System/360 family and the account relationship; DEC the PDP-11/VAX line; Intel the sole-sourced x86 plus fab scale; Microsoft the PC operating system; Cisco the internet's routing layer plus an acquisition machine; Yahoo traffic; Google the search+auction loop; Amazon scale plus reinvestment. Quantified share figures (IBM share of industry profit, Cisco router share, Google search share) were **not retrieved**.

### Cited Findings
- **IBM:** System/360 (7 Apr 1964) was "the first large family of computers to use interchangeable software and peripheral equipment"; within two years it became the dominant mainframe and a de-facto standard [FACT, secondary] — [Wikipedia History of IBM](https://en.wikipedia.org/w/index.php?title=History_of_IBM&action=raw). In Europe, as of 1971, IBM had >50% market share in almost every country; "the only truly international computer company" (Datamation) [FACT, secondary]; dominance let it "keep prices high and rarely update products" (Datamation 1971; Wikipedia) [FACT, secondary].
- **DEC:** PDP-11 and VAX "continued to sell in record numbers"; DEC took an estimated $2B from IBM in the mid-1980s; 1986 profits +38% when the industry fell; by 1987 "threatening IBM's number one position" [FACT, secondary] — [Wikipedia DEC](https://en.wikipedia.org/w/index.php?title=Digital_Equipment_Corporation&action=raw). FY1988: $11.48B revenue, $1.31B profit (Section 1).
- **Intel:** In 1983 Grove focused the company on microprocessors; "a key element was the notion, then considered radical, of becoming the single source for successors to the 8086"; he produced processors in three geographically separate fabs (so customers could rely on one supplier) and stopped licensing designs to rivals such as AMD [FACT, secondary] — [Wikipedia Intel](https://en.wikipedia.org/w/index.php?title=Intel&action=raw). The 1985–86 exit from DRAM is in Section 3.
- **Microsoft:** Per-processor licensing: **not sourced**. What I can cite: Wikipedia says Microsoft "rose to dominate the PC operating system market with MS-DOS in the mid-1980s, followed by Windows" [FACT, secondary]; in 1994 Microsoft offered IBM the same Windows 95 licence terms as Compaq if IBM ended OS/2 — IBM refused [FACT, secondary, Wikipedia History of IBM] — i.e., the OEM licence terms were the lever.
- **Cisco:** 11 acquisitions in 1995–96; bought Cerent for ~$7B in 1999 [FACT, secondary] — [Wikipedia Cisco](https://en.wikipedia.org/w/index.php?title=Cisco&action=raw). Juniper (first product 1999) took ~30% of Cisco's service-provider share by 2000 [FACT, secondary] — i.e., Cisco's core-router share was high enough to lose 30% points. Router share numbers: not sourced.
- **Yahoo:** Wikipedia: Yahoo was one of the internet-era pioneers (founded Jan 1994); in July 2013 comScore showed more US visitors to Yahoo sites than Google [FACT, secondary] — [Wikipedia Yahoo](https://en.wikipedia.org/w/index.php?title=Yahoo&action=raw). Page's/Brin's offer to sell Google for $1M was declined by Yahoo (per Wikipedia Yahoo) — **conflict**: [Wikipedia History of Google] says the $1M offer (later $750K via Khosla) was made in early 1999 to Excite's CEO George Bell, who rejected it. I cannot reconcile; the report should say "offered to portals incl. Excite, and per one account Yahoo, in 1998–99".
- **Google:** From 2000 Google sold text ads "based on a combination of price bid and click-throughs" [FACT, secondary] — [Wikipedia History of Google](https://en.wikipedia.org/w/index.php?title=History_of_Google&action=raw). Yahoo used Google for search from June 2000 and dropped it on 18 Feb 2004, which "cost Google some market share" [FACT, secondary]. 1998 index ≈60M pages; Salon already argued Google's results beat Hotbot/Excite [FACT, secondary]. Search share %: not sourced. Q3 2026: "year-over-year query growth rate is the highest in 5 years" (Pichai) — see Section 3.
- **Amazon:** Cumulative losses ~$3B over 27 quarters while reinvesting (Section 1). Wikipedia on AWS origin: Amazon was "frustrated with the speed of its software engineering" and adopted Matt Round's recommendations (REST, autonomy, standardised infrastructure, continuous deployment); Jeff Barr credits a ~week-long brainstorm for what became EC2/S3/RDS [FACT, secondary] — [Wikipedia AWS](https://en.wikipedia.org/w/index.php?title=Amazon_Web_Services&action=raw).

### Inferences
- [INFERENCE] In every case the control point was a *standard* (instruction set, OS, routing protocol stack, ad auction) rather than a product; the next wave's winner (Section 3) generally owned a different standard.

### Gaps
- IBM share of industry profit; DEC's share of the minicomputer market; Cisco's router share (the brief's ~"80%" claim was not verified); Microsoft's per-processor licence mechanism; Google's search share; Gates/Bezos "API mandate" memo (not in Wikipedia text read).

---

## 3. Next-wave outcomes (LED / FOLLOWED / MISSED) with the documented reason

### Takeaway
Classification below is [OPINION] built on the cited evidence. Pattern: incumbents missed the wave that cannibalised their control point (DEC/PCs, IBM/PC-standards, Intel/mobile, Yahoo/search, Microsoft/mobile) but several recovered by buying/pivoting into the next one (IBM: services then Red Hat; Microsoft: cloud; Cisco: AI networking; Intel: still rebuilding). Latest 2026 data are verbatim from the Oct–Nov 2026 calls.

| Company | PC | Internet | Mobile | Cloud | Feeds/social | LLMs/agents |
|---|---|---|---|---|---|---|
| IBM | LED then lost the standard | FOLLOWED (services) | n/a | MISSED public cloud; bought Red Hat | n/a | FOLLOWED (watsonx; small) |
| DEC | MISSED | MISSED (sold) | – | – | – | – |
| Intel | LED (x86) | LED (PC) | MISSED | MISSED (foundry) | – | MISSED accelerators; repositioning as CPU/foundry |
| Microsoft | LED | FOLLOWED (after 1995 memo) | MISSED | FOLLOWED→LED (Azure) | MISSED (bought LinkedIn) | LED-by-partnership (OpenAI) |
| Cisco | – | LED | – | partial | – | FOLLOWED (AI networking) |
| Yahoo | – | LED then MISSED search | MISSED | – | MISSED | – |
| Amazon | – | LED (retail) | – | LED (AWS) | – | FOLLOWED (Anthropic stake, Trainium) |
| Google | – | LED (search) | LED (Android) | FOLLOWED (GCP) | LED (YouTube) | caught out 2022–23, recovered |

### Cited Findings

**IBM** (Wikipedia History of IBM / IBM unless noted)
- 1993: Gerstner hired April 1993, "for the first time since 1914" an outsider; 1994 profit $3B; shed commodity businesses (DRAM, networks, personal printers, disks); built services, bought PwC consulting for $3.5B (2002); software via Lotus (1995) → DB2, Lotus, WebSphere, Tivoli, Rational [FACT, secondary] — [History of IBM](https://en.wikipedia.org/w/index.php?title=History_of_IBM&action=raw). Wikipedia's diagnosis: competition moved to "segmented, versus vertically integrated" lines, with Intel in microprocessors, Microsoft in software, Novell in networking, etc. [FACT, secondary].
- OS/2 failed against Windows 95; IBM refused Microsoft's 1994 "end OS/2" licence offer [FACT, secondary].
- Red Hat: announced Oct 2018 for $34B, closed Jul 2019; Kyndryl spin announced Oct 2020 [FACT, secondary] — [Wikipedia IBM](https://en.wikipedia.org/w/index.php?title=IBM&action=raw). "Missed public cloud": no sourced IBM statement; [OPINION].
- **Q3 2026 call, 21 Oct 2026** (primary, via transcript): revenue $17.1B (+6% cc); software $7.8B (+9%); consulting $5.3B (+2%); infrastructure $3.7B (+5%, distributed infra +32%); Red Hat +11%, OpenShift ARR growth >30%; consulting backlog 35% AI-related; FY guidance revenue +4–5% cc; free cash flow guidance raised to growth of >$1B; $5.5B productivity gains [FACT] — [Fool transcript](https://www.fool.com/earnings/call-transcripts/2026/10/21/ibm-ibm-q3-2026-earnings-call-transcript/). watsonx appears only in a list of platforms; Krishna calls IBM "a software-led hybrid cloud and AI platform company" [FACT]. A Fool article reports the stock reversed during the call ([Fool 22 Oct 2026](https://www.fool.com/investing/2026/10/22/big-blues-wild-wednesday-ride-ibm-crushes-q3-earnings-so-why-did-the-stock-tank-mid-call/), [search summary — not read in full]).

**DEC** (Wikipedia DEC, secondary)
- 1974: research group demonstrated two microcomputer prototypes; Olsen chose not to proceed; 1977 another PC proposal rejected. Olsen's 1977 quote "There is no reason for any individual to have a computer in his home" — Olsen later said he meant home automation (the page flags this). Another quote ("the personal computer will fall flat on its face in business") is described as "commonly misunderstood" and about home devices [FACT as reported; context disputed].
- By 1991 DEC could not sell PCs to its own customers, who bought Compaq/HP PCs for DEC networks. VMS stayed proprietary while buyers standardised on Unix; PRISM RISC project vs. VAX 9000 failure; Alpha slow to win. Olsen forced out July 1992 ("If Alpha fails, DEC is dead", analyst). May 1997 DEC sued Intel over Alpha patents; settled by selling chip fab/StrongARM to Intel; Compaq took the rest (1998) [FACT, secondary].

**Intel**
- Pivot: DRAM → microprocessors (Grove 1983; DRAM exit 1985; −$173M loss 1986 — Section 1) [FACT, secondary + Intel AR pages].
- iPhone: Otellini told The Atlantic (May 2013) Apple wanted a chip at a price below Intel's forecast cost; "it wasn't something that could be done at the price"; volume turned out ~100x forecasts; "my gut told me to say yes" [search summary — not read in full; exact wording unverified] — [eWeek](https://www.eweek.com/mobile/intel-missed-a-chance-to-make-processors-for-the-iphone-otellini/), [AppleInsider 16 May 2013](https://appleinsider.com/articles/13/05/16/intel-chips-could-have-powered-first-iphone-ceo-otelini-says). Samsung (ARM) got the first-iPhone chip.
- 10nm: planned 2016, delayed to 2017, 2018, 2019 (mass production with Ice Lake 2019); ex-CEO Swan: the plan "was too aggressive" (up to 5–6 multi-pattern steps) [FACT, secondary] — [Wikipedia Intel](https://en.wikipedia.org/w/index.php?title=Intel&action=raw). "Lost process lead to TSMC" is the standard reading but I have no sourced Intel quote here.
- OpenAI: Reuters, Aug 2024: in 2017–18 the sides discussed Intel buying a 15% stake for $1B cash, plus another 15% if it made hardware at cost; Intel did not proceed (Swan doubted generative AI timing; data-center unit unwilling to build at cost) — accounts differ on who proposed [search summary — not read in full] — [Tom's Hardware](https://www.tomshardware.com/tech-industry/artificial-intelligence/intel-reportedly-gave-up-a-chance-to-buy-a-stake-in-openai-in-2017), [Fortune 7 Aug 2024](https://fortune.com/2024/08/07/intel-ai-openai-chips-investment/).
- Gelsinger ousted (effective 1 Dec 2024) after a $16.6B loss and ~60% share-price fall since 2021; US government bought 433.3M shares at $20.47 (9.9%) in Aug 2025 = ≈$8.9B [INFERENCE: 433.3×20.47]; SoftBank paid $23/share the prior week; Nvidia invested $5B (Sep 2025) [FACT, secondary] — [Wikipedia Intel](https://en.wikipedia.org/w/index.php?title=Intel&action=raw).
- **Q3 2026 call, 30 Oct 2026** (primary): revenue $16.5B; non-GAAP GM 44.1%; DCAI $7.3B (+78% y/y; "strongest revenue growth for the segment in 15 years"); client $8.1B (−5%, memory shortages); Foundry revenue $6.7B (+58%), external foundry revenue $411M, foundry operating loss $1.9B; Q4 guide $15–16B, GM 38% (Israel factory shutdown); 14A 0.9 PDK to select customers; equity offering completed in August 2026; 2027 "investment year", likely negative FCF; server-CPU TAM claimed to grow $40B → >$200B in 5 years on agentic workloads; "Crescent Island" inference GPU is "a new market… it will take time to scale" [FACT] — [Fool transcript](https://www.fool.com/earnings/call-transcripts/2026/10/30/intel-intc-q3-2026-earnings-call-transcript/). Share price: dataset shows INTC monthly close $139.63 (2026-06) → $58.80 (2026-12), −57.9% [FACT, `data/dead_money_episodes.csv`]. (A search summary said Intel fell ~29% on 30 Oct to $65.76; flagged as possibly a ticker artefact; verify.)

**Microsoft**
- 26 May 1995 Gates "Internet Tidal Wave" memo: "the Internet the highest level of importance" from then; Netscape named as a new competitor; MSN launched 24 Aug 1995 [FACT, secondary] — [Wikipedia History of Microsoft](https://en.wikipedia.org/w/index.php?title=History_of_Microsoft&action=raw). Antitrust: not read.
- Mobile: agreed to buy Nokia's phone unit for $7B (3 Sep 2013), closed 25 Apr 2014 at $7.2B; Windows 10 Mobile support ended 10 Dec 2019 [FACT, secondary]. The July 2015 write-off (~$7.6B) is **not sourced** here.
- Ballmer CEO 2000 → Nadella 4 Feb 2014 (Nadella previously led Cloud & Enterprise) [FACT, secondary].
- OpenAI: exclusive GPT-3 licence 22 Sep 2020; new multi-year multi-billion deal 23 Jan 2023 [FACT, secondary]. **28 Oct 2025 (primary, OpenAI):** after recapitalisation Microsoft holds ≈$135B, ~27% as-converted diluted (32.5% before recent rounds); IP rights through 2032 incl. post-AGI models; AGI declaration verified by an expert panel; OpenAI to buy an incremental $250B of Azure; Microsoft loses right of first refusal as compute provider — [OpenAI](https://openai.com/index/next-chapter-of-microsoft-openai-partnership/).
- **Q1 FY2027 call, 29 Oct 2026** (primary): revenue $92.3B (+19%); EPS $4.89 (+18%); Microsoft Cloud >$63B (+30%); **Azure +48%**; commercial RPO $677B (+73%, weighted duration 2.3 years); capex $45.2B (three-quarters short-lived assets; finance leases $7.4B); operating cash flow $58B, FCF $18.6B; Q2 guide revenue $96–97.1B, Azure +49–50% cc, capex >$50B; "demand continues to exceed available supply"; an analyst referred to "OpenAI at 11% of revenue in the quarter" (analyst's wording, not a company figure) [FACT] — [Fool transcript](https://www.fool.com/earnings/call-transcripts/2026/10/29/microsoft-msft-q1-2027-earnings-call-transcript/). No stand-alone "AI revenue" figure found in the excerpts I read.

**Cisco**
- After FY2001 (Section 1) Cisco had no second engine: Cerent ($7B, 1999) optical revenue "still not on par" with the price in 2010 [FACT, secondary — Wikipedia Cisco]; Splunk $28B (announced 21 Sep 2023, completed 18 Mar 2024) [FACT, secondary]. FY2025 revenue $56.65B, net income $10.18B [FACT, SEC XBRL, `data/fundamentals_annual.csv`].
- **Q1 FY2027 call, 12 Nov 2026** (primary): revenue $18.5B (+24%, "strongest top and bottom line growth in over 15 years"); non-GAAP EPS $1.40 (+40%); product orders +21%; service-provider/cloud orders +47%; enterprise orders +15% ("only 9% of switching sold was from the new portfolio" — campus refresh early); AI infrastructure revenue now expected **$9B in FY2027** (raised from $7.5B; "more than double FY2026"); three new hyperscaler design wins; FY27 guide $74.8–75.8B revenue, EPS $5.47–5.53 (search summary) [FACT] — [Fool transcript](https://www.fool.com/earnings/call-transcripts/2026/11/13/cisco-csco-q1-2027-earnings-call-transcript/). An analyst noted a sequential dip in hyperscaler AI orders (same call).
- Stock: Fool headline "Cisco Beat Its Dot-com Bubble High in 2026" (15 Dec 2026) [search summary — not read in full]; dataset shows CSCO recovered its Mar-2000 price peak in 2026-01 [FACT, dataset]. The "~70% rise in 2026" was **not verified**; compute from `data/prices_monthly.csv`. FY2026 AI orders (the $ order figure): not retrieved.

**Yahoo**
- Wikipedia: Page/Brin approached Yahoo in 1998 to sell for $1M (declined); 2002 CEO Semel negotiated to buy Google for a reported $5B, final offer $3B, rejected [FACT, secondary — contested sequence, see Section 2]. Used Google search June 2000–Feb 2004; bought Inktomi ($280M, Dec 2002) and Overture (2003) [FACT, secondary].
- Microsoft's unsolicited $44.6B (1 Feb 2008) rejected 11 Feb 2008 as "substantially undervaluing"; raised to $47B; cancelled May 2008 [FACT, secondary] — [Wikipedia Yahoo](https://en.wikipedia.org/w/index.php?title=Yahoo&action=raw). Alibaba and Verizon: Section 1. Facebook bid: not sourced.

**Amazon**
- AWS: S3 launched 14 Mar 2006, EC2 Aug 2006; AWS first reported separately in April 2015 (Q1-2015 sales $1.57B, operating income $265M; Q3-2015 op income $521M, 25% margin) [FACT, secondary] — [Wikipedia AWS](https://en.wikipedia.org/w/index.php?title=Amazon_Web_Services&action=raw). Anthropic: Sept 2023 AWS became primary cloud provider, up to $4B investment [FACT, secondary].
- **Q3 2026 call, 30 Oct 2026** (primary): revenue $201.9B (+12%); operating income $28.1B (+61%); **AWS $46.0B (+39.3%, sixth straight quarter of acceleration), AWS operating income $17.8B (38.7%)**; AWS backlog $578B (triple-digit growth); net income $20.7B vs $21.2B a year earlier, which included a $9.5B pre-tax Anthropic gain; Graviton and Trainium revenue commitments each up >20x y/y; plan to sell Trainium outside AWS late 2027; "AWS can grow north of 40% in each of 2027 and 2028 and be a trillion-dollar revenue business in the next five to 10 years"; ~85% of IT spend still on-premises (Jassy); Q3 capex ≈$75.9B and ~$220B 2026 cash capex (search summary) [FACT] — [Fool transcript](https://www.fool.com/earnings/call-transcripts/2026/10/30/amazon-amzn-q3-2026-earnings-call-transcript/).

**Google/Alphabet**
- Search → ads; Android/YouTube/Cloud not read in Wikipedia text. Wikipedia: after ChatGPT, management issued a "code red"; Bard released March 2023, later Gemini [FACT, secondary]; DeepMind bought 2014 (reported $400M) [FACT, secondary]; transformer-2017 claim: **not sourced here**. Antitrust: Sept 2025 Judge Mehta ruled Google need not divest Chrome/Android but barred exclusive contracts for Search/Chrome [FACT, secondary] — [Wikipedia Google](https://en.wikipedia.org/w/index.php?title=Google&action=raw).
- **Q3 2026 call, 29 Oct 2026** (primary): revenue +25% (≈$0.5T annual run rate); Google Cloud $30.7B (+103%, incl. TPU system sales), Cloud backlog $561B (~55% recognised within 24 months); operating income $40.6B (+30%); capex $51.4B; free cash flow −$9.1B after a $5.2B European Commission fine payment; other expense −$8.2B from an unrealised SpaceX-investment loss; Gemini app 1B users; first-party APIs ≈32B tokens/minute (4x y/y); inventory $13.3B (from $2.4B at end-2025) for TPU systems; Gemini 4 "Argon"/"Carbon" [FACT] — [Fool transcript](https://www.fool.com/earnings/call-transcripts/2026/10/29/alphabet-googl-q3-2026-earnings-call-transcript/).

### Inferences
- [INFERENCE] In Q3 2026 the three clouds' AI backlogs are unprecedented relative to their revenue: Microsoft commercial RPO $677B vs quarterly revenue $92.3B (7.3x); AWS $578B vs $46.0B (12.6x); Google Cloud $561B vs $30.7B (18.3x) — arithmetic from the figures above. Backlog is contracted demand, not cash; much sits with a few AI labs (OpenAI/Anthropic) — the dependence is the key analogy risk (Section 5).
- [INFERENCE] The hardware-wave incumbents that survived (IBM, Microsoft, Intel, Cisco) did so by owning a layer the next wave still needed; Intel is the weakest (foundry still loss-making: −$1.9B in Q3 2026).

### Gaps
- Not sourced: Gerstner's own quotes/book; IBM "missed public cloud" statements; watsonx revenue (IBM gave a "book of business" figure in earlier years; none retrieved); Ken Olsen/Unix quotes beyond above; Nokia write-off size; Microsoft antitrust remedy details; Ballmer iPhone quote; Cisco FY2026 AI order dollars and the 2026 stock gain; Yahoo–Facebook bid ($1B, 2006); Google transformer paper (2017) and TPU history; the Amazon "API mandate".

---

## 4. "Business grew, stock did not"

### Takeaway
Across Microsoft, Cisco, Intel and Amazon, revenue 2–25x'd while the share price spent 7–26 years below its peak; the price fall was valuation compression (Section 1 arithmetic). IBM 1973→82 and the 2000 "justification" quotes could not be sourced.

### Cited Findings
- **Microsoft FY2000→FY2013:** revenue $22,956M → $77,849M (3.4x); net income $9,421M → $21,863M (2.3x); operating income FY2013 $26,764M [FACT: FY2000 Microsoft AR; FY2013 SEC XBRL]. Diluted shares FY2013 8,470M → EPS ≈ $2.58 [INFERENCE: 21,863/8,470]; FY2000 EPS not retrieved. Vendor year-end P/E 11.4x and P/S 3.72x at end-2013 (CMC via dataset); P/S 13.4x at end-2001 [FACT, `data/valuation_yearend.csv`]. Price: monthly close $58.375 (1999-12) → $16.15 (2009-02), −72.3%; recovered 2016-10 on price (2014-07 on total return) [FACT, `data/dead_money_episodes.csv`]. Year-end market cap $604.4B (1999) → $230.8B (2000) [CMC].
- **Cisco FY2000→FY2010→FY2020:** revenue $18.93B → $40.04B → $49.30B; net income $2.67B → $7.77B → $11.21B; operating income FY2010 $9.16B, FY2020 $13.62B [FACT: Wikipedia table; SEC XBRL]. Price $77.31 (2000-03) → $10.48 (2002-09), −86.4%; recovered 2026-01 (≈26 years) [dataset]. Vendor P/E 9.6x end-2010; 15.7x end-2020 [dataset].
- **Intel 2000→2010→2017:** revenue $33.72B → $43.62B → $62.76B; net income 2010 $11.46B, 2017 $9.60B (2000 net income not retrieved; pre-tax $15.14B); operating income 2010 $15.59B, 2017 $18.05B [FACT: CMC; SEC XBRL]. Price $74.875 (2000-08) → $12.74 (2009-02), −83%; recovered 2026-04, then fell −57.9% Jun→Dec 2026 [dataset]. 2017 net income was *lower* than 2010 despite +44% revenue (62.76/43.62 = 1.44) [INFERENCE].
- **Amazon 1999→2009:** revenue $1.63B → $24.51B (15x); net income 2009 $902M [CMC; SEC XBRL]. Share price −93.1% from 1999-03 ($4.30) to 2001-09 ($0.30), recovered 2007-09 [dataset]; market cap $26.27B (end-1999) → $4.03B (end-2001) = −84.7% [INFERENCE: 4.03/26.27 − 1]. Revenue was still rising each year (2000 $2.76B → 2001 $3.12B → 2002 $3.93B).
- **IBM 1973→1982:** IBM price $20.82 (1973-01) → $9.50 (1974-09), −54.4%; recovered 1982-12 (~10 years) [dataset]. Earnings and P/E at both ends: **not sourced**.

### Inferences
- [INFERENCE] Microsoft: net income +132% (21,863/9,421) vs. market cap −62% in 2000 alone; the lost decade was P/E falling from ~80x (Section 1) to ~11x at end-2013.
- [INFERENCE] The pattern is the same for Cisco (P/E 208x → 9.6x) — returns over the next 3–5 years from a peak-multiple entry depend on the multiple, not on whether the business keeps growing.

### Gaps
- Contemporaneous 2000 quotes justifying valuations (e.g., analyst/"new economy" quotes): none retrieved (search budget exhausted). IBM 1973 vs 1982 EPS/P/E and the Nifty Fifty multiple data. Microsoft FY2000 EPS.

---

## 5. Telecom/fibre analog, quantified

### Takeaway
Wikipedia and a Richmond-Fed summary give the order of magnitude (>$500B invested in five years after the 1996 Act, mostly debt; equipment investment doubling from ~$62B to >$135B/yr), and Odlyzko's work shows the "doubling every 100 days" claim was a 1995–96 episode, with real traffic ~doubling yearly. Per-year capex 1996–2002, debt raised, lit-fibre share, and vendor-financing totals are **not verified**.

### Cited Findings
- >$500B invested "in the five years after the Telecommunications Act of 1996… mostly financed with debt" in fibre, switches and wireless; capacity growth "vastly outstripped" demand [FACT, secondary] — [Wikipedia Telecoms crash](https://en.wikipedia.org/w/index.php?title=Telecoms_crash&action=raw). Richmond Fed ("Boom and Bust in Telecommunications", as summarised on a Substack): communications-equipment investment (1996 dollars) rose from ~$62B/yr in early 1996 to >$135B/yr by end-2000 [search summary — not read in full] — [summary](https://rupakghose.substack.com/p/a-telecoms-bubble-or-a-tech-bubble).
- Odlyzko: actual traffic growth ≈100%/yr, "considerably less than the much-ballyhooed doubling every 3 or 4 months"; the faster growth (100x over two years) was real only in 1995–96; operators' business plans assumed annual doubling; the "100 days" claim may have referred to UUNet capacity (NANOG attribution, contested); fibre glut will take long to absorb because annual doubling is "still a lot of growth but much slower than the myth" [search summary — not read in full] — [Odlyzko, Internet growth: myth and reality](https://www-users.cse.umn.edu/~odlyzko/doc/internet.growth.myth2.pdf), [NANOG thread](https://diswww.mit.edu/charon/nanog/128514).
- Utilisation: a Deseret/AP-type headline of 18 Jun 2001: "Economy's slump idles 95% of fiber-optic lines" (title only) [search summary] — [Deseret News](https://www.deseret.com/2001/6/18/19591977/economy-s-slump-idles-95-of-fiber-optic-lines/). The "2.7% lit in 2002" figure rests on one unnamed article cited in a NANOG comment — **unverified**. Estimates of time to absorb the glut: 3 years to a decade (various, 2001–02 press). Prices: long-haul lease prices fell ~70% over two years (TeleGeography); MSDW expected a further 60% fall in 2001 [search summary] — [PBS NewsHour](https://www.pbs.org/newshour/show/boom-and-bust-the-telecommunications-industry).
- **Vendors:** Lucent — 14 straight quarters of beating estimates until Jan 2000; Q4 FY2001 net loss $8.8B (incl. $8B restructuring), quarterly sales −28% to $5.2B from $7.2B; headcount ~165,000 → 30,500; early-2003 market value $15.6B incl. $6.8B of spun-off Avaya/Agere stakes; SEC fine $25M (2004) [FACT, secondary + search summary] — [Wikipedia Lucent](https://en.wikipedia.org/w/index.php?title=Lucent_Technologies&action=raw), [Fox/AP](https://www.foxnews.com/story/lucent-posts-8-8b-loss). Nortel — at its height >⅓ of the TSX's total value, 94,500 staff; writedowns "nearly US$16B in 2001 alone"; 60,000 jobs (two-thirds) cut; Feb 2001 warning → shares −33% to $19.50; bankruptcy 14 Jan 2009 [FACT, secondary] — [Wikipedia Nortel](https://en.wikipedia.org/w/index.php?title=Nortel&action=raw). JDS Uniphase — FY2001 (to Jun-2001) quarterly loss ~$7.9B and asset write-offs reported as $44.8B (HPCwire) vs. Light Reading's "additional $4.2B goodwill in the quarter": **conflict, unresolved** — [HPCwire](https://www.hpcwire.com/2001/08/03/record-write-off-at-jds-uniphase/), [Light Reading](https://www.lightreading.com/business-management/jdsu-writes-off-billions-more). Corning — 5,900 job cuts (~15% of workforce) announced 2001 [search summary] — [Laser Focus World](https://www.laserfocusworld.com/fiber-optics/article/16556431/fiberoptics-industry-report). Cisco — FY2001 $2.25B excess-inventory charge; revenue FY2002 −15% from FY2001; market cap $275.3B (end-2000) → $95.2B (end-2002) (Section 1). Vendor financing: CNN/Money (Dec 2001) and Computerworld say Lucent, Nortel, JDSU and Cisco financed CLEC customers' equipment purchases; **dollar totals not found** — [CNN Money](https://money.cnn.com/2001/12/18/technology/q_yearend_telecom/), [Computerworld](https://www.computerworld.com/article/1345642/more-networking-vendors-report-losses-plan-job-cuts.html).
- **Carriers:** Global Crossing — valued $47B in 1999, never profitable; Q4-2001 loss $3.4B on revenue $793M; filed Jan 2002 with $22.4B assets, $12.4B debt, $600M/yr interest; sold to Level 3 on 3 Oct 2011 for $3B incl. $1.1B debt; insiders sold: Winnick $748M, Anschutz $1.9B, Nacchio (Qwest) $248M [FACT, secondary] — [Wikipedia Global Crossing](https://en.wikipedia.org/w/index.php?title=Global_Crossing&action=raw), [Telecoms crash](https://en.wikipedia.org/w/index.php?title=Telecoms_crash&action=raw). WorldCom — $37B MCI merger (closed 15 Sep 1998), blocked $129B Sprint deal (2000), loans to Ebbers for margin calls Sep 2000–Apr 2002, bankruptcy July 2002 [FACT, secondary] — [Wikipedia WorldCom](https://en.wikipedia.org/w/index.php?title=WorldCom&action=raw).

### Inferences
- [INFERENCE] Sizing against today (arithmetic on Section 3 data): the 2026 hyperscaler capex run-rate in the three transcripts (Microsoft $45.2B + Amazon ~$75.9B + Alphabet $51.4B = $172.5B in one quarter) exceeds the *entire five-year* 1996–2001 telecom total of >$500B in about 3 quarters (500/172.5 = 2.9). Caveat: today's spenders fund largely from operating cash flow (Microsoft OCF $58B/quarter), whereas the telecom build was "mostly financed with debt"; Alphabet's Q3 FCF was −$9.1B though. This is the key difference/similarity for the report.
- [INFERENCE] In 2000–02 the vendors (Cisco/Lucent/Nortel/JDSU) were hit via their *customers' financing*; the 2026 analogue is vendor concentration on a few AI labs (OpenAI committed $250B of Azure; Microsoft's analyst mention of OpenAI at ~11% of revenue).

### Gaps
- Capex by year 1996–2002 (FCC/Census), debt raised, share of fibre lit 2001–02 (verified), vendor-financing amounts (Lucent ~$ billions outstanding, Nortel, Cisco), 2000→2002 equipment-vendor revenue and share-price falls beyond what is above (Lucent/Nortel/Corning/JDSU prices), years to absorb capacity (verified), who profited from cheap bandwidth. Odlyzko's PDFs are on a host this session cannot fetch; the NANOG-hosted summaries are the only access.

---

## 6. Private companies investors could not buy at the decisive time

### Takeaway
One line each; evidence is thin because search budget ran out.

### Cited Findings
- **Google 1998–2004:** private until the 19 Aug 2004 IPO at $85 / >$23B; offered itself for $1M (then $750K) to Excite in 1999 [FACT, secondary — Wikipedia History of Google]. First public month-end in the dataset is 2004-08 [FACT, `data_prices_returns.md`].
- **Facebook 2004–2012:** IPO May 2012 (first dataset month for META = 2012-05) [FACT, dataset]; private-market bid history not sourced.
- **Netscape before Aug 1995:** Gates's 26 May 1995 memo called Netscape a new competitor "born on the Internet" [FACT, secondary]; IPO date/valuation not sourced.
- **PayPal / YouTube:** not sourced (PayPal's former president Scott Thompson later became Yahoo CEO in Jan 2012 per Wikipedia — irrelevant to purchasability).

### Inferences
- [INFERENCE] For the 3–5-year horizon the equivalent is today's private AI labs (OpenAI valued by Microsoft's ~27% = ~$135B as of 28 Oct 2025 [primary, OpenAI]; Anthropic partly owned by Amazon/Alphabet) — public investors get access only through partners (Microsoft, Amazon, Alphabet, Nvidia, Intel, SoftBank).

### Gaps
- All four items need a dedicated search (IPO dates/valuations, last private-round prices).

---

## Source-quality notes for the report writer
- Wikipedia raw pages were used for narrative facts (dates, quotes); each is secondary. Where I could see Wikipedia's own reference (Cisco table → Cisco annual reports; Microsoft table → boerse.de), it is named.
- All 2026 call figures were read in the Motley Fool transcript text (verbatim carrier of management statements). Figures marked "(search summary)" for the Cisco FY27 guide and Amazon capex were *not* located in the transcript text I grepped.
- The prior-session instruction "Yahoo $125B peak (Jan 2000)", "Verizon $4.48B" (confirmed as final price), "IBM FY1993 loss" (date conflict) and "DEC FY1988 net income $1.1B" (correct figure $1.31B; $1.14B was FY1987) should be corrected in the report.
