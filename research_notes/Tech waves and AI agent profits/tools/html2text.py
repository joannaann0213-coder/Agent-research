#!/usr/bin/env python3
"""Strip HTML to readable text. Usage: html2text.py FILE [max_chars] [grep_regex]
With grep_regex, prints only lines matching it (case-insensitive) with 1 line of context."""
import re, sys, html
p = sys.argv[1]
maxc = int(sys.argv[2]) if len(sys.argv) > 2 else 20000
rx = sys.argv[3] if len(sys.argv) > 3 else None
t = open(p, errors="ignore").read()
t = re.sub(r"(?is)<(script|style|noscript|svg)[^>]*>.*?</\1>", " ", t)
t = re.sub(r"(?i)<br\s*/?>|</p>|</div>|</tr>|</li>|</h[1-6]>", "\n", t)
t = re.sub(r"(?i)</t[dh]>", " | ", t)
t = re.sub(r"<[^>]+>", " ", t)
t = html.unescape(t)
t = re.sub(r"[ \t\r\f\v]+", " ", t)
lines = [l.strip() for l in t.split("\n") if l.strip()]
if rx:
    r = re.compile(rx, re.I)
    keep = set()
    for i, l in enumerate(lines):
        if r.search(l):
            keep.update({i - 1, i, i + 1})
    lines = [lines[i] for i in sorted(k for k in keep if 0 <= k < len(lines))]
print("\n".join(lines)[:maxc])
