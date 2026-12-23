#!/bin/bash
# Larger 2x2 on 2.8.11: 3 blocks; in each block every condition gets 2 arenas x 24 rounds (= 48 rounds);
# condition order rotates between blocks so drift cannot line up with a condition. Total 144 rounds per condition.
L=/home/claude/mctest/inst2/logs/latest.log
SNAP=model-20261210-225717-trained-c.txt
N=24
C=("zq:zero-q-of" "zqi:zero-q-intent-of" "zqf:zero-q-foot-of" "lr:snapshot")
for b in 1 2 3; do
 for k in 0 1 2 3; do
  cond=${C[$(( (k + b - 1) % 4 ))]}
  tag=${cond%%:*}; sub=${cond#*:}; T=x5${tag}b${b}
  echo "$(date +%T) block $b start $tag ($sub)"
  /tmp/cmd.sh "/practicebot eval model $sub $SNAP" >/dev/null; sleep 2
  grep -a "CHAT" $L | tail -1 | cut -c1-220
  /tmp/cmd.sh "/gamemode creative" "/tp @s 0 100 400" "/practicebot eval run mace $N learned 120 ${T}A" "/tp @s 100 100 400" "/practicebot eval run mace $N learned 120 ${T}B" "/gamemode spectator" "/tp @s 50 135 400 90 60" >/dev/null
  for t in ${T}A ${T}B; do
    while ! grep -aq "CHAT\] 평가 #[0-9]* 완료.*-$t.jsonl" $L; do
      grep -aq "평가 #[0-9]* 오류\|봇을 만들지 못함" $L && { echo "$(date +%T) ERROR"; grep -a "평가 #[0-9]* 오류\|봇을 만들지 못함" $L | tail -3; }
      pgrep -f "bin/java.*mctest/inst2" >/dev/null || { echo "$(date +%T) GAME DIED"; exit 1; }
      sleep 20; done
    echo "$(date +%T) $(grep -a "CHAT\] 평가 #[0-9]* 완료.*-$t.jsonl" $L | tail -1 | cut -c1-200)"
  done
 done
done
/tmp/cmd.sh "/practicebot eval model restore" "/practicebot eval model" >/dev/null; sleep 2; grep -a CHAT $L | tail -2 | cut -c1-200
echo "$(date +%T) ALL DONE"
