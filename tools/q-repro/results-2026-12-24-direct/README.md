# Steering intents, 3 trainings, 2026-12-24: all three criteria failed

Rules: PREREG.md. Build 2.8.13+26.2 (19b8034, jar sha256 fe13b44f...), eval direct on, no run dropped, 40,898 intent options.

| criterion | needed | old movement (morning) | steering intents |
|---|---|---|---|
| 1 movement: range of mean reach change | >= .30 blocks, p < .01 | .138, p .0005 | .250, p .0005 (fail) |
| 2 return depends on state x action | p < .01 | p .07 | p .52 (fail) |
| 3 greedy agreement 1-2 / 1-3 / 2-3 | all >= 80% | 19 / 7 / 38% | 12 / 32 / 18% (fail; chance 25%, p95 42%) |

Coverage 100%. Weighting by the training's own visited states gives 14 / 30 / 20%.
Movement does depend on the intent, about twice as much as before, but less than required. Return by intent differs by at most .05 (sd 3.5).

Exploratory (explore_stage.txt): the intent stage runs in only a small part of engaged ticks, and even there the learned footwork or
later code replaces part of its input. Kit tactics and navigation control most of a mace fight.
Limits: mace only, immediate option return, visitation weights from the old movement, the two batches ran at different times.
