#!/bin/bash
# sealed arena: solid barrier box x/z +-30, y 90..150, hollow x/z +-20 y 100..140, smooth stone floor y 99 (x/z +-20)
cx=$1; cz=$2
X0=$((cx-30)); X1=$((cx+30)); Z0=$((cz-30)); Z1=$((cz+30))
i0=$((cx-20)); i1=$((cx+20)); j0=$((cz-20)); j1=$((cz+20))
/tmp/cmd.sh "/gamemode creative" "/tp @s $cx 120 $cz"; sleep 4
args=()
for y in 90 98 106 114 122 130 138 146; do y2=$((y+7)); [ $y2 -gt 150 ] && y2=150; args+=("/fill $X0 $y $Z0 $X1 $y2 $Z1 barrier"); done
args+=("/fill $i0 100 $j0 $i1 113 $j1 air" "/fill $i0 114 $j0 $i1 127 $j1 air" "/fill $i0 128 $j0 $i1 140 $j1 air" "/fill $i0 99 $j0 $i1 99 $j1 smooth_stone")
/tmp/cmd.sh "${args[@]}"
