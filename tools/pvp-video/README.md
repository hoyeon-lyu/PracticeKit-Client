# pvp-video — human PvP video analysis (behaviour-prior research, never reward)

Built 2026-12-18 by Claude, audited independently by Claude and GPT. Runs on the Mac VM
(ffmpeg, numpy, OpenCV); data stay in `~/Movies/pvp-research/study21/` (not in the repo).

| stage | script | output |
|---|---|---|
| 0 | `templates.npz` | spectral-shape templates of the real Minecraft sounds (damage_hit, player_attack strong/crit/knockback/weak/sweep, shield block, mace smash, explode, totem) |
| 1 | `detect.py <audio> <out.jsonl>` | onsets (spectral flux, robust z ≥ 6) + cosine similarity to each template class |
| 1b | `segments.py ev/ segs.tsv` | combat segments: ≥4 hit-class candidates (sim ≥ 0.85) within 4 s, padded 2 s |
| 2 | `frames.py <video> <out.npz> [start dur]`, `run_frames.sh` | per-frame (15 fps, 320×180) Farneback median flow, phase-correlation shift (yaw proxy), radial divergence (closing/backing), curl (roll), centre red fraction, cut metric |
| 3 | `events.py segs.tsv ev fr final.tsv obs.jsonl` | one observation per hit candidate with pre/post windows and an automatic label (dealt / taken / unclear / cut) |
| 4 | `aggregate.py obs.jsonl fr segs.tsv prior.json` | by-video bootstrap summaries (inter-hit interval, closing/backing shares, radial-flow trace around hits) |
| audit | `audit_sheets.py obs.jsonl vids out N seed` | contact sheets (t−0.30, 0, +0.15, +0.35 s) for blind labelling |

## Result of the first run (29 fight videos, 394 combat segments ≈ 64 min, 3941 observations)

Audit 1 (36 random observations) and audit 2 (30 observations labelled `dealt`), labelled blind by Claude and by GPT:

* rater agreement: audit 1 κ = 0.54 (4 classes), 0.75 (dealt vs other); audit 2 κ = 0.46 / 0.48
* precision of the automatic `dealt` label: 10/39 = 26 % against the two-rater consensus, 19/39 = 49 % against either rater
  (audit 2 alone 6/30, Wilson 95 % CI 10–37 %); about 40 % of random audit-1 events were not combat at all
  (lobbies, menus, intros, build battle)
* no single feature (red rise, cut, context, yaw, sound similarity) separates true from false positives on the audited events

**Verdict (Claude and GPT agree): the automatic labels must not feed any prior.** The radial-flow trend around
`dealt` events (slight closing before, backing off ≈ 0.4–1.0 s after; by-video CI barely excludes 0 at +0.5 s) and the
inter-hit interval (median 0.51 s overall; sword 0.68 s ≈ the 0.625 s cooldown) are reported as unverified.

## Next steps

1. Filter videos first: POV duels only (drop montages, build battle, intros); the fight list mixes genres.
2. A better `dealt` cue: the opponent's health number under the name tag (OCR) or the damage-indicator particles.
3. Audit stratified by class with more events (≥100) before estimating P(footwork | outcome, distance, Δt).
4. Any prior goes only through the existing human-prior mechanism of MoveLearner, weighted per video, validated on
   held-out videos; Intent Q, Footwork Q updates, reward, OptionClock/SMDP, masks and exploration stay unchanged.
