#!/bin/bash
# usage: collect.sh <out.tsv> <count per query> <query...>   newest uploads first (YouTube "upload date" sort, videos only)
export PATH="$HOME/.local/bin:$PATH"
out="$1"; n="$2"; shift 2
for q in "$@"; do
  enc=$(python3 -c "import urllib.parse,sys; print(urllib.parse.quote_plus(sys.argv[1]))" "$q")
  timeout 150 yt-dlp --flat-playlist --playlist-end "$n" --no-warnings --print "%(id)s	%(title)s	%(duration)s	%(channel)s	$q" \
    "https://www.youtube.com/results?search_query=$enc&sp=CAISAhAB" 2>/dev/null >> "$out"
  echo "done $q" >> collect.log
done
