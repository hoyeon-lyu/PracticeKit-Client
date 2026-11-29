#!/bin/bash
# one chunk: W workers (default 5), no new video after 95 s, downloads cut at 150 s, all done by ~160 s
cd "$(dirname "$0")"
export STOP=$(( $(date +%s) + 95 ))
for k in $(seq 0 $(( ${W:-5} - 1 ))); do timeout 160 ./run_batch.sh "$PWD" $k ${W:-5} & done
wait
rm -rf "$HOME/.pvp_tmp"/w*/*
echo "ok=$(cat results_*.jsonl 2>/dev/null | wc -l) failed=$(cat failed_*.tsv 2>/dev/null | wc -l)"
