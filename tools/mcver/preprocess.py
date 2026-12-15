#!/usr/bin/env python3
"""Version preprocessor for the PracticeKit mods (one source, many Minecraft versions).

Blocks in Java sources:

    //#if MC >= 26.1
    code for 26.1 and later
    //#elif MC >= 1.21.11
    //$$ code for 1.21.11 (commented out while another branch is active)
    //#else
    //$$ code for older versions
    //#endif

Conditions: MC <op> <version> with op one of < <= > >= == !=, joined with && and || (&& binds tighter).
Lines of an inactive branch carry the marker "//$$ " right after their indentation; this tool adds or removes it
so exactly the branch that matches the target version is live. The sources in git are kept in their 26.2 form,
so the plain ./gradlew build (26.2) needs no preprocessing.

Renamed classes and methods are handled by swaps.tsv next to this file instead of blocks: each line is
"<condition> TAB <old> TAB <new>", and for a target version that matches the condition every whole-word <old>
in the live code becomes <new> (lines are applied in order, so list qualified names before short ones).

A mod can add its own list as <mod>/mcver-swaps.tsv (build.sh passes it with --swaps); it is applied before the
shared list, so its replacements may use names the shared list renames further.

Usage: preprocess.py [--swaps <file>] <version> <dir> [<dir> ...]     rewrites *.java files in place (use on a staged copy)
       preprocess.py --check <dir>                   reports unbalanced blocks
"""
import re
import sys
from pathlib import Path

MARK = "//$$ "
DIRECTIVE = re.compile(r"^(\s*)//#(if|elif|else|endif)\b(.*)$")
TERM = re.compile(r"^\s*MC\s*(<=|>=|==|!=|<|>)\s*([0-9][0-9.]*)\s*$")


def ver(s):
    return tuple(int(x) for x in s.split("."))


def cmp(a, b):
    n = max(len(a), len(b))
    a = a + (0,) * (n - len(a))
    b = b + (0,) * (n - len(b))
    return (a > b) - (a < b)


def evaluate(expr, target, where):
    def term(t):
        m = TERM.match(t)
        if not m:
            raise SystemExit(f"{where}: cannot read condition '{t.strip()}'")
        c = cmp(target, ver(m.group(2)))
        return {"<": c < 0, "<=": c <= 0, ">": c > 0, ">=": c >= 0, "==": c == 0, "!=": c != 0}[m.group(1)]

    return any(all(term(t) for t in conj.split("&&")) for conj in expr.split("||"))


def process(text, target, where):
    out = []
    stack = []  # per open block: [parent_live, branch_taken, this_branch_live]
    for n, line in enumerate(text.split("\n"), 1):
        m = DIRECTIVE.match(line)
        here = f"{where}:{n}"
        if m:
            kind, rest = m.group(2), m.group(3)
            parent_live = all(f[2] for f in stack)
            if kind == "if":
                live = evaluate(rest, target, here)
                stack.append([parent_live, live, live])
            elif kind == "elif":
                if not stack:
                    raise SystemExit(f"{here}: //#elif without //#if")
                f = stack[-1]
                live = (not f[1]) and evaluate(rest, target, here)
                f[1] = f[1] or live
                f[2] = live
            elif kind == "else":
                if not stack:
                    raise SystemExit(f"{here}: //#else without //#if")
                f = stack[-1]
                f[2] = not f[1]
                f[1] = True
            else:
                if not stack:
                    raise SystemExit(f"{here}: //#endif without //#if")
                stack.pop()
            out.append(line)
            continue
        if not stack:
            out.append(line)
            continue
        live = all(f[2] for f in stack)
        indent = line[: len(line) - len(line.lstrip())]
        body = line[len(indent):]
        if body.startswith(MARK):
            body = body[len(MARK):]
        elif body.rstrip() == MARK.rstrip():
            body = ""
        if not body.strip():
            out.append(line if not body else indent + body)
        elif live:
            out.append(indent + body)
        else:
            out.append(indent + MARK + body)
    if stack:
        raise SystemExit(f"{where}: {len(stack)} //#if block(s) not closed")
    return "\n".join(out)


def load_swaps(target, extra=()):
    out = []
    for f in [*map(Path, extra), Path(__file__).with_name("swaps.tsv")]:  # the mod's own list first
        if f.exists():
            out += read_swaps(f, target)
    return out


def read_swaps(f, target):
    out = []
    for n, line in enumerate(f.read_text(encoding="utf-8").split("\n"), 1):
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) != 3:
            raise SystemExit(f"{f}:{n}: expected <condition> TAB <old> TAB <new>")
        if evaluate(parts[0], target, f"{f}:{n}"):
            old = parts[1].strip()
            pre = r"(?<![\w$])" if re.match(r"[\w$]", old) else ""
            post = r"(?![\w$])" if re.search(r"[\w$]$", old) else ""
            out.append((re.compile(pre + re.escape(old) + post), parts[2].strip()))
    return out


def swap(text, swaps):
    if not swaps:
        return text
    lines = text.split("\n")
    for i, line in enumerate(lines):
        if line.lstrip().startswith(MARK.strip()):
            continue  # inactive branch: leave as written
        for rx, new in swaps:
            line = rx.sub(new, line)
        lines[i] = line
    return "\n".join(lines)


def main(argv):
    if len(argv) >= 2 and argv[0] == "--check":
        for d in argv[1:]:
            for p in Path(d).rglob("*.java"):
                process(p.read_text(encoding="utf-8"), (26, 2), str(p))
        print("ok")
        return
    if len(argv) < 2:
        raise SystemExit(__doc__)
    extra = []
    while len(argv) >= 2 and argv[0] == "--swaps":
        extra.append(argv[1])
        argv = argv[2:]
    target = ver(argv[0])
    swaps = load_swaps(target, extra)
    changed = 0
    for d in argv[1:]:
        for p in Path(d).rglob("*.java"):
            src = p.read_text(encoding="utf-8")
            new = process(src, target, str(p)) if "//#if" in src else src
            new = swap(new, swaps)
            if new != src:
                p.write_text(new, encoding="utf-8")
                changed += 1
    print(f"preprocessed for {argv[0]}: {changed} file(s) changed")


if __name__ == "__main__":
    main(sys.argv[1:])
