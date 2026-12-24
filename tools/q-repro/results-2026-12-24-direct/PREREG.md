# Reproducibility again, with intents that steer. Rules frozen 2026-12-24 21:22 KST, before any of the three runs

Same as results-2026-12-24/PREREG.md (start files, 3 x 120 game minutes, 4 mace pairs, tick rate 60, 8508-update comparison point,
visitation weights, thresholds) except:
* build 2.8.13+26.2 with /practicebot eval direct on (IntentMask.steer); worlds Direct1-3, tags dp1-3;
* the old run (Repro1-3, 2.8.11, direct off) is the reference. It is an earlier batch, not randomised against this one.

1. MOVEMENT (signal.py): the intents move the bot differently if the reach-change means differ by at least 0.3 blocks between the
   highest and lowest intent and action p < .01. Old run: 0.138 blocks.
2. RETURN (signal.py): there is something to learn if state x action p < .01. Old run: p = .07.
3. REPRODUCIBLE (analyse.py): coverage >= 90% and greedy intent agreement >= 80% for all three pairs. Old run: 19 / 7 / 38%.

Known limit: visitation weights come from evaluations with the old movement. No threshold is changed and no run dropped afterwards.
No win-rate evaluation is part of this experiment.
