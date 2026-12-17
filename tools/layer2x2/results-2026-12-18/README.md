# 2x2 layer-isolation evaluation, 2026-12-18 (Claude runs + GPT cross-check)

Build 2.8.10+26.2 (= e6c48a8 + version bump; jar sha256 in manifest.json), mace, 2 parallel arenas × 24 rounds per cell,
120 s rounds, learning frozen, opponent B = learning-off brain, model trained-c and its zero-Q variants.
Decision rules were pre-registered before the zqf/lr data existed (PREREG.md).

| cell | Intent Q | Footwork Q | model | W/L/D | score [95% CI] |
|---|---|---|---|---|---|
| zq | off | off | 3c92b830fa89 | 20/14/14 | 0.562 [0.438, 0.677] |
| zqi | off | on | e968f2323f6e | 17/22/9 | 0.448 [0.323, 0.573] |
| zqf | on | off | 21830cb680c2 | 18/17/13 | 0.510 [0.385, 0.635] |
| lr | on | on | a6c32f814c61 | 18/17/13 | 0.510 [0.385, 0.635] |

| contrast (score) | estimate | 95% CI | p (GPT Freedman–Lane) | p (Claude, independent) |
|---|---|---|---|---|
| Intent main | +0.005 | [−0.115, 0.125] | 0.94 | 1.00 |
| Footwork main | −0.057 | [−0.182, 0.063] | 0.37 | 0.40 |
| Interaction | +0.115 | [−0.125, 0.354] | 0.36 | 0.36 |

All three: **inconclusive at this n** (MDE ≈ 0.175 for main effects, 0.35 for the interaction). hp_diff_end agrees.

Integrity: 90/192 rounds had a bot wedged in the barrier wall (ender-pearl landings into the wall at height);
39 of the 49 draws are in those rounds; similar across cells (21/25/25/19). 2.8.10 recovery: 9 successes in 238 attempts.
Post-hoc no-wedged subset (robustness only): same picture. Priority bias (west first): no same-tick A/B attempts in any file.

2.8.11 (column scan + 4-round priority) smoke test, 16 rounds: 13/17 attempts succeed; remaining failure = a bot wedged
at floor level. Next 2x2 should rerun on 2.8.11; do not pool with these 2.8.10 results.

Open item (owner's decision): the remaining 2.8.11 failure is a bot that slid along the north barrier wall across the
midline while overlapping it, so its last clear position is on the other half and the "never move to the other half"
rule rejects every candidate. Relaxing that invariant is a design decision and was not done.
Root cause of the wedging itself (ordinary bot behaviour, not changed): ender-pearl landings into the barrier wall.
