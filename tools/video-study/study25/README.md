# Study 25: health, items over time and what players do (3,980 videos)

Goes on from study 24 (2026-12-25). New: own health, golden hearts and food ten times a second, items and their counts twice a second, and what the health does before and after an action. Studies 22-24 said hearts could not be read at 360p. That was wrong: at 360p one interface pixel is about one picture pixel.

**What went in.** The 3,238 videos of study 24 were fetched again, and 742 new ones (tier 1-3 or rank 1 rules as before; upload lists of 2,004 more channels). 6,235 minutes of fights, 11.2 million pictures. All videos and all cut-out strips were deleted after the reading.

**How.**
- `meas.c`: also films the lower 58 interface lines (242x58, 10 a second) of every fight. The interface size is found from pictures of the fights and set to the exact value of the screen (1/2, 2/3, 3/4, 1 ...). `go2.py` runs it.
- `hudnet.py`: small nets for hearts, food and counts, taught on pictures drawn from the game's own textures. `hudread.py` + `fwd.c`: reads the films; the course of the health is the most likely one over the whole fight, so one odd picture does not count.
- `behave.py`: joins health, items, distance, aim and marked hits. Cuts in the film are found (about 90% of the cuts that ffmpeg's scene score shows in 56 videos) and nothing is counted across them.
- `report2.py` -> `behave.txt`; `tier2.py` -> `tier_health.txt`; the older tables over all videos: `report.txt`, `more.txt`, `items.txt`, `tiers.txt`.

**Checks.** Health read against the eye on 60 random pictures: 56 within one point (half a heart), 3 wrong, 1 not clear to the eye. The first look at 57 others: 54. Health could be read in 3,542 of 3,980 videos. Counts used up are lower limits: a count must stay the same for 1.5 s before and after.

**Results, sword and axe kits together** (2,038 videos, 2,955 minutes, 74,076 hits taken)

| distance | health lost a minute | marked hits given a minute |
|---|---|---|
| 1.0-1.5 | 124 | 21 |
| 1.5-2.0 | 97 | 25 |
| 2.0-2.5 | 77 | 27 |
| 2.5-3.0 | 67 | 24 |
| 3.0-3.5 | 57 | 17 |
| 3.5-4.0 | 50 | 12 |

- Best exchange: closing in from 3-4.5 blocks (44 hits given, 62 health lost a minute). Worst: inside 1.5 blocks (17 given, 122 lost).
- After a hit of 2 or more: stay 44%, back off 23%, close in 14%, eat or potion 14%. Health lost in the next 3 s: backing off 3.4 [3.3-3.6], staying 4.1 [3.9-4.2], closing in 4.2 [4.0-4.4]; marked hits given 0.91 / 0.95 / 1.02.
- 39% of the hits a player takes come alone, the rest in rows (hits less than 1.2 s apart). Rows take 59% of the health lost.
- Apples are begun at 15 of 20 health (middle half 10-19), healing potions at 10 (7-13) and 2.2 blocks away, only 24% while backing off.
- Totems (crystal): 6 a minute, 7.7 health lost in the 3 s after.
- Tier 1, 2 and 3 are close in all of it. Tier 1 spends less time at 12 health or less (30% against 35%).

Everything here is what goes together, not what causes what: who backs off may do so because the opponent already does. Who moves (the player or the opponent) is not told apart in "closing" and "backing off". Hits given are marked only in part (study 22: 45%). The health of the opponent, clicks and keys are not measured.

These numbers are for description. They feed no prior and no reward.
