#!/bin/bash
# usage: [READY=1] [N=12] [SEC=120] run.sh <prefix> <blocks> "<name>|<kit>|<table>|<A: dive>|<B: dive>|<A: ways, off or retreat floor mode>[|<B: ways>]" ...   4 x N rounds a setting and block against the coded bot
P=$1; B=$2; shift 2; C=("$@"); K=${#C[@]}; W=SwordEval; I=/home/claude/mctest/inst2; L=$I/logs/latest.log; N=${N:-12}; SEC=${SEC:-120}; O=$(dirname $(readlink -f $0))
A=$(dirname $(readlink -f $0))/arena.sh
if [ -z "$READY" ]; then
sed "s/--join-world PvPTest/--join-world $W/" /tmp/run.sh > /tmp/run_de.sh; bash /tmp/run_de.sh; echo "$(date +%T) launched"; sleep 40
for i in $(seq 60); do grep -aq "logged in with entity" $L && break; sleep 5; done; sleep 20
/tmp/cmd.sh "/gamemode creative" "/kill @e[type=minecraft:mannequin]" "/practicebot instrument freeze on" "/practicebot eval direct on" "/tick rate ${RATE:-60}" >/dev/null
for c in "0 400" "90 400" "0 490" "90 490"; do bash $A $c; done
fi
/tmp/cmd.sh "/practicebot instrument freeze on" "/practicebot eval direct on" "/tick rate ${RATE:-60}" >/dev/null
for try in 1 2 3; do [ -f $I/saves/$W/practicekit/instrument/tactics-${P}sp.txt ] || { /tmp/cmd.sh "/practicebot eval spacing on ${P}sp" >/dev/null; sleep 2; }; done; [ -f $I/saves/$W/practicekit/instrument/tactics-${P}sp.txt ] || { echo "no spacing file"; exit 1; }
paused=$(grep -ac "Saving and pausing game" $L)
unpause(){ n=$(grep -ac "Saving and pausing game" $L); if [ "$n" -gt "${paused:-0}" ]; then paused=$n; echo "$(date +%T) paused: closing the menu"; DISPLAY=:99 xdotool key --window $(DISPLAY=:99 xdotool search --name Minecraft | head -1) Escape; sleep 2; fi; }
for b in $(seq $B); do for k in $(seq 0 $((K-1))); do
  IFS="|" read -r N0 KIT TB DA DB WA WB <<< "${C[$(( (k + b - 1) % K ))]}"; T=${P}${N0}b$b; TB=${TB/@/$(( (b - 1) % 3 + 1 ))}
  unpause; /tmp/cmd.sh "/gamemode creative" "/practicebot eval model snapshot eval-table-$TB.txt" "/practicebot eval dive $DA" "/practicebot eval diveb $DB" "/practicebot eval ways $WA" "/practicebot eval waysb ${WB:-off}" >/dev/null; sleep 2
  echo "$(date +%T) $T $(grep -a "CHAT" $L | tail -1 | cut -c40-150)"
  # each arena's run is checked to have started: once the pause menu came up while the commands were typed and they were lost
  for try in 1 2 3; do n=0; for z in "A 0 100 400" "B 90 100 400" "C 0 100 490" "D 90 100 490"; do set -- $z; ls $I/saves/$W/practicekit/instrument/eval-*-$T$1.jsonl >/dev/null 2>&1 && continue
    unpause; /tmp/cmd.sh "/gamemode creative" "/tp @s $2 $3 $4" "/practicebot eval run $KIT $N learned $SEC $T$1" >/dev/null; sleep 1; n=1; done; [ $n = 0 ] && break; done
  /tmp/cmd.sh "/gamemode spectator" "/tp @s 45 118 445 90 60" >/dev/null
  for a in A B C D; do
    while ! grep -aq "CHAT\] 평가 #[0-9]* 완료.*-$T$a.jsonl" $L; do unpause
      pgrep -f "bin/java.*mctest/inst2" >/dev/null || { echo "$(date +%T) GAME DIED"; exit 1; }
      grep -aq "평가 #[0-9]* 오류\|봇을 만들지 못함" $L && { echo "$(date +%T) ERROR"; exit 1; }
      sleep 4; done; done
  grep -h '"winner"' $I/saves/$W/practicekit/instrument/eval-*-${T}?.jsonl | grep -vq '"winner":"draw"' || { echo "$(date +%T) ONLY DRAWS in $T, stopped"; exit 1; }
done; done; /tmp/cmd.sh "/practicebot eval spacing off" >/dev/null; echo "$(date +%T) ALL DONE"
