#!/bin/bash
# usage: timeout 170 ./run_frames.sh  (resumable; one npz per combat segment from segs.tsv)
cd "$(dirname "$0")"; mkdir -p fr
awk -F'\t' '{printf "%s %s %s %s_%07.2f\n",$1,$2,$3,$1,$2}' segs.tsv | while read id s d key; do [ -f fr/$key.npz ] || echo "$id $s $d $key"; done | \
  xargs -P3 -L1 sh -c 'python3 frames.py ../study20/vids/$0.mp4 fr/$3.part.npz $1 $2 >/dev/null 2>>fr/err.txt && mv fr/$3.part.npz fr/$3.npz'
