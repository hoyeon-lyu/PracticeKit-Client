# Sword kit: a signal is there, the learner does not keep it

Three trainings (Sword1-3, 60 game minutes, 54.6-54.9 thousand intent options each), rules in PREREG.md.

| rule | result | |
|---|---|---|
| gate: intent stage >= 30% of engaged ticks, final input >= 20% | 99.0%, 44.6% | go |
| 1 movement range >= .30 blocks, p < .01 | .696, p .0005 | pass |
| 2 return depends on state x intent, p < .01 | p .0005 | pass |
| 3 coverage >= 90%, greedy agreement >= 80% for all pairs | 100%; 47 / 21 / 37% | **fail** |

Mean 10-tick return (health): OPEN +.012, MECH -.004, HOLD_EDGE -.005, CLOSE -.033; sd of one option .273.

Exploratory, on the same logs (offline_average.py, step_or_bootstrap.py), greedy agreement of the three pairs:

| | bootstrap | no bootstrap |
|---|---|---|
| constant step .15 | 39 / 13 / 37% | 48 / 21 / 37% |
| average | 25 / 47 / 43% | **84 / 80 / 78%** |

Only averaging AND leaving out the bootstrap term gives tables that agree. The averaged tables pick OPEN in 80-88% of the visits, so what
is reproducible is mostly "OPEN is the best intent", not a choice that depends on the situation. A 10-tick return is short-sighted (backing
out avoids damage now); whether it wins fights is tested separately in ../../sword-eval.
