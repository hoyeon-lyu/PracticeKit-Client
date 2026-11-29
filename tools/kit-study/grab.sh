#!/bin/bash
# usage: STOP=<epoch> grab.sh <list.tsv> <worker k> <n>   (rows: G|L kit id duration title)
# Fetches single 720p frames (gameplay: 1 at 40%; layout videos: 4 at 15/35/55/75%) into $HOME/frames/<kit>/
export PATH="$HOME/.local/bin:$PATH"
L="$1"; K="$2"; N="$3"; T="$HOME/.fr_tmp/w$K"; mkdir -p "$T"
i=0
while IFS=$'\t' read -r typ kit id dur title; do
  i=$((i+1)); [ $(( i % N )) -ne "$K" ] && continue
  [ -n "$STOP" ] && [ "$(date +%s)" -ge "$STOP" ] && break
  O="$HOME/frames/$kit"; mkdir -p "$O"
  ls "$O"/*"_$id"_* >/dev/null 2>&1 && continue
  grep -q "^$id$" "$HOME/frames/failed.txt" 2>/dev/null && continue
  if [ "$typ" = L ]; then pts="15 35 55 75"; else pts="40"; fi
  ok=0
  for p in $pts; do
    t=$(( dur * p / 100 ))
    rm -f "$T"/*
    left=$(( ${STOP:-99999999999} + 50 - $(date +%s) )); [ "$left" -lt 15 ] && break
    if timeout "$left" yt-dlp -q --no-warnings -f "bv*[height<=720][height>=480][vcodec^=avc1]/bv*[height<=720][height>=480]/bv*" \
        --download-sections "*$t-$((t+1))" -o "$T/v.%(ext)s" "https://www.youtube.com/watch?v=$id" >/dev/null 2>&1; then
      f=$(ls -S "$T"/v.* 2>/dev/null | head -1)
      ffmpeg -v error -y -i "$f" -frames:v 1 -vf "scale=1280:720" "$O/${typ}_${id}_$p.jpg" && ok=1
    fi
  done
  [ $ok = 0 ] && echo "$id" >> "$HOME/frames/failed.txt"
  rm -f "$T"/*
done < "$L"
