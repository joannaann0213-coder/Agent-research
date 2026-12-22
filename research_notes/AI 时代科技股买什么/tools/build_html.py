#!/usr/bin/env python3
"""Build one self-contained HTML page from the summary report, for sharing.

    python3 build_html.py [REPORT.md] [OUT.html]

Defaults: reports/AI 时代科技股买什么.md of this repository, and the same name ending in .html.
Needs the Python package markdown-it-py.

The page carries its own style sheet, has no script and loads nothing from outside, so it can be sent
as a single file and read offline.  On a narrow screen a table of text is shown row by row, each cell
under the name of its column, so that no column is hidden off the side; a table of numbers stays a grid.

Nothing of the report is dropped or reworded.  Before the page is written, three things are compared
with a plain conversion of the Markdown file: the text of the page's <main>, ignoring white space
(the list of contents and the footer are additions and are left out of the comparison), the external
links in their order, and the number of tables and table cells.  If one differs, no file is written.

Links to the four earlier reports become plain text, because a single shared file cannot open them;
their file names are listed in the footer.
"""
import html
import os
import re
import sys
import urllib.parse
from html.parser import HTMLParser

from markdown_it import MarkdownIt

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, "..", "..", ".."))
SRC = sys.argv[1] if len(sys.argv) > 1 else os.path.join(ROOT, "reports", "AI 时代科技股买什么.md")
OUT = sys.argv[2] if len(sys.argv) > 2 else os.path.splitext(SRC)[0] + ".html"

SECTION_IDS = ["answer", "past", "present", "future", "todo", "objections", "unverified", "conclusion"]
LABELS = {"事实": "fact", "推断": "infer", "观点": "opinion"}

SEARCH = ("一份中文投资研究报告，讨论 AI 时代美国和中国的科技股现在买什么。读者可以从目录跳到各节，"
          "查看 13 张表：现在能买什么和买多少、等什么价、现在不买什么、三种情景下的回报、带日期的预测和 2027 年要看的日子。"
          "页面是一栏长文，表格在窄屏上可以左右滑动，有浅色和深色两种外观。也可以叫科技股总报告、AI 股票买入清单。")

CSS = """
:root{
  /* 版式：一栏长文，文字最宽约 43 个字；表格可以比文字宽，窄屏上各自左右滑动；事实、推断、观点三种标签各用一个颜色 */
  --bg:#f2f4f6; --surface:#ffffff; --ink:#18222d; --muted:#5d6975; --rule:#d5dbe2; --accent:#b23a2e;
  --link:#1c54a3; --shade:rgba(24,34,45,.18);
  --fact:#0f6c5c; --fact-bg:#e1f0ec; --infer:#2c5cb5; --infer-bg:#e5ecf8; --opinion:#93570f; --opinion-bg:#f7ecdb;
  --font-body:-apple-system,BlinkMacSystemFont,"PingFang SC","Hiragino Sans GB","Microsoft YaHei","Noto Sans CJK SC","Source Han Sans SC","WenQuanYi Zen Hei","Segoe UI",Roboto,"Helvetica Neue",Arial,sans-serif;
  --font-display:"Songti SC","STSong","Noto Serif CJK SC","Source Han Serif SC","PingFang SC","Microsoft YaHei","Noto Sans CJK SC",sans-serif;
  --font-em:"Kaiti SC","STKaiti","KaiTi","PingFang SC","Microsoft YaHei","Noto Sans CJK SC",sans-serif;
  color-scheme:light;
}
@media (prefers-color-scheme:dark){
  :root:not([data-theme="light"]){
    --bg:#10151a; --surface:#19212a; --ink:#e7ecf1; --muted:#9ba7b3; --rule:#2f3a45; --accent:#ea7d70;
    --link:#8db6f2; --shade:rgba(0,0,0,.55);
    --fact:#72cdb9; --fact-bg:#15322d; --infer:#93b4f3; --infer-bg:#1b2a47; --opinion:#e2b274; --opinion-bg:#392b16;
    color-scheme:dark;
  }
}
:root[data-theme="dark"]{
  --bg:#10151a; --surface:#19212a; --ink:#e7ecf1; --muted:#9ba7b3; --rule:#2f3a45; --accent:#ea7d70;
  --link:#8db6f2; --shade:rgba(0,0,0,.55);
  --fact:#72cdb9; --fact-bg:#15322d; --infer:#93b4f3; --infer-bg:#1b2a47; --opinion:#e2b274; --opinion-bg:#392b16;
  color-scheme:dark;
}
*{box-sizing:border-box}
html{-webkit-text-size-adjust:100%;text-size-adjust:100%;scroll-behavior:smooth}
body{margin:0;background:var(--bg);color:var(--ink);font:17px/1.85 var(--font-body);overflow-wrap:break-word}
.page{max-width:960px;margin:0 auto;padding:44px 24px 104px}
p,ul,ol,h1,h2,h3{max-width:43em}
p{margin:0 0 1.05em}
ul,ol{margin:0 0 1.05em;padding-left:1.6em}
li{margin:.4em 0}
li>ul,li>ol{margin:.3em 0 .2em}
strong{font-weight:700}
em{font-style:normal;font-family:var(--font-em);color:var(--accent);font-size:1.04em}
a{color:var(--link);text-decoration:underline;text-decoration-thickness:1px;text-underline-offset:.2em}
a:hover{text-decoration-thickness:2px}
a:focus-visible{outline:2px solid var(--accent);outline-offset:2px;border-radius:2px}
code{font:.86em/1.4 ui-monospace,SFMono-Regular,Menlo,Consolas,"Liberation Mono",monospace;background:var(--surface);border:1px solid var(--rule);border-radius:3px;padding:.08em .35em;word-break:break-all}

h1{font:700 clamp(1.9rem,5.2vw,2.7rem)/1.25 var(--font-display);letter-spacing:.02em;margin:0 0 22px;text-wrap:balance}
h2{font:700 1.6rem/1.35 var(--font-display);margin:68px 0 20px;padding-top:20px;border-top:1px solid var(--rule);text-wrap:balance;scroll-margin-top:12px}
h2::before{content:"";display:block;width:46px;height:4px;background:var(--accent);margin:-22px 0 22px}
h3{font:700 1.16rem/1.45 var(--font-body);margin:38px 0 12px;text-wrap:balance;scroll-margin-top:12px}

.notice{background:var(--surface);border-left:4px solid var(--accent);padding:14px 18px;font-size:.94rem;line-height:1.8;max-width:none}
.notice em{font-family:inherit;color:inherit;font-size:inherit}
.howto{font-size:.9rem;line-height:1.8;color:var(--muted);max-width:none}
.howto em{font-size:inherit}
.lede{background:var(--surface);border:1px solid var(--rule);border-left:4px solid var(--ink);padding:16px 20px;font-size:1.1rem;line-height:1.8;max-width:none}
.caveat{border-left:4px solid var(--accent);padding:2px 0 2px 18px}

.tag{font-weight:700;font-size:.84em;border-radius:3px;padding:.1em 0;white-space:nowrap}
.tag-fact{color:var(--fact);background:var(--fact-bg)}
.tag-infer{color:var(--infer);background:var(--infer-bg)}
.tag-opinion{color:var(--opinion);background:var(--opinion-bg)}

.tcap{margin:34px 0 10px;max-width:none;line-height:1.6;scroll-margin-top:12px}
.tnum{color:var(--accent)}
.tablewrap{max-width:100%;overflow-x:auto;-webkit-overflow-scrolling:touch;margin:0 0 10px;border-top:2px solid var(--ink);border-bottom:2px solid var(--ink);
  background:
    linear-gradient(to right,var(--surface) 30%,transparent) left center/36px 100% no-repeat local,
    linear-gradient(to left,var(--surface) 30%,transparent) right center/36px 100% no-repeat local,
    linear-gradient(to right,var(--shade),transparent) left center/12px 100% no-repeat scroll,
    linear-gradient(to left,var(--shade),transparent) right center/12px 100% no-repeat scroll,
    var(--surface)}
table{border-collapse:collapse;width:100%;font-size:.88rem;line-height:1.62;font-variant-numeric:tabular-nums}
th,td{padding:9px 12px;text-align:left;vertical-align:top;border-bottom:1px solid var(--rule)}
thead th{font-weight:700;border-bottom:1px solid var(--ink);vertical-align:bottom}
tbody tr:last-child td{border-bottom:0}
table.c3{min-width:520px} table.c4{min-width:440px} table.c5{min-width:660px} table.c6{min-width:700px}
.src{font-size:.85rem;line-height:1.75;color:var(--muted);max-width:none}
.src code{font-size:.9em}

.toc{background:var(--surface);border:1px solid var(--rule);padding:18px 22px 14px;margin:30px 0 0;display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1.7fr);gap:10px 34px;font-size:.9rem;line-height:1.7}
.toc p{margin:0 0 6px;font-weight:700;color:var(--muted);font-size:.82rem;letter-spacing:.08em}
.toc ol{list-style:none;margin:0;padding:0;max-width:none}
.toc li{margin:.22em 0}
.toc a{color:var(--ink);text-decoration:none}
.toc a:hover{color:var(--link);text-decoration:underline}
.totoc{position:fixed;right:16px;bottom:16px;background:var(--ink);color:var(--bg);font-size:.8rem;line-height:1;padding:10px 14px;border-radius:999px;text-decoration:none;opacity:.9}
.foot{margin-top:60px;padding-top:16px;border-top:1px solid var(--rule);font-size:.84rem;line-height:1.75;color:var(--muted)}
.foot p{max-width:none}

@media (max-width:719px){
  /* 窄屏：文字表格一行一块，每格前面写上列名；数字表格仍是表格 */
  .tablewrap{overflow-x:visible;background:var(--surface)}
  table.stack{min-width:0;font-size:.93rem;line-height:1.7}
  table.stack thead{position:absolute;width:1px;height:1px;overflow:hidden;clip-path:inset(50%);white-space:nowrap}
  table.stack tbody,table.stack tr{display:block}
  table.stack tr{padding:12px 14px 10px;border-bottom:1px solid var(--rule)}
  table.stack tbody tr:last-child{border-bottom:0}
  table.stack td{display:grid;grid-template-columns:6.6em minmax(0,1fr);column-gap:12px;border:0;padding:3px 0;text-align:left!important}
  table.stack td::before{content:attr(data-label);color:var(--muted);font-size:.86em;line-height:1.85}
  table.stack td:first-child{display:block;font-weight:700;padding-bottom:6px}
  table.stack td:first-child::before{display:block;font-weight:400}
  table.stack td.nil{display:none}
  .tablewrap:has(table.grid){overflow-x:auto}
  table.grid{min-width:0;font-size:.8rem}
  table.grid th,table.grid td{padding:8px 6px}
  table.grid th:first-child,table.grid td:first-child{min-width:5.6em}
}
@media (max-width:640px){
  body{font-size:16px}
  .page{padding:26px 16px 96px}
  h2{margin-top:52px}
  .toc{grid-template-columns:minmax(0,1fr);padding:16px 16px 10px}
  .lede{font-size:1.04rem;padding:14px 16px}
}
@media (prefers-reduced-motion:reduce){html{scroll-behavior:auto}}
@media print{
  :root:root:root{--bg:#fff;--surface:#fff;--ink:#000;--muted:#444;--rule:#bbb;--accent:#000;--link:#000;--shade:transparent;
    --fact:#000;--fact-bg:transparent;--infer:#000;--infer-bg:transparent;--opinion:#000;--opinion-bg:transparent;color-scheme:light}
  body{font-size:10.5pt;line-height:1.7}
  .page{max-width:none;padding:0}
  .totoc{display:none}
  .tablewrap{overflow:visible}
  table{min-width:0!important;font-size:8.5pt}
  tr,.lede,.notice{break-inside:avoid}
  h2,h3,.tcap{break-after:avoid}
}
"""


def strip_tags(s):
    return html.unescape(re.sub(r"<[^>]+>", "", s)).strip()


class Reader(HTMLParser):
    """Collects the text, the outside links and the table counts of a page, or of its <main> without additions."""
    VOID = {"meta", "link", "br", "hr", "img", "input"}

    def __init__(self, main_only):
        super().__init__(convert_charrefs=True)
        self.main_only, self.inside, self.skip, self.stack = main_only, not main_only, 0, []
        self.text, self.links, self.tables, self.cells = [], [], 0, 0

    def handle_starttag(self, tag, attrs):
        if tag in self.VOID:
            return
        a = dict(attrs)
        extra = "data-extra" in a or tag in ("style", "script")
        self.stack.append((tag, extra))
        if extra:
            self.skip += 1
        if tag == "main":
            self.inside = True
        if self.inside and not self.skip:
            if tag == "a" and re.match(r"https?://", a.get("href") or ""):
                self.links.append(a["href"])
            self.tables += tag == "table"
            self.cells += tag in ("td", "th")

    def handle_endtag(self, tag):
        if tag in self.VOID:
            return
        while self.stack:
            t, extra = self.stack.pop()
            if extra:
                self.skip -= 1
            if t == "main" and self.main_only:
                self.inside = False
            if t == tag:
                break

    def handle_data(self, data):
        if self.inside and not self.skip:
            self.text.append(data)

    def result(self):
        return re.sub(r"\s+", "", "".join(self.text)), self.links, self.tables, self.cells


def read(page, main_only):
    r = Reader(main_only)
    r.feed(page)
    r.close()
    return r.result()


def build(md_text):
    plain = MarkdownIt("commonmark").enable("table").render(md_text)
    body = plain

    # the three labels
    body = re.sub(r"【(事实|推断|观点)】", lambda m: f'<span class="tag tag-{LABELS[m.group(1)]}">【{m.group(1)}】</span>', body)

    # links: outside links stay; links to other files of the repository become text
    others = []

    def link(m):
        href = html.unescape(m.group(1))
        if re.match(r"https?://", href):
            return f'<a href="{m.group(1)}" rel="noopener noreferrer">{m.group(2)}</a>'
        name = urllib.parse.unquote(href)
        if name not in others:
            others.append(name)
        return m.group(2)

    body = re.sub(r'<a href="([^"]*)">(.*?)</a>', link, body, flags=re.S)

    # tables scroll inside their own box; the class says how many columns
    def table(m):
        head, rows = m.group(1).split("</thead>")
        heads = re.findall(r"<th( [^>]*)?>(.*?)</th>", head, flags=re.S)
        names = [html.escape(strip_tags(inner), quote=True) for _, inner in heads]
        numbers = all("text-align:right" in attrs for attrs, _ in heads[1:])

        def row(r):
            k = [0]

            def cell(c):
                i, k[0] = k[0], k[0] + 1
                empty = ' class="nil"' if not c.group(2).strip() else ""
                return f'<td{c.group(1) or ""}{empty} data-label="{names[i]}"><span class="v">{c.group(2)}</span></td>'

            return re.sub(r"<td( [^>]*)?>(.*?)</td>", cell, r.group(0), flags=re.S)

        rows = re.sub(r"<tr>.*?</tr>", row, rows, flags=re.S)
        kind = "grid" if numbers else "stack"
        return f'<div class="tablewrap"><table class="c{len(heads)} {kind}">{head}</thead>{rows}</table></div>'

    body = re.sub(r"<table>(.*?)</table>", table, body, flags=re.S)

    # table titles and source notes
    titles = []

    def title(m):
        titles.append((m.group(1), strip_tags(m.group(2))))
        return f'<p class="tcap" id="t{m.group(1)}"><strong><span class="tnum">表 {m.group(1)}.</span>{m.group(2)}</strong></p>'

    body = re.sub(r"<p><strong>表 (\d+)\.(.*?)</strong></p>", title, body, flags=re.S)
    body = body.replace("<p>来源：", '<p class="src">来源：')

    # the top of the page, then one <section> for each second-level heading
    parts = re.split(r"(?=<h2>)", body)
    top, sections = parts[0], parts[1:]
    assert len(sections) == len(SECTION_IDS), len(sections)
    assert top.count("<p>") == 2, top.count("<p>")
    top = top.replace("<p>", '<p class="notice">', 1).replace("<p>", '<p class="howto">', 1)
    page_title = strip_tags(re.search(r"<h1>(.*?)</h1>", top, re.S).group(1))

    contents, out = [], []
    for sid, sec in zip(SECTION_IDS, sections):
        contents.append((sid, strip_tags(re.match(r"<h2>(.*?)</h2>", sec, re.S).group(1))))
        count = [0]

        def h3(m, sid=sid, count=count):
            count[0] += 1
            return f'<h3 id="{sid}-{count[0]}">'

        sec = re.sub(r"<h3>", h3, sec)
        sec = sec.replace("<p><strong>一句话。</strong>", '<p class="lede"><strong>一句话。</strong>')
        sec = sec.replace("<p><strong>把话说在前面。</strong>", '<p class="caveat"><strong>把话说在前面。</strong>')
        out.append(f'<section id="{sid}">\n{sec}</section>\n')

    e = html.escape
    toc = ('<nav class="toc" id="toc" aria-label="目录" data-extra>\n<div><p>目录</p>\n<ol>\n'
           + "".join(f'<li><a href="#{sid}">{e(t)}</a></li>\n' for sid, t in contents)
           + '</ol></div>\n<div><p>表格</p>\n<ol>\n'
           + "".join(f'<li><a href="#t{n}">表 {n}　{e(t)}</a></li>\n' for n, t in titles)
           + "</ol></div>\n</nav>\n")
    foot = ('<footer class="foot" data-extra>\n<p>文中提到的前四份报告是另外的文件，不在本页内：'
            + "、".join(f"<code>{e(n)}</code>" for n in others)
            + "。文中写作 <code>buy_list.md</code> 这一类名字的，是报告背后的数据文件，也不在本页内。</p>\n</footer>\n")

    page = ('<!DOCTYPE html>\n<html lang="zh-Hans">\n<head>\n<meta charset="utf-8">\n'
            '<meta name="viewport" content="width=device-width, initial-scale=1">\n'
            f"<title>{e(page_title)}</title>\n"
            f'<meta name="claude:search" content="{e(SEARCH)}">\n'
            f"<style>{CSS}</style>\n</head>\n<body>\n<div class=\"page\">\n<main>\n"
            f'<header class="masthead">\n{top}</header>\n{toc}' + "".join(out)
            + f"</main>\n{foot}</div>\n"
            '<a class="totoc" href="#toc" data-extra>目录</a>\n</body>\n</html>\n')
    return plain, page, titles, others


def main():
    plain, page, titles, others = build(open(SRC, encoding="utf-8").read())
    want, got = read(plain, False), read(page, True)
    problems = []
    if want[0] != got[0]:
        i = next((k for k, (a, b) in enumerate(zip(want[0], got[0])) if a != b), min(len(want[0]), len(got[0])))
        problems.append(f"text differs at character {i}: report …{want[0][max(0, i - 30):i + 30]}… page …{got[0][max(0, i - 30):i + 30]}…")
    if want[1] != got[1]:
        problems.append(f"outside links differ: {len(want[1])} in the report, {len(got[1])} in the page")
    if want[2:] != got[2:]:
        problems.append(f"tables and cells differ: {want[2:]} in the report, {got[2:]} in the page")
    if [n for n, _ in titles] != [str(k) for k in range(1, len(titles) + 1)] or len(titles) != want[2]:
        problems.append(f"table titles found: {[n for n, _ in titles]} for {want[2]} tables")
    if problems:
        sys.exit("NOT WRITTEN\n" + "\n".join(problems))
    with open(OUT, "w", encoding="utf-8") as f:
        f.write(page)
    print(f"wrote {OUT}")
    print(f"characters of text compared: {len(want[0]):,} (identical); outside links: {len(want[1])} (same, in the same order); "
          f"tables: {want[2]}; table cells: {want[3]}; links to other files turned into text: {len(others)}; size: {len(page.encode('utf-8')):,} bytes")


if __name__ == "__main__":
    main()
