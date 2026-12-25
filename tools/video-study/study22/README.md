# Study 22: where the players stand, look and hit, 16 kits (2026-12-25)

229 videos measured, 225 with enough of an opponent to use: 172 of YouTube played in the browser (`videos.txt`: 175, three of them unusable) and the 57 usable files of study 20.
About 395,000 frames (every frame of the fights at 30 a second, up to four stretches of 16 s a video), 2,520 marked hits. Three YouTube videos and two files had no hotbar or no fight.
Every video was first looked at every few seconds; the stretches with an opponent in sight were then measured frame by frame.

## What comes out

YouTube set, median over the videos of a kit (`kits.tsv`; `kits_local.tsv` is the second set on its own):

| kit | videos | distance | within 3 blocks | hit from | aim off, within 4.5 blocks | crosshair on the body | camera, 90% of the time under | slot changes a minute |
|---|---|---|---|---|---|---|---|---|
| sword | 21 | 3.1 | 50% | 2.0 | 2.3° | 88% | 98°/s | 2 |
| axe | 9 | 2.7 | 48% | 2.1 | 2.6° | 86% | 160 | 83 |
| uhc | 7 | 3.4 | 38% | 2.4 | 2.9° | 77% | 151 | 63 |
| pot | 7 | 2.8 | 57% | 2.1 | 3.3° | 89% | 195 | 13 |
| nethpot | 10 | 2.3 | 68% | 2.2 | 4.6° | 85% | 249 | 12 |
| smp | 8 | 2.9 | 52% | 2.2 | 3.4° | 83% | 132 | 34 |
| diamondsmp | 9 | 2.7 | 59% | 1.9 | 3.3° | 84% | 110 | 48 |
| mace | 21 | 3.9 | 34% | 2.4 | 3.6° | 77% | 180 | 103 |
| spear | 10 | 5.0 | 21% | 2.2 | 3.3° | 68% | 204 | 88 |
| trident | 8 | 3.6 | 29% | 2.2 | 6.1° | 59% | 179 | 38 |
| crystal | 17 | 2.8 | 54% | 2.5 | 11.9° | 40% | 246 | 121 |
| cart | 13 | 3.4 | 37% | 2.8 | 6.5° | 49% | 204 | 112 |
| creeper | 12 | 3.8 | 37% | 2.5 | 7.0° | 53% | 185 | 122 |
| bow | 5 | 4.7 | 15% | 2.5 | 6.5° | 69% | 136 | 22 |
| mixed | 10 | 2.8 | 55% | 2.6 | 4.1° | 75% | 176 | 93 |
| debuff | 2 | 4.2 | 35% | - | 5.5° | 58% | 141 | 35 |

- **Nobody hits from the edge.** In all seven kits fought with sword or axe the median hit lands from 1.9-2.4 blocks (71 videos: 2.11, middle half of the videos 1.93-2.38; second set, 27 videos: 2.20). The reach is 3.0. The detector reads about 0.2 too short (below), so about 2.3.
- **Rhythm around a hit** (968 hits, distance): 1 s before 3.1, 0.2 s before 2.6, hit 2.1, 0.2 s after 2.3, 0.4 s 2.7, 0.6 s 3.0, 1 s 3.1. In and out within a second.
- **Aim**: 2.9 degrees to the side within 4.5 blocks (middle half 2.3-3.7), crosshair on the body 86% of the time, 83% around hits.
- **The camera follows the opponent's sideways move 0.07-0.13 s later** (71 videos, best match of the two speeds; steps of 0.033 s, 0 and 0.033 cannot be told apart from the measuring itself).
- **Look away kits**: crystal, cart, creeper and trident players have the crosshair on the opponent only 40-59% of the time: they look at blocks.
- Turning speed: half of the time under 10-30 degrees a second, 1% above 530 (sword) to 880 (mace, debuff). 1.5 (sword) to 3.4 (nethpot) changes of direction a second.
- Sideways speed seen from the player 0.7-1.4 blocks a second in the middle, closing speed 4-10 at the 90% point (spear 10.2, mace 7.1).
- Jumps: 22-28 a minute by either side while the opponent is within 6 blocks, about the same in every melee kit.
- All of 100 frames looked at (one a video) were first person.

**Hotbars** (read by eye in 44 videos; second hand in brackets): sword: only the sword. axe: axe, sword, crossbow or bow, arrows (shield). mace: sword, axe, two or three maces, wind charges 61, gapples, pearls 15, elytra, totem (shield or totem).
spear: sword, spear, mace, pearls, wind charges, gapples (totem or shield). crystal: crystals, obsidian, sword, gapples, anchors, glowstone, pearls, pickaxe or bow, totem (totem). cart: pearls, sword, crossbow, bow, pickaxe, TNT minecarts, rails 60 (gapple or shield).
uhc: sword, axe, bow or crossbow, gapple, webs 8, lava, water, blocks 63 (shield). pot: sword, seven healing potions. nethpot: sword, healing, speed and strength potions, experience bottles 64, totem (gapples). smp: sword, axe, pearls 16, gapples 60, totem, potions, spare sword (shield).
diamondsmp: sword, axe, webs, gapples, blocks, water, potions, pearls. creeper: sword, bow, creeper eggs 57, gapples, pearls 12, webs, blocks, TNT (totem). trident: one or two tridents, stone, sponge, webs, gapple, water, pickaxe. bow: bow and arrows.

## How far to trust it

- Distances assume a vertical view of 92 degrees (fitted on one video with a reach display) and a standing player. A player with another FOV setting shifts all distances of that video by the same factor.
- Finding the opponent: a small network trained on OWLv2's boxes. Of about 70 boxes in the 100 frames looked at, 7 were the own figure in the open inventory (filtered out since) and about 5 other mistakes; about 10 visible opponents had no box, mostly far ones or ones filling the picture. Far distances are therefore under-counted.
- Hits are marked where the red share of the box jumps and falls again. Against the reach display of 7nHQw1zcV84: 44% of the marks are hits, 45% of the hits are marked, the median distance is 0.2 short. Good for distances, not for hits a minute or time between hits.
- Jumps: 5 of 7 checked by eye were right for the opponent.
- The columns for the own damage came out empty for most 480p videos and are not reported. The arm's movement could not be told from the picture's and was dropped.
- Videos are edited, mostly of strong players, and picked by hand. Automatic marks like these are for comparing and setting targets; they are not used as a prior or a reward.

## Files

`pk.js` recorder and detector, `run.js` page queue, `poll.js` reads frames by polling (load it before `run.js`; the browser hands over 3 frames a second while the pane is covered), `local.js` the same for files, `analyse.js` numbers, `test_analyse.js` (made-up fight with known numbers), `weights.json`, `quant.py`.
The frames never left the browser; the stored numbers there were deleted after `kits.tsv` was made. A second list of 46 more videos had only begun (its first one showed no fight) when the video tab was closed.
