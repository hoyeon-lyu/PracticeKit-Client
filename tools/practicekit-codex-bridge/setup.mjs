#!/usr/bin/env node
import fs from "node:fs";
import path from "node:path";
import readline from "node:readline/promises";
import { stdin as input, stdout as output } from "node:process";
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const configPath = path.join(here, "bridge.config.json");
const rl = readline.createInterface({ input, output });

try {
  const existing = fs.existsSync(configPath)
    ? JSON.parse(fs.readFileSync(configPath, "utf8"))
    : {};
  const initial = existing.projectRoot ?? "";
  const answer = (await rl.question(
    `Absolute path to your PracticeKit-Client repository${initial ? ` [${initial}]` : ""}: `,
  )).trim();
  const selected = answer || initial;
  if (!selected) throw new Error("A repository path is required.");

  const projectRoot = fs.realpathSync(path.resolve(selected.replace(/^~(?=$|\/)/, process.env.HOME)));
  if (!fs.statSync(projectRoot).isDirectory()) throw new Error("The selected path is not a directory.");
  const gitRoot = execFileSync("git", ["rev-parse", "--show-toplevel"], {
    cwd: projectRoot,
    encoding: "utf8",
  }).trim();
  const resolvedGitRoot = fs.realpathSync(gitRoot);
  if (resolvedGitRoot !== projectRoot) {
    throw new Error(`Select the repository root itself. Git reports: ${resolvedGitRoot}`);
  }

  const config = {
    projectRoot,
    allowWorkspaceWrite: existing.allowWorkspaceWrite === true ? true : false,
    timeoutMs: Number.isInteger(existing.timeoutMs) ? existing.timeoutMs : 900000,
    maxPromptChars: Number.isInteger(existing.maxPromptChars) ? existing.maxPromptChars : 30000,
    maxResponseChars: Number.isInteger(existing.maxResponseChars) ? existing.maxResponseChars : 40000,
  };
  fs.writeFileSync(configPath, `${JSON.stringify(config, null, 2)}\n`, { mode: 0o600 });
  process.stdout.write(`\nSaved: ${configPath}\nRepository: ${projectRoot}\nWorkspace writes: ${config.allowWorkspaceWrite}\n`);
  process.stdout.write("Next: run npm install, then npm run check.\n");
} catch (error) {
  process.stderr.write(`${error instanceof Error ? error.message : String(error)}\n`);
  process.exitCode = 1;
} finally {
  rl.close();
}
