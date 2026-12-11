# Repository-wide Instructions for Coding Agents

## Project identity
- Repository: `hoyeon-lyu/PracticeKit-Client`
- This repository contains a Prism Launcher-based C++/Qt client and an embedded Minecraft Fabric mod.
- The PvP bot and its learning/evaluation system live in `practicekit-mod/`.
- Current handoff baseline: PracticeKit mod **2.8.9**, commit `e747e4f` (`e747e4f33417553086f8f81d7abf4fbdee08f7bc`).
- This is a handoff snapshot, not proof that the remote default branch has not advanced. Check `git status`, `git log`, and the checked-out commit before editing.

## Working scope
- Unless the task explicitly concerns the launcher/client, work only in `practicekit-mod/`.
- Before editing, inspect the root and `practicekit-mod/` instructions, `git status --short`, current branch, and recent commits.
- Never overwrite, discard, or reformat unrelated user changes.
- Do not commit, push, merge, reset, or switch branches without explicit user approval.
- Prefer a focused feature branch for every nontrivial change.

## Critical behavioral invariants
Do not change these without explicit approval:
- Intent option duration / decision timing.
- Reward definition, reward attribution, and when rewards are credited.
- SMDP return calculation, discount exponent, executed-tick accounting, and terminal bootstrap behavior.
- Q-learning update rule, learning rate, action masks, and exploration schedule.
- Policy RNG behavior or RNG draw count. Instrumentation must not consume extra random values or alter decisions.
- Regular PracticeBot behavior. Evaluation/trainer-only facilities must remain restricted to their experiment-bot tags/settings.

When a proposed change may affect any invariant, stop and explain the possible behavioral impact before editing.

## Build and compatibility
- Java toolchain: JDK 25 (the mod's Gradle build targets Java 25).
- Minecraft 26.2 build, from `practicekit-mod/`:
  `./gradlew build`
- Minecraft 26.3 build, from `practicekit-mod/`:
  `./build263.sh`
- `build263.sh` creates/refreshes `practicekit-mod/build263/` from shared `src/`, replaces the version-specific `Compat.java`, then runs a separate Gradle build.
- Shared Java source changes should be checked against both 26.2 and 26.3 unless the change is explicitly version-specific.
- The current Gradle CI workflow under `practicekit-mod/.github/workflows/build.yml` builds 26.2. Do not assume CI also validates 26.3.

## Test-cost policy
- Do not launch Minecraft, trainer sessions, or long evaluation batches unless explicitly requested.
- Never run hundreds of PvP rounds as part of an ordinary code change.
- Documentation-only changes normally need no game build.
- Instrumentation-only changes: build affected versions; run a short smoke test only when runtime hooks or serialization changed.
- Behavior changes: build both versions, then run a small targeted smoke test before proposing any larger evaluation.
- Learning/policy comparisons require a separately approved experiment plan, fixed model hashes, fixed arena/kit/level, balanced sides, and a recorded manifest.
- Keep code-change verification separate from performance evaluation.

## Instrumentation rules
- Telemetry must be observational: no extra RNG draws, no input mutation, no changed update timing.
- Clearly distinguish decisions, option starts/ends, execution ticks, wall ticks, and rewards.
- Preserve raw JSONL data; derive summaries in separate scripts.
- Validate counter identities and aggregation scopes before interpreting percentages.

## Experiment safety and reproducibility
- Never run `/practicebot eval train` in a normal world. The trainer platform changes blocks and does not restore them; use a disposable experiment world.
- Back up the world before training/evaluation that changes world state or model files.
- Record commit, Minecraft version, kit, arena, policy, model hash, tracker status, round count, side allocation, TPS, and relevant settings.
- Keep data from different arenas or materially different evaluation conditions separate; do not pool them without an explicit statistical justification.
- Do not silently replace missing/unknown measurements with inferred values.

## Completion report
For every task, report:
1. Files inspected and changed.
2. Exact behavioral changes (or explicitly say “no behavior change intended”).
3. Commands run and their exit status.
4. 26.2 and 26.3 build/test status separately.
5. Tests not run and why.
6. Remaining risks / assumptions.
7. Approximate elapsed time by stage.
8. A concise `git diff --stat` and notable diff summary.
