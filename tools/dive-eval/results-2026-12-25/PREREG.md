# Sword bot, "in and out" (dive): final comparison, written 2026-12-25 07:22 before the run

Pilots before this (tags da-dg, one or two blocks each, not pooled with the final): holding a ready swing to get closer lost 90% against
the coded bot; holding it only while they cannot hit won .90-.96 but hit from the same 2.9 blocks; a fixed share of risky swings cost
strength (25%: .79, 50%: .67, 100%: .17); the share that follows the outcome (+.2 when the held hit lands first, x.7 when it is hit
during the hold, start .4) is what is tested here.

- Bot A, level 900, tables frozen: `new` = dive out 1.0, lead 4, risk .4 adaptive, wait 5 (the default of the sword kit in 2.8.15);
  `cur` = as it was before (learned tables q1, q2, q3, q1 by block, direct intent on).
- Bot B: the coded bot (no learning), once as it is and once with 3 ticks (150 ms) between a possible hit and its swing, a stand-in for a human's reaction.
- 4 conditions x 4 blocks x 48 rounds (4 arenas x 12, side changes every round) = 768; order turns by one every block; 60 ticks a second; tags `dh*`.
- Main question 1, not weaker: score(new) - score(cur) against the coded bot (win 1, draw .5), 95% bootstrap inside blocks; holds if the lower end is above -.10.
- Main question 2, deeper: against the slow opponent, time within 3 blocks of new - cur is at least +.05 and positive in all 4 blocks, and the
  25% quantile of the hit reach is lower in all 4 blocks; the score of new there is at least .90.
- Also reported: hit reach, distance after hits, aim error (degrees, crosshair on the body) of the bot next to the players of the videos.
- Rounds with an error or without a floor (only draws) void the block; nothing else is left out.

## Stopped, and a second version (written 2026-12-25 08:46, before its run)

The first version (tags `dh`) hung in block 3 when the pause menu swallowed typed commands. After two full blocks it stood at new .740 (96 rounds) against
cur .854, so it was given up rather than resumed: it was heading for a failure of question 1. Its share of risky swings followed the outcome of the
holds, of which there are few, and it was slow to give up against the coded bot.

Second version: the share follows the opponent's reaction instead, measured directly (ticks from "charged and within 3.0 blocks" to its swing, running mean, start 3):
2 ticks or fewer a tenth of the swings, 4 or more every swing; the outcome of the holds only pulls it down (running mean of being hit, .60 -> a tenth, .35 -> free).
Pilots `di`, `dj`, `dk` had a bug (the 5 ticks of holding were never given back, so it held only at the start of a round) and are void; pilot `dl`
(one block each): .896 against the coded bot, 1.000 against 150 ms and 50 ms opponents.

Same conditions, blocks, rounds, questions and limits as above; tags `dm*`; the build is 2.8.15 with this rule.

## Result of the second version, and a third one (written 2026-12-25 09:48, before its run)

Second version, 768 rounds: question 2 holds (within 3 blocks .300 against .219, positive in all 4 blocks; hit reach 25% 2.04 against 2.70), question 1 fails:
.797 against .875, difference -.078 [-.151, -.005]. Likely cause: every round starts with a new bot that has not seen the opponent swing, and it began with half of the swings at risk.

Third version: starts as if the opponent were fast (delay 2) and keeps 5% instead of 10%. Same questions and limits, all three used conditions run anew
(`new`, `cur`, `newS`, and `curS`), 4 blocks x 48 each, tags `dn*`. Nothing from the second version is pooled. This is the third try at question 1, so a narrow pass is worth less than its interval says.
