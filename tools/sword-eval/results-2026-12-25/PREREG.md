# Sword kit: are the averaged intent values worth anything in a fight? Frozen 2026-12-25 01:23 KST, before any round

Why: in the three sword trainings the intents moved the bot differently (range .70 blocks, rule .30) and the return depended on
state x intent (p .0005), but the learned tables did not agree (47 / 21 / 37%, rule 80%). Averaging the same logged returns gives tables
that agree on 84 / 80 / 78% (chance: 95% of shuffles below 67%). So the constant step .15 may be burying a small real signal. That was
found after looking, so it is tested here on new fights. No code is changed: only evaluation tables (make_tables.py).

Bot A uses a table (greedy, usual exploration), bot B is the coded bot without learning, sword kit, level 900, build 2.8.14+26.2, direct on.
Tables: avg (mean return, three runs pooled; 91% OPEN by visits), mech (always the coded default), open (always OPEN), q (the tables as
learned, Sword1-3 by turns, two blocks each). Same footwork table in all of them.
6 blocks x 4 tables x 4 arenas x 12 rounds = 288 rounds a table; order of the tables turns every block; a draw or timeout scores .5.

PRIMARY: avg - mech, score. Better if the 95% stratified bootstrap interval is above 0. Detectable: about .08.
SECONDARY (described only): avg - q (does averaging help?), q - mech, open - mech, avg - open (state-dependent or just "always OPEN"?),
and the same with the final health difference.
Every round counts; nothing is added after looking. This tests against the coded bot, not against people.

Added 01:23, before any round (from the review): avg and open count as practically the same only if the 95% interval of
avg - open lies inside -.10 .. +.10. A difference that is merely not significant is not called equal.

Added 02:21. A first try (02:12-02:19, blocks 1-3) is void: the copied world has no arena floor, both bots fell to their death after
82 ticks in all 428 rounds (428 draws, no table could be compared). Its files are kept in instrument/void and not used. The arenas are now
built first (arena.sh, the sealed arena of the earlier evaluations) and the whole plan starts again from block 1. Rules unchanged.
02:23: the restart used the same tags, so the script took the void run's "finished" lines for its own and stopped after 26 rounds of the first
cell. Those are void too (void2; only the lengths were looked at, not the winners). Tags are now sf...; again from block 1.
