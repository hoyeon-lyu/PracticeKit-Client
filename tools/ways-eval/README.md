# Trials of 2.8.16: a way of fighting for each kit

`run.sh` plays them (disposable world `SwordEval`, four arenas), `analyse.py` prints a setting at a time, `export.py` one line a fight, `dmgtruth.py` the health a plain and a crit blow take.
`PREREG.md`: what was asked and what would count, written before each trial, with every change on the way. Results: `results-2026-12-26/` (`fights.csv`, one text a trial, `claude.md`, `gpt.md`).

In short, win score against the coded bot:

| kit | setting | fights | win score |
|---|---|---|---|
| onlysword | 2.8.15 | 96 | 0.87 (retreats over 6 blocks 1.63 a minute) |
| onlysword | + retreat limit 5 | 192 | 0.78 (0.58) |
| onlysword | + retreat limit 3 **(taken)** | 192 with floor | 0.70 (0.02) |
| onlysword | clean crits / both ways | 96 / 96 | 0.09 / 0.26 |
| diamond_pot | coded, the control | 64 | 0.36 (0.44 in a pilot; by its make 0.50) |
| diamond_pot | clean crits **(taken)** | 176 in three trials | 0.74 (0.69, 0.76, 0.73) |
| diamond_pot | clean crits, stepping in from every jump | 47 | 0.13 |
| diamond_pot | both ways | 96 | 0.60 |
| netherite_pot | clean crits **(taken)** | 80 | 0.58 (61 timeouts; takes 93-94, loses 85 a minute) |

The control should be 0.5; 0.36 [0.23, 0.48] is low. Side A keeps the learner's stage and was hit a little more (98.9 against 96.3 a minute); no reason was found. It makes the gain of the clean crits look larger from side A's own control, but they also win 0.86 of the fights from side B.

A player who stands still (`standing.txt`, 3 x 45 s a mode): crits 18% with clean crits, 19% without: no gain there. No human has played against 2.8.16 yet.
