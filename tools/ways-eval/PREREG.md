# 2.8.16 trial - written before the runs (2026-12-26 00:15 KST)

Kits are judged one by one, never pooled. World `SwordEval`, 26.2, tables q1-q3 frozen, 4 arenas x 8 rounds a setting and block, 3 blocks = 96 rounds a setting (120 ticks a second if the machine keeps up).
Opponent: the coded bot without learning; where it says "presses", the coded bot that always goes close for crits (`waysb 30 0 2`).

| setting | kit | A |
|---|---|---|
| Snew | onlysword | 2.8.15 dive + floor 2.0 + retreat limit 3 |
| Scur | onlysword | 2.8.15 dive |
| Dnew | diamond_pot | coded footwork + crits while they stay on it + retreat limit 3 |
| Dold | diamond_pot | coded footwork |
| Dnewp / Doldp | diamond_pot | the same two against the presser |
| Nnew / Nold | netherite_pot | the same as Dnew / Dold |

Questions
1. onlysword: are long retreats (over 6 blocks by own steps) gone, and is the win score not worse by more than 0.10?
2. pots: does the way switch cost anything against a bot that keeps its distance, and does it help against one that presses?
   Measure: dealt / taken a minute (win score of a pot fight is all or nothing: small leads decide it), share of crits, win score.
Kept if: 1 yes and the win score's interval against Scur does not lie wholly under -0.10; 2 dealt/taken not lower by more than 5% in Dnew and Nnew.

Already known from pilots of 16 rounds (pa-pd), not used again as evidence for: combo at the edge 0/16, always crits 0/15, always dive 0/16 on diamond_pot, coded against itself 0.44.

## Second trial (written 01:20, before its runs)

The first trial was stopped after 2 of 3 blocks (64 rounds a setting), because of what it showed: the "presser" (coded footwork, crits always, with no
sprint from the crit jump to the hit) beat both Dnew and Dold about 88 to 12. The coded bot jumps for crits but starts to sprint again in the air, which
cancels them. So the rule for pots is turned round: clean crits are the rule, combo hits only while the opponent flies back from our hits unanswered.
Changed after the first data were seen, so these settings are judged on new rounds only (tag `wf`), 4 arenas x 8 rounds x 2 blocks = 64 a setting, against the coded bot.

| setting | kit | A |
|---|---|---|
| D1 / N1 | diamond_pot / netherite_pot | mode 1: clean crits, combo while they fly back, retreat limit 3 |
| D2 / N2 | the same kits | mode 2: always clean crits, retreat limit 3 |
| S5 | onlysword | 2.8.15 dive + floor 2 + retreat limit 3 + mode 5 (no sprint from a crit jump to its hit) |
| S0 | onlysword | the same without mode 5 |

Kept if better than the coded bot (interval over 0.5) for pots; mode 1 rather than 2 when it is not worse by more than 0.10 (the user wants both ways);
mode 5 for the sword only if its win score is higher than S0's.

## Third trial (written 01:50, before its runs; tag `wg`)

After one block of the second (32 rounds a setting): D2 0.69, D1 0.56 with 84% combo hits (four ticks after a hit they nearly always fly, so mode 1 hardly
used crits); S5 0.56 and S0 0.56, against 0.73 for the same sword setting in the first trial and 0.87 for 2.8.15. So the retreat limit and / or the floor cost
the sword wins. New rounds for: mode 1 with combo only after two unanswered hits (D1), always crits (D2), and the sword with limit 3 / 5 and floor 0 / 2.
4 arenas x 12 rounds x 2 blocks = 96 a setting, against the coded bot.
Chosen: for the sword the setting with the highest win score among those with less than 0.2 retreats a minute over 6 blocks; for pots mode 1 if within 0.10 of mode 2 and over 0.5.

## Fourth trial (written 02:15, before its runs; tag `wh`)

Video study 26 (critfit.py): players with the sword kit land about 36-40% of their hits as crits; the bot 5-11%. The clean crits that helped the pots were
never tried with the sword. onlysword, dive + floor 2 + limit 3: mode 2 (SC2, always clean crits near), mode 1 (SC1, both ways); and netherite_pot mode 1 as it
is now (N1). 4 arenas x 12 rounds x 2 blocks (N1: 1 block), against the coded bot. A sword mode is taken only if its win score is above S32's of the third trial
and its interval lies over 0.5.

## Last check (written 03:00; tag `wj`)

By the rules above: pots mode 2 (D2 is 0.156 over D1), onlysword as S32. netherite_pot mode 2 had only 32 rounds: 48 more. Kept if the two trials together stay over 0.5 with their interval.
(N1 of the fourth trial was stopped: mode 1 was already out.)

## After the last check (written 03:15; tag `wk`)

A look at the normal bot against a player who stands still: mode 2 lands 0-4% crits there, mode 0 11-27%. From the edge of its reach the jump takes the bot out of range until it has
landed. In the bot fights this did not show, as the opponent comes in. New mode 6: mode 2, and it steps in from the crit jump on.
diamond_pot and netherite_pot, mode 6, 4 arenas x 12 rounds (1 block each, 48), against the coded bot; and the standing player, 3 x 45 s a mode.
Taken instead of mode 2 if its crits against the standing player are above mode 0's and its win score on diamond_pot is not lower than mode 2's 0.74 by more than 0.10.

Outcome: D6 0.13 (47 rounds): out. (N6 not played.) Instead mode 2 steps in only while the opponent has stood still for half a second. Tag `wl`: diamond_pot mode 2 again,
48 rounds, must stay within 0.10 of 0.74, and the standing player, 3 x 45 s a mode, must see more crits than with mode 0.
