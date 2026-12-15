# PracticeKit Codex Bridge

A local MCP server that lets ChatGPT Desktop send tasks directly to the Codex agent operating on your local `PracticeKit-Client` checkout.

## What it does

The bridge exposes four MCP tools:

- `practicekit_bridge_info` — verifies the configured repository and shows local permissions.
- `practicekit_status` — reads the Git branch, latest commit, and working-tree status.
- `practicekit_codex_run` — starts a new Codex task and returns its report plus a `threadId`.
- `practicekit_codex_continue` — sends a follow-up to that same Codex thread.

This is a tool connection, not an autonomous background agent. ChatGPT decides when to call Codex, reads the result, and can call Codex again with a follow-up. The two agents do not run an unlimited unattended debate loop.

## Safety defaults

- The default mode is `read_only`.
- `workspace_write` is disabled unless `allowWorkspaceWrite` is explicitly set to `true` in `bridge.config.json`.
- `danger-full-access` is never exposed.
- Network access is disabled for Codex turns started by this bridge.
- The working directory is fixed to the configured Git repository root; callers cannot pass arbitrary paths or shell commands.
- Codex is instructed not to commit, push, launch Minecraft, or run destructive cleanup commands.
- Only one Codex task may run at a time.
- This server disables its own MCP entry in the Codex subprocess to avoid recursive bridge calls. ChatGPT Desktop and Codex share MCP configuration on the same Codex host.

The bridge still gives Codex the permissions of the local user within the selected sandbox. Keep a backup and inspect diffs before accepting code changes.

## Requirements

- macOS (this bundle is configured for a local STDIO MCP process)
- Node.js 20 or later
- ChatGPT Desktop app with MCP server settings
- Codex access configured on this computer. The bridge uses the local Codex SDK/runtime and existing Codex sign-in; it does not require a separate OpenAI API key.
- A local Git checkout of `PracticeKit-Client`

Codex usage remains subject to the signed-in account's plan and usage limits.

## Install

1. Extract this folder somewhere stable, for example `~/Tools/practicekit-codex-bridge`. Do not place it inside `practicekit-mod/build263/`.
2. Open Terminal and enter the extracted folder:

   ```bash
   cd ~/Tools/practicekit-codex-bridge
   ```

3. Install dependencies:

   ```bash
   npm install
   ```

4. Configure the exact repository root:

   ```bash
   npm run setup
   ```

   Paste the absolute path to the `PracticeKit-Client` folder that contains `.git`, `AGENTS.md`, and `practicekit-mod/`.

5. Verify configuration:

   ```bash
   npm run check
   ```

   This only checks Node, the configured Git root, and local config. It does not start a Codex task, build the mod, or launch Minecraft.

6. Find the absolute Node path:

   ```bash
   command -v node
   ```

   Keep this path; the Desktop app may not inherit the PATH configured by your shell or version manager.

## Connect ChatGPT Desktop

In ChatGPT Desktop:

1. Open **Settings → MCP servers**.
2. Choose **Add server**.
3. Name: `practicekit-codex`
4. Transport: **STDIO**
5. Command: the absolute Node path printed by `command -v node`.
6. Arguments: the absolute path to this folder's `server.mjs`.
7. Save the server and restart/reload it if prompted.

Example only (replace both paths with the actual paths on your Mac):

- Command: `/opt/homebrew/bin/node`
- Arguments: `/Users/your-user/Tools/practicekit-codex-bridge/server.mjs`

The MCP configuration is shared with Codex CLI/IDE clients on the same Codex host. The bridge disables itself in Codex subprocesses to avoid recursive calls.

## First test

In a ChatGPT Desktop conversation, ask:

> Use `practicekit_bridge_info` and `practicekit_status` to verify the PracticeKit connection. Do not modify files or run builds.

Then test a read-only Codex request:

> Ask Codex to inspect the current uncommitted diff and report the changed files and any correctness risks. Read-only only; do not modify files or run builds.

ChatGPT should call `practicekit_codex_run` with `access: read_only`. The response includes a `threadId`. For follow-up review, ChatGPT can call `practicekit_codex_continue` with that ID.

## Enable code edits later (optional)

Workspace writing is off by default. Only after the read-only connection works and you decide to allow code edits:

1. Stop/reload the MCP server.
2. Open `bridge.config.json`.
3. Change `"allowWorkspaceWrite": false` to `true`.
4. Restart the MCP server.

ChatGPT may then request `access: workspace_write` when you explicitly ask it to implement a change. Codex still runs with the `workspace-write` sandbox, network access disabled, and approval policy `never`; it cannot use `danger-full-access` through this bridge. Do not enable this setting unless you are comfortable allowing Codex to edit files inside the configured repository.

## Troubleshooting

- **Server does not start:** run `npm run check`, confirm `bridge.config.json` exists, and use an absolute path to Node and `server.mjs` in the Desktop configuration.
- **Codex runtime/auth error:** open Terminal and verify that Codex is installed and signed in on this Mac. The SDK uses the existing local Codex environment; this bridge does not accept or store API keys.
- **Wrong repository:** run `npm run setup` again and select the repository root, not `practicekit-mod/`.
- **Writes rejected:** this is expected while `allowWorkspaceWrite` is `false`.
- **Codex sees its own bridge:** the SDK call injects a config override that disables `practicekit-codex` within the Codex subprocess. Keep the MCP server name exactly `practicekit-codex`.

## Files

- `server.mjs` — MCP server and Codex SDK integration.
- `setup.mjs` — asks for the repository path and writes local configuration.
- `bridge.config.example.json` — example settings.
- `bridge.config.json` — generated locally by setup; do not commit it if you later move this folder into a Git repository.
