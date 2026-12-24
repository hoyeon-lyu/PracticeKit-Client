#!/bin/bash
# usage: run_training.sh <world> <tag> <game minutes> <checkpoint minutes> <tick rate> [on|off] [kit] [train|tactics]
W=$1; TAG=$2; MIN=$3; CP=$4; RATE=$5; I=/home/claude/mctest/inst2; L=$I/logs/latest.log
pgrep -f "bin/java.*mctest/inst2" >/dev/null && { echo "client already running"; exit 1; }
pgrep -f "Xvfb :99" >/dev/null || { rm -f /tmp/.X99-lock; setsid nohup Xvfb :99 -screen 0 1280x720x24 +extension GLX +extension RENDER > /tmp/xvfb99.log 2>&1 < /dev/null & sleep 3; }
sed "s/--join-world PvPTest/--join-world $W/" /tmp/run.sh > /tmp/run_repro.sh; bash /tmp/run_repro.sh; echo "$(date +%T) launched $W"; sleep 40
for i in $(seq 60); do grep -aq "logged in with entity" $L && break; sleep 5; done; sleep 20
grep -aq "logged in with entity" $L || { echo "JOIN FAILED"; exit 1; }
/tmp/cmd.sh "/gamemode creative" "/kill @e[type=minecraft:mannequin]" "/tp @s 0 -28 0" >/dev/null; sleep 8
[ "${8:-train}" = tactics ] && /tmp/cmd.sh "/practicebot instrument freeze on" >/dev/null
/tmp/cmd.sh "/tick rate $RATE" "/practicebot eval direct ${6:-off}" "/practicebot eval ${8:-train} ${7:-mace} 4 $MIN $CP $TAG" "/gamemode spectator" "/tp @s 45 -10 45 90 60" >/dev/null; sleep 3
grep -a "CHAT" $L | tail -6 | cut -c1-230
while ! grep -aq "CHAT\] 학습 \(완료\|중지\|오류\)" $L; do pgrep -f "bin/java.*mctest/inst2" >/dev/null || { echo "$(date +%T) GAME DIED"; exit 1; }
  # the singleplayer game pauses when the pause menu opened by accident: no server tick, no progress. Close it.
  n=$(grep -ac "Saving and pausing game" $L); if [ "$n" -gt "${paused:-0}" ]; then paused=$n; echo "$(date +%T) paused: closing the menu"; DISPLAY=:99 xdotool key --window $(DISPLAY=:99 xdotool search --name Minecraft | head -1) Escape; fi
  # finished checkpoints are packed at once (an option log is 3 MB a game minute in the sword kit)
  for f in $I/saves/$W/practicekit/instrument/options-*.jsonl; do [ -f "$f" ] && [ -n "$(find "$f" -mmin +1)" ] && gzip "$f"; done
  sleep 10; done
echo "$(date +%T) $(grep -a "CHAT\] 학습 \(완료\|중지\|오류\)" $L | tail -1 | cut -c1-500)"
/tmp/cmd.sh "/tick rate 20" >/dev/null; sleep 5
PID=$(pgrep -f "bin/java.*mctest/inst2" | head -1); kill -TERM $PID; for i in $(seq 60); do kill -0 $PID 2>/dev/null || break; sleep 2; done
echo "$(date +%T) TRAIN DONE $TAG"
