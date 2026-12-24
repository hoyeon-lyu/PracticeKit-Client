# Mace openers: the choice matters, the situation does not (enough)

Two runs of 45 game minutes, 13,397 random picks (50 dropped, no failed start), 216 fights. Rules in PREREG.md.

| | both runs | run 1 | run 2 |
|---|---|---|---|
| 1 opener matters (p < .01) | .0005 | .0075 | .0005 |
| 2 pick per state minus best fixed order | -.02 [-.15, .12] | -.27 | +.07 |

Rule 1 passes, rule 2 fails: **no learner**; the best fixed order is a candidate for a normal evaluation.

Health gained over the next 5 seconds compared with staying on the ground (95% interval, fights as units):
elytra +2.21 [1.43, 3.04], pearl +1.29 [.85, 1.78], wind charge launch +.26 [-.11, .62].
Counting a kill as 10 health changes nothing in this. The best orders found start with the pearl or the elytra; the launch comes after them.
Today's level 900 bot takes the elytra with about 30% and the near pearl with about 75% of its chances (a miss blocks it for a second), and
launches at every chance that is left (MaceTactic, times TECH_BOOST 1.2).

Limits: later openers were random too, both bots are the same level 900 bot, open 51 x 51 arena. Not measured: today's order itself.
