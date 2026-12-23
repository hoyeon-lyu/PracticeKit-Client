# Is the learned Q table reproducible? Rules frozen 2026-12-24 07:50 KST, before any run started

Thresholds proposed by GPT, details filled in by Claude.

* Three trainings (rp1, rp2, rp3), one after another. Same build (2.8.11+26.2, c635bc0), kit mace, 4 pairs, 120 game minutes,
  checkpoint every 10. Each in its own fresh superflat world with the same start files. Learning settings unchanged.
* Start: trained-c's files with the mace intent Q, mace footwork Q and own footwork count removed. The human prior stays.
  (trained-c itself also started almost empty: 5 updates.)
* The policy random numbers are seeded by the run tag, so the runs differ in seed.
* Compared model per run: first checkpoint with at least 8508 intent updates (trained-c's count), else the last one.
* PRIMARY (intent table), both needed to call it reproducible:
  1. at least 90% of visitation weight falls on states learned in all three tables;
  2. visitation-weighted greedy agreement at least 80% for every pair of runs (ties count by chance of the same pick).
* Secondary, no pass/fail: rank correlation, chance level (rows shuffled between states), last checkpoints, trained-c, footwork table
  (its argmax ignores action masks).
* Thresholds are not changed and no run is dropped after seeing results. A crashed run is restarted from zero in a new world.

Deviations from GPT's proposal, known in advance:
* X5 did not log visited states, so weights come from the 2.8.9 evaluation option logs (p289-block1/2: mace, 865 intent decisions).
* The server runs at /tick rate 60 to save time. Bot decisions count ticks and use no wall clock.
