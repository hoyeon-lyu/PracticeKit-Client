# X5: larger 2x2 on 2.8.11 - rules frozen 2026-12-23 23:55 KST

Frozen while block 1 / zq was still running. Only file line counts had been seen, no X5 outcome.
Rules proposed by GPT, arithmetic and wording checked by Claude.

* Data: X5 only (tags x5*). 3 blocks x 4 conditions x 2 arenas x 24 rounds = 144 rounds per condition, 576 total.
  Condition order rotates between blocks. No early stopping, no extension after seeing the result.
* Outcome: A's score (win 1, draw .5, loss 0). hp_diff_end is supporting only.
* Four contrasts, one Holm family: Intent main, Footwork main, interaction, lr - zq.
* Estimates stratified by arena x block; permutation within arena x block strata; 95% bootstrap CI within strata.
* Claim an effect only if the 95% CI excludes 0 and the Holm-adjusted p < .05. A negative one is evidence of harm.
  Anything else is "inconclusive", whatever the sign.
* MDE (80% power, alpha .05/4, Var(score)=.1875): main effects .12, interaction .24, lr - zq .17.
* Diagnostic only: arena-by-condition interaction. X4+X5 pooled (same build) only as a secondary result with a run term.
