# Q-table reproducibility, 2026-12-24: NOT reproducible

Rules: PREREG.md (its "07:50" is a typo; it was committed at about 07:44, just before the first launch). Three trainings, 120 game minutes each, no run dropped.
Build 2.8.11+26.2 (c635bc0, jar sha256 37b100e9...). Effective TPS per checkpoint 39.7-59.9 (target 60).

| primary criterion | needed | result |
|---|---|---|
| visited states learned in all three | >= .90 | .999 (pass) |
| greedy intent agreement, runs 1-2 / 1-3 / 2-3 | >= .80 each | .19 / .07 / .38 (fail) |

Chance level is about .23-.26 (95th percentile .40-.43): the runs agree no more than shuffled tables do. Rank correlation .00 / -.21 / .24.
Last checkpoints: .26 / .20 / .20. Against trained-c: .29 / .32 / .40. Footwork: .32 / .11 / .14 (chance about .10-.13; only runs 1-2 above the 95th percentile).

## Exploratory, not pre-registered (explore_returns.*)

37,778 intent options of the three runs, discounted return per option (no bootstrap term):
* return sd 3.72; state x action explains .63% of within-state variance, chance .58% (permutation p = .21);
* by action alone the means differ by at most .08 (p = .23);
* greedy picks from plain per-state averages do not agree between runs either (.13 / .11 / .25).
With alpha = .15 a Q value keeps moving with an sd of about 3.72 * sqrt(.15 / 1.85) = 1.06, far above these differences.
So a smaller alpha alone would not make it reproducible: the four intents show no detectable difference in this return.
Limits: immediate option return only, mace, training conditions; a small or state-specific effect is not excluded.
