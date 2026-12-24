# Sword duels on YouTube against the bot: distance

Video 7nHQw1zcV84 (one player's view, about ten opponents of all tiers, 640x360). Two measures:
* his reach display: 401 readings, 371 hits usable. Read by eye from cleaned-up crops (vals.py). A template check against the other
  readings of the same digit gave the same first digit in 99% and the same second digit in 82%.
* the opponent's height in pixels (diamond armour colour, size.py), turned into a distance with the reach display (rank correlation .48 at
  the best lag of 2 frames; one hit is off by about .4 blocks, so only medians mean something).
Bot: SwordMeasure, 12 game minutes of level 900 pairs on the practice bot's own model, 2.8.14, steering intents on.

| | players | bot |
|---|---|---|
| reach at a hit, middle half | 1.87 - 2.70 (median 2.33) | 2.84 - 2.95 (median 2.90) |
| hits from below 1.5 blocks | 14% | 1% |
| time within 3 blocks | 33% | 7% |
| distance 0.2 s after a hit | 2.4 | 3.6 |
| time between hits, median | 1.3 s | 1.45 s |

The bot fights at the very edge of its reach nearly all the time; the players go in deep and come out again. The display gives the distance to
the point aimed at, the bot's number the nearest point of the hitbox, so the players' real numbers are lower still.
Limits: successful hits only, one player, an edited video, 3.0 is the top of the display, network delay. Not a prior, not a reward.

Mace (8qqwN5AoIx8), by eye from frames every 0.25-0.5 s, two fights: against ColinVenom (1:58-3:44) the player is in the air much of the
time (elytra, pearls, dives) with long stretches on the ground; against ruben9307 (13:02-14:15) he stays on the ground, answers with
wind charges and sword hits, and goes up once at the end, while the opponent goes up about every 2-4 seconds. So staying on the ground is a
real choice for a good player. Two fights show that it happens, not that it is better.

YouTube refused further downloads with a sign-in check, so there are only the videos fetched earlier.
