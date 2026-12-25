# Study 23: 1,305 videos of tier 1-3 players, 15 kits (2026-12-25)

Same measurements as study 22 (`../study22/README.md`: what each number means and how far to trust it), but on whole downloaded videos, finer, faster and only of strong players.

- **Videos**: 11,988 found with 468 searches (`searches.tsv`), 3,174 kept by title (`pick.py`): the title names tier 1-3 (HT1-LT3) or a rank 1, or the channel posts at least three such videos;
  untested, LT4 and lower, beginners, "I tried", all-kits videos and tier lists are out. 100 measured for 11 kits; there were not more of that level for creeper (82), trident (62), debuff (41) and bow (20). 77 had no hotbar or no fight, 7 could not be downloaded.
- **Looks**: a picture every 0.5 s through the whole video (every second over 20 minutes), then up to eight stretches of 16 s with an opponent in sight at 30 frames a second, the opponent looked for on every frame (study 22: every second one).
  2,007 minutes, 3,620,997 frames, 32,830 marked hits.
- **Same numbers as before**: `meas.c` against study 22's JavaScript on five videos: camera, boxes and red shares equal on every frame. The half precision detector for Apple chips finds the same opponent on 99.9% of the frames, 99.6-99.9% of the boxes within 2 pixels. Nothing was checked by eye this time.

## Results (`report.txt`, medians over the videos of a kit)

| kit | videos | distance | within 3 blocks | hits land from (middle half) | aim off, within 4.5 blocks | crosshair on the body |
|---|---|---|---|---|---|---|
| sword | 100 | 2.7 | 58% | 2.26 (1.82-2.79) | 2.1° | 88% |
| axe | 100 | 3.2 | 44% | 2.06 (1.63-2.71) | 2.9° | 81% |
| uhc | 100 | 2.7 | 62% | 2.24 (1.76-2.85) | 2.9° | 81% |
| pot | 100 | 2.7 | 59% | 2.20 (1.76-2.79) | 3.5° | 83% |
| nethpot | 100 | 2.2 | 73% | 2.09 (1.69-2.63) | 4.6° | 85% |
| smp | 100 | 2.5 | 64% | 2.17 (1.72-2.79) | 3.3° | 86% |
| diamondsmp | 100 | 2.6 | 59% | 2.16 (1.69-2.79) | 3.6° | 82% |
| mace | 100 | 4.2 | 31% | 2.58 (1.87-3.80) | 3.3° | 67% |
| spear | 100 | 5.1 | 20% | 3.27 (2.32-4.75) | 4.3° | 59% |
| trident | 62 | 2.8 | 55% | 2.24 (1.79-2.92) | 5.1° | 74% |
| crystal | 100 | 2.7 | 59% | 2.41 (1.79-3.23) | 10.9° | 42% |
| cart | 100 | 3.5 | 38% | 2.92 (2.15-3.96) | 6.8° | 48% |
| creeper | 82 | 3.9 | 33% | 2.53 (1.82-3.75) | 6.8° | 55% |
| debuff | 41 | 3.4 | 39% | 2.63 (1.95-4.13) | 5.6° | 69% |
| bow | 20 | 4.7 | 18% | (117 marks only) | 10.7° | 42% |

- The seven kits fought with sword or axe (700 videos, 20,583 marked hits): hit from 2.18 blocks (middle half of the videos 1.98-2.41), aim 3.3 degrees off, crosshair on the body 84%. Study 22 had 2.11, 2.9 and 86% from 71 videos.
- Around a hit: 2.8 blocks 1 s before, 2.5 at 0.2 s before, 2.1 at the hit, 2.5 at 0.4 s after, 2.8 from 0.8 s on.
- **Tier 1, 2 and 3 do not differ in these numbers** (`tiers.txt`, one tier in the title): in the seven kits hit from 2.25 / 2.18 / 2.16, aim 3.3 / 3.3 / 3.3 degrees, on the body 83 / 85 / 82%, 144 / 278 / 225 videos. What separates them is not measured here.
- Distances from marks around explosions, spears and arrows include damage that was no melee hit (mace, spear, cart, creeper, crystal, bow, debuff).
- The real distances are about 0.2 longer than the marks say (study 22).

## Running it

In a folder: `meas.c` (`gcc -O3 -march=armv8.4-a+fp16 -ffast-math` on Apple chips, `-march=native` on x86), `weights.txt`, `go.py`, `analyse.js`, `report.js`, `queue.tsv` from `pick.py`.
`python3 go.py 170 100 128` again and again: downloads without an account, measures, deletes the video, keeps the rows (93 MB, not in the repository). It stops when YouTube asks for a sign-in; that did not happen.
