# AI models and agents economics, December 2026: pricing, commoditisation, agent adoption, who keeps the margin

Compiled 21 Dec 2026. Legend: [FACT] = stated by the named source; [INFERENCE] = my reasoning, arithmetic shown; [OPINION] = a named party's view. "[search summary — not read in full]" = known only from a WebSearch result summary (host unreachable). Numbers for OpenAI/Anthropic run-rates, funding, S-1 and cloud earnings calls are NOT repeated here; see `ai_chain_models_agents.md` (same folder), referred to below as "prior file". Search budget (18) fully used; several items are therefore unresolved and listed under Gaps.

## 1. Price and commoditisation

### Takeaway
Price per unit of fixed capability is collapsing (Epoch: ~13x a year), yet spend is rising because buyers move to bigger, agentic workloads. Frontier list prices are NOT falling: Anthropic's top model sits at $10/$50 per million tokens, and the clearest sign of commoditisation is on OpenAI's side, where big API buyers cut spending on its newest model by 95%. Enterprise API share has concentrated in Anthropic, while open-weight (mostly Chinese) models win token volume but little spend.

### Cited Findings
- [FACT] Epoch AI: the cost of reaching a fixed benchmark score has fallen about 47% per quarter on average (~13x per year) since 2023. Measures market prices on select benchmarks only; not productivity cost; article gives no total-spend data. Decoder, 24 Sep 2026 (read in full) — https://the-decoder.com/ai-performance-costs-are-falling-faster-than-those-of-any-previous-technology/
- [FACT] Same Epoch report ("The plunging price of thought"): o3 (Jan 2025) scored 75% on GPQA Diamond at $0.30/question; a cheaper GPT-5.6-class model reportedly matches it at $0.0004; rate of decline slowing (66% per quarter early on, 32% later on five benchmarks). [search summary — not read in full] — https://epoch.ai/publications/the-plunging-price-of-thought
- [FACT] A paper (arXiv 2603.28576) argues frontier-level cost per task has risen ~3–18x a year even as per-token prices fall. [search summary — not read in full; I did not confirm which paper this is] — https://arxiv.org/pdf/2603.28576
- [FACT] Anthropic Fable 5 API list price: $10 per million input / $50 per million output tokens (batch $5/$25; cache reads ~ $1). Anthropic's own page not reachable for API rates; figures from price aggregators, one dated 9 Dec 2026, one citing platform.claude.com on 17 Oct 2026. [secondary; search summary] — https://forkast.news/fable-5-goes-paid-anthropics-first-metered-frontier-model-at-10-50-per-million-tokens/ ; https://dev.to/hassann/claude-fable-5-pricing-the-full-cost-breakdown-2026-15i7
- [FACT] Anthropic consumer plans (anthropic.com/pricing, fetched in full 21 Dec 2026): Pro $17/month annual ($20 monthly); Max $100 and Ultra $200 per month; Fable is "paid with usage credits" on Pro, included up to half the weekly limit on Max/Ultra; Max includes $100/month API credits, Ultra $200. Team standard seat $20/seat/month annual ($25 monthly), premium seat $100 ($125 monthly) — https://www.anthropic.com/pricing
- [FACT] OpenAI business pricing (openai.com/api/pricing, fetched 21 Dec 2026): ChatGPT Business standard seat $20/month annual ($25 monthly), premium seat $100 ($125 monthly); up to $500/month API credits per workspace; current model GPT-6.3 Astra, with "3x as much usage" vs GPT-6.2 Astra on Business — https://openai.com/api/pricing/
- [FACT] OpenAI API list prices as reported by aggregators: GPT-6 Astra $10/$50 per million (above 272k input tokens $20/$75); GPT-6.1 Sol $2/$10; GPT-6.1 Terra $1/$5; GPT-6 Luna $0.10/$0.50; sources disagree on tier naming; one says GPT-5.6 Sol was $4/$20 (so Sol halved). [secondary; search summary] — https://codersera.com/blog/gpt-6-astra-pricing-api-costs-2026/ ; https://morphllm.com/openai-api-pricing ; https://thenewstack.io/openai-gpt-6-sol-luna-release/
- [INFERENCE] Anthropic's and OpenAI's flagship prices are identical ($10/$50) → no visible price war at the top; the discounting is lower down the ladder and in subscriptions (usage multipliers, API credits bundled into $100/$200 plans).
- [FACT] WSJ via Decoder, 12 Dec 2026: GitHub, Jane Street and OpenRouter spent 95% less on GPT-6.2 Astra than on its predecessor; OpenAI November revenue +3% vs October, enterprise 42% under target; blamed on weak GPT-6.2 launch and share loss to Google's Gemini 4 Neon per OpenRouter data (read in full) — https://the-decoder.com/openai-reportedly-misses-nearly-all-november-targets-while-still-eyeing-a-2027-ipo/ (the article gives no price-per-token figures; the 95% is spend, not price).
- [FACT] Ramp (via Decoder 13 Aug 2026, read to lede): Fable 5 took ~6% of Anthropic API tokens bought by US companies in its first month and 11.4% of spend on Anthropic models → buyers avoid the most expensive tier — https://the-decoder.com/fable-5s-slow-adoption-suggests-corporate-willingness-to-pay-for-frontier-ai-has-hit-a-ceiling/
- [FACT] Enterprise LLM API spend share, Menlo Ventures, Nov 2026 report: Anthropic 55%, OpenAI 31%, Google 9% (a year earlier 40/27/21); Anthropic+OpenAI 86%; frontier labs ≈ 7 of every 10 enterprise AI dollars (from half); total enterprise AI spend $17.7B, up 5.4x in a year (headline of HPCwire/VMblog press release). Menlo is an Anthropic investor (disclosed). 2025 figures were share of usage, not spend, so not strictly comparable. [secondary coverage; search summary] — https://www.hpcwire.com/aiwire/2026/11/03/menlo-venturest-enterprise-ai-spending-hits-177b-up-5-4x-in-one-year-as-agents-take-over/ ; https://fourweekmba.com/ai-anthropics-enterprise-api-share-is-now-6x-googles-at-55/ ; report PDF https://menlovc.com/wp-content/uploads/2026/11/menlo_ventures_enterprise_ai_report-2026-110326.pdf (unreachable). The "$17.7B" reading of the headline ("$177b") is mine — treat as unverified; headline may mean $17.7B or $177B.
- [FACT] Ramp AI Index, Nov 2026: 57.8% of US businesses on Ramp pay for AI; Anthropic 45.6% of businesses, OpenAI 40.6%; token-spend share Anthropic 60.7%, OpenAI 34.2% (another snapshot: Anthropic 58.7% week to 15 Nov). Anthropic first passed OpenAI in business adoption in April 2026 data; 16% of businesses pay for both. Ramp's pages show conflicting snapshots. Ramp customers skew to tech-forward SMBs. [search summary] — https://ramp.com/data/ai-index ; https://techcrunch.com/2026/05/13/anthropic-now-has-more-business-customers-than-openai-according-to-ramp-data/
- [FACT] OpenRouter (State of AI 2026, via aggregators): open-weight models handled 78% of OpenRouter tokens in the week of 23 Nov 2026 (31% a year before); Chinese labs 87% of open-weight tokens over last 8 weeks; DeepSeek 46% of open-weight tokens/31% of spend; Moonshot (Kimi) 4% of tokens but 21% of open-weight spend; closed models still ≈ three-quarters of dollars on the platform; Chinese models 61% of all tokens (24 Feb 2026 data). One contrary source gives ~11% (different denominator). OpenRouter skews to cost-sensitive developers. [secondary; search summary] — https://fourweekmba.com/ai-open-models-ran-78-of-openrouter-tokens-about-1-4-of-spend/ ; https://cryptobriefing.com/openrouter-open-weight-models-token-share-2026/ ; https://dataconomy.com/2026/02/25/chinese-ai-models-hit-61-market-share-on-openrouter/
- [FACT] Switching evidence from earnings calls (prior file, primary): Microsoft: 90% of Copilot queries use Auto mode routing across models; customers want Anthropic and OpenAI "to compete for your workload ... for every task"; Foundry multi-model agents +5x y/y; open-source revenue on Foundry 10x. Amazon: Bedrock now hosts OpenAI, Kimi, GLM models; Jassy: customers "swap [models] back and forth as they leapfrog each other". Google: first-party APIs 32B tokens/min (+4x y/y).
- [FACT] Gross margins reported: Anthropic H1 2026 cost of revenue $2.38B on $16.29B → ~85% implied (CNBC's calc; H1 2025 12%) — prior file. OpenAI Q1 2026 gross margin 39% (from 33%) — prior file. Not repeated: sources there.

### Inferences
- [INFERENCE] Evidence of low switching costs is strong at platform layer (routing, Bedrock/Foundry, 95% spend drop on one OpenAI model, OpenAI's Nov enterprise miss) yet Anthropic's spend share rose 40%→55% in a year: switching is easy, but buyers switch toward the perceived best model, so leaders earn rents while laggards lose quickly. This is consistent with a "winner-takes-most but rented by the quarter" market, not a locked-in one.
- [INFERENCE] OpenRouter token share (78% open-weight) vs spend (~¼) shows open models are the price-setter for commodity tasks; the frontier premium persists for hard agentic work (Fable at $10/$50 with only ~11% of Anthropic spend, though — premium tier is narrow).

### Gaps
- No a16z "LLMflation" or Artificial Analysis figures found (search budget). No primary Anthropic/Google API price table read; Gemini price moves not found. No dated list of 2025–26 price cuts/increases beyond the above. No gap-to-frontier measure for DeepSeek/Qwen/Kimi/Doubao (Epoch capabilities index not searched). No total-tokens-consumed series beyond Google's 32B tokens/min (prior file). Lab gross-margin history beyond the two points above not found.

## 2. Are the labs moving up into applications?

### Takeaway
Yes, in coding, office work, consumer assistants and ads. Anthropic's revenue is ~80% API/consumption and ~20% subscription (S-1 via press, prior file), so it is still mostly a platform; OpenAI is the reverse (1.2B weekly users, 100M paying subscribers, ads $3B annualised, per prior file).

### Cited Findings
- [FACT] Anthropic: Claude Code run-rate passed $2.5B in Feb 2026, more than double since the start of 2026 (Anthropic statement as relayed by Simon Willison, 12 Feb 2026) [search summary] — https://simonwillison.net/2026/feb/12/anthropic . Claude Cowork launched as research preview in Jan 2026 and got enterprise features, with Excel/PowerPoint context passing [search summary] — https://venturebeat.com/orchestration/anthropic-says-claude-code-transformed-programming-now-claude-cowork-is . Third-party estimate of Claude Code ~$8B run-rate in May 2026 (Sacra/FourWeekMBA, not an Anthropic disclosure) — https://fourweekmba.com/ai-claude-code-run-rate-agentic-layer/
- [FACT] A SemiAnalysis claim relayed by TechNews (Mar 2026): Claude Code $2.5B annualised, "more than half of enterprise revenue" [search summary, Chinese-language, unverified] — https://technews.tw/2026/03/17/openai-codex-vs-anthropic-claude-code/
- [FACT] Anthropic is also a subscription seller: Claude Team premium seat $100/month, Ultra $200 — https://www.anthropic.com/pricing
- [FACT] OpenAI Codex: 3M weekly active users (Altman, 7 Apr 2026), >4M weekly developers (21 Apr), ~5M early June 2026 (headline says 6M; sources conflict); Codex had ~$1B annualised in Jan 2026 per Sacra [search summary] — https://officechai.com/ai/openais-codex-reaches-5-million-users-resets-rate-limits-for-users/ ; https://sacra.com/chat/h/ce88c14f-2557-4613-9573-0e1764a3d714 ; Axios 2 Jun 2026: office workers drive Codex growth — https://axios.com/2026/06/02/openai-codex-knowledge-workers . OpenAI says (prior file) 35M+ weekly ChatGPT Work/Codex users at DevDay. TechCrunch 16 Apr 2026: OpenAI beefed up Codex to take aim at Anthropic with more control of the desktop — https://techcrunch.com/2026/04/16/openai-takes-aim-at-anthropic-with-beefed-up-codex-that-gives-it-more-power-over-your-desktop/
- [FACT] OpenAI business plans now include "Dots" (proactive assistant) and "Skydive" (computer-use agent) on the premium seat — https://openai.com/api/pricing/
- [FACT] Google: Gemini Enterprise ">100 million seats for knowledge work" across AI services; Gemini app 1B users (prior file). Meta: Muse personal agent >10M setups (prior file).
- [FACT] OpenAI "dropped its in-chat Instant Checkout in March 2026" [search summary; secondary] — see §7.
- [FACT] Customer conflict: The Information headline (paywalled) "Salesforce employees worry over Anthropic's invasion of Slack" [search summary only] — https://www.theinformation.com/newsletters/ai-agenda/nuances-cursors-gross-margin-comparing-gpt-5-5-claude-mythos . The Decoder (prior file): Cursor once supplied 40–50% of Anthropic revenue early on (Business Insider, 2025-era) — https://analyticsindiamag.com/ai-news/at-one-point-cursor-accounted-for-up-to-50-of-anthropic-revenue-report
- [FACT] "SaaSpocalypse" narrative around Cowork (Feb 2026) from a low-quality finance aggregator [weak source] — https://markets.financialcontent.com/stocks/article/marketminute-2026-2-26-the-saaspocalypse-arrives-anthropics-claude-cowork-redefines-the-enterprise-frontier

### Inferences
- [INFERENCE] Claude Code at $2.5B (Feb) against Anthropic's Q1 2026 revenue ~ $4.7B (prior file) means coding agents were already a very large part of lab revenue; part of that is API token spend by third-party tools (Cursor) and part first-party. The S-1 split between first-party apps and API beyond 80/20 consumption/subscription was not found.

### Gaps
- No official split of lab revenue between own apps and API (OpenAI: consumer/enterprise split only qualitatively "enterprise bulk of revenue", prior file). No dated list of 2026 launches by each lab that compete with customers beyond Codex/Cowork/Muse. Browsers/devices not searched.

## 3. Coding agents

### Takeaway
Coding is the one agent category with large, fast, verifiable revenue (Cursor ~$4B run-rate by June, Claude Code multi-billion, Lovable $500M), but the app layer's margin is thin and dependent on model suppliers; Cursor's response was its own model (Composer) and being bought by SpaceX.

### Cited Findings
- [FACT] Cursor (Anysphere) run-rate: $100M Jan 2025; $500M Jun 2025; $1B Nov 2025; $2B Feb 2026 (Bloomberg 2 Mar 2026 headline "recurring revenue doubles in three months to $2 billion"); ~$3B late May (eWeek); >$4B early June 2026 (Dealroom) — https://thenextweb.com/news/cursor-anysphere-2-billion-funding-50-billion-valuation-ai-coding (read in full; to Feb 2026); https://dealroom.co/news/134107-cursor-tops-4b-annualized-revenue/ [search summary]
- [FACT] Cursor valuation: $29.3B (Series D, Nov 2025, $2.3B); April 2026 talks at ~$50B (a16z/Thrive; Nvidia) — TNW above; Dealroom: SpaceX all-stock acquisition valuing Cursor at ~$60B, closing 14 Aug 2026 (~15x run-rate) — [search summary; one source says closing is disputed] — https://dealroom.co/companies/anysphere-cursor/ . Enterprise ≈60% of revenue (TNW).
- [FACT] Cursor gross margin: The Information: −23% in quarter ended January 2026; Sacra/TNW: "slight" positive by April 2026, helped by in-house Composer model and cheaper model routing; large-enterprise accounts positive, individual accounts loss-making. [search summary; paywalled] — https://feature.theinformation.com/articles/nuances-cursors-gross-margin-comparing-gpt-5-5-claude-mythos ; https://sacra.com/research/cursor . Older analyst estimate (2025): Cursor paid Anthropic ~$650M a year on ~$500M run-rate (−30% margin) — [secondary, via Newcomer] https://www.newcomer.co/p/cursors-popularity-has-come-at-a
- [FACT] Claude Code: >$2.5B run-rate Feb 2026; ~$8B May 2026 (third-party estimate) — see §2.
- [FACT] OpenAI Codex: see §2.
- [FACT] GitHub Copilot (Microsoft Q1 FY27 call, 28 Oct 2026, prior file, primary): agents open >1/3 of all PRs; PRs by agents 6x in 6 months; credit consumption of agentic features more than doubled since usage-based billing began; Copilot Fusion (multi-model) "up to 77% lower cost". No Copilot revenue or margin disclosed. A survey [search summary, unverified] puts Copilot first on work-usage at 29% vs Cursor and Claude Code 18% each.
- [FACT] Cognition (Devin+Windsurf): $26B valuation on $1B+ Series D, 27 May 2026 (SiliconANGLE) [search summary]; ARR figures conflict: ~$492M (valueaddvc/Enterprise DNA) vs $900M (a KuCoin headline); a $48B round in Sept 2026 appears in only one source → treat as unconfirmed — https://siliconangle.com/2026/05/27/vibe-coding-startup-cognition-doubles-valuation-new-1b-round/ ; The Information via Decoder (prior file): Cognition >$500M annualised, May 2026.
- [FACT] Lovable: $500M annualised run-rate, June 2026 (told TechCrunch); valuation $6.6B (Dec 2025) → $13.3B (Aug 2026) [search summary] — https://sacra.com/research/cognition (aggregated listing; primary TechCrunch article not located). Replit: $9B valuation (Mar 2026), Sacra estimate ~$525M ARR April 2026 (not company-disclosed), company target $1B end-2026 [search summary].
- [FACT] Rate-limit/pricing episodes: Codex "resets rate limits" (OfficeChai, at 5M users) — https://officechai.com/ai/openais-codex-reaches-5-million-users-resets-rate-limits-for-users/ ; Anthropic Fable on Pro only via paid usage credits; Max includes Fable up to half the weekly limit (pricing page, 21 Dec 2026). No dated Claude Code limit-cut episode retrieved.

### Inferences
- [INFERENCE] Run-rate comparisons mix definitions (gross vs net, annualised peak month). Cursor's ~$4B in June vs Anthropic's $65B run-rate end-July (prior file) suggests Cursor is a single-digit-percent customer of the ecosystem today, but this was 40–50% of Anthropic's revenue in 2025 (Business Insider); dependency has fallen.
- [INFERENCE] Share of a coding subscription going to the model provider: best available evidence is negative-to-slightly-positive gross margins (−23% to ~0%), i.e. the model provider captured roughly all of the revenue in early 2026. Only the Composer-type in-house models are shifting this.

### Gaps
- No primary-sourced Copilot revenue or model-cost data; no reported Claude Code/Codex gross margins; Cursor margin after April 2026 not found; SpaceX deal status needs checking in SpaceX filings (CIK 1181412, in prior file); Windsurf separate figures unverified.

## 4. General work agents

### Takeaway
Disclosures are mostly activity metrics, not revenue. Microsoft stopped giving a Copilot seat count; Salesforce gave no Agentforce ARR on its last call; ServiceNow gives an AI ACV target.

### Cited Findings
- [FACT] Microsoft 365 Copilot: last disclosed >30M paid seats (Q4 FY26, July 2026), up from ~20M three months before; no seat count on the 28 Oct 2026 call; E7 bundle "millions of paid seats"; usage-billed customers +75%; >50k-seat customers 8x. M365 paid commercial seats +5%. [search summary of call; call itself in prior file] — https://uctoday.com/microsoft-q1-copilot-usage-jumps-seat-count-goes-missing ; https://futurumgroup.com/insights/microsoft-q1-fy-2027-copilot-consumption-expands-the-ai-business/
- [FACT] ServiceNow (28 Oct 2026, prior file): AI ACV target raised to $1.7B by end-2026; 30% of ACV by 2030; CFO says customers "not asking at all for outcome pricing".
- [FACT] Salesforce (2 Dec 2026, prior file): AI bookings +180% y/y; no ARR given. A LinkedIn post cites $3.9B "Agentforce + Data 360" ARR (combined, unverified).
- [FACT] Google Gemini Enterprise: >2,600 customers ≥100B tokens in 12 months (prior file); a blog cites 8M+ paid seats and 2,800 companies — [weak, unconfirmed] — https://thunderbit.com/el/blog/claude-gemini-enterprise-adoption-statistics
- [FACT] Anthropic >1,900 customers ≥$1M run-rate; ~250 ≥$10M (S-1 via CNBC, prior file). OpenAI: 2.5M businesses (DevDay, prior file).
- [FACT] Cowork: see §2. No ARR disclosed.

### Inferences
- [INFERENCE] The shift of vendors from reporting seats (Microsoft) to credits/consumption suggests seat growth slowed or hard to show; no source states this reason — treat as inference.

### Gaps
- No Cowork ARR, no ChatGPT agent/Operator-specific revenue, no Gemini Enterprise primary seat count.

## 5. Capability trend and limits

### Takeaway
METR's latest measure (20 Nov 2026) puts frontier 50%-time-horizon doubling at roughly 3.6 months on a combined harder suite, faster than the 7-month 2019–25 baseline; reliability caveats remain.

### Cited Findings
- [FACT] METR Q4 2026 capability update, 20 Nov 2026: on combined TH1.1+TH2 suites, doubling time ≈ 3.6 months (95% CI 2.08–4.94); on TH2 verifiable subset 1.65 months (CI 0.79–3.99); harder TH2 tasks lower any model's horizon. [search summary — not read in full; second-hand figures via FourWeekMBA] — https://metr.org/blog/2026-11-20-q4-2026-capability-update/ ; https://fourweekmba.com/ai-metr-claude-gpt-6-task-horizons-double-every-3-6-months/ ; MIT Tech Review 20 Nov 2026 https://technologyreview.com/2026/11/20/1149399/the-most-misunderstood-graph-in-ai-just-got-a-major-update
- [FACT] METR Time Horizon 1.1 (29 Jan 2026): post-2023 doubling 131 days (TH1: 165 days); original paper ~7 months over 2019–25 (arXiv 2503.14499). METR: doubling lifecycle cost of a task ≈ halving the horizon in difficulty penalty [search summary] — https://metr.org/blog/2026-1-29-time-horizon-1-1
- [FACT] METR warns AI R&D capability is outpacing reliable measurement; research-judgment tasks lag (Unite.ai) [search summary] — https://unite.ai/metr-finds-ai-time-horizons-doubling-as-research-judgment-lags
- Hour/day figures for the latest models' horizons: not retrieved.

### Gaps
- Latest model time-horizon values (hours) not retrieved; no reliability/safety incident that slowed deployment retrieved (not searched).

## 6. Adoption and labour evidence

### Takeaway
Firm-level adoption is ~20% in Census data (broad definition), far higher among Ramp's tech-forward payers (57.8%); entry-level employment in AI-exposed jobs is down, but causality is contested.

### Cited Findings
- [FACT] Census BTOS: ~19.8% of firms used AI as of 3 May 2026 (information sector 39.7%, finance 33.9%, retail ~14%; <10% in construction, food service, transport, agriculture); question widened Nov 2025 to "any business function", so not comparable with the older ~10% series; Census paper expects ~22% by fall 2026 — [search summary] https://census.gov/library/stories/2026/05/ai-use-businesses.html ; https://www.minneapolisfed.org/article/2026/ai-adoption-in-business-grows-steadily-but-unevenly ; https://www.census.gov/newsroom/press-releases/2026/btos-may-7.html
- [FACT] Ramp AI Index Nov 2026: 57.8% — see §1. Ramp Oct 2026: corporate AI spend at new high, +1.65% m/m (Decoder, prior file).
- [FACT] Stanford (Brynjolfsson et al.): entry-level workers (22–25) in the most AI-exposed jobs −6% employment late 2022 to Jul 2025; updated version ≈ −11% to June 2026 [search summary, secondary]; Yale Budget Lab finds no overall employment change in exposed occupations; Stanford brief itself says non-AI factors plausible — https://siepr.stanford.edu/publications/policy-brief/what-really-happening-jobs-separating-ai-hype-reality ; https://www.cbsnews.com/news/ai-artificial-intelligence-jobs-workers
- [FACT] Salesforce cut ~4,000 support roles as AI agents handled ~half of interactions (Benioff; secondary summary, date not retrieved) — https://www.techtarget.com/searchenterpriseai/feature/Is-AI-replacing-jobs-How-17-job-types-feel-the-effects
- [FACT] Meta headcount 66,775, −15% y/y (Q3 2026); ServiceNow headcount "slightly declined" (prior file).
- [FACT] Anthropic customers: NRR ~900% (S-1 via press, prior file).

### Gaps
- Not found: St. Louis Fed, Anthropic Economic Index, MIT/NBER enterprise-pilot (e.g. "95% fail") results (fetch of anthropic.com/news/economic-index returned 404). Back-office/software headcount data and per-resolution savings not found.

## 7. Pricing models and agentic commerce

### Takeaway
Pricing is drifting from seats to credits/consumption (Microsoft, Salesforce, GitHub), while outcome pricing is claimed by few and rejected by buyers per ServiceNow's CFO. Agentic commerce volumes are tiny.

### Cited Findings
- [FACT] Seats: Claude Team $20/$100 and ChatGPT Business $20/$100 per seat per month on annual billing (pricing pages, 21 Dec 2026) — both with usage caps/credits bundled.
- [FACT] Microsoft: "business model is expanding from per seat subscriptions to include consumption"; Salesforce Flex Credits (consumption "nearly up 150% q/q") and 76% resolution rate on Fin acquired from Intercom (per-resolution is Intercom's known model; price not in the call); ServiceNow: hybrid seat + consumption (all prior file).
- [FACT] Agentic commerce: Stripe/OpenAI Agentic Commerce Protocol released 29 Sep 2025; OpenAI dropped in-chat Instant Checkout March 2026; Visa Trusted Agent Protocol 14 Oct 2025; Mastercard Agent Pay; Visa's agentic work ≈ $15M adjusted volume over 109.6M transactions since May 2025 as of 21 Apr 2026 (Artemis Analytics, attribution uncertain); agentic payments via Stripe Link ≈ $20M in BFCM 2025 vs ~$40B total (<1%) [search summary; secondary] — https://thefintechtimes.com/payments/agentic-payments-clock-20m-bfcm-debut-stripes-link ; https://www.digitalcommerce360.com/2026/04/02/visa-mastercard-in-agentic-commerce/
- [FACT] Google (Q3 call, prior file): Universal Commerce Protocol direct checkout "for hundreds of thousands of brands"; Meta Muse shoppers average purchase >$200; Amazon refused external shopping agents access to its ads.

### Gaps
- No 2026 volume figures from OpenAI/Google/Visa/Mastercard primary sources; no concrete per-outcome price list ($/resolution) retrieved.

## 8. Who pays whom: tracing a dollar

### Takeaway
On available numbers, the model maker (Anthropic) keeps a high gross margin on tokens but passes large amounts to channel partners and commits to compute payments that far exceed current revenue; the compute and chip layers are the ones with contracted, backlog-backed revenue.

### Cited Findings (all from prior file unless marked)
- [FACT] Anthropic H1 2026: revenue $16.29B; cost of revenue $2.38B (~15%), "substantially all" compute; channel-partner fees $2.7B; 48% of revenue through AWS/Google/Azure (S-1 via CNBC).
- [INFERENCE] After cost of revenue and channel fees: (16.29−2.38−2.70)/16.29 ≈ 69% (prior file arithmetic).
- [FACT] Anthropic commitments ≈ $895B vs Q3 revenue ~$17B; Amazon ≥$110B + Trainium $110B; Google TPU $114.5B; Microsoft ≥$44.9B; SpaceX ≈$3.1B/month. SemiAnalysis: needs ≈$280B cumulative revenue in four years to cover compute (TechCrunch, prior file).
- [FACT] Cloud margins: Google Cloud op margin 36.2% (Q3 2026); AWS 38.7%; Microsoft gross margin 68%, op margin 50% (prior file). Microsoft: ~20% revenue share from OpenAI through 2030 (Decoder, secondary).
- [FACT] Cursor-type app layer: gross margin −23% to ≈0% (§3).
- [INFERENCE] Illustrative dollar of Cursor revenue in early 2026: ~$1.00 of revenue → ~$1.00–1.23 spent on model tokens (negative gross margin) → the model maker's gross profit on that token spend ≈ 85% per Anthropic's implied margin, with ~35% of cloud-routed revenue going to hyperscaler channel fees, the rest of the cost going to cloud/chip suppliers. This is a composite of three differently-dated figures; not a measured chain.
- [INFERENCE] Margin ranking on evidence: chip/cloud suppliers (Nvidia not covered here; AWS/Google Cloud 36–39% operating margins with multi-hundred-billion backlogs) and, in 2026, Anthropic at gross level; app layer weakest. But Anthropic's gross margin is before ~$780–895B of compute obligations, so the profit may be passed to compute suppliers over time; OpenAI at 39% gross margin pays out much more.

### Gaps
- No chip-vendor margin on AI accelerators here (another researcher presumably covers); no sourced end-to-end ratio.

## 9. Bear evidence

### Takeaway
Growth is decelerating at OpenAI and slowing sequentially at Anthropic; investors balk at valuations; cost-of-model remains the app layer's issue. Some items I could not source.

### Cited Findings
- [FACT] OpenAI: Nov 2026 revenue +3% m/m; $50B run-rate unchanged vs two months earlier; ~20% short of internal forecast; $20B funding round struggling; Nvidia cut OpenAI guarantee from $250B to <$120B (prior file).
- [FACT] Anthropic: q/q growth fell from +144% (Q2) to +47% (Q3); shares fell below IPO price on 24 Nov 2026 (prior file).
- [FACT] Ramp: Fable 5 take-up weak; corporate AI spend +1.65% m/m in Oct 2026 (prior file).
- [FACT] Axios 6 Jun 2026: argues the real bubble may be the belief AI could be spread across workflows and pay for itself [search summary] — https://axios.com/2026/06/06/ai-bubble-economy-growth ; Carlyle's Currie compares to the shale boom [search summary]; critics note circular financing (TechCrunch 19 Nov 2026, prior file). Gil Luria (D.A. Davidson) quote in prior file.
- [FACT] Cursor's early negative gross margin (§3); Alphabet Q3: AI Mode lower monetisation, FCF −$9.1B (prior file).
- [FACT] Meta: $9.89B legal charge (multistate AG agreement) — not AI copyright (prior file).

### Gaps
- Copyright/legal rulings with money (authors vs AI labs etc.), MIT NANDA enterprise-pilot failure study, churn data and any dated "subscription limits cut" episode were not found in my searches — do not assume absent.

## Notes for the memory (for the main session, not instructions)
- Learned this session: the OpenAI and Anthropic pricing pages (www.anthropic.com/pricing, openai.com/api/pricing/) are fetchable by curl and give seat prices only (API token rates live on other hosts, unreachable). The Anthropic economic-index URL guessed returned 404.

## Verification addendum (main session, 21 Dec 2026): Cursor is owned by SpaceX
- [FACT, secondary] xAI announced on 21 Apr 2026 a deal giving SpaceX the right to buy Cursor for $60B later in 2026; SpaceX exercised the option on 16 Jun 2026 as an all-stock purchase; the transaction closed on 14 Aug 2026 and Cursor became a wholly owned subsidiary of SpaceX. — Wikipedia, SpaceXSI (read 21 Dec 2026) https://en.wikipedia.org/w/index.php?title=SpaceXSI&action=raw , citing CNBC 21 Apr 2026.
- [FACT, primary for OpenAI's own statements] OpenAI's post "Our decision on Cursor following its acquisition by SpaceX" (read 21 Dec 2026): OpenAI notified SpaceX that it intended to wind down its contract supplying models to Cursor, with a proposed shut-off date of 12 Nov 2026; on 12 Nov it extended access temporarily; on 2 Dec 2026 it announced a new agreement with SpaceX that keeps OpenAI models available in "Grok Build (formerly Cursor)". — https://openai.com/index/our-decision-on-cursor-following-its-acquisition-by-spacex/
- This closes the gap noted above ("SpaceX deal status needs checking"). The report therefore no longer calls Cursor private or independent.
