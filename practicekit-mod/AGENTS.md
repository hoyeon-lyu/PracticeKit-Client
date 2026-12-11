# PracticeKit Mod Instructions

These instructions apply to `practicekit-mod/`. Keep this file as `practicekit-mod/AGENTS.md` when copying it into the repository.

## Module overview
- Fabric Minecraft mod for 26.2 and 26.3.
- Java 25, Fabric Loom, Gradle.
- Main shared Java source: `src/main/java/kr/hoyeon/practicekit/`.
- Client-specific source is in the corresponding client source set.
- Version-specific compatibility source: `versions/26.3/Compat.java`; `build263.sh` stages a separate 26.3 build.

## Bot architecture map
- `bot/BotBrain.java`: main per-tick behavior orchestration, movement/combat flow, controller takeovers.
- `bot/BotSettings.java`: bot configuration and persisted settings.
- `bot/BotTargets.java`: target selection and target-mode behavior.
- `bot/Learner.java`: Intent Q-learning and model persistence/evaluation model operations.
- `bot/MoveLearner.java`: Footwork Q-learning, human prior, confidence/gating, action selection.
- `bot/OptionClock.java`: SMDP option timing and executed-tick accounting.
- `bot/IntentMask.java`: allowed Intent actions and action constraints.
- `bot/PolicyRng.java`: policy random-number streams; do not merge with gameplay or instrumentation randomness.
- `bot/HumanWatch.java`: observes human movement and derives human movement prior/statistics.
- `bot/Instrument.java`, `InstrumentCommands.java`: JSONL telemetry, snapshots, export and instrumentation commands.
- `bot/EvalRunner.java`: evaluation/trainer orchestration, arena setup/reset, round records and experiment bots.
- `bot/Farming.java`: resource gathering and tracker acquisition for ordinary bots.
- `bot/nav/Walker.java`, `Nav.java`, `Breakout.java`: navigation, movement pathing, obstacle/breakout behavior.
- `bot/*Tactic.java`, `KitTactics.java`, `Mobility.java`, `Mending.java`, `Supplies.java`: kit-specific and shared tactical systems.

## Learning architecture (handoff context)
- Most combat mechanics and kit tactics are rule-based. Learning controls selected high-level Intent and Footwork decisions; it does not replace aiming, hit timing, item execution, or all kit tactics.
- Intent and Footwork are separate learning layers. Do not assume a change to one layer has no effect on the other's opportunities or execution.
- The current design uses SMDP-style option returns based on executed ticks, not raw wall-clock duration. Controller takeovers and non-executed ticks must not silently become learning time/reward.
- Current reward concept in the project history: target health/absorption loss minus the bot's own health/absorption loss, credited over executed option ticks. Confirm current source before changing it.
- Historical hyperparameters from the 2.8.x design: Intent gamma 0.7 with period 10; Footwork gamma 0.6 with period 6. Verify source/configuration before relying on these values in a code change.
- HumanWatch-derived priors and learned Q values are distinct. Preserve this distinction in model comparisons.

## Current experiment controls
The 2.8.9 baseline reports these evaluation model operations:
- `zero-q-of`: Intent and Footwork Q zeroed; other prior/count/rhythm information retained.
- `zero-q-intent-of`: Intent Q zeroed, Footwork Q retained.
- `zero-q-foot-of`: Footwork Q zeroed, Intent Q retained.
Use models derived from the exact same snapshot for factorial comparisons. Verify hashes in every round record.

## Current baseline and unresolved items
- Baseline commit: `e747e4f33417553086f8f81d7abf4fbdee08f7bc` (PracticeKit 2.8.9).
- Long-distance experiment stall was addressed by preloading Player Trackers to evaluation A/B and trainer bots. Regular PracticeBot Farming and followRange were intentionally left unchanged.
- Barrier-wall overlap after teleport remains unresolved in the 2.8.9 handoff. Pilot evidence showed long no-movement rounds associated with bot bodies overlapping barrier collision blocks after teleport/pearl landing.
- Do not silently add wall recovery. An evaluation-only safeguard was proposed but had not been implemented in the 2.8.9 snapshot. Any recovery must be symmetric for A/B, constrained to a safe nearby position, and logged.
- 2.8.9's new-arena 30-round pilot did not show a learned-vs-zero-Q performance difference (reported score difference -0.017, p=0.876). This is not proof that all Q-learning is ineffective; it is evidence only for that model, kit, arena, and sample.
- A previous 130-round evaluation in a different arena also did not show a clear Mace improvement. Do not pool it with the tracker-preloaded new-arena pilot.
- Per-layer Q-zero models exist in the reported 2.8.9 baseline; use them to distinguish Intent and Footwork effects rather than only comparing both-on vs both-off.

## Experimental world safety
- `eval train` creates platforms and changes blocks; those blocks are not restored. Use a disposable world only.
- Evaluation arena restoration is not a full-world rollback. BlockEntity data and blocks/entities outside the saved/reset region may remain changed.
- Preserve world-level model files, snapshots, JSONL exports, and experiment manifests. Back up world saves before trainer/evaluation runs.

## Required workflow
1. Inspect relevant classes and call sites before editing.
2. State whether the proposed change affects ordinary bots, experiment bots, or both.
3. State whether the change can affect policy decisions, movement input, RNG, reward, option timing, model persistence, or telemetry.
4. Implement the smallest isolated patch.
5. Run `./gradlew build` for 26.2.
6. Run `./build263.sh` for 26.3 when shared Java source or compatibility-sensitive code changes.
7. Do not run long in-game evaluation unless explicitly requested.
8. Review `git diff` and report unverified behavior honestly.
