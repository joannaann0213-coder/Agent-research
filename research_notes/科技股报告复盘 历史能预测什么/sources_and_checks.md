# Outside sources and checks for the review (2026-12-22)

Conventions: [FACT] = stated in the source; [INFERENCE] = my arithmetic; `[read]` = page opened in full; `[search summary]` = only a search-result summary was seen (marked † in the report). Press and data vendors are secondary. Company figures, share prices and the tests are in `data/`, with the scripts that make them in `tools/`.

## 1. Research on what history can predict

- [FACT] Chan, Karceski and Lakonishok, "The Level and Persistence of Growth Rates" (2003): no persistence in long-term earnings growth beyond chance; analysts' growth forecasts are too optimistic. `[search summary]` — [NBER](https://www.nber.org/papers/W8282). Agrees with `data/growth_persistence.md`, section 2.
- [FACT] Greenwood, Shleifer and You, "Bubbles for Fama" (2019): a sharp two-year price rise of an industry does not predict unusually low average returns, but it raises the chance of a crash; after a rise of 100%, a fall of 40% or more followed in 53% of cases. `[search summary]` — [Journal of Financial Economics](https://econpapers.repec.org/RePEc:eee:jfinec:v:131:y:2019:i:1:p:20-43), [author's page](https://shleifer.scholars.harvard.edu/publications/bubbles-fama)
- [FACT] Fama and French, "Dissecting Anomalies" (2008): low returns after net share issues show up in all size groups; the asset-growth effect shows up in very small and small stocks and is absent for big ones. `[search summary]` — [EconPapers](https://econpapers.repec.org/RePEc:bla:jfinan:v:63:y:2008:i:4:p:1653-1678), [CFA digest](https://rpc.cfainstitute.org/-/media/documents/article/cfa-digest/2009/dig-v39-n1-24-pdf.pdf). This is why the second report's use of Cooper, Gulen and Schill (2008) for the four platforms is withdrawn.
- [FACT] Bessembinder (2018): 4% of US listed companies account for all the net wealth the stock market created. `[search summary]` — [ASU](https://news.wpcarey.asu.edu/20180917-do-stocks-outperform-treasury-bills). Not used in the report.
- [FACT] Vanguard (2012): price-earnings ratios explained about 40% of the variation of long-run market returns. `[search summary]` — [CBS](https://www.cbsnews.com/news/can-we-predict-stock-returns-over-the-long-term). Not used in the report.
- [FACT] Alan Greenspan used the words "irrational exuberance" on 1996-12-05. `[search summary]` — [Federal Reserve](https://www.federalreserve.gov/BOARDDOCS/SPEECHES/19961205.htm). What the index did afterwards: `data/top_ten_test.md`, section 6.

## 2. Forecasts used in the forward view

- [FACT] S&P Global, 2027 capital spending: Microsoft 189, Alphabet 357, Amazon 319.1, Meta 164 billion dollars (= 1,029). `[read]` — [The Motley Fool, 2026-09-06](https://www.fool.com/investing/2026/09/06/hyperscalers-driving-ai-capex-cash-flow/). Brokers after Meta's October call: about 210 on average for Meta. `[search summary]` — [TIKR](https://www.tikr.com/blog/jpmorgan-sees-metas-2027-capex-hitting-255-billion-up-78-thats-a-big-problem-for-its-free-cash-flow)
- [FACT] Analysts tracked by Visible Alpha expect depreciation and amortisation of 394 billion dollars in 2029; the same article gives 146 for 2025 for "the five big hyperscalers". The summary does not say outright that the 2029 figure covers the same five. `[search summary]` — [Wall Street Journal, syndicated](https://www.itiger.com/news/2610944454). My four alone: 420 to 489 in 2029 (`data/forward_view.md`, section 3).
- [FACT] Gartner, 2026-10-21: world IT spending of 7.35 trillion dollars in 2027. `[search summary]` — [Gartner](https://www.gartner.com/en/newsroom/press-releases/2026-10-21-gartner-forecasts-worldwide-it-spending-to-grow-15-percent-in-2027-totaling-7-point-35-trillion). AI spending of 4.05 trillion in 2027, most of it infrastructure. `[search summary]` — [Gartner, 2026-11-12](https://www.gartner.com/en/newsroom/press-releases/2026-11-12-gartner-forecasts-artificial-intelligence-infrastructure-spending-to-represent-59-percent-of-total-global-artificial-intelligence-spending-in-2027)
- [FACT] Bain: about 2 trillion dollars of new yearly revenue needed by 2030 to fund the AI build-out worldwide. `[search summary]` — [Bain, 2025](https://www.bain.com/about/media-center/press-releases/20252/$2-trillion-in-new-revenue-needed-to-fund-ais-scaling-trend---bain--companys-6th-annual-global-technology-report/), [2026](https://www.bain.com/insights/new-innovation-is-required-to-fund-ais-6-trillion-buildout-technology-report-2026/). Wider than the four platforms, so not compared in the report.
- [FACT] Strategists' average for the S&P 500 at the end of 2027: 8,423. `[read]` — [CNBC, 2026-12-15](https://www.cnbc.com/2026/12/15/sp-500-2027-wall-street-strategist-survey-ai-outlook.html). FactSet: 2027 profit per share +16.4%, forward price-earnings ratio 16.9. `[search summary]` — see `consensus_and_valuation.md` of the first study.
- [FACT] Average one-year price targets above the price: Microsoft 41%, Alphabet 39%, Amazon 24%, Meta 19%, TSMC 55%, NVIDIA 54%. `[read]` — TipRanks, for example [Microsoft](https://www.tipranks.com/stocks/msft/forecast)
- [FACT] The ten largest stocks make up about 38% of the S&P 500. `[search summary]` — [The Motley Fool, 2026-12-20](https://www.fool.com/investing/2026/12/20/these-are-the-top-10-largest-stocks-in-the-s-and-p-500-index-here-are-the-2-to-buy-right-now/)

## 3. The labs

- [FACT] OpenAI: about 50 billion dollars annualised at the end of November 2026, roughly unchanged from two months earlier. `[read]` — [The Decoder, 2026-12-04](https://the-decoder.com/openai-falls-nearly-20-percent-short-of-its-own-revenue-forecast-ahead-of-potential-ipo-report-says/)
- [FACT] Expected 2027 revenue: OpenAI about 105 billion dollars, together with Anthropic about 235. `[search summary]` — [Yahoo Finance](https://finance.yahoo.com/markets/stocks/articles/openai-stalled-near-50-billion-123812026.html), [06.ai](https://06.ai/trackers/openai-anthropic-revenue/)
- [FACT] Anthropic: revenue of nearly 4.6 billion dollars in 2025 `[read]` — [The Decoder, 2026-09-29](https://the-decoder.com/anthropics-ipo-filing-shows-soaring-revenue-mounting-costs-and-existential-risks/); about 81 billion annualised at the end of October 2026 `[read]` — [CNBC, 2026-11-18](https://www.cnbc.com/2026/11/18/anthropic-ipo-ai-offering-price.html); Amazon holds 14.7% and Alphabet 13.7% `[read]` — [TechCrunch, 2026-11-19](https://techcrunch.com/2026/11/19/anthropics-ipo-puts-ais-circular-financing-boom-to-the-test/)

## 4. One-off items taken out of operating income (company calls, all read)

- Amazon, third quarter of 2025: 2.5 billion dollars (FTC settlement) and 1.8 (severance) — [call](https://www.fool.com/earnings/call-transcripts/2025/10/31/amazon-amzn-q3-2025-earnings-call-transcript/); fourth quarter of 2025: 2.4 — [call](https://www.fool.com/earnings/call-transcripts/2026/02/05/amazon-amzn-q4-2025-earnings-call-transcript/); second quarter of 2026: a gain of 1.2 (tariff refunds, energy contracts).
- Alphabet, third quarter of 2025: 3.5 (European Commission fine) — [call](https://www.fool.com/earnings/call-transcripts/2025/11/27/alphabet-googl-q3-2025-earnings-call-transcript/)
- Meta, second quarter of 2026: 2.4 (legal) and 1.2 (severance) — [call](https://www.fool.com/earnings/call-transcripts/2026/08/07/meta-meta-q2-2026-earnings-call-transcript/); third quarter of 2026: 9.9 (legal) — [call](https://www.fool.com/earnings/call-transcripts/2026/10/21/meta-meta-q3-2026-earnings-call-transcript/)

## 5. Checks of my own work

- The first study's rise of depreciation by 2028–29 (160–170 billion dollars) counts spending only through 2027. The new model gives +165 in 2028 and +182 in 2029 if nothing at all is spent after 2027, and +280 to +425 by 2030 on the three paths. [INFERENCE]
- Depreciation model, set on 2023 and checked against 2026: Alphabet −5%, Amazon −1%, Meta 0%; Microsoft −25% (`data/forward_view.md`, section 2).
- Market values worked out from share counts and prices: 148 compared with the vendor, 3 off by more than 15–20% (`data/rules_test.md`, last line).
- The share of heavy spenders that later earned 27 cents or more per dollar is 30%, 41% or 54%, depending on the comparison group (`data/growth_persistence.md`, section 6). An earlier draft quoted only the 41%.

## Correction, 2026-12-22 (later the same day)

Two data errors were found while reusing the rules test for a follow-up question, fixed in `tools/common.py` and `tools/test_rules.py`, and all five scripts were run again.

- JOYY (CIK 1530238), a Chinese company now registered in Singapore, was not caught by the location filter. Its US price is for a certificate of 20 shares, the share count is in single shares, so its market value came out 20 times too large. It had supplied 5 of the 19 cases "above 20 times sales". It is now left out: 14 cases, 2 beat the index, all halved.
- Salesforce, fiscal year to 2013-01-31: the SEC frames service returned 6,667,216,000 of revenue (the figure for three years later); the company's 10-K says 3,050,195,000 (data.sec.gov companyconcept API, read 2026-12-22). A scan of the whole panel for the same pattern (one value in two different years) found no other wrong revenue figure among the technology companies tested.
- Effect: wide list 1,154 company-years from 142 companies (was 1,159 from 143). In the report's table 2 six cells moved by 1 to 5 points; "above 10 times sales" is now 71 cases, 37% beat, 46% halved (was 76, 34%, 50%); without fiscal 2020 it is 45% (was 41%). `top_ten_test.md`, `forward_view.md` and `report_arithmetic.md` did not change; `growth_persistence.md` changed in two cells that the report does not use. No conclusion changed.

