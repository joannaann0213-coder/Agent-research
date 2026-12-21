# Application layer of the AI wave, as of 21 Dec 2026: software/internet incumbents, who gains and who is hurt, and the 2026 software collapse

Labels: [FACT] = from the cited source; [INFERENCE] = my arithmetic/reasoning (shown); [OPINION] = judgement. "FT" = Motley Fool transcript page (the page carries management's verbatim words; it is a third-party host, so treat as primary-quality but secondary-carrier). `[search summary — not read in full]` = only a WebSearch snippet was seen. Price data: close of Fri 2026-12-18 from `data_prices_returns.md` (Yahoo, secondary) and vendor ratios from `data/valuation_latest.csv` (companiesmarketcap.com, SECONDARY; fetched 2026-12-21). Fundamentals: `data/fundamentals_quarterly.csv` (SEC XBRL, primary) — the quarter labels there are period-end months (e.g. CRM "2026-10" = quarter ended 31 Oct 2026 = fiscal Q3 FY27).

Transcript URLs used (all fetched by curl, grepped; call dates in brackets):
- CRM Q3 FY27 [2 Dec 2026]: https://www.fool.com/earnings/call-transcripts/2026/12/03/salesforce-crm-q3-2027-earnings-call-transcript/
- ADBE Q4 FY26 [9 Dec 2026]: https://www.fool.com/earnings/call-transcripts/2026/12/10/adobe-adbe-q4-2026-earnings-call-transcript/
- NOW Q3 2026 [28 Oct 2026]: https://www.fool.com/earnings/call-transcripts/2026/10/29/servicenow-now-q3-2026-earnings-call-transcript/
- WDAY Q3 FY27 [~24 Nov 2026]: https://www.fool.com/earnings/call-transcripts/2026/11/24/workday-wday-q3-2027-earnings-call-transcript/
- ACN Q1 FY27 [17 Dec 2026]: https://www.fool.com/earnings/call-transcripts/2026/12/17/accenture-acn-q1-2027-earnings-call-transcript/
- PLTR Q3 2026 [2 Nov 2026]: https://www.fool.com/earnings/call-transcripts/2026/11/02/palantir-pltr-q3-2026-earnings-call-transcript/
- MSFT Q1 FY27 [28/29 Oct 2026]: https://www.fool.com/earnings/call-transcripts/2026/10/29/microsoft-msft-q1-2027-earnings-call-transcript/
- SNOW Q3 FY27 [2/3 Dec 2026]: https://www.fool.com/earnings/call-transcripts/2026/12/03/snowflake-snow-q3-2027-earnings-call-transcript/
- INTU Q1 FY27 [~19/20 Nov 2026]: https://www.fool.com/earnings/call-transcripts/2026/11/20/intuit-intu-q1-2027-earnings-call-transcript/
- HUBS Q3 2026 [4/5 Nov 2026]: https://www.fool.com/earnings/call-transcripts/2026/11/05/hubspot-hubs-q3-2026-earnings-call-transcript/
- TEAM Q1 FY27 [~5/6 Nov 2026]: https://www.fool.com/earnings/call-transcripts/2026/11/06/atlassian-team-q1-2027-earnings-call-transcript/
- SAP Q3 2026 [~21 Oct 2026]: https://www.fool.com/earnings/call-transcripts/2026/10/21/sap-sap-q3-2026-earnings-call-transcript/
- APP Q3 2026 [~5 Nov 2026]: https://www.fool.com/earnings/call-transcripts/2026/11/05/applovin-app-q3-2026-earnings-call-transcript/
- NFLX Q3 2026 [~20 Oct 2026]: https://www.fool.com/earnings/call-transcripts/2026/10/20/netflix-nflx-q3-2026-earnings-call-transcript/
- GOOGL Q3 2026 [28/29 Oct 2026]: https://www.fool.com/earnings/call-transcripts/2026/10/29/alphabet-googl-q3-2026-earnings-call-transcript/
- AMZN Q3 2026 [29/30 Oct 2026]: https://www.fool.com/earnings/call-transcripts/2026/10/30/amazon-amzn-q3-2026-earnings-call-transcript/
- CTSH Q3 2026 [29 Oct 2026]: https://www.fool.com/earnings/call-transcripts/2026/10/29/cognizant-ctsh-q3-2026-earnings-call-transcript/
- Not obtainable: Meta Q3 transcript (fool.com URL guesses 404), Infosys/TCS/Teleperformance/Concentrix/Booking/Expedia primary documents (hosts not on allow-list). Search budget: 16 of 16 used.

---

## 1. The 2026 software sell-off: timeline, triggers, index, multiples

### Takeaway
The sell-off was triggered at the very end of January 2026 by Anthropic's Claude Cowork plugins (30 Jan), crashed on 3–4 Feb ("SaaSpocalypse"), bottomed around 13 April (IGV roughly $79), rebounded ~41% to 12 Oct, and has since given a little back (IGV $104.43 on 18 Dec). The big seat-based incumbents (CRM, ADBE, NOW) never joined the rebound: they are −40% to −48% YTD with multiples roughly halved, while reported revenue and cash flow have not fallen.

### Cited Findings
- 30 Jan 2026: Anthropic released 11 open-source plugins for Claude Cowork, each aimed at a white-collar function (legal, finance, sales etc.); software stocks slid on 3–4 Feb. Bloomberg called it the biggest AI-displacement-driven sell-off the market had seen; Jefferies' Jeffrey Favuzza named it the "SaaSpocalypse". — [search summary — not read in full] https://www.axios.com/2026/02/03/ai-software-anthropic-stock-market ; https://www.bloomberg.com/news/articles/2026-02-04/what-s-behind-the-saaspocalypse-plunge-in-software-stocks ; https://www.deeplearning.ai/the-batch/claude-cowork-plugins-trigger-a-saas-stock-selloff-but-partnerships-lead-to-slight-rebound
- The software index fell 25% between 12 Jan and 23 Feb 2026 (DeepLearning.AI, via search snippet); IGV was ~30% below its Sept (2025) high and about $80 at the time. [search summary — not read in full] same DeepLearning.AI URL; https://www.spglobal.com/market-intelligence/en/news-insights/articles/2026/2/software-sell-off-may-be-overdone-yet-exposes-deeper-concerns-97965687
- ~$285B of software market cap erased in the 48 hours around 3 Feb (TNW, no source named; a LinkedIn post claimed ~$1T incl. data stocks — weak). — WebFetch read of https://thenextweb.com/news/saas-stagnation-ai-native-agentic-enterprise-spend (secondary, 5 May 2026; figure unattributed)
- 24 Feb 2026: Anthropic announced integrations with Docusign, FactSet, Intuit and Salesforce and new Cowork plugins connecting to them → slight rebound; 20 Feb: a separate Anthropic security product launch hit security-software shares. [search summary — not read in full] https://www.deeplearning.ai/the-batch/claude-cowork-plugins-trigger-a-saas-stock-selloff-but-partnerships-lead-to-slight-rebound
- IGV rose 41.46% from 13 Apr to 12 Oct 2026, closing $111.31 on 12 Oct; the author argues this was multiple expansion, not earnings. [search summary — not read in full] https://247wallst.com/investing/2026/10/13/everyone-declared-software-dead-in-april-this-etf-is-up-41-since-then/
- IGV $104.43 on 18 Dec 2026; CRM $157.66, NOW $79.49, ADBE $205.09 the same day. [search summary — not read in full] https://stockanalysis.com/etf/igv/holdings/ (page also carried inconsistent YTD claims; no reliable IGV YTD found)
- Goldman software basket ~22x forward earnings in March 2026 vs 21x for the S&P 500; StockAnalysis lists IGV forward P/E 22.59 (undated). [search summary — not read in full] https://www.advisorperspectives.com/articles/2026/03/11/wall-street-ptimistic-worst-software-wipeout-over ; https://stockanalysis.com/stocks/IGV
- 2026 YTD total return to 18 Dec: CRM −39.9%, ADBE −41.4%, NOW −48.1%, ORCL −37.4%, NFLX −34.4%, APP −27.0%, MSFT −5.7%, GOOGL −9.5%, PLTR +14.9%, META +8.3%, AMZN +14.5%; S&P 500 TR +7.9%. — `data_prices_returns.md` section 3c (Yahoo adjusted prices, secondary)
- Distance from peak, 18 Dec 2026: CRM −53% (peak Jan 2025), ADBE −69% (peak Nov 2021), NOW −62% (peak Dec 2024), NFLX −54% (peak Jun 2025), ORCL −56% (peak Sep 2025), APP −32% (peak Sep 2025, low −68% in Oct 2026). — `data/dead_money_episodes.md` rows quoted in `data_prices_returns.md` section 4 (secondary)
- Vendor trailing P/E year-end 2025 → 18 Dec 2026: CRM n/a → 13.1; ADBE 20.9 → 11.0; NOW 90.6 → 49.4; PLTR 258 → 134; MSFT 30.2 → 23.5; APP 68.4 → 36.9; NFLX 36.3 → 18.5; GOOGL 28.8 → 14.5; META 27.5 → 24.2; AMZN 31.7 → 21.2. Vendor P/S (TTM) YE2025 → now: CRM 6.15 → 2.77/3.06; ADBE 5.71 → 3.07/6.79; NOW 11.5 → 5.35/6.30. — `data/valuation_yearend.csv`, `data/valuation_latest.csv` (SECONDARY). **Note: the vendor's page gives two different P/S figures (heading vs. sentence) for ADBE, APP, PLTR; I trust neither; compute P/S myself (below).**
- Salesforce market cap $125.5B, Adobe $79.8B, ServiceNow $82.5B, Palantir $492B, Microsoft $3,357B (20 Dec 2026). — `data/marketcap_latest.csv` (SECONDARY)

### Inferences
- [INFERENCE] IGV low ≈ 111.31 / 1.4146 = $78.7 (13 Apr); 104.43 vs 111.31 = −6.2% since 12 Oct. So the sector rebounded off the low but the large seat-based names did not: CRM/ADBE/NOW are down −40–48% for the year even though IGV ended well off its lows.
- [INFERENCE] Trailing P/E understates what the market is paying for CRM: net income in the quarter to Jul-2026 was $3,526M vs ~$2,100M neighbours (XBRL), i.e. a one-off of ≈$1.4B; TTM NI $9,610M → P/E 13.1x (125.5/9.61); ex-one-off ≈ $8.2B → ~15x. Still low in absolute terms.
- [INFERENCE] Alphabet/Amazon trailing P/E (14.5x, 21.2x) are distorted by investment gains (XBRL net income GOOGL $112.2B in Jun-2026 quarter vs ~$26–35B normal; AMZN $62.6B vs ~$20B; Amazon's Q3-2025 included a $9.5B Anthropic gain per the AMZN transcript). Do not use these P/Es as "cheap" signals.
- [OPINION] The sell-off was triggered by a product launch from an AI lab, not by a reported earnings miss at any of the big incumbents (see Q2) — that is the key difference from the Nokia/BlackBerry moment, where the earnings fell first.

### Gaps
- No December-2026 IGV forward P/E / EV/sales and no IGV level at 31 Dec 2025 (so no reliable IGV YTD). Searches returned stale/conflicting YTD claims (−10.5%, −20% at unknown dates).
- Dates of OpenAI/Google agent launches beyond the Anthropic ones above were not verified. Sharpest single-day falls other than 3–4 Feb not verified.
- Fool transcript for 28 Oct "Investing in OpenAI" etc. are page boilerplate, ignore.

---

## 2. Company-by-company hard evidence (latest calls)

### Takeaway
No major incumbent reports falling total revenue; what has happened is deceleration, a guidance cliff in a few (Adobe ARR growth 9.5% → ~3% guided; Salesforce Q4 cRPO 15% → ~10%; HubSpot net new ARR falling; Workday FY28 ~11%), plus an earnings quality problem (acquisitions flatter growth; buybacks flatter EPS). Seat compression is visible only indirectly (Adobe, HubSpot NRR 101%, Microsoft E3 weakness); AI revenue is real and growing fast but is still ~2–11% of the base. Consumption/outcome pricing is being introduced by all.

### Cited Findings (FT = call transcript)

**Salesforce (Q3 FY27, qtr to 31 Oct 2026; call 2 Dec 2026) — FT CRM URL above**
- [FACT] Revenue $11.6B, +13% y/y, includes $470M from Informatica; subscription & support $11.1B +14% cc; cRPO $33.6B +15% cc (1pt above guide); non-GAAP EPS $4.14 (+27%), GAAP EPS $2.47; non-GAAP op margin 36.4%, GAAP 22.8%; FCF $1.5B (−33% y/y after funding first interest payment on new debt); operating cash flow −29% to $1.6B.
- [FACT] Guidance: FY27 revenue $46.25–46.4B (+11–12%), subscription & support growth "slightly above 12%"; Q4 revenue $12.14–12.29B (+9–10% cc), Q4 cRPO ~+10% cc incl. $300M FX headwind and ~4pt Informatica lap; FY27 operating and FCF growth only ~4–5%; no FY28 guide; FY28 FX headwind $250–300M; CFO: Q1 cRPO normally falls 4–5% sequentially.
- [FACT] Apps grew 9% cc ("continued softness in commerce"); "Data 360, platform and other" +26% cc (Informatica); premium-edition licence mix +~30% q/q (4.4% → 5.7% of base; ~6% of Sales/Service licences); 8 customers with >$10M new bookings (+167%), 220+ customers >$1M (+27%); AI product bookings +180% y/y; Flex Credits consumption +~150% q/q; Agentforce "top AI customers have more than doubled their ARR uplift"; Agentforce Coworker ~200,000 users in 2 months; Slack new logos +41%; Slackbot MAU 2M+. UK/Japan/Canada bookings down single digits; commercial segment "faced headwinds". **No Agentforce ARR dollar figure was given in this transcript** (grep for ARR found none).
- [FACT] Pricing: new "Headless" pricing 2 Dec — capacity for personal agents included with every existing seat (Starter to Max); enterprise agents "pay for the work they do" via Flex Credits; ChatGPTforce, Claudeforce, Copilotforce at no extra cost in the MCP server; Benioff: "the beginning of this transformation from software to work". 80% of premium upgrades cited employee productivity/unlimited AI in the SKU (COO Milano).
- [FACT] Capital: completed $25B accelerated share repurchase in the quarter; shares outstanding down ~14% since inception (CFO). Salesforce says 85,000 employees; Fin (an acquired AI service-agent product) handles 100% of help.salesforce.com traffic; ~90% of Salesforce sales staff use Salesforce via AI surfaces.
- [FACT, XBRL] Revenue y/y by quarter (Jan-25 → Oct-26): Jul-25 +9.8%, Oct-25 +8.6%, Jan-26 +12.1%, Apr-26 +13.3%, Jul-26 +10.8%, Oct-26 +13.4%; RPO (total) y/y: +12.0%, +12.1%, +14.2%, +11.5%, +10.7%, +9.7%. RPO $65.3B (Oct-26) vs $72.4B (Jan-26). — `data/fundamentals_quarterly.csv`
- [INFERENCE] Organic/underlying: Oct-26 quarter revenue 11,630 vs 10,259 = +13.4%; strip Informatica ($470M, acquired after the prior-year quarter, so zero in base) → 11,160/10,259 = +8.8% before Fin/Contentful and other deals. Total RPO growth (9.7%) is *below* revenue growth for the first time in the window; management's "reacceleration in organic growth" claim is not clearly visible in the XBRL series.
- [FACT] Layoffs: Salesforce reportedly cut ~1,000 jobs in early Feb 2026 (marketing, product management, data analytics, Agentforce). [search summary — not read in full] https://www.businesstoday.in/technology/story/salesforce-cuts-nearly-1000-jobs-as-ai-push-reshapes-operations-515580-2026-02-11

**Adobe (Q4 FY26, qtr to ~28 Aug/Nov 2026; call 9 Dec 2026) — FT ADBE URL above**
- [FACT] Q4 revenue $6.87B +11%; FY26 revenue $26.64B +12% (search summary https://constellationr.com/insights/news/adobe-delivers-strong-q4-ai-worries-persist); ending ARR $28.1B +9.5% **vs 10.2% target (missed)**; AI-first revenue >$450M (>200% growth); RPO $23.36B +4%; cRPO +5% (enterprise cRPO +13%); enterprise net dollar retention 108%; >1,800 customers with >$1M book; OCF record $10.45B.
- [FACT] FY27 guide: revenue $27.9–28.1B incl. ~$520M from an extra (53rd) week; non-GAAP EPS $28.00–28.20 ("mid-teens growth"); **ARR growth ~3%**; AI-first revenue >$850M; non-GAAP op margin ~45%, gross margin −1pt on inference costs. Creativity subscription ($3.01B, +6% in Q4) guided "roughly flat" next year per search summary https://ppc.land/adobes-recurring-revenue-growth-to-slow-to-3-as-ai-reroutes-its-buyers/ [search summary — not read in full]; CEO says "In some areas, AI is a headwind for us".
- [FACT] Management risk statements: "Individual customer acquisition was impacted by changes in top-of-funnel traffic and weaker conversion" (expected to weigh on FY27); "increased scrutiny on software spend impacted the size of enterprise expansions"; enterprises want "shorter-term commitments" and proof of value. Adobe now says ARR "is becoming less indicative of underlying growth" and will cut back on ARR disclosure — [OPINION] a disclosure retreat right after missing its own ARR target.
- [FACT] Buyback: 34.2M shares for $8.84B in FY26, shares outstanding down ~7%. Disney multi-year AI partnership; Adobe plug-ins inside ChatGPT, Claude, Gemini, Copilot; Creative freemium MAU >140M (+70%).
- [INFERENCE] FY27 revenue ex-extra-week: (27.9−0.52)/26.64 = +2.8% to (28.1−0.52)/26.64 = +3.5%; consistent with the 3% ARR guide. So Adobe moves from +12% to ~+3% in one year. EPS growth mid-teens is mostly buyback + 45% margin (earnings still rising, not falling).

**ServiceNow (Q3 2026; call 28 Oct 2026) — FT NOW URL above**
- [FACT] Subscription revenue $3.988B +20.5% cc; total revenue $4,106M (XBRL; +20.5% vs $3,407M); cRPO $13.65B +21% cc (100bp beat; but half the beat from early renewals); Q4 cRPO guide 18.5% cc; FY subscription guide $15.785B (+21% cc); renewal rate 98%; 19 deals >$5M net new ACV (+135%); op margin 32.5% (non-GAAP); AI ACV target raised to $1.7B for 2026 (from $1.5B); AI net new ACV +65% y/y (search summary https://finviz.com/news/410638/servicenow-reports-third-quarter-2026-financial-results [search summary — not read in full]); agentic consumption +13x y/y; Control Tower net new ACV >6x; EmployeeWorks $100M ACV in <3 quarters; FY FCF margin target raised to 36%.
- [FACT] CEO McDermott on seats: "the customer likes the predictability of the seat-based pricing model… And also, we're driving consumption… we have a chance to improve our revenue per user by a factor of 5x." Analyst (Sanjit Singh): cRPO "stable, maybe on an organic basis, modestly decelerating" despite AI ACV. CFO: AI let it grow quota-bearing headcount double-digit while total headcount "slightly declined".
- [FACT] Accounting change moved ~25bp (Q3) and ~50bp (Q4) of subscription revenue to professional services. Partnerships: OpenAI (security/Codex, "Control Tower"), Anthropic, Google Gemini Enterprise ("Action Fabric": third-party agents access ServiceNow over MCP/A2A).
- [FACT, XBRL] Revenue growth Jun-25 → Sep-26 quarters: 22.4, 21.8, 20.7, 22.1, 24.0, 20.5%; RPO growth 28.5, 24.6, 26.5, 25.3, 21.3, 22.2%; GAAP operating margin 13.3% (Mar-26) → 4.1% (Jun-26) → 9.4% (Sep-26); buybacks $2.2B in Mar-26 quarter, $0 in Jun and Sep quarters. Share price still −48% YTD.
- [INFERENCE] ServiceNow is the counter-example to "revenue is dying": 20%+ growth, 98% renewal, yet −48% YTD and −62% from peak. The market is pricing terminal-value risk, not near-term numbers. AI ACV $1.7B / FY subscription ~$15.8B ≈ 10.8% of subscription revenue.

**Workday (Q3 FY27, qtr to 31 Oct 2026; call ~24 Nov) — FT WDAY URL above**
- [FACT] Subscription revenue $2.532B +12.8%; total $2.705B +11.2%; cRPO $9.216B +12.3% (early renewals); total subscription backlog $27.5B +6.1%; AI ARR >$750M (+130% y/y, +25% q/q); new AI ACV ~ $150M (>3x); 30% of customers licensed an AI product (12% a year ago); 525 Flex Credit customers; FY27 subscription guide $9.958B (+13%); op margin 31.4%; **FY28 preliminary: ~11% subscription growth, ≥33% margin**; repurchases $750M in quarter; Sana agent activated by 2M+ users; $2.5B debt raised.
- [FACT] CEO Bhusri: wants to "keep headcount as close to flat as possible"; Workday integrates with Claude/Copilot "AI to AI". [INFERENCE] AI ARR / annualised subscription revenue ($2.532B×4 = $10.1B) ≈ 7.4%.

**SAP (Q3 2026; call ~21 Oct)** — FT SAP URL above
- [FACT] Total revenue €10.3B +12%; cloud revenue €6.7B +25% cc; current cloud backlog €24.1B +26% cc; Cloud ERP Suite +28%; software licence −9%; services −5% ("intentionally limits billable hours"); non-IFRS operating profit €3.0B +18%; cloud gross margin 74.3% (−0.7pt on AI costs); 90% of top-50 deals included Business AI/BDC. Risk: CFO says rates "reached 5%+… start to develop teeth", could weigh on Q4 bookings and "2027 trajectory". No share-price move for SAP in my dataset.

**Intuit (Q1 FY27, qtr to 31 Oct 2026; call ~19–20 Nov)** — FT INTU URL above
- [FACT] Revenue $4.4B +12%; non-GAAP EPS $2.91 (+56%); Online Ecosystem +20%; QuickBooks Online +19% (customer growth and "higher effective prices"); mid-market +41%; Intuit Enterprise Suite annualised revenue $177M; Mailchimp −1% and being sold for $3.68B to Bending Spoons; FY27 revenue guide $23.08–23.37B (+8–9%); Credit Karma FY guide cut to +3–7%; repurchases $1.5B (+73%).
- [FACT] Evidence of AI answers taking funnel traffic: CEO Goodarzi cites "a faster-than-anticipated impact from a shift in consumer behavior toward AI-powered experiences" that changed how users discover financial products via search (Credit Karma); QuickBooks and TurboTax are "top-ranked brands for discovery" in ChatGPT/Claude. TurboTax Q2 revenue expected down y/y.

**HubSpot (Q3 2026; call ~4 Nov)** — FT HUBS URL above
- [FACT] Revenue $947.6M +17%; customers 311,704 (+12%); avg revenue per customer $12,038 (+4%); **net revenue retention 101% (−1pt q/q)**; calculated billings +15% cc; Q4 revenue guide $945–947M (≈ +12% reported); FY26 net new ARR "expected to decline year over year"; CFO: headwinds "will persist throughout the remainder of the year and into 2027"; $65–75M restructuring (October reorganisation); active core seats +34% after removing seat minimums; monthly credit consumption 2.5x since January; ~$1B YTD buybacks; CEO: customers "evaluating AI differently and demanding proof of value".
- [INFERENCE] HubSpot is the clearest small-/mid-cap incumbent showing deceleration (Q3 +17% → Q4 guide +12% reported) and budget pressure; NRR ≈ 101% means almost no net expansion from the installed base.

**Atlassian (Q1 FY27, qtr to 30 Sep 2026; call ~5 Nov)** — FT TEAM URL above
- [FACT] Revenue $1,772M +24%; cloud $1,302M +31%; subscription ARR $6.81B +23%; RPO $4.75B +44%; non-GAAP op margin 32%; FCF $463M; Data Center revenue guided −14% (Q2) / −16% (FY) as customers migrate; Rovo used by >87% of enterprise cloud customers; MCP server 2M monthly users; FY27 revenue growth guide ~13.8% (cloud ~26%). Cloud growth is "seat expansion in Jira and Confluence" + migrations (mid-high single digit points).
- [FACT] Layoffs: ~1,600 jobs (~10%), CEO said to "self-fund further investment in AI and enterprise sales". [search summary — not read in full] https://eweek.com/news/tech-layoffs-ai-investment-2026 (date not verified)

**Microsoft (Q1 FY27, qtr to 30 Sep 2026; call 28 Oct)** — FT MSFT URL above
- [FACT] Revenue $92.3B +19%; Microsoft Cloud $63.9B +30%; Azure +48% (Q2 guide +49–50% cc); commercial RPO $677B +73%; capex $45.2B (calendar 2026 ≈ $170B); M365 Commercial Cloud $27.8B (+18% adj.); **paid M365 commercial seats +5%**, growth "driven by both ARPU and seats… weaker sales execution in M365 E3 and stand-alone SKUs"; no paid Copilot seat count disclosed (customers with >50,000 Copilot seats up >8x y/y; daily Copilot users +~50% q/q, >5x y/y; Volkswagen 330,000-employee deployment); E7 suite (Copilot+E5+Entra+Agent 365) sold to "thousands" of customers; Agent 365 registry >50M agents; GitHub Advanced Security +50%+; Windows OEM −27%; operating income $45.9B (XBRL) = 49.8% margin.
- [INFERENCE] Microsoft is the incumbent whose core app revenue (M365) is being re-priced upward per seat (E7) while seats still grow; stock still −5.7% YTD at 23.5x vendor P/E. [XBRL] MSFT diluted shares 7,466M → 7,446M (−0.3%) — buybacks (~$21B TTM) only offset dilution.

**Snowflake (Q3 FY27, qtr to 31 Oct 2026; call ~2 Dec)** — FT SNOW URL above
- [FACT] Product revenue $1.68B +45% (4th straight acceleration; XBRL total revenue $1,735M +43.1%); net revenue retention 129% (126% prior qtr); RPO $9.57B +21%; FY27 product revenue guide $6.23B (+39%); 906 customers >$1M; non-GAAP op margin 17%; AI workloads carry lower margin (product GM guide 73.5%); CFO resigned; headcount +19 in the quarter (353 YTD vs 1,200 a year earlier); $4.3B convertible notes issued to fund buybacks/M&A; "largest 3-year contract in our history" ($100M/yr).
- [FACT, XBRL] SNOW diluted shares rose 333M (Apr-25) → 353M (Oct-26) (+6%): buyback ≈ $0.45B TTM does not offset SBC dilution. SNOW operating loss $−225M (Oct-26 quarter, GAAP).

**Palantir (Q3 2026; call 2 Nov)** — FT PLTR URL above; see Q7.

### Inferences (cross-company)
- [INFERENCE] Is revenue falling anywhere? **Not at the group level for any of the above** (all positive y/y). Segment-level declines: Salesforce commerce "softness"; Adobe Creativity ~flat guided; Mailchimp −1%; Atlassian Data Center −14%/−16% (migration, not loss); SAP licence −9%; Microsoft Windows OEM −27% (PC cycle, not AI). It is growth slowing: ADBE +12% → ~+3% (guide), CRM +13% (incl. M&A) → +8–10% (Q4 guide), HUBS +17% → +12%, WDAY +11% → ~+11%.
- [INFERENCE] AI revenue is real but small relative to the base: NOW ~11% (AI ACV target $1.7B / $15.8B), WDAY ~7% (AI ARR $750M / $10.1B), ADBE ~1.7% (AI-first >$450M / $26.6B; target >$850M ≈ 3% of FY27), CRM not quantified in dollars. Nowhere does AI revenue visibly offset core deceleration yet (analyst on NOW call: cRPO "modestly decelerating").
- [OPINION] The AI-vs-seat question is not settled by these calls: management of every vendor has an incentive to say "AI expands wallet". The best independent evidence of pressure is *behavioural*: Adobe's enterprise expansions smaller and contract terms shorter, HubSpot NRR 101%, Microsoft E3 sales weakness, Salesforce giving agent capacity "included with seats" (a price concession to keep seats) — while Microsoft's paid seats still grow 5%.

### Gaps
- Agentforce ARR (dollar), Now Assist ACV vs ARR definition, Copilot paid seats, Firefly revenue, NRR for Salesforce/ServiceNow/Workday not disclosed or not found. Atlassian layoff date not verified. Workday/Intuit/SAP/Atlassian/HubSpot YTD share-price moves not in dataset (only CRM, NOW, ADBE, PLTR, MSFT, APP, NFLX, ORCL, META, GOOGL, AMZN, SNOW) — I did not fabricate them.

---

## 3. Bull vs bear, with documented cases

### Takeaway
Bull case rests on systems of record (identity, permissions, data gravity) that agents must call into — evidenced by labs *partnering* (ChatGPTforce/Claudeforce/Control Tower) and by 98% renewal at ServiceNow. Bear case rests on the pricing unit (the seat) and on funnels (search, SMB, creative individuals) where AI answers/built-in-house tools substitute; evidence is mostly surveys and forecasts, few named cancellations.

### Cited Findings
- Bull (management statements): Workday says its HCM system of record is "the upstream system driving identity for autonomous agents" (Bhusri); ServiceNow: Control Tower governs "third-party AI systems… in-house build AI agents" with kill-switch; Salesforce: OpenAI/Anthropic/Microsoft agents "calling on our services in ways that we could never have expected" (Benioff, MCP/Headless); Atlassian: MCP server 2M monthly users, 15M daily tool calls; Microsoft Agent 365 >50M agents registered. — FT URLs above
- Bull (numbers): ServiceNow renewal rate 98%; Snowflake NRR 129% and RPO +21%; Atlassian RPO +44%; Salesforce 8 customers >$10M new bookings (+167%); Microsoft commercial RPO +73%. — FT URLs above
- Bear (surveys/forecasts, secondary): Retool survey — 35% of teams surveyed had replaced at least one SaaS tool with one they built (Retool sells internal-tool builders → selection bias); another VentureBeat analysis: 41% of 253 organisations cut or cancelled software; savings first in help desk, design, project management; only 9% cut finance/ERP. — [search summary — not read in full] https://venturebeat.com/ai/the-saaspocalypse-has-winners-snowflake-databricks-and-crowdstrike-soar-while-buyers-cut-customer-service-and-design-software
- Bear (forecast): Gartner — ≥40% of enterprise SaaS spend shifts from per-seat to usage/agent/outcome pricing by 2030; 35% of point-product SaaS replaced by agents or absorbed by 2030 (as quoted by TNW). Seat-based share of enterprise software contracts fell 21% → 15% in 12 months and AI-native spending +94% vs traditional SaaS +8% in Q1 2026 (TNW, **unattributed**). — WebFetch read https://thenextweb.com/news/saas-stagnation-ai-native-agentic-enterprise-spend (secondary)
- Unverified/weak: claims of a Fortune-50 memo cutting Salesforce/ServiceNow spend 60%, of Publicis Sapient cutting licences ~50%, and of SMBs swapping Salesforce/ServiceNow for Claude/Replit tools (−40–80%) are blog/social posts I could not confirm. — [search summary — not read in full] https://digg.com/tech/yxwlxtdg
- Incumbents using agents on themselves: Salesforce support (Fin handles 100% of help.salesforce.com traffic; ~1,000 job cuts); ServiceNow headcount down slightly while quota-bearing up; SAP engineering code contributions +~70% and internal productivity +20% in central functions; Google engineers shipping 35% more code. — FT URLs above
- Labs moving up-stack: Claude Cowork plugins (30 Jan 2026), Anthropic enterprise integrations (24 Feb), Anthropic financial-services agents (TNW); OpenAI ChatGPT as a front end inside Salesforce/Adobe/ServiceNow/Atlassian (all announced on their latest calls). Same incumbents are announcing distribution *through* the labs — [INFERENCE] the labs capture the user interface; the incumbent keeps the database/permissions and is paid per seat/credit if its pricing holds.

### Inferences
- [OPINION] The bear case is most credible where (a) the product is a point tool with little proprietary data (design, help desk, project management, marketing automation, creator/consumer subscriptions — Adobe Creativity, HubSpot, Mailchimp, Credit Karma discovery), and (b) pricing is per human seat. It is least credible in ERP/HCM/ITSM/data platforms (SAP, Workday, ServiceNow, Snowflake) where numbers are still strong. Market pricing (−40–48% for CRM/ADBE/NOW; MSFT −6%) does not distinguish well between these.

### Gaps
- No primary-source documented customer contract cancellation attributable to agents found. No cohort data on seat counts for Salesforce/ServiceNow/Adobe.

---

## 4. Cash use: buybacks, M&A, cost cuts

### Takeaway
Buybacks materially shrink share count only where they are very large relative to market cap — Salesforce (−14% via $25B ASR, financed partly by new debt) and Adobe (−7%/yr). At ServiceNow, Microsoft, Workday, HubSpot and Snowflake they are small or merely offset stock compensation. Cost cuts are widespread but modest, and several buybacks were executed at prices far above today's (value destruction at least in the short term).

### Cited Findings
- Salesforce: $25B ASR completed (shares −~14% since inception, per CFO); XBRL buybacks TTM ≈ $31.3B (Q1 FY27 quarter alone $27.2B); diluted shares 952M (Oct-25 qtr) → 823M (Oct-26 qtr); issued debt (first semiannual interest payment hit FCF); acquired Informatica, Fin, Contentful, Qualified, Listen Labs, MeshMesh; ~1,000 jobs cut Feb 2026. — FT CRM URL; `data/fundamentals_quarterly.csv`; Business Today (search summary).
- Adobe: $8.84B / 34.2M shares in FY26, shares out −~7% (≈ $258/share average) — FT ADBE; diluted shares 424M (Aug-25) → 396M (Aug-26). XBRL buybacks TTM $9.3B.
- ServiceNow: buybacks $2.2B in Mar-26 quarter, $0 since; diluted shares ~1,043M (flat); cap $82.5B. — XBRL
- Workday: $750M in the quarter, 3.8M shares retired (~$197/share) — FT WDAY; cash $5.6B after $2.5B debt raise.
- HubSpot ~$1B YTD; $65–75M severance in Q4. — FT HUBS
- Microsoft: ~$21B TTM; share count −0.3%. Snowflake: +6% dilution; $4.3B converts issued to fund buybacks/M&A. AppLovin: $1.4B in Q3 (4.1M sh ≈ $341/share), authorisation raised to $3.6B, shares −~2% y/y, $9.4B returned since inception (85% of FCF). Netflix: $4.8B / 63.9M shares in Q3 (≈ $75/share). Cognizant $258M/4.9M sh (≈ $53). Accenture $1.8B buyback + $1.0B dividends in the quarter. Intuit $1.5B. — respective FTs
- Meta, Alphabet, Amazon: XBRL buybacks recorded as $0 for the latest three quarters (META since Sep-25 qtr; GOOGL since Dec-25 qtr after $5.9B), as capex/AI spend takes priority (Alphabet FCF −$9.1B in Q3 incl. $5.2B EC fine; Amazon capex guide $220B for 2026). — `data/fundamentals_quarterly.csv` + FT GOOGL/AMZN
- Layoffs 2026: Oracle workforce −21,000 (−13%) in 12 months per its filing, more cuts framed as funding AI infrastructure; Salesforce ~1,000; Atlassian ~1,600 (10%); Autodesk ~1,000 (7%) in Jan; Netflix "largest organisational adjustment since 2022" (30bp margin hit); Challenger: tech industry cut >123,000 jobs YTD with AI the most-cited reason. — [search summary — not read in full] https://fastcompany.com/91607091/oracle-announces-new-layoffs-to-offset-ai-spending ; https://www.forbes.com.au/news/careers/tech-industry-loses-123000-jobs-this-year-ai-is-the-most-cited-reason-for-layoffs/ ; FT NFLX.
- Oracle: no buybacks in 2026 quarters (XBRL $0 from Nov-25), diluted shares +6% (2,912M → 3,092M Feb-26 → Nov-26); revenue +37.6% y/y in qtr to Nov-26 but RPO fell to $638B from $664B (−3.9% q/q). — XBRL

### Inferences
- [INFERENCE] Buyback ÷ market cap: CRM $31.3B / $125.5B ≈ 25% (but spent mostly at higher prices; ASR executed in H1 2026); ADBE $9.3B / $79.8B ≈ 11.6%; NOW $2.8B / $82.5B ≈ 3.4%; MSFT $21B / $3,357B ≈ 0.6%; APP $3.2B / $163B ≈ 2%. At today's prices a full-year Adobe-sized program would retire ~11% of shares — the low multiple makes buybacks powerful, which is also why EPS growth (mid-teens guided) overstates business growth (~3%).
- [INFERENCE] CRM: with Q3 non-GAAP EPS $4.14, annualised ≈ $16.6 → price $157.66 ≈ 9.5x; GAAP EPS $2.47 annualised ≈ $9.9 → 16x. ADBE: $205.09 / FY27 non-GAAP EPS $28.1 = 7.3x; on GAAP $21.35 = 9.6x. These are "looks-cheap" figures — the Nokia-style question is whether FY28–FY30 EPS falls; FY27 guides imply it does not (yet).
- [INFERENCE] FCF: Salesforce guides FY27 OCF/FCF growth just +4–5% despite revenue +11–12% and margin up → cash earnings growth below revenue growth, partly interest on new debt (cost of the buyback).

### Gaps
- Full-year 2026 M&A totals and cost-cut totals per company not compiled; Workday/ServiceNow layoff counts for 2026 not found.

---

## 5. IT services and outsourcing

### Takeaway
Revenue is still growing low-to-mid single digits and headcount is flat-to-up (not collapsing), but managements concede price deflation; Infosys cut FY27 guidance; Accenture guides 3–6% with discretionary spend flat. No evidence yet of falling revenue; the squeeze shows in growth and in "Trust & Safety/BPO" type work.

### Cited Findings
- Accenture Q1 FY27 (qtr to 30 Nov 2026; call 17 Dec): revenue ≈ $19.4B +5% LC (consulting $9.8B +5%, managed services $9.6B +4%); new bookings $21.5B (+4% LC per transcript; book-to-bill 1.1; some outlets say consulting bookings +9–10% — conflict, I trust the transcript for total); op margin 17.2% (+20bp); FY27 revenue guide +3–6% LC held, EPS guide cut to $14.11–14.53 on FX; headcount ~815,000 incl. >130,000 AI & data staff; 32 bookings ≥$100M; $4.6B acquisitions; $1.8B buybacks + $1.0B dividends; CEO: discretionary spend "remain at roughly the same levels as over the last year"; "Trust and Safety is being… disproportionately impacted by AI"; on deflation (Q from Darrin Peller) she says AI productivity pass-through is embedded in guidance ("where we don't get it back") and renewals "give more savings" every time — industry normal. — FT ACN URL; search summary https://stockanalysis.com/news/acn-q1-fy2027-earnings-beat/
- Cognizant Q3 2026 (call 29 Oct): revenue $5.7B +4.8% cc; TTM bookings $28.7B +4% (book-to-bill 1.3); FY revenue guide $22.05–22.14B (+4.0–4.4% cc); headcount 359,900 (+10,100 y/y); Project Leap restructuring cost $180–250M, ~$200M savings reinvested; >50% of software development AI-assisted; fixed-price/transaction work 58% of revenue; Q4 guide cites "higher impact from furloughs"; $258M buyback. — FT CTSH URL
- Infosys Q2 FY27 (Oct 2026): AI revenue ~10.5% of revenue, +29% q/q; FY27 cc revenue guide cut to 1–2% from 1.5–3% citing pricing pressure and weak N. America retail/hi-tech; net +4,480 employees → 332,542. TCS Q2 FY27: annualised AI revenue ~$3.1B (>10% of revenue; a commentary blog source), TCV $9.6B, headcount 598,056 (+4,258 q/q, third straight rise), revenue +11.2% y/y in rupees (not constant currency). Everest Group's Peter Bendor-Samuel: "AI has increased deflation" — IT services price deflation up from ~2% to ~5%. — [search summary — not read in full] https://www.dqindia.com/news/infosys-q2-fy27-results-ai-revenue-surges-as-growth-outlook-weakens-12742451 ; https://yourstory.com/enterprise-story/2026/10/tcs-reports-15-rise-in-net-profit-in-q2-of-fy27 ; https://letsdatascience.com/news/indian-it-firms-report-rising-ai-revenue-muted-overall-growt-3def1428
- SAP intentionally limits billable services hours (services −5%) to focus on AI adoption — FT SAP URL.

### Inferences
- [INFERENCE] ~3–5% revenue growth with +1–3% headcount growth → revenue per head flat, i.e. little AI productivity is visible in the reported unit economics; clients appear to be taking the savings through lower prices (Everest's 5% deflation ≈ the entire growth).
- [OPINION] This group is the cleanest "AI deflation" victim, but numbers are still positive; P/E not in dataset.

### Gaps
- Teleperformance and Concentrix (BPO) not researched — no allowed source and no search budget left. TCS/Infosys figures only from search snippets; Accenture headcount y/y change not computed (prior-year figure not retrieved).

---

## 6. Advertising, search and commerce

### Takeaway
AI is raising ad yield at Meta and AppLovin (Meta price per ad +14%; AppLovin revenue +55% at 78% operating margin), but at Google AI Mode currently monetises worse (Search growth 19% → 17% → 12% in three quarters even as queries hit a five-year-high growth), and at Intuit/Adobe the funnel is visibly shifting to AI answers. Amazon has chosen to keep third-party shopping agents at arm's length and push its own (Alexa for Shopping). Booking/Expedia: no evidence found.

### Cited Findings
- Alphabet Q3 2026 (28 Oct): revenue $127.6B +25%; Search & other $63.3B +12% (Q2 +17%, Q1 +19% per TechCrunch) — slowest since Q2 2025, vs consensus ~$64.9B; shares fell ~8% after results; query growth "fastest in five years"; AI Mode ad monetisation "lower"; CTR on sponsored product listings in AI Mode "comparable to organic"; ads expanding in AI Mode internationally; 1.5B campaign assets generated by Gemini (7x); YouTube ads $11.2B +9%; Cloud $30.7B +103%, backlog $561B; capex $51.4B; FCF −$9.1B; Gemini app 1B users. — https://techcrunch.com/2026/10/28/google-expands-ai-search-ads-globally-as-core-ad-growth-slows/ (read in full via WebFetch); FT GOOGL URL; search summary https://securityboulevard.com/2026/10/alphabet-q3-2026-search-ad-growth-slowed-queries-did-not/ for the 5-yr query statement/consensus.
- Meta Q3 2026: revenue $64.6B +26.1% (XBRL 64,601 vs 51,242); average price per ad +14% [search summary — not read in full] https://fourweekmba.com/ai-metas-ad-revenue-is-now-within-289m-of-google-search/ ; [XBRL] operating income $12.99B = 20.1% margin vs 41.3% in Dec-25 qtr and 30.9% in Jun-26 qtr; stock fell ~3% on higher AI spend outlook (24/7 Wall St via the same search). Meta transcript not obtained.
- Amazon Q3 2026 (call ~29 Oct): advertising $19.6B +12% (guided to return to "high-teens" in Q4); revenue $201.9B +12%; op margin 13.9% (record); AWS $46.0B +39.3%; N. America +6%; Alexa for Shopping used by >400M customers in 12 months, order values +50%; "we believe Alexa for Shopping is going to be the primary shopping agent customers use to shop Amazon" while "anticipating working with horizontal agents". — FT AMZN URL
- Amazon vs outside agents: Amazon sued Perplexity over its Comet shopping agent; sources conflict — one says Amazon won a preliminary injunction in March 2026, another says the Ninth Circuit later vacated it; robots.txt blocks ~50 AI user agents incl. OpenAI crawlers; Amazon captured ~50% of AI-driven referral traffic to e-commerce in 2025 (Euromonitor). — [search summary — not read in full] https://www.euromonitor.com/article/the-invisible-marketplace-what-amazons-perplexity-setback-means-for-the-future-of-e-commerce ; https://www.newsweek.com/how-ai-agents-are-changing-online-shopping-12590296
- AppLovin Q3 2026: revenue $2.185B +55% (XBRL; 1,405 → 2,185); net income $1.44B; adj. EBITDA margin 84%; Q4 guide $2.365–2.395B (+43–44%); consumer vertical spend "triple digits"; new model architecture partly rolled out; buyback $1.4B; XBRL revenue growth decelerating 77% (Jun-25) → 53% (Jun-26) → 55.5%. — FT APP URL
- Why APP fell: closed January −30% (short-seller report, AI-software valuation worries; −17% on 30 Jan when Google launched Project Genie, a game-creation tool); −19.6% on 6 Aug after a slight Q2 revenue shortfall; low −68% from Sept-2025 peak in Oct 2026; −27% YTD now. — [search summary — not read in full] https://www.nasdaq.com/articles/why-applovin-stock-lost-30-january ; https://www.fool.com/investing/2026/08/06/why-applovin-stock-tumbled-today/
- Why Netflix fell: Q3 2026: revenue $12.9B +12%; FY ad revenue target cut to $2.7B from ~$3B ("a bit behind our aggressive target"); Sarandos: US "is just not growing as fast as it could"; "largest organisational adjustment since 2022" (headcount cuts, 30bp FY / 120bp Q4 margin hit); Q4 op margin guide 26%; FCF outlook cut to $12.0B; viewing hours +2% in H1 2026 (Stocktwits); 2-yr low $61.39 (Stocktwits, dated 29 Oct but refers to 4 Nov earnings — inconsistent). — FT NFLX URL; [search summary — not read in full] https://stocktwits.com/news-articles/markets/equity/why-did-nflx-mbly-app-stocks-tumble-to-52-week-lows/cZUhhobR9RN
- Adobe/Intuit funnel: see Q2 (top-of-funnel traffic; Credit Karma discovery shift to AI). Microsoft Bing/Edge search & advertising +12% ex-TAC.
- Google's own stock: GOOGL −9.5% YTD at 14.5x vendor P/E (flattered by investment gains, see Q1).

### Inferences
- [INFERENCE] The ad-tech/ads platforms that own first-party intent+conversion data and own the model (Meta, AppLovin) show AI yield; the aggregator whose product *is* the answer (Google Search) sees yield dilution before ad formats catch up — but revenue is still growing 12% and queries are growing faster, so "AI takes traffic" is not yet in Google's reported numbers.
- [OPINION] Netflix and AppLovin are not clean "AI victims": Netflix fell on its own ad-rollout slippage and slowing engagement; AppLovin on short-seller/valuation/model-transition volatility plus lab-launch (Genie) fears and a high starting multiple (P/E 68 at YE25).

### Gaps
- Booking, Expedia: no 2026 data found (no search budget; no allow-listed source). Amazon-Perplexity litigation status unsettled (conflicting secondary reports). Meta transcript and AppLovin/Meta advertiser-count figures absent. Google Search growth cause attribution (AI Mode vs comps) not verified.

---

## 7. Clear winners in applications so far

### Takeaway
Only Palantir shows application-layer revenue acceleration at scale with expanding margins; Snowflake (data platform), AppLovin (ad-tech), Microsoft and Atlassian are the next tier. All other incumbents show AI as an add-on to a decelerating or slow base.

### Cited Findings
- Palantir Q3 2026 (qtr to 30 Sep; call 2 Nov): revenue $2.313B +96% y/y, +20% q/q; US commercial $984M +148% (passed US government $953M, +96%) for the first time; adjusted operating margin 62% (GAAP operating margin 46.9% per XBRL); GAAP net income $1.128B; adj. FCF $1.216B (53%); US commercial customers 686 (+29%); net dollar retention 165%; TCV US commercial $1.463B; remaining deal value $13.4B +55%; RPO $4.9B (+88% y/y but flat q/q); FY26 revenue guide $8.530–8.534B (+~91%); Q4 guide $2.649–2.653B (≈ +15% q/q, slowest sequential since Q2 FY25 per Bloomberg via search); international commercial only +21% ($184M); "Rule of 40" score 158%. — FT PLTR URL; https://siliconangle.com/2026/11/02/palantir-beats-q3-forecasts-as-us-commercial-revenue-overtakes-government-for-first-time/ [search summary — not read in full]
- [FACT, XBRL] Palantir revenue y/y: Jun-25 +48%, Sep-25 +62.8%, Dec-25 +70%, Mar-26 +84.7%, Jun-26 +92.8%, Sep-26 +95.9%. Diluted shares 2,553M → 2,574M (dilution, no buyback).
- Snowflake: product revenue +45% (4 consecutive accelerations), NRR 129%, but still GAAP operating loss, SBC dilution +6%.
- AppLovin: +55% revenue, 78% operating margin (XBRL), P/E 36.9x.
- Atlassian: revenue +24%, cloud +31%, FCF margin 26%.
- Microsoft: +19% revenue at 49.8% operating margin; Azure +48%.
- Valuation: PLTR market cap $492B = TTM revenue $7.29B (XBRL sum of Dec-25…Sep-26 quarters: 1,407+1,633+1,935+2,313) → 67.5x sales; 134x trailing P/E; stock +14.9% YTD, −58.8% from peak (data note).

### Inferences
- [INFERENCE] On Q4 guide run-rate ($2.65B × 4 = $10.6B), PLTR trades at ~46x forward-run-rate sales (492/10.6) — it is the opposite pole of Salesforce (≈2.8–3.1x sales): the market pays for acceleration and punishes the installed-base incumbents. The classic wave pattern (Q8) suggests both extremes carry risk: PLTR from multiple compression if sequential growth slows (Q4 guide already 15% q/q), the incumbents from earnings erosion.
- [OPINION] Palantir's growth is concentrated (84% US; US government 41% of revenue) and RPO flat q/q; its data-integration/"ontology" model is a system-of-record-adjacent layer that sits *on* the data, which is the argument for why incumbent SoRs may be disintermediated at the workflow/UI level.

### Gaps
- Other listed application winners (Shopify, Duolingo, Reddit, Cloudflare, CrowdStrike, Datadog etc.) not researched (outside budget). CrowdStrike/Databricks/Snowflake cited as "winners" by VentureBeat [search summary — not read in full] https://venturebeat.com/technology/the-saaspocalypse-has-winners-snowflake-databricks-and-crowdstrike-soar-while-buyers-cut-customer-service-and-design-software.

---

## 8. Past-wave pattern check

### Takeaway
In the internet wave the application/platform layer ended up with most of the value, but only 8–16 years after the 2000 infrastructure peak, and after the app layer itself fell 75–95% (Amazon). Infrastructure leaders (Cisco, Intel) had still not regained their 1999 year-end caps in nominal terms by 2025 (Cisco $309B vs $355B; Intel $173B vs $274B). Companies that were *incumbent application vendors at the peak* (Nokia, BlackBerry in the mobile wave) lost 94–98%. In cloud/SaaS, Salesforce rose from $2B (2004) to $24B (2012) to $204B (2020).

### Cited Findings (all from `data/marketcap_yearend.csv`, companiesmarketcap.com, SECONDARY; year-end values unless stated; $B)
- Cisco: 1999 $355B → 2000 $275B → 2002 $95B → 2012 $104B → 2016 $152B → 2020 $189B → 2025 $309B. Intel: $274B (1999) → $102B (2002) → $172B (2016) → $173B (2025). Oracle: $158B (1999) → $57B (2002) → $158B (2012). Microsoft: $604B (1999) → $231B (2000) → $173B (2008) → $483B (2016) → $3,625B (2025).
- Amazon: $26B (1999) → $6B (2000) → $22B (2008) → $114B (2012) → $356B (2016) → $1,634B (2020). Facebook/Meta $63B (2012) → $332B (2016); Alphabet $539B (2016); Netflix $2B (2008) → $53B (2016) → $239B (2020); Apple $76B (2008) → $500B (2012); Salesforce $2B (2004) → $24B (2012) → $48B (2016) → $204B (2020) → $253B (2025). eBay $78B (2004) → $18B (2008).
- Nokia: −94.6% from Apr 2000 to Jun 2012 and not recovered; BlackBerry: −93% (Feb 2000 – Sep 2002) and −98.4% (May 2008 – Oct 2024, not recovered). Nokia P/S 2.13 (2007) → 0.78 (2008) → 0.34 (2011); BlackBerry P/S 12.6 (2007) → 0.46 (2011). — `data_prices_returns.md` section 4; `data/valuation_yearend.csv`.
- Nasdaq-100 peak Mar 2000; Nasdaq/Cisco/Amazon dataset drawdowns: Amazon −93% (Dec 1999 – Sep 2001), recovery to old high 2007-09 (8.5 years). — `data_prices_returns.md` section 4 table.

### Inferences
- [INFERENCE] Infrastructure peak (Cisco mcap, Mar 2000) → Amazon exceeded Cisco's 1999 year-end cap ($355B) at year-end 2016 (Amazon $356B) = ~16 years; Alphabet's 2016 cap ($539B) was 3.5x Cisco's; Meta (2012 IPO) reached $332B by 2016. Application-layer winners were *new entrants or survivors that were small in 2000*, not the application leaders of 2000 (eBay, Yahoo, AOL are not in the winners list; eBay $78B in 2004 → $39B in 2025).
- [INFERENCE] Salesforce took ~16 years (2004 → 2020) to reach $200B, i.e. SaaS captured value *after* the PC/client-server incumbents (Oracle/IBM/Microsoft in apps) stagnated 2000–2012; the incumbents of one platform shift are usually not the winners of the next application wave — supports the "Nokia" risk, but note Microsoft/Apple/Oracle did recover when they re-platformed (Microsoft +21x from 2008 to 2025).
- [OPINION] For 2026: the AI infrastructure peak is not established here (see other notes); the analogy suggests that the app-layer winners are not yet identifiable and that 3–5 year horizon returns for incumbents depend on whether they re-platform (Microsoft-style) rather than on trailing P/E.

### Gaps
- No primary-sourced history for pre-2004 Google; marketcap_yearend has no Alphabet series before 2016; "infrastructure peak" dates should be sourced from `history_pc_internet_waves.md`/other researchers. Year-end (not peak) caps used; peak-to-peak comparisons need monthly data.

---

## Bottom-line scorecard for the core question (all [OPINION] built on the cited facts)

| Test | Evidence for "cheap distribution" | Evidence for "Nokia/BlackBerry" |
|---|---|---|
| Revenue | Nobody's total revenue falling; NOW +20%, SAP cloud +25%, WDAY +11%, CRM +13% | Adobe guided ~+3% from +12%; HubSpot +12%; CRM organic ~+9% |
| Forward indicators | NOW cRPO +21%, 98% renewal; ADBE enterprise cRPO +13%, NDR 108% | CRM Q4 cRPO ~+10%; Adobe ARR missed target; HUBS NRR 101%; net new ARR falling |
| Earnings | FY27 guides: ADBE EPS +mid-teens; CRM non-GAAP margin 34.3%; 7–16x forward earnings | EPS growth is buyback-driven; CRM FCF +4–5% only; TTM P/E flattered by one-offs |
| AI as add-on | AI ACV/ARR $0.5–1.7B at NOW/WDAY/ADBE, growing 65–200% | Small vs base (2–11%); no vendor shows total acceleration from AI ex-M&A |
| Pricing | Seats still growing at MSFT (+5%), HUBS (+34% core seats) | Pricing moving to usage/credits and "agents included with seats" — a concession |
| Market | −40–50% YTD means a lot of bad news priced | The Nokia/BB analogy: P/S compression preceded earnings declines (Nokia P/S 2.13 → 0.78 in 2007–08); the compressed P/S itself is not proof of safety |
