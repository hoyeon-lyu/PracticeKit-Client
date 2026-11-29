#!/bin/bash
cd "$(dirname "$0")"
export STOP=$(( $(date +%s) + 100 ))
for k in 0 1 2 3; do timeout 160 ./grab.sh "$PWD/frames_list.tsv" $k 4 & done
wait
echo "frames=$(find $HOME/frames -name '*.jpg' | wc -l) failed=$(cat $HOME/frames/failed.txt 2>/dev/null | wc -l)"
