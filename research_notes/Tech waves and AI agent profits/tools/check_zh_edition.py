#!/usr/bin/env python3
"""Check the Chinese edition of the report against the English one, block by block.

Run from anywhere:  python3 "research_notes/Tech waves and AI agent profits/tools/check_zh_edition.py"

For each aligned block (paragraph, heading or table) it requires: the same kind
and table shape, the same URLs and code spans, the same fact/inference/opinion
labels in the same order, the same month mentions and step references, the same
count of minus signs, and the same numbers after converting Chinese units
(亿, 万亿, 万) to the English ones (billion, million, trillion, thousands).
The Chinese edition has one added section, "历史给出的九条投资建议"; every
number in it must already occur in the body. Exit status 1 if anything differs.
"""
import re
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
EN = ROOT / "reports" / "Tech waves and AI agent profits.md"
ZH = ROOT / "reports" / "科技浪潮与AI智能体利润-中文版.md"

MONTHS = ["January", "February", "March", "April", "May", "June", "July",
          "August", "September", "October", "November", "December"]
MON = {m: i + 1 for i, m in enumerate(MONTHS)}
MON.update({m[:3]: i + 1 for i, m in enumerate(MONTHS)})
MONTH_RE = re.compile(r"\b(" + "|".join(sorted(MON, key=len, reverse=True)) + r")\b")
NUM = r"\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?"
NUM_RE = re.compile(NUM)
URL_RE = re.compile(r"\]\((https?://[^)\s]+)\)")
STEP_EN = re.compile(r"\bSteps? (\d)(?: and (\d))?")
CN_DIG = {c: i + 1 for i, c in enumerate("一二三四五六七")}


def steps_en(b):
    return sorted(int(x) for m in STEP_EN.findall(b) for x in m if x)


def steps_zh(b):
    return sorted(CN_DIG[c] for c in re.findall(r"第([一二三四五六七])步", b))


def blocks(text):
    return [b.strip("\n") for b in re.split(r"\n\s*\n", text.strip("\n")) if b.strip()]


def strip_noise(b):
    b = URL_RE.sub("]", b)
    b = re.sub(r"`[^`]*`", " ", b)          # code spans (paths) are compared separately
    return b


def val(s):
    return float(s.replace(",", ""))


def en_numbers(b):
    b = strip_noise(b)
    months = [MON[m] for m in MONTH_RE.findall(b)]
    b = MONTH_RE.sub(" ", b)
    b = re.sub(r"\bQ[1-4]\b", " ", b)
    b = STEP_EN.sub(" ", b)
    return [val(x) for x in NUM_RE.findall(b)], months


ZH_UNIT = re.compile(r"\s*(?:多\s*)?(万亿|亿|万)")
ZH_RANGE = re.compile(r"\s*(?:[–—]|到|至)\s*(?:" + NUM + r")")
FACTORS = {None: [1.0], "亿": [0.1, 100.0], "万亿": [1.0, 1000.0], "万": [0.01, 10000.0]}


def zh_numbers(b):
    """Return [(value, unit)], months."""
    b = strip_noise(b)
    months = [int(m) for m in re.findall(r"(\d{1,2}) 月", b)]
    b = re.sub(r"\d{1,2} 月", " 月", b)
    out = []
    for m in NUM_RE.finditer(b):
        rest = b[m.end():]
        u = ZH_UNIT.match(rest)
        if not u:
            r = ZH_RANGE.match(rest)
            if r:
                u = ZH_UNIT.match(rest[r.end():])
        out.append((val(m.group()), u.group(1) if u else None))
    return out, months


def close(a, b):
    return abs(a - b) <= 1e-9 * max(1.0, abs(a), abs(b))


def match_numbers(en_vals, zh_vals):
    left = list(en_vals)
    unmatched_zh = []
    for v, unit in zh_vals:
        hit = None
        for f in FACTORS[unit]:
            for i, e in enumerate(left):
                if close(e, v * f):
                    hit = i
                    break
            if hit is not None:
                break
        if hit is None:
            unmatched_zh.append(f"{v:g}{unit or ''}")
        else:
            left.pop(hit)
    return [f"{e:g}" for e in left], unmatched_zh


def labels_en(b):
    return re.findall(r"\[(F|I|O)[\],]", b)


def labels_zh(b):
    m = {"事实": "F", "推断": "I", "观点": "O"}
    return [m[x] for x in re.findall(r"【(事实|推断|观点)[】，]", b)]


def kind(b):
    if b.startswith("#"):
        return "h" + str(len(b) - len(b.lstrip("#")))
    if b.startswith("|"):
        rows = b.split("\n")
        return "table " + "/".join(str(r.count("|")) for r in rows)
    return "p"


en = EN.read_text(encoding="utf-8")
zh = ZH.read_text(encoding="utf-8")
eb = blocks(en)
zb_all = blocks(zh)
a = next(i for i, b in enumerate(zb_all) if b.startswith("## 历史给出的九条投资建议"))
z = next(i for i, b in enumerate(zb_all) if b.startswith("## 如何阅读本报告"))
advice = zb_all[a:z]
zb = zb_all[:a] + zb_all[z:]

problems = 0
print(f"English blocks: {len(eb)}; Chinese blocks: {len(zb)} (+{len(advice)} in the added advice section)")
if len(eb) != len(zb):
    problems += 1
    print("BLOCK COUNT DIFFERS")
    for i in range(min(len(eb), len(zb))):
        if kind(eb[i]).split()[0] != kind(zb[i]).split()[0]:
            print("first kind mismatch at block", i, "|", eb[i][:70], "|", zb[i][:50])
            break
    sys.exit(1)

tables = 0
for i, (e, c) in enumerate(zip(eb, zb)):
    issues = []
    ke, kc = kind(e), kind(c)
    if ke != kc:
        issues.append(f"kind {ke} vs {kc}")
    if ke.startswith("table"):
        tables += 1
    ue, uc = Counter(URL_RE.findall(e)), Counter(URL_RE.findall(c))
    if ue != uc:
        issues.append(f"urls differ: only EN {list((ue - uc))}; only ZH {list((uc - ue))}")
    ce, cc = Counter(re.findall(r"`[^`]*`", e)), Counter(re.findall(r"`[^`]*`", c))
    if ce != cc:
        issues.append(f"code spans differ: only EN {list(ce - cc)}; only ZH {list(cc - ce)}")
    if labels_en(e) != labels_zh(c):
        issues.append(f"labels {labels_en(e)} vs {labels_zh(c)}")
    ne, me = en_numbers(e)
    nc, mc = zh_numbers(c)
    if Counter(me) != Counter(mc):
        issues.append(f"months: only EN {sorted((Counter(me) - Counter(mc)).elements())}; only ZH {sorted((Counter(mc) - Counter(me)).elements())}")
    if steps_en(e) != steps_zh(c):
        issues.append(f"step references {steps_en(e)} vs {steps_zh(c)}")
    le, lc = match_numbers(ne, nc)
    if le or lc:
        issues.append(f"numbers: only EN {le}; only ZH {lc}")
    if e.count("−") != c.count("−"):
        issues.append(f"minus signs {e.count('−')} vs {c.count('−')}")
    if e.count("**") != c.count("**") and i > 2:
        issues.append(f"bold markers {e.count('**')} vs {c.count('**')}")
    if issues:
        problems += 1
        print(f"\n[block {i}] EN: {e[:60]!r}\n          ZH: {c[:40]!r}")
        for s in issues:
            print("   -", s)

print(f"\ntables compared: {tables}")

# advice section: every number must already be in the body
body_nums = Counter()
for b in zb:
    for v, u in zh_numbers(b)[0]:
        body_nums[(round(v, 6), u)] += 1
new = []
for b in advice:
    for v, u in zh_numbers(b)[0]:
        if (round(v, 6), u) not in body_nums:
            new.append(f"{v:g}{u or ''}")
print("advice-section numbers not found in the body:", new or "none")
if new:
    problems += 1

# whole-document checks
print("distinct URLs EN/ZH:", len(set(URL_RE.findall(en))), len(set(URL_RE.findall(zh))),
      "equal" if set(URL_RE.findall(en)) == set(URL_RE.findall(zh)) else "DIFFERENT")
print("label totals EN:", Counter(labels_en(en)), "ZH body:", Counter(sum((labels_zh(b) for b in zb), [])))
print("odd count of ** in a ZH block:", [i for i, b in enumerate(zb_all) if b.count("**") % 2])
last = zb_all[-1]
print("ends with heading 结论 + one paragraph:", zb_all[-2] == "## 结论" and "\n" not in last)
long_ascii = [m.group()[:80] for m in re.finditer(r"(?:[A-Za-z][A-Za-z'’,.;:\-]* ){9,}", URL_RE.sub("]", re.sub(r"`[^`]*`", "", zh)))]
print("long English runs left in ZH:", long_ascii or "none")
print("ASCII brackets next to CJK:", len(re.findall(r"[\u4e00-\u9fff]\(|\)[\u4e00-\u9fff]", URL_RE.sub("]", zh))))
print("PROBLEM BLOCKS:", problems)
sys.exit(1 if problems else 0)
