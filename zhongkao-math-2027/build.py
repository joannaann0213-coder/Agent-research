#!/usr/bin/env python3
"""Build the guide: chapters/*.md + figs/*.svg  ->  HTML  ->  PDF (headless Chromium).

    python3 build.py [--out PATH] [--only GLOB] [--nofigs]

Needs: pandoc, node + playwright (Chromium), PyMuPDF, the fonts Noto Serif/Sans
CJK SC and AR PL UKai, and the npm packages in package.json: run `npm install`
in this folder first (or point KATEX_DIR at another node_modules/katex).
"""
import argparse
import glob
import html
import os
import re
import subprocess
import sys

import pymupdf

HERE = os.path.dirname(os.path.abspath(__file__))
BUILD = os.path.join(HERE, "build")
KATEX_DIR = os.environ.get("KATEX_DIR", os.path.join(HERE, "node_modules", "katex"))
NODE_MODULES = os.path.dirname(KATEX_DIR)
FONTSRC = os.path.join(NODE_MODULES, "@fontsource")
FONT_SANS = os.environ.get("FONT_SANS", "/usr/local/share/fonts/notosc/NotoSansSC-Regular.otf")
TITLE = "2027 北京中考数学 · 题型全解与备考指南"
SHORT = "2027 北京中考数学 · 题型全解与备考指南"


def run(cmd, **kw):
    r = subprocess.run(cmd, capture_output=True, text=True, **kw)
    if r.stdout.strip():
        print(r.stdout.strip())
    if r.returncode != 0:
        print(r.stderr.strip(), file=sys.stderr)
        raise SystemExit("command failed: " + " ".join(cmd[:3]))
    if r.stderr.strip():
        print(r.stderr.strip(), file=sys.stderr)
    return r


def pandoc(md_files):
    out = os.path.join(BUILD, "body.raw.html")
    run(["pandoc", "-f", "markdown+east_asian_line_breaks-smart-auto_identifiers", "-t", "html5", "--katex",
         "--section-divs", "--wrap=none", "-o", out] + md_files)
    out2 = os.path.join(BUILD, "body.math.html")
    run(["node", os.path.join(HERE, "tools", "mathrender.js"), KATEX_DIR, out, out2])
    return open(out2, encoding="utf-8").read()


IMG = re.compile(r'<img\s+src="(figs/[^"]+\.svg)"([^>]*?)/?>')


def inline_svgs(body):
    def rep(m):
        path = os.path.join(HERE, m.group(1))
        attrs = m.group(2)
        if not os.path.exists(path):
            raise SystemExit("missing figure: " + m.group(1))
        svg = open(path, encoding="utf-8").read()
        cls = re.search(r'class="([^"]*)"', attrs)
        cls = cls.group(1) if cls else ""
        style = re.search(r'style="([^"]*)"', attrs)
        style = style.group(1) if style else ""
        w = re.search(r'data-w="([\d.]+)"', svg)
        # natural size: 1 svg px = 0.75pt; "data-scale" in markdown (e.g. {s=0.9}) can shrink it
        sc = re.search(r'data-s="([\d.]+)"', attrs)
        scale = float(sc.group(1)) if sc else 1.0
        if w and "width" not in style:
            style = ("width:%.1fpt;" % (float(w.group(1)) * 0.75 * scale)) + style
        cap = re.search(r'alt="([^"]*)"', attrs)
        cap = cap.group(1) if cap else ""
        svg = svg.replace("<svg ", '<svg class="figsvg" style="%s" ' % style, 1)
        svg = re.sub(r'\swidth="[\d.]+"\sheight="[\d.]+"', "", svg, count=1)
        capx = '<span class="figcap">%s</span>' % cap if cap else ""
        float_cls = "fr" if "fr" in cls.split() else ("fl" if "fl" in cls.split() else "")
        if float_cls:
            return '<span class="%s" style="display:block">%s%s</span>' % (float_cls, svg, capx)
        if "inl" in cls.split():
            return '<span style="display:inline-block;text-align:center;vertical-align:top;margin:0 3mm">%s%s</span>' % (svg, capx)
        return '<span class="fig" style="display:block">%s%s</span>' % (svg, capx)

    return IMG.sub(rep, body)


HEAD = re.compile(r'<h([12])([^>]*)>(.*?)</h\1>', re.S)


def glue_blanks(body):
    """Keep closing punctuation on the same line as a preceding answer blank."""
    return re.sub(r'(<span class="blank[^"]*">[^<]*</span>)([；。，：、！？）”]+)',
                  r'<span class="nobr">\1\2</span>', body)


def strip_tags(s):
    return html.unescape(re.sub(r"<[^>]+>", "", s)).strip()


def number_headings(body):
    """Give every h1/h2 an id (if missing) and collect the outline."""
    toc = []
    cnt = [0]

    def rep(m):
        lvl, attrs, inner = int(m.group(1)), m.group(2), m.group(3)
        idm = re.search(r'id="([^"]+)"', attrs)
        if idm:
            hid = idm.group(1)
        else:
            cnt[0] += 1
            hid = "h%d" % cnt[0]
            attrs += ' id="%s"' % hid
        if "notoc" not in attrs:
            toc.append((lvl, hid, strip_tags(re.sub(r'<span class="chno">.*?</span>', lambda x: strip_tags(x.group(0)) + "　", inner))))
        return "<h%d%s>%s</h%d>" % (lvl, attrs, inner, lvl)

    # pandoc --section-divs moves the id to the <section>; move it back onto the heading
    body = re.sub(r'<section id="([^"]+)" class="([^"]*level[12][^"]*)">\s*<h([12])', r'<section class="\2"><h\3 id="\1"', body)
    body = HEAD.sub(rep, body)
    return body, toc


def toc_html(toc, pages):
    rows = []
    for lvl, hid, text in toc:
        pg = pages.get(hid, "000")
        rows.append('<li class="l%d"><a href="#%s">%s</a><span class="dots"></span><span class="pg">%s</span></li>' % (lvl, hid, html.escape(text), pg))
    return '<div class="toc"><h1 class="notoc" id="toc">目　录</h1><ol>%s</ol></div>' % "".join(rows)


def full_html(cover, toc, body):
    css = open(os.path.join(HERE, "style.css"), encoding="utf-8").read()
    links = ["file://" + os.path.join(KATEX_DIR, "dist", "katex.min.css")]
    for fam, weights in (("noto-serif-sc", (400, 700)), ("noto-sans-sc", (400, 700))):
        for w in weights:
            links.append("file://" + os.path.join(FONTSRC, fam, "%d.css" % w))
    link_tags = "".join('<link rel="stylesheet" href="%s">' % u for u in links)
    return """<!DOCTYPE html>
<html lang="zh-CN"><head><meta charset="utf-8"><title>%s</title>
%s<style>%s</style></head>
<body>%s%s%s</body></html>""" % (html.escape(TITLE), link_tags, css, cover, toc, body)


def heading_pages(pdf_path, toc):
    """Map heading id -> 1-based page number using the PDF's named destinations."""
    doc = pymupdf.open(pdf_path)
    names = doc.resolve_names()
    pages = {}
    for _, hid, _ in toc:
        d = names.get(hid)
        if d is not None:
            pages[hid] = d["page"] + 1
    doc.close()
    return pages


MM = 72 / 25.4
MARGIN_TOP, MARGIN_BOTTOM = 22 * MM, 19 * MM  # must match @page in style.css


def scrub_margins(doc):
    """Remove stray text from the page margins (before the running heads are laid over).

    KaTeX lifts fraction numerators and similar pieces with `position: relative`. When such a
    line is the first line of a page, Chromium also paints those pieces at the very bottom of
    the page before, where a sliver of each glyph shows just below the text area. That copy
    lies (almost) wholly in the margin and the real glyph is on the next page, so it is deleted.
    Only text whose centre lies outside the text area counts; MuPDF then removes the glyphs
    that overlap the margin band."""
    for i, page in enumerate(doc):
        if i == 0:
            continue
        w, h = page.rect.width, page.rect.height
        top, bottom = MARGIN_TOP, h - MARGIN_BOTTOM

        def strays():
            out = []
            for t in page.get_texttrace():
                y = (t["bbox"][1] + t["bbox"][3]) / 2
                if y < top or y > bottom:
                    out.append("".join(chr(c[0]) for c in t["chars"]))
            return out

        hits = strays()
        if hits:
            for b in (pymupdf.Rect(0, 0, w, top - 3), pymupdf.Rect(0, bottom + 3, w, h)):
                page.add_redact_annot(b, fill=False, cross_out=False)
            page.apply_redactions(images=pymupdf.PDF_REDACT_IMAGE_NONE, graphics=pymupdf.PDF_REDACT_LINE_ART_NONE)
            left = strays()
            print("scrubbed margin text on page %d: %r%s" % (i + 1, hits, ("  STILL THERE: %r" % left) if left else ""))


def stamp(pdf_in, pdf_out, toc, pages, printer):
    """Add running header / footer to every page except the cover.

    The running heads are typeset by Chromium as a separate overlay PDF (so they use the
    same embedded fonts as the body) and then laid over the body pages."""
    doc = pymupdf.open(pdf_in)
    chapters = sorted((pages[h], t) for lvl, h, t in toc if lvl == 1 and h in pages)
    n = len(doc)
    divs = []
    for i in range(n):
        no = i + 1
        chap = ""
        for pg, t in chapters:
            if pg <= no:
                chap = t
        if i == 0:
            divs.append('<div class="pg"></div>')
        else:
            divs.append('<div class="pg"><div class="hl">%s</div><div class="hr">%s</div><div class="ln"></div>'
                        '<div class="no">%d</div></div>' % (html.escape(SHORT), html.escape(chap), no))
    links = "".join('<link rel="stylesheet" href="file://%s">' % os.path.join(FONTSRC, "noto-sans-sc", "400.css"))
    ov_html = """<!DOCTYPE html><html lang="zh-CN"><head><meta charset="utf-8">%s<style>
@page { size: A4; margin: 0; }
body { margin: 0; font-family: "Noto Sans SC", sans-serif; color: #5b6573; }
.pg { width: 210mm; height: 297mm; position: relative; break-after: page; overflow: hidden; }
.hl, .hr { position: absolute; top: 11.2mm; font-size: 8.2pt; letter-spacing: 0.04em; }
.hl { left: 17mm; } .hr { right: 17mm; }
.ln { position: absolute; left: 17mm; right: 17mm; top: 16.3mm; border-top: 0.5pt solid #cfd5de; }
.no { position: absolute; left: 0; right: 0; bottom: 8.6mm; text-align: center; font-size: 9pt; color: #333a44; }
</style></head><body>%s</body></html>""" % (links, "".join(divs))
    ov_path = os.path.join(BUILD, "overlay.html")
    ov_pdf = os.path.join(BUILD, "overlay.pdf")
    open(ov_path, "w", encoding="utf-8").write(ov_html)
    run(printer + [ov_path, ov_pdf])
    ov = pymupdf.open(ov_pdf)
    assert len(ov) == n, (len(ov), n)
    scrub_margins(doc)
    for i, page in enumerate(doc):
        if i == 0:
            continue
        page.wrap_contents()
        page.show_pdf_page(page.rect, ov, i)
    outline, last = [], 0
    for lvl, hid, text in toc:
        if hid in pages:
            lvl = min(lvl, last + 1)
            outline.append([lvl, text.replace("\u3000", " "), pages[hid]])
            last = lvl
    doc.set_toc(outline)
    doc.set_metadata({"title": TITLE, "author": "Claude（Anthropic）整理编写", "subject": "北京中考数学备考",
                      "keywords": "北京中考, 数学, 2027, 题型, 备考"})
    doc.save(pdf_out, garbage=4, deflate=True)
    doc.close()
    return n


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=os.path.join(HERE, "..", "reports", "2027北京中考数学题型与备考指南.pdf"))
    ap.add_argument("--only", default=None, help="glob of chapter files (for quick test builds)")
    ap.add_argument("--nofigs", action="store_true")
    args = ap.parse_args()
    os.makedirs(BUILD, exist_ok=True)

    if not args.nofigs and os.path.exists(os.path.join(HERE, "figures.py")):
        run([sys.executable, os.path.join(HERE, "figures.py")], cwd=HERE)

    files = sorted(glob.glob(os.path.join(HERE, "chapters", args.only or "*.md")))
    if not files:
        raise SystemExit("no chapter files")
    body = pandoc(files)
    body = inline_svgs(body)
    body = glue_blanks(body)
    body, toc = number_headings(body)
    cover_path = os.path.join(HERE, "cover.html")
    cover = open(cover_path, encoding="utf-8").read() if os.path.exists(cover_path) else ""

    html_path = os.path.join(BUILD, "guide.html")
    pass1 = os.path.join(BUILD, "pass1.pdf")
    pass2 = os.path.join(BUILD, "pass2.pdf")
    printer = ["node", os.path.join(HERE, "tools", "print.js")]

    open(html_path, "w", encoding="utf-8").write(full_html(cover, toc_html(toc, {}), body))
    run(printer + [html_path, pass1])
    pages = heading_pages(pass1, toc)
    missing = [h for _, h, _ in toc if h not in pages]
    if missing:
        print("WARNING: no page found for headings:", missing)
    open(html_path, "w", encoding="utf-8").write(full_html(cover, toc_html(toc, pages), body))
    run(printer + [html_path, pass2])
    pages2 = heading_pages(pass2, toc)
    if pages2 != pages:
        print("WARNING: page numbers moved between passes; rerun")
    out = os.path.abspath(args.out)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    n = stamp(pass2, out, toc, pages2, printer)
    print("OK  %s  (%d pages, %.1f MB)" % (out, n, os.path.getsize(out) / 1e6))


if __name__ == "__main__":
    main()
