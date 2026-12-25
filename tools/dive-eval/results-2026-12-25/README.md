# Sword bot that goes in and out ("dive", PracticeKit 2.8.15), 2026-12-25

**Why.** In the videos the players hit from a median of 2.33 blocks (middle half 1.87-2.70) and are within 3 blocks a third of the time; the bot hit from 2.90 and was there 7-11%.
The user asked for a bot that goes in deeper without getting too easy, by better aim, by going in, or by balancing the two.

**What was found on the way**
- The aim is not the limit. Measured the same way the bot is off by 0.9-1.3 degrees with the crosshair on the body in 91-98% of the time; the player of the sword video 3.1 degrees and 82%.
- Holding a ready swing to get closer loses the fight against a bot that swings the moment it can: 100% of the swings .10-.17, 50% .67, 25% .79 (it is .85-.92 without).
- The players' depth comes from reaction and ping: the coded bot with 3 ticks (150 ms) between "can hit" and "hits" lands its hits from 1.81 / 2.28 / 2.66 blocks (25/50/75%), as the players do.
- So depth is free against somebody who reacts like a human and costly against somebody who does not. The bot now measures that delay on its opponent and takes the share of deep swings from it.

**Final comparison** (`PREREG.md`, third version, tags `dn`, 768 rounds, no timeouts, `results.json`)

| | against the coded bot | against the same bot with 150 ms reaction |
|---|---|---|
| score, new / as before | .844 / .849, difference -.005 [-.078, +.068] | 1.000 / 1.000 |
| health left over, new / as before | +3.9 / +3.7 | +12.3 / +14.8 |
| hit reach 25/50/75% | 2.83 2.90 2.96 / 2.84 2.90 2.96 | **2.09 2.80 2.92** / 2.69 2.87 2.95 |
| time within 3 blocks | .119 / .110 | **.288** / .221 |
| deep holds a round, hit during them | 1.3, 83% | 9.5, 32% |

Question 1 (not weaker: lower end above -.10) holds, question 2 (deeper in every block, still at least .90) holds.

**Read it with care**
- It is the third version. The first (`dh`, .74 against .85 after two blocks) was given up, the second (`dm`, `results-v2.json`: -.078 [-.151, -.005]) failed question 1. Only fresh rounds count in the table, but three tries make a pass easier than its interval says.
- The slow opponent is a stand-in, not a person. How deep the bot goes against people has not been measured.
- After the final run one line was added for an opponent who never swings (counts as slow after 8 ticks in reach) and one counter (`dive_hold`). Checked again with one block each (`dp`): .875 and 1.000, same distances.
- Against the slow opponent the median is still 2.80, deeper than before in the lower half only. With every swing deep it was 1.82 / 2.30 / 2.85 and 37% within 3 blocks (pilot `df`, 48 rounds, all won).

Files: `run.sh` (worlds: disposable copies only), `analyse.py <instrument dir> [out] [dn|dm]`, `rounds/` (one line a round; the distance lines, 60 MB, are not kept).
