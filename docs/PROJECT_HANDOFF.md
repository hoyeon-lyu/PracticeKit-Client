# PracticeKit Project Handoff

Last prepared: 2026-12-11 (Asia/Seoul)

## 1. What this project is

`PracticeKit-Client` is a personal Minecraft launcher/client based on Prism Launcher. It contains a Fabric mod, `practicekit-mod`, with Minecraft PvP practice bots, kits, battlefield instances, combat tactics, instrumentation, and learning/evaluation systems.

For the current AI-assisted development work, the main focus is `practicekit-mod/`, not the full C++/Qt launcher.

Repository: https://github.com/hoyeon-lyu/PracticeKit-Client
Handoff baseline: PracticeKit 2.8.9, commit `e747e4f33417553086f8f81d7abf4fbdee08f7bc`.

Treat this as the latest baseline confirmed in the conversation. Before working, check the actual local checkout and remote default branch; do not assume this commit is still HEAD.

## 2. Build environment

- macOS development environment.
- JDK 25 is required by the mod build.
- Build Minecraft 26.2 from `practicekit-mod/`:
  `./gradlew build`
- Build Minecraft 26.3 from `practicekit-mod/`:
  `./build263.sh`
- 26.2 uses the normal Gradle project. `build263.sh` stages a separate build directory from shared sources and substitutes the 26.3 compatibility class/dependency versions.
- The checked-in mod CI workflow builds 26.2. It should not be treated as proof that 26.3 compiles.

## 3. Relevant code map

| File | Responsibility |
|---|---|
| `BotBrain.java` | Main bot behavior and per-tick behavior ordering |
| `BotSettings.java` | Bot settings and NBT/configuration |
| `BotTargets.java` | Target selection |
| `Learner.java` | Intent Q-learning, model loading/saving, evaluation variants |
| `MoveLearner.java` | Footwork Q-learning, human prior, gating/confidence |
| `OptionClock.java` | SMDP option clock and executed-tick timing |
| `IntentMask.java` | Legal/allowed Intent actions |
| `PolicyRng.java` | Separate policy RNG domains |
| `HumanWatch.java` | Human movement observation and prior generation |
| `Instrument.java` | Instrumentation and JSONL records |
| `InstrumentCommands.java` | Commands for instrumentation, snapshots and exports |
| `EvalRunner.java` | Evaluation/trainer setup, arena/round management |
| `Farming.java` | Ordinary bot farming and Player Tracker acquisition |
| `nav/Walker.java`, `nav/Nav.java`, `nav/Breakout.java` | Navigation/pathfinding |
| `MaceTactic.java`, `CrystalTactic.java`, `CartTactic.java`, `TridentTactic.java`, `UhcTactic.java` | Kit tactics |

## 4. Conceptual architecture

The bot is not a single end-to-end neural policy. Most low-level mechanics and kit-specific actions remain hand-coded. Learning is used for selected high-level Intent and Footwork decisions.

- Intent chooses a combat stance/approach policy.
- Footwork chooses movement behavior under the current context and action mask.
- Kit tactics, aiming, hit timing, healing, item handling, navigation and many special mechanics remain code-driven.
- HumanWatch-derived priors and self-play Q values are separate sources of policy information.
- The 2.8.x learner uses SMDP-style options. Learning time and discounted option reward are based on executed ticks; wall ticks and controller takeovers must not be silently treated as executed learning time.

Do not change reward, option timing, discounting, action masks, Q update rules, or policy RNG without explicit design approval.

## 5. Current experiment tools and models (2.8.9)

Reported commands/features include:
- Frozen learning and model snapshot/export workflows.
- `/practicebot eval` model variants and round execution.
- `zero-q-of`: Intent and Footwork Q removed while non-Q prior/count/rhythm information is preserved.
- `zero-q-intent-of`: Intent Q removed, Footwork Q retained.
- `zero-q-foot-of`: Footwork Q removed, Intent Q retained.
- `learned`: both Q layers retained.
- Experiment A/B bots and trainer bots receive a Player Tracker at spawn. Preload success is recorded. Ordinary PracticeBot farming and followRange were not changed.

Every comparison should use variants derived from the same snapshot and verify hashes per round.

## 6. Findings to preserve

### 6.1 Mace learned Q performance

Older Mace evaluation (different arena, tracker not preloaded):
- 130 rounds each for `zero-q-of` and `learned`.
- `zero-q-of` score 0.469; `learned` score 0.485.
- Difference +0.015, 95% CI [-0.074, +0.105], Welch p=0.736, permutation p=0.796.
- No evidence of a performance difference in that test.

Newer 2.8.9 tracker-preloaded arena pilot:
- 30 rounds per condition, new barrier arena.
- `zero-q-of`: 13 wins / 8 losses / 9 draws; score 0.583.
- `learned`: 12 wins / 8 losses / 10 draws; score 0.567.
- `nolearn`: 6 wins / 13 losses / 11 draws; score 0.383.
- `learned - zero-q-of`: -0.017, Welch p=0.876, permutation p=1.000.
- This is a small pilot. It does not establish that learning has no value generally; it says this trained model did not show an advantage in this setup/sample.
- Do not pool results from different arenas or tracker conditions.

### 6.2 Q policy influence (2.8.9 pilot)
- Intent: 431 decisions; Q row nonzero 100%; mean TV between Q policy and Q=0 policy 0.711; Q-greedy pick rate 95.1%.
- Footwork: 510 decisions; learning gate passed 34.3%; TV conditional on gate 0.512; sum(TV)/all decisions 0.176; argmax(Q) differed from argmax(Q=0) in 91.4% of gated decisions.
- TV compares probability distributions. It is not the same as the realized action mismatch rate.
- The Q layers can materially alter action-selection distributions, but the reported Mace evaluations have not demonstrated a corresponding performance gain.

### 6.3 Remaining arena issue
- Long-distance Farming stalls were resolved by preloading Player Trackers for experiment bots.
- Wall overlap after teleport/ender-pearl landing remained unresolved in the 2.8.9 baseline.
- In the pilot, all 12 rounds with 60 seconds of no movement were associated with a bot stuck overlapping a barrier wall after teleport.
- 2.8.9 did not include the proposed evaluation-only wall-recovery safeguard. Do not assume it exists in the baseline.
- Keep Barrier arena walls unless a separate design decision changes them. Prefer an evaluation-only, symmetric, collision-safe recovery proposal that does not alter regular bot behavior.

### 6.4 Layer isolation

Per-layer Q-zero models were added so later evaluation can separate:
- Intent Q contribution.
- Footwork Q contribution.
- Interaction between the two layers.

A 2x2 comparison (`zero-q-of`, `zero-q-intent-of`, `zero-q-foot-of`, `learned`) was proposed, but the full main evaluation had not yet been completed as of this handoff.

## 7. Current next-step recommendation

1. Preserve the 2.8.9 baseline and all world/model/experiment data.
2. Inspect whether the evaluation-only teleport wall recovery was implemented after 2.8.9. If not, design and implement it as an isolated experiment-only safeguard.
3. Reproduce the previous wall-entry cases and verify recovery symmetry for A/B.
4. Run a small pilot before any large evaluation.
5. If arena integrity is acceptable, run the four-policy layer-isolation experiment using the exact same trained snapshot and hashes.
6. Do not increase Mace self-play hours blindly. Use evaluation evidence and state/action coverage to decide what to collect.
7. Continue the planned YouTube video work as a separate data pipeline: audio-event candidate detection, sparse-frame scan, dense event-window analysis, manually supplied markers, and structured human-action observations. Do not turn video observations directly into Q-learning rewards; initially consider them as a behavior prior / imitation dataset.

## 8. Data and save preservation

Before switching tools or changing code, back up:
- Git repository including `.git` history and uncommitted work.
- Minecraft world saves used for training/evaluation.
- World-level learning/model files, snapshots, exported JSONL and experiment manifests.
- Any separate ZIP bundles containing results or build outputs.

Do not commit world saves, personal data, huge raw logs, or generated build directories unless intentionally required. Keep source, analysis scripts, and compact reports under version control; keep raw experiment data in a separately backed-up location.

## 9. Tool roles after migration

- ChatGPT: design discussion, review of source/diffs, debugging hypotheses, experiment/statistics interpretation, task specification.
- Codex CLI: local repository exploration, focused code edits, builds and tests, local diff review.
- IntelliJ IDEA: manual navigation, Java debugging, Gradle tasks, local runtime inspection.
- Git / GitHub: branches, diffs, checkpoints, CI, issue tracking.
- Python: deterministic JSONL parsing, validation, statistics and report generation.
- FFmpeg (later): audio extraction, timestamps, clipping and sparse/dense frame extraction for PvP videos.
- OpenCV (later): image/frame processing once the video-analysis pipeline needs it.
- Claude: optional fallback for complex implementation or an independent second opinion; not the default worker.

## 10. Source of truth

The Git repository and actual model/data files are the source of truth. This handoff is a compact operational guide based on the 2.8.9 snapshot and reported experiments. Re-open the current code before changing behavior; do not infer that reported behavior is still present in a later commit.
