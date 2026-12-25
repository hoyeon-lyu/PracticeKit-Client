# Video study 26: 720p - who really moves, crits, and the three distances (2026-12-26)

300 videos (20 each of 15 kits) fetched whole in 720p, three stretches of 16 s each, 30 pictures a second; every video deleted after it was measured.
Kits are never pooled. The user's questions: can backing off, crits and the horizontal distance be seen after all? (Study 25 could not.)

## How

- `ego.py` / `ego.c`: **own steps over the ground.** About 400 corner points are followed from picture to picture. Floor points move with turn and step / eye height, everything
  else only with the turn and its nearness. Six unknowns a pair: turn, tilt, roll (the hurt tilt), step right / down / ahead. Text painted over the film is found (edges that never move) and left out.
  The pitch is found for a whole stretch as the chain that explains the floor best.
- With his own steps known, the change of the distance gives **the opponent's steps**. Box of the opponent + pitch give the horizontal distance, how high his feet are, and the straight distance from the eye to his box.
- `hitf.py`: which red flashes are real hits (looked at: the strict rule was right in 62 of 64; the wider one used here adds 56, of which 9 were creepers, left out, and about 5 of the other 47 wrong; the first rule was wrong in about 4 of 10 and its numbers were thrown away).
- `critfit.py`: **crits from the size of the health drops**, with weapon, armour, Protection and Strength II worked in. The losses it works with equal the game's own to 0.01 (0.98 / 1.67 sword, 2.07 / 3.44 pot, 2.06 / 3.39 netherite pot, plain / crit).

## Checked against the truth

| what | truth | result |
|---|---|---|
| own steps, rendered scene | known path | walking within 0.1-0.3 blocks/s, turn within 0.4 degrees, jumps seen |
| own path, real film | coordinates written on the screen (K5WvLJd-k5w) | 1.2 blocks off over 10 s in one stretch (path spread 4.1), 2.0 in the other |
| straight distance | reach written on the screen, 30 hits | bias 0.02 blocks, middle half -0.4 to +0.6: good for averages, not for one hit |
| opponent's speed | none written; his legs, measured apart (`legs.py`) | legs swing faster the faster he moves: 1.43, 1.95, 2.19, 2.36, 2.42 box heights a second at 0-1.5 .. 6-9 blocks/s; the right way round in 194 of 225 videos (weak inside one video, 0.23) |
| crit share from drops | simulated drops | within 2 points; fails when Strength and no Strength are mixed half and half in one case (0.28 read as 0.80) |

## Found (`hqrep.txt`, 95% over videos)

- **Backing off.** Players step away 8-19% of the time near the opponent, in stretches of about 1 block. More than 3 blocks in a row: sword 1.07 a minute (0.49-1.82), pot 0.41, netherite pot 0.08, trident 1.34, cart 2.20.
  More than 6 blocks: 0 seen in 20 sword videos, 0 to 0.45 a minute in the others. The rule "no endless retreat" is what good players do. (Stretches broken by lost pictures count as two, so long ones are somewhat under-counted.)
- **Crits, sword kit.** 36-40% of the hits taken are crits (middle half of the videos 26-50%). It rests on the usual kit (Protection III diamond, plain diamond sword); 1 is the most common drop in 240 of 258 videos, as that kit gives.
- **Distances at a hit** (medians, horizontal / straight): sword 2.63 / 2.35 (16 hits), pot 2.23 / 1.93 (18), netherite pot 1.98 / 1.69 (38), trident 2.30 / 2.00 (59). Few hits a kit: rough.
- Strength icon in view: diamondsmp and cart 50%, mace 75%, pot and netherite pot 40% of the videos.

## Tried and not usable

- Crits from the player's own fall at the hit: crit crosses showed at 2 of 8 falling hits and 12 of 40 others, dark hearts 71 against 70. An early look at 28 hits had shown twice as many hearts; it did not hold.
- Crits against us from the opponent's fall: health lost was the same falling or standing in most kits.
- Crit crosses themselves are plain to see, but only 9 of 64 videos show any (particles are mostly turned down), so they give no share.
- Crit share of the pot kits: the drops do not fit the assumed armour (3 is the most common drop in 108 of 166 pot videos); servers differ.
- Arm swing was measured but not checked against anything, so nothing is claimed from it. The cape and the attack timing were not measured.
