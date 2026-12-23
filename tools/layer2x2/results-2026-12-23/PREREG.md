# 2x2 decision rules — pre-registered 2026-12-18 05:30 KST (before zqf/lr data existed; only zq results seen)
Written by GPT (G5), checked by Claude (SE/MDE arithmetic re-derived: Var(score)=0.1875 at 25% draws, SE cell=0.0625,
main-effect SE=0.0625, interaction SE=0.125, MDE(80% power, a=.05)=2.80*SE).

* Primary outcome: A's score (win 1 / draw .5 / loss 0). Secondary: hp_diff_end (corroborating only).
* Family = the three score contrasts (Intent main, Footwork main, interaction); Holm correction across them.
* "X helps": contrast > 0, bootstrap 95% CI excludes 0, Holm-adjusted permutation p < .05. Negative analogous.
* Otherwise "inconclusive at this n" — never "no effect".
* Significant interaction -> report the four simple effects; marginal effects not read as uniform.
* Score and HP significant in opposite directions -> "mixed", no improvement claim.
* MDE at 48 rounds/cell: main effects 0.175 score (0.202 with 3-test Bonferroni), interaction 0.35 (0.405).
  Effects of 0.05–0.10 are expected to be inconclusive. Arena-level correlation (2 arenas/cell) not estimable.
* Post-hoc no-wedged analysis (drop rounds with any eval_wall_recovery event, incl. recovery_limit):
  robustness check only; never replaces the primary all-round result; report excluded counts per condition/arena;
  selection-biased because entering recovery depends on behaviour and possibly on the model condition.
