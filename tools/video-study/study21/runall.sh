#!/bin/bash
f=$1; d=$(basename $(dirname $f)); o=/home/claude/dvid/res/$d/$(basename $f .mp4).json
mkdir -p $(dirname $o); [ -s $o ] && exit 0
timeout 900 python3 /home/claude/dvid/analyze21.py $f > $o 2> $o.err || echo "{\"video\":\"$f\",\"error\":\"crash\"}" > $o
