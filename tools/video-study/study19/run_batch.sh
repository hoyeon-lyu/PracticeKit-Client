#!/bin/bash
# usage: STOP=<epoch s> run_batch.sh <worker k> <workers n>   (list: pick200.tsv = id title duration channel)
# For each video: a 60 s window at 360p into a temp dir, measured by analyze.py (yaw + pitch), one frame from the
# middle of the window kept in frames/ (to look at the arenas), then the clip is deleted. Resumable.
export PATH="$HOME/.local/bin:$PATH"
cd "$(dirname "$0")"
K="$1"; N="$2"; T="$HOME/.pvp19_tmp/w$K"; mkdir -p "$T"
R="results_$K.jsonl"; F="failed_$K.tsv"; touch "$R" "$F"
i=0
while IFS=$'\t' read -r id title dur chan; do
  i=$((i+1)); [ $(( i % N )) -ne "$K" ] && continue
  [ -n "$STOP" ] && [ "$(date +%s)" -ge "$STOP" ] && break
  grep -qh "\"$id\"" results_*.jsonl failed_*.tsv 2>/dev/null && continue
  s=$(( dur > 240 ? dur / 3 : 20 )); e=$(( s + 60 ))
  rm -f "$T"/*
  left=$(( STOP + 55 - $(date +%s) )); [ "$left" -lt 20 ] && break
  if timeout "$left" yt-dlp -q --no-warnings -f "bv*[height<=360][vcodec^=avc1]/bv*[height<=360]/worst" --download-sections "*$s-$e" \
      -o "$T/$id.%(ext)s" "https://www.youtube.com/watch?v=$id" >/dev/null 2>"$T/err.txt"; then
    f=$(ls -S "$T"/"$id".* 2>/dev/null | head -1)
    ffmpeg -v error -y -ss 30 -i "$f" -frames:v 1 -q:v 4 "frames/$id.jpg" 2>/dev/null
    out=$(python3 analyze.py "$f")
    echo "$out" | VID="$id" python3 -c "import json,os,sys; d=json.loads(sys.stdin.read()); d['video']=os.environ['VID']; print(json.dumps(d))" >> "$R"
  elif [ "$(date +%s)" -lt $(( STOP + 50 )) ]; then
    printf '%s\t"%s"\t%s\n' "$id" "$id" "$(tail -1 "$T/err.txt" | tr '\t' ' ' | cut -c1-160)" >> "$F"
  fi
  rm -f "$T"/*
done < pick200.tsv
