#!/usr/bin/env bash
# Polite fetch helper for this research run.
# Usage: fetch.sh URL OUTFILE [min_seconds_between_calls]
# - Sends a generic client name (no personal contact details).
# - Sleeps before each call so we stay far below any site's rate limit.
# - Prints "HTTP_CODE BYTES OUTFILE"; non-200 means do not trust OUTFILE.
set -u
url="$1"; out="$2"; pause="${3:-0.6}"
sleep "$pause"
code=$(curl -sS -L -m 90 --retry 2 --retry-delay 5 -A 'agent-research-script/1.0' -o "$out" -w '%{http_code} %{size_download}' "$url" 2>"$out.err")
echo "$code $out"
[ -s "$out.err" ] && head -c 300 "$out.err" >&2
rm -f "$out.err"
