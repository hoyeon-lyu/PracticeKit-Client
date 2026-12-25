# Study 24: 3,238 videos, with the items

Study 23 went on with more videos (2026-12-25), and the item in every hotbar slot is read as well, which study 23 left out.

**What went in.** Same rules as study 23 (tier 1-3 or rank 1 in the title, or a channel with several such videos; whole video at 360p; fights measured on every frame, at most 128 s a video; every video deleted right after it was measured). New candidates came from the upload lists of 668 channels (`chan.py`) and 504 more searches (`small.py`). Up to 300 videos a kit.

| | study 23 | now |
|---|---|---|
| videos | 1,305 | 3,238 |
| frames of fights | 3.6 m | 9.1 m |
| minutes of fights | 2,007 | 5,042 |
| marked hits | 32,830 | 79,526 |

Not used: 120 without a fight, 90 without a readable hotbar, 34 that could not be downloaded. 300 videos: sword, uhc, nethpot, mace, crystal; smp 290, spear 283, cart 262, diamondsmp 228, pot 211, axe 204, creeper 98, trident 72, debuff 64, bow 26 (no more candidates that fit).

**Items.** `meas.c` keeps one picture of hotbar and offhand a fight (median of one picture a second). A small conv net (`icons.py`, 36 classes) names the item in a slot. It learned from 301 hotbars read by eye (`labels/`; `??` = not readable, left out). Checks:
- Videos left out of the training (4 parts): 90.7% of the slots right, 97.6% where it is more than 70% sure (84% of the slots). Two thirds of these videos were picked because they were hard.
- Randomly drawn videos before they were labelled: 90%, 92% and 99% right in three rounds (419, 604, 171 slots). The reader saw the guess while labelling, so these are a little too good.
- Only the 1,933 new videos have the picture; 1,751 of them could be used (661 of 11,423 fights cut off at the edge, 749 not clear). Bow (4), trident (10), creeper (12) and debuff (22) are too few to say anything.
- Weak spots: sword or spear, obsidian or anchor, pickaxe or axe, healing or other potion. "Empty hand" in the sword kit (12%) is mostly the slot number read wrongly.

`items.js` joins the items with the slot in use on every frame -> `items.txt`: contents of the hotbar, offhand, time each item is held, what is held at a marked hit, changes around a hit. `more.txt`: camera, aim, slot changes and jumps around a hit. `report.txt`, `tiers.txt`: as in study 23.

**Results**
- The numbers of study 23 hold with 2.5 times the videos: sword and axe kits hit from 2.20 blocks (middle half 1.99-2.46), aim 3.3 degrees off, on the body 83%. Tier 1, 2 and 3 again do not differ (253 / 453 / 797 videos: 2.24 / 2.15 / 2.20 blocks; 3.3 / 3.6 / 3.3 degrees; 83 / 84 / 83%).
- Weapon at a marked hit: mace kit sword 38%, mace 28%; spear kit sword 22%, mace 17%, spear 17%; axe kit axe 54%, sword 29%; diamondsmp axe 20%, uhc 14%, smp 9%, the rest mostly sword.
- The mace is taken for one hit: sword, mace, sword is the most common pattern around a hit (6.6%), and a mace is held for 0.17 s (median). The same with the axe in smp, uhc (3.8% each) and diamondsmp (4.3%).
- Offhand: totem in crystal (93%), mace (90%), cart (84%), spear (81%); shield in diamondsmp (91%), smp (83%), axe (81%), uhc (78%); golden apples in nethpot (87%).
- Blocks and pearls are in the hand for 0.10-0.17 s (median), crystals 0.33 s.

Hits are still marked only in part (study 22: 45% of the hits, 44% of the marks are hits), so shares around a hit are diluted by marks that are none. Not measured: damage, clicks, keys, arm swings, combos.

These labels are for description. They feed no prior and no reward.
