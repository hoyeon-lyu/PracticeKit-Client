#!/bin/bash
f=$1; d=$(basename $(dirname $f)); o=/home/claude/dvid/prep/$d/$(basename $f)
mkdir -p $(dirname $o); [ -s $o ] && exit 0
r=$(ffprobe -v error -select_streams v:0 -show_entries stream=r_frame_rate -of csv=p=0 $f)
fps=$(python3 -c "a,b='$r'.split('/');print(float(a)/float(b))")
vf="scale=640:360"; python3 -c "import sys;sys.exit(0 if $fps>61 else 1)" && vf="fps=60,scale=640:360"
ffmpeg -v error -y -i $f -an -vf "$vf" -c:v libx264 -preset veryfast -crf 18 $o
