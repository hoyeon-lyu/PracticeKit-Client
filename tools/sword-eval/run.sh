#!/bin/bash
# usage: [READY=1] [P=tag prefix] run.sh <world>   6 blocks x 4 tables x 4 arenas x 12 rounds; the order of the tables turns by one every block
W=$1; I=/home/claude/mctest/inst2; L=$I/logs/latest.log; N=12
if [ -z "$READY" ]; then
sed "s/--join-world PvPTest/--join-world $W/" /tmp/run.sh > /tmp/run_se.sh; bash /tmp/run_se.sh; echo "$(date +%T) launched $W"; sleep 40
for i in $(seq 60); do grep -aq "logged in with entity" $L && break; sleep 5; done; sleep 20
/tmp/cmd.sh "/gamemode creative" "/kill @e[type=minecraft:mannequin]" "/practicebot instrument freeze on" "/practicebot eval direct on" "/tick rate 60" >/dev/null
for c in "0 400" "90 400" "0 490" "90 490"; do bash $(dirname $0)/arena.sh $c; done
fi
/tmp/cmd.sh "/practicebot instrument freeze on" "/practicebot eval direct on" "/tick rate 60" >/dev/null
unpause(){ n=$(grep -ac "Saving and pausing game" $L); if [ "$n" -gt "${paused:-0}" ]; then paused=$n; echo "$(date +%T) paused: closing the menu"; DISPLAY=:99 xdotool key --window $(DISPLAY=:99 xdotool search --name Minecraft | head -1) Escape; sleep 2; fi; }
for b in 1 2 3 4 5 6; do
 C=(avg mech open q$(( (b - 1) % 3 + 1 )))
 for k in 0 1 2 3; do
  c=${C[$(( (k + b - 1) % 4 ))]}; T=${P:-se}${c}b${b}
  unpause; /tmp/cmd.sh "/gamemode creative" "/practicebot eval model snapshot eval-table-$c.txt" >/dev/null; sleep 2
  echo "$(date +%T) block $b $c $(grep -a "CHAT" $L | tail -1 | cut -c40-150)"
  /tmp/cmd.sh "/tp @s 0 100 400" "/practicebot eval run sword $N learned 120 ${T}A" "/tp @s 90 100 400" "/practicebot eval run sword $N learned 120 ${T}B" \
   "/tp @s 0 100 490" "/practicebot eval run sword $N learned 120 ${T}C" "/tp @s 90 100 490" "/practicebot eval run sword $N learned 120 ${T}D" "/gamemode spectator" "/tp @s 45 118 445 90 60" >/dev/null
  for a in A B C D; do
    while ! grep -aq "CHAT\] 평가 #[0-9]* 완료.*-$T$a.jsonl" $L; do unpause
      pgrep -f "bin/java.*mctest/inst2" >/dev/null || { echo "$(date +%T) GAME DIED"; exit 1; }
      grep -aq "평가 #[0-9]* 오류\|봇을 만들지 못함" $L && { echo "$(date +%T) ERROR"; exit 1; }
      sleep 5; done; done
  # a fight without a floor ends in 82 ticks with both dead (that spoiled the first try): stop at once
  grep -h '"winner"' $I/saves/$W/practicekit/instrument/eval-*-${T}?.jsonl | grep -vq '"winner":"draw"' || { echo "$(date +%T) ONLY DRAWS in $T, stopped"; exit 1; }
 done
done
echo "$(date +%T) ALL DONE"; /tmp/cmd.sh "/tick rate 20" >/dev/null; sleep 3
PID=$(pgrep -f "bin/java.*mctest/inst2" | head -1); kill -TERM $PID; for i in $(seq 60); do kill -0 $PID 2>/dev/null || break; sleep 2; done
