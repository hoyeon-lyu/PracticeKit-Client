# Sword: "always OPEN" beats the coded default; no learner needed

1152 rounds (288 a table), no timeouts or stalls. Bot A with the table against the coded bot without learning. Rules in PREREG.md.

| table | score | |
|---|---|---|
| always OPEN | .948 | [.920, .972] |
| averaged returns | .934 | [.903, .962] |
| as learned (constant step, bootstrap) | .802 | [.757, .847] |
| always MECH (coded default) | .757 | [.708, .806] |

PRIMARY averaged - MECH **+.177 [.122, .233]**, above 0 in 6 of 6 blocks: passed.
averaged - learned +.132 [.080, .188]; learned - MECH +.045 [-.021, .111]; averaged - OPEN -.014 [-.052, .024]: inside +-.10, practically the
same. So the value is in the one fixed intent, not in choosing by situation.

Limits: one opponent type (our own coded bot), level 900, one arena, sword kit only. It also takes the bot further from how people fight
(bots against each other, compare_bot_open.json / compare_bot_mech.json): time within 3 blocks 3% with OPEN, 8% with MECH, 33% for the
players in the video; one hit every 1.95 s, 1.25 s and 1.3 s. Regular practice bots are unchanged.
Two first tries were void (no arena floor; reused tags), see PREREG.md.
