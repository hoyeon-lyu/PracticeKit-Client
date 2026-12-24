# Sword kit: is the learning reproducible there? Rules frozen 2026-12-25 00:05 KST, before any of the three runs

Pilot (SwordPilot, tag swp, 2.8.13, direct on, first 4 game minutes): the intent stage ran in 99.1% of the engaged ticks (mace: 14.9%)
and its input was the final one in 46.6% of them (mace: about 10%). Gates set before the pilot: stage >= 30%; from the review:
effective input >= 20%. Both met. The pilot game was paused by the menu from 23:57 to 00:03; paused ticks do not count.

Runs: worlds Sword1-3, tags sw1-3, kit sword, 4 pairs, 60 game minutes, checkpoint every 5, tick rate 60, direct on, build 2.8.13+26.2.
60 minutes in place of the 120 of mace: a sword minute gives about 8 times the intent ticks, so each run still has several times the
mace data. Start files as before: no intent or footwork values for sword, own footwork count 0 (make_world.py <world> sword). The
priors from watched players stay (6765 ticks); the mace runs had none, so a footwork agreement may come from the prior.

1. MOVEMENT (signal.py): means of reach change differ by >= 0.3 blocks between the highest and lowest intent, action p < .01.
2. RETURN (signal.py): state x action p < .01.
3. REPRODUCIBLE (analyse.py, KIT=sword TARGET=last, weights = the pilot's visits): intent coverage >= 90% and greedy agreement
   >= 80% for all three pairs.

No threshold is changed and no run dropped afterwards; a run that dies is repeated in a new world and both are listed. No win-rate
evaluation here. If all three pass, the next step is an on/off evaluation in the sword kit.
