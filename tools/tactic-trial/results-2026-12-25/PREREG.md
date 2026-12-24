# Mace: does the choice of the opener matter, and does it depend on the situation? Frozen 2026-12-25 00:17 KST, before any run

Build 2.8.14+26.2, kit mace, 4 pairs of level 900 bots, learning frozen on the world's own trained model, eval direct on, tick rate 60.
Two runs of 45 game minutes in two copied worlds: Tactic1 (tag tt1), Tactic2 (tag tt2). Before them one short smoke run (tag tsm) that
is only checked for function: counts per pick, failed starts, file format. Its returns are not looked at.

Pick: on the ground, no opener running, at least one of LAUNCH / PEARL / ELYTRA possible: even chance among those and GROUND (no
opener for 40 ticks). Everything else is the normal bot. Return: health dealt minus health taken over the 100 ticks after the pick,
whatever is picked later. Windows cut by a kill end there; windows cut by the end of the run or a replaced pair are dropped.
State (24): distance <3 / 3-5.5 / >5.5, own health <14, target health <14 (both with absorption), target in the air.
A fight (both bots) is the unit for every interval.

1. THE OPENER MATTERS: main effect p < .01 (picks shuffled within the same set of possible openers).
2. A LEARNER IS WORTH BUILDING: value of the best pick per state minus the best fixed order, both chosen on other fights (5 folds),
   95% interval above 0, and the difference is above 0 in each run analysed alone.
1 without 2: no learner; the best fixed order is a candidate rule for a normal evaluation against today's order.
Neither: the choice of the opener is not where the fights are decided; no learner.

Secondary: each opener minus GROUND with its interval; everything again with a kill counted as 10 health.
Limits: the values hold when later openers are random too, for level 900 bots against themselves, in the open 51 x 51 arena.
Checked on made-up data first: no effect -> 1 of 16 sets passed rule 2 on the interval alone (hence the both-runs condition),
fixed effect of 1.2 health -> only rule 1, situation-dependent effect of 1.6 -> both.

Added 01:22 after the smoke run (3 game minutes, 403 picks, no failed start; returns not looked at), before run 1: a replaced
pair logs a second line that both bots are gone, so the first line of a pair counts (analyse.py).
