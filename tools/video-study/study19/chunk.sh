#!/bin/bash
# one chunk: W workers, no new video after 100 s, everything done by ~165 s
cd "$(dirname "$0")"
export STOP=$(( $(date +%s) + 100 ))
for k in $(seq 0 $(( ${W:-6} - 1 ))); do timeout 165 ./run_batch.sh $k ${W:-6} & done
wait
rm -rf "$HOME/.pvp19_tmp"/w*/*
echo "ok=$(cat results_*.jsonl 2>/dev/null | wc -l) failed=$(cat failed_*.tsv 2>/dev/null | wc -l)"
