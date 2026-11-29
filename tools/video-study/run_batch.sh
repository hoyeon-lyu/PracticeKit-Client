#!/bin/bash
# usage: STOP=<epoch s> run_batch.sh <dir-with-pick500.tsv> <worker k> <workers n>
# Starts no new video after STOP (each shell call on the Mac is capped, so the batch runs in chunks).
# Worker k takes lines where (line_no % n == k). For each video: a 60 s fight window at 360p into a temp
# dir, measured by analyze.py, then deleted at once. Resumable: ids already in results_*.jsonl / failed_*.tsv are skipped.
export PATH="$HOME/.local/bin:$PATH"
D="$1"; K="$2"; N="$3"; T="$HOME/.pvp_tmp/w$K"; mkdir -p "$T"
cd "$D" || exit 1
R="results_$K.jsonl"; F="failed_$K.tsv"; touch "$R" "$F"
i=0
while IFS=$'\t' read -r id title dur chan; do
  i=$((i+1)); [ $(( i % N )) -ne "$K" ] && continue
  [ -n "$STOP" ] && [ "$(date +%s)" -ge "$STOP" ] && break
  grep -qh "\"$id\"" results_*.jsonl failed_*.tsv 2>/dev/null && continue
  s=$(( dur > 240 ? dur / 3 : 20 )); e=$(( s + 60 ))
  rm -f "$T"/*
  left=240; [ -n "$STOP" ] && left=$(( STOP + 55 - $(date +%s) ))
  [ "$left" -lt 20 ] && break
  if timeout "$left" yt-dlp -q --no-warnings -f "bv*[height<=360][vcodec^=avc1]/bv*[height<=360]/worst" --download-sections "*$s-$e" \
      -o "$T/$id.%(ext)s" "https://www.youtube.com/watch?v=$id" >/dev/null 2>"$T/err.txt"; then
    f=$(ls -S "$T"/"$id".* 2>/dev/null | head -1)
    out=$(python3 analyze.py "$f")
    case "$out" in *'"too short"'*) sleep 2; out=$(python3 analyze.py "$f");; esac
    echo "$out" | VID="$id" python3 -c "import json,os,sys; d=json.loads(sys.stdin.read()); d['video']=os.environ['VID']; print(json.dumps(d))" >> "$R"
  elif [ -z "$STOP" ] || [ "$(date +%s)" -lt $(( STOP + 50 )) ]; then
    printf '%s\t"%s"\t%s\n' "$id" "$id" "$(tail -1 "$T/err.txt" | tr '\t' ' ' | cut -c1-160)" >> "$F"
  fi
  rm -f "$T"/*
  sleep 2
done < "${LIST:-pick500.tsv}"
echo "worker $K finished" >> progress.log
