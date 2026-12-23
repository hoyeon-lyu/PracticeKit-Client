# X5: 2x2 on 2.8.11, 576 rounds (rules: PREREG.md, committed before outcomes were analysed)

Build c635bc0 (jar sha256 37b100e9...), MC 26.2, mace, level/arenas as X4, model trained-c, learning frozen. All 24 files validate (cycle4).
Ran 2026-12-23 23:45 to 12-24 06:28 on the VM clock. The VM was suspended a few times between ticks; no round ran below 19.97 TPS.

| cell | W/D/L | score [95% CI] |
|---|---|---|
| zq (both Q off) | 53/36/55 | .493 [.424, .563] |
| zqi (Intent Q off) | 58/32/54 | .514 [.441, .583] |
| zqf (Footwork Q off) | 57/42/45 | .542 [.472, .608] |
| lr (both on) | 58/32/54 | .514 [.441, .583] |

| contrast | estimate | 95% CI | p | Holm p | verdict |
|---|---|---|---|---|---|
| Intent | +.024 | [-.045, .094] | .50 | 1.0 | inconclusive |
| Footwork | -.004 | [-.073, .066] | .93 | 1.0 | inconclusive |
| Interaction | -.049 | [-.191, .094] | .50 | 1.0 | inconclusive |
| lr - zq | +.021 | [-.080, .122] | .74 | 1.0 | inconclusive |

hp_diff_end agrees. GPT's layer2x2.py (unstratified) gives the same estimates.
Not proof of zero effect, but main effects larger than about .09-.10 are outside the intervals.
Arena A scored higher here, arena B in X4: no consistent arena effect.
Uptake: learned intents run in 12% of round ticks; about 8 learned footwork picks per round.
Wall recovery: 356 of 471 attempts succeeded.
Deviation: three batch win totals were seen in the game log at 00:52, after the rules and script were committed. Nothing was changed.
