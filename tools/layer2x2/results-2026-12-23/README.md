# 2x2 layer-isolation evaluation on 2.8.11, 2026-12-23 (rerun of results-2026-12-18)

Build 2.8.11+26.2 (c635bc0, jar sha256 in manifest.json): column-scan wall recovery, 4-round A/B priority.
Same design and pre-registered rules (PREREG.md) as the 2.8.10 run. All 8 files validate (cycle4).

| cell | Intent Q | Footwork Q | W/L/D | score [95% CI] |
|---|---|---|---|---|
| zq | off | off | 18/21/9 | 0.469 [0.344, 0.594] |
| zqi | off | on | 17/15/16 | 0.521 [0.406, 0.635] |
| zqf | on | off | 17/15/16 | 0.521 [0.406, 0.635] |
| lr | on | on | 14/25/9 | 0.385 [0.260, 0.510] |

| contrast (score) | estimate | 95% CI | p (GPT script) | p (Claude) |
|---|---|---|---|---|
| Intent main | −0.042 | [−0.161, 0.078] | 0.51 | 0.55 |
| Footwork main | −0.042 | [−0.161, 0.078] | 0.51 | 0.56 |
| Interaction | −0.188 | [−0.427, 0.052] | 0.13 | 0.13 |

All inconclusive at this n. Between the two runs the interaction changed sign (+0.115 → −0.188), as noise would.
In neither run did the full learned model (lr) score above the zero-Q baseline (lr − zq: −0.052, −0.084).

Recovery now works: 122/145 attempts succeed (2.8.10: 9/238). Draws (50) are no longer stuck bots: in draws both bots
end with health (mean 13.3 / 15.6) and the median longest stand-still is 14 ticks, i.e. real 120 s stalemates.
