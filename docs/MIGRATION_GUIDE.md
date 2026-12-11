# Claude → Codex / Local Tooling Migration Guide

## Goal

Move routine development away from expensive long-running Claude sessions. Use Codex for focused local edits, keep ChatGPT for planning/review, and move deterministic builds and experiment statistics into local tools/scripts.

## A. Back up before changing tools

1. Make a full copy of the repository, including `.git`.
2. Check and preserve uncommitted work: `git status --short`.
3. Back up relevant Minecraft world saves. The learning models and experiment artifacts are world-specific.
4. Back up the 2.8.9 ZIP and any raw JSONL, snapshots, manifests, and stats outputs.
5. Record the current commit and model hash in a note.

Do not clean Gradle caches or delete build directories as an initial “cleanup”. They can save rebuild time.

## B. Recommended minimal toolset

| Tool | Use | Recommendation |
|---|---|---|
| Codex CLI | Local code exploration, edits, builds, review | Primary coding agent |
| IntelliJ IDEA | Java navigation, debugging, Gradle, manual edits | Keep as the main IDE |
| Git CLI or GitHub Desktop | Branches, diff, revert, commit | Use whichever is more comfortable |
| Python 3 | JSONL validation, statistics, charts, reports | Automate once, reuse often |
| FFmpeg | Extract audio/video segments and frames | Add when video-analysis work begins |
| OpenCV | Frame/object/motion processing | Optional later; not needed for initial setup |

Avoid installing several AI coding agents at once. They add configuration overhead and often duplicate the same model/API costs. Do not use an API key for Codex unless you intentionally want separate API billing; sign in with the existing ChatGPT account and check the account's usage page.

## C. Install and start Codex on macOS

Official docs: https://learn.chatgpt.com/docs/cli

Homebrew option:

```bash
brew install --cask codex
```

Official standalone installer:

```bash
curl -fsSL https://chatgpt.com/codex/install.sh | sh
```

Then:

```bash
cd /path/to/PracticeKit-Client
codex
```

Sign in with the ChatGPT account rather than an API key if you want to use the plan-included allowance. Codex is currently listed as available on Free and Go as well as paid plans, but usage limits vary. Codex Cloud is not included with Free/Go; use the local CLI for this workflow.

Useful first-session commands:

```text
/status       # active model, permissions, writable roots, usage/context
/permissions # keep approvals enabled; avoid unrestricted execution
/model       # choose the model/reasoning level available to the account
/init         # scaffold AGENTS.md (then edit it to match project rules)
/review       # inspect changes after edits
/diff         # show working-tree diff
/usage        # inspect Codex usage, when available
```

Do not start with automatic “do everything” permissions. Keep file edits and shell commands reviewable. Never use `--yolo` or equivalent unrestricted mode in this repository.

### Import from Claude

Codex has `/import` for supported Claude Code or Cursor setup, project files, and recent chats. It can look for up to 50 chats from the last 30 days. This is specifically for supported Claude Code/Cursor local artifacts; it does not mean every ordinary Claude.ai web conversation can be imported automatically.

If the previous work was done in Claude Code on the same machine, try `/import` and inspect what it proposes to copy. Do not import blindly: review generated files and merge only relevant instructions. The handoff files in this package remain the canonical project context.

## D. Add project instructions

Copy:
- `AGENTS.md` to the repository root.
- `practicekit-mod_AGENTS.md` to `practicekit-mod/AGENTS.md`.
- `PROJECT_HANDOFF.md` to `docs/PROJECT_HANDOFF.md` (create `docs/` if needed).

Then ask Codex to read those files and explain the current project before asking it to edit anything.

## E. First Codex session: read-only orientation

Start with this prompt:

```text
Read the repository instructions (AGENTS.md and practicekit-mod/AGENTS.md) and docs/PROJECT_HANDOFF.md.
Do not edit files or run Minecraft.

Inspect the current Git state and compare it with the documented 2.8.9 baseline.
Report:
1. current commit and uncommitted changes;
2. whether the current source still contains the described Intent/Footwork Q controls;
3. whether an evaluation-only teleport/wall recovery has been implemented since 2.8.9;
4. the exact 26.2 and 26.3 build commands;
5. the next smallest safe task.
Do not make changes.
```

This read-only pass prevents Codex from treating a stale handoff as current truth.

## F. Day-to-day task loop

1. Discuss the problem and intended behavior with ChatGPT.
2. Agree on one small, bounded task.
3. Create a branch or Git checkpoint.
4. Ask Codex to inspect first and propose a plan; only then permit edits.
5. Run the correct builds.
6. Inspect `git diff` and ask Codex `/review`.
7. Have ChatGPT review the relevant diff or source if the change affects AI behavior, reward, timing, RNG, target selection, persistence, or evaluation semantics.
8. Run a short in-game smoke test yourself when needed.
9. Commit only after approval.
10. Long evaluations are separate jobs, not part of the implementation task.

## G. Cost-saving test policy

| Change type | Routine validation |
|---|---|
| Documentation only | Markdown review; usually no game test |
| JSONL/statistics script | Run on known sample files and validate totals |
| Telemetry-only source change | Build 26.2 + 26.3 if shared; brief smoke test if runtime hook/serialization changed |
| Ordinary behavior change | Both builds + targeted 1–5 round smoke test |
| Learning/reward/option/RNG change | Stop for design review; never change under a routine bug-fix task |
| Performance evaluation | Separate approved protocol, fixed snapshots/hashes, arena, side balance and manifest |

Do not repeat 100+ round comparisons for telemetry-only or documentation-only commits.

## H. Use Python instead of an AI agent for statistics

The routine report script should parse round JSONL and calculate:
- W/L/D and per-round score in `{0, 0.5, 1}`;
- sample mean, sample standard deviation, and confidence interval;
- Welch comparison and permutation test when appropriate;
- final HP differential;
- side balance and side-specific score;
- TPS and round duration;
- no-movement, no-HP-change, out-of-range and wall-stuck events;
- policy influence summaries and per-layer Q update counts;
- model hash / arena / tracker-preload / kit manifest consistency.

Validate input invariants before reporting: expected round count, duplicate/missing round IDs, model hashes, policy labels, side allocation, tracker-preload flags, and consistent arena metadata. Keep raw input JSONL unchanged; write derived CSV/Markdown summaries to a separate output folder.

Use ChatGPT only for interpreting the validated output and deciding what experiment is worth running next.

## I. Video-analysis pipeline (later phase)

Do not add this to the initial migration. When ready:
1. FFmpeg extracts audio and sparse frames.
2. Audio event detection creates candidate timestamps (e.g. mace hit, crystal/TNT-cart explosion).
3. Sparse frames identify interesting intervals.
4. Dense frame extraction is run only around candidate events.
5. User markers correct ambiguous events.
6. Python stores structured observations with confidence and `unknown` values when uncertain.
7. ChatGPT analyzes selected clips/frames and proposes behavior categories.

Keep observed behavior separate from inferred intent. Video behavior is suitable initially for a human action prior / imitation dataset, not automatically as a Q-learning reward.

## J. Reusable task request template

```text
Task:
[one precise behavior or bug]

Before editing:
- inspect relevant implementation and callers;
- report the expected behavior and possible side effects;
- identify whether regular bots or experiment bots are affected.

Allowed scope:
[files/classes]

Must not change:
- Intent timing;
- reward or reward attribution;
- SMDP return/discount/Q update;
- policy RNG draw count;
- unrelated regular PracticeBot behavior.

Validation:
- build 26.2;
- build 26.3 if shared source is changed;
- no long Minecraft evaluation unless separately requested.

Finish with:
- files changed;
- behavior changed / unchanged;
- commands and results;
- tests not run;
- diff summary;
- elapsed time by stage.
```

## Official references
- Codex CLI guide: https://learn.chatgpt.com/docs/cli
- Codex with ChatGPT plans: https://help.openai.com/ko-kr/articles/11369540-using-codex-with-your-chatgpt-plan
- Codex developer commands (including `/import`, `/permissions`, `/review`, `/usage`): https://learn.chatgpt.com/docs/developer-commands?surface=cli
- Repository: https://github.com/hoyeon-lyu/PracticeKit-Client
