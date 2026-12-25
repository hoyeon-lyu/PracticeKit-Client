# GPT's reading, and what a check of it against the numbers gave (2026-12-26)

GPT (ChatGPT, free plan) got the table of all settings with the wins of each block and the per-minute values, the meaning of every setting, the video numbers and the user's conditions, but not Claude's conclusions (`claude.md`, written before).

| GPT's claim | check |
|---|---|
| totals of wins (S32 70-26, S52 77-19, D2 73-23, SC2 9-87 ...) | right |
| each kit has another winning way; pots: mode 2 (D2, N2); sword: distance | right, the same as Claude's |
| the floor of 2 blocks has no proven effect | right: +0.026 [-0.062, +0.115] |
| "limit 3: far fewer retreats than real players", "limit 5 is nearer to them", so S52 | **wrong way round**: over 3 blocks the bot with limit 3 has 4.6 a minute, players 1.07; over 6 blocks limit 5 has 0.59, players 0. The main reason for S52 falls away |
| S52 is the best for the sword | not shown: +0.073 [-0.031, +0.167] over S32, and it keeps the long retreats the user calls bad manners |
| the price of the limit cannot be told, since the settings had different numbers of blocks | too careful: rates can be compared; -0.161 [-0.248, -0.062] for limit 3 |
| D2 was not defined | wrong, it was in the text |
| (left out) the 128 fights with the crit bot as the opponent | they show the same effect from the other side, 0.86 |
| next: opponents of other styles | taken over: every trial here is against one coded bot |
