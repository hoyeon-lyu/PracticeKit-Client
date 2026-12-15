#!/usr/bin/env python3
"""Static check of a mod's mixins against one Minecraft version (run after build.sh staged that version).

A mixin whose target method or injection point is missing compiles fine but crashes the game at start
(defaultRequire is 1), so build.sh alone does not catch it. This reads the preprocessed sources in
<mod>/build-mc/<version>/src and looks each target up in that version's game jar with javap:
  - @Mixin classes exist
  - methods named by @Inject/@Redirect/@Modify*/@Wrap* exist in the target class
  - INVOKE/FIELD targets ("Lowner;name(desc)ret" / "Lowner;name:type") occur in those methods
  - @Shadow, @Accessor and @Invoker members exist in the class or one of its superclasses

Usage: check_mixins.py <mod dir> <version>        exit status 1 if anything is missing
"""
import glob
import os
import re
import subprocess
import sys
from pathlib import Path

JAVAP = os.path.join(os.environ.get("JAVA_HOME", ""), "bin", "javap") if os.environ.get("JAVA_HOME") else "javap"
INJECTORS = ("Inject", "Redirect", "ModifyArg", "ModifyArgs", "ModifyVariable", "ModifyConstant",
             "ModifyReturnValue", "ModifyExpressionValue", "WrapOperation", "WrapWithCondition", "WrapMethod")


def jars(mod, mc):
    local = sorted(glob.glob(f"{mod}/build-mc/{mc}/.gradle/loom-cache/minecraftMaven/net/minecraft/*/*/*.jar"))
    local = [j for j in local if "sources" not in j]
    if local:
        return local
    j = f"/root/.gradle/caches/fabric-loom/{mc}/minecraft-client.jar"
    if os.path.exists(j):
        return [j]
    raise SystemExit(f"no game jar found for {mc} (build it with build.sh first)")


class Classes:
    def __init__(self, cp):
        self.cp = ":".join(cp)
        self.cache = {}

    def get(self, name):
        if name not in self.cache:
            r = subprocess.run([JAVAP, "-p", "-c", "-cp", self.cp, name], capture_output=True, text=True,
                               env={**os.environ, "JAVA_TOOL_OPTIONS": "", "_JAVA_OPTIONS": ""})
            self.cache[name] = r.stdout if r.returncode == 0 and r.stdout.strip() else None
        return self.cache[name]

    def methods(self, name):
        """{method name: [body text, ...]} for one class."""
        text = self.get(name)
        out = {}
        if not text:
            return out
        cur = None
        for line in text.split("\n"):
            m = re.match(r"^  (?:[\w$<>\[\],.? ]+ )?([\w$<>]+)\((.*)\)(?: throws [\w.$, ]+)?;$", line)
            if m and not line.startswith("    "):
                n = m.group(1)
                if n == name.split(".")[-1] or n == name:
                    n = "<init>"
                cur = [line]
                out.setdefault(n, []).append(cur)
                continue
            if re.match(r"^  static \{\};$", line):
                cur = [line]
                out.setdefault("<clinit>", []).append(cur)
                continue
            if cur is not None and line.startswith("    "):
                cur.append(line)
            elif line.startswith("  ") and not line.startswith("    "):
                cur = None
        return {k: ["\n".join(b) for b in v] for k, v in out.items()}

    def fields(self, name):
        text = self.get(name) or ""
        return set(re.findall(r"^  (?:[\w$<>\[\],.? ]+ )([\w$]+);$", text, re.M))

    def superclasses(self, name):
        seen = []
        while name and name not in seen:
            seen.append(name)
            text = self.get(name)
            if not text:
                break
            m = re.search(r"class [\w.$<>,? ]+? extends ([\w.$]+)", text)
            name = m.group(1) if m else None
            if name == "java.lang.Object":
                break
        return seen


def simple(t):
    t = re.sub(r"<.*>", "", t.strip())
    t = re.sub(r"@\w+(\([^)]*\))?\s*", "", t)
    t = t.replace("final ", "").strip()
    t = t.rsplit(" ", 1)[0] if " " in t else t
    return t.split(".")[-1].split("$")[-1]


def split_params(text):
    out, depth, cur = [], 0, ""
    for ch in text:
        if ch == "<":
            depth += 1
        elif ch == ">":
            depth -= 1
        if ch == "," and depth == 0:
            out.append(cur)
            cur = ""
        else:
            cur += ch
    if cur.strip():
        out.append(cur)
    return out


def target_params(body):
    first = body.split("\n", 1)[0]
    m = re.search(r"\((.*)\)", first)
    return [x.strip().split(".")[-1].split("$")[-1].split("<")[0] for x in split_params(m.group(1))] if m and m.group(1).strip() else []


def live(text):
    return "\n".join(l for l in text.split("\n") if not l.lstrip().startswith("//"))


def annotations(text, names):
    """(name, argument text, end offset) for each @Name(...) annotation."""
    for m in re.finditer(r"@(" + "|".join(names) + r")\b", text):
        i = m.end()
        while i < len(text) and text[i] in " \t\n":
            i += 1
        if i >= len(text) or text[i] != "(":
            yield m.group(1), "", i
            continue
        depth, j = 0, i
        while j < len(text):
            if text[j] == "(":
                depth += 1
            elif text[j] == ")":
                depth -= 1
                if depth == 0:
                    break
            elif text[j] == '"':
                j = text.index('"', j + 1)
            j += 1
        yield m.group(1), text[i + 1:j], j + 1


def strings(arg, key):
    m = re.search(key + r"\s*=\s*(\{[^}]*\}|\"[^\"]*\")", arg)
    return re.findall(r"\"([^\"]*)\"", m.group(1)) if m else []


def check_file(path, classes, problems):
    text = live(path.read_text(encoding="utf-8"))
    if "@Mixin" not in text:
        return
    imports = dict((m.group(2), m.group(1) + m.group(2)) for m in re.finditer(r"^import ([\w.]+\.)(\w+);", text, re.M))
    targets = []
    for _, arg, _ in annotations(text, ["Mixin"]):
        for c in re.findall(r"([\w.]+)\.class", arg):
            full = imports.get(c.split(".")[0])
            if full and "." in c:
                full = full + "$" + c.split(".", 1)[1].replace(".", "$")
            targets.append(full or c)
        targets += [s.replace("/", ".") for s in strings(arg, "targets")]
    where = path.name
    if not targets:
        problems.append(f"{where}: cannot read @Mixin target")
        return
    for t in targets:
        if classes.get(t) is None:
            problems.append(f"{where}: class {t} not found")
    targets = [t for t in targets if classes.get(t)]
    if not targets:
        return

    def has_method(name):
        return any(name in classes.methods(t) for t in targets)

    for kind, arg, end in annotations(text, INJECTORS):
        meths = strings(arg, "method")
        at_targets = re.findall(r"target\s*=\s*\"([^\"]*)\"", arg)
        for me in meths:
            name = me.split("(")[0]
            bodies = [b for t in targets for b in classes.methods(t).get(name, [])]
            if not bodies:
                problems.append(f"{where}: @{kind} method '{me}' not in {', '.join(targets)}")
                continue
            if kind == "Inject":
                handler = re.search(r"\(([^)]*)\)\s*(?:throws [\w., ]+)?\{", text[end:])
                if handler:
                    params = [simple(x) for x in split_params(handler.group(1))]
                    params = [x for x in params if x not in ("CallbackInfo", "CallbackInfoReturnable")]
                    sigs = [target_params(b) for b in bodies]
                    if params and not any(sig[:len(params)] == params or (len(params) > len(sig) and params[:len(sig)] == sig) for sig in sigs):
                        problems.append(f"{where}: @Inject '{me}' handler takes ({', '.join(params)}) but the game method takes "
                                        + " or ".join("(" + ", ".join(sig) + ")" for sig in sigs))
            for tg in at_targets:
                m = re.match(r"L([\w/$]+);([\w$<>]+)(\(.*|:.*)$", tg)
                if not m:
                    continue
                owner, n, desc = m.groups()
                desc = desc[1:] if desc.startswith(":") else desc
                needle = f"{n}:{desc}"
                if not any(needle in b and (owner in b or any(t.replace('.', '/') == owner for t in targets)) for b in bodies):
                    problems.append(f"{where}: @{kind} in '{me}': target {tg} not found")

    def member_exists(name, is_method):
        for t in targets:
            for c in classes.superclasses(t):
                if (is_method and name in classes.methods(c)) or (not is_method and name in classes.fields(c)):
                    return True
        return False

    for kind, arg, end in annotations(text, ["Shadow", "Accessor", "Invoker"]):
        rest = re.sub(r"@[\w.]+(?:\([^)]*\))?", " ", text[end:end + 400])  # annotations anywhere in the declaration
        decl = re.match(r"\s*((?:[\w$<>\[\],.?]+\s+)+?)([\w$]+)\s*([(;=])", rest)
        if not decl:
            continue
        name, is_method = decl.group(2), decl.group(3) == "("
        if kind == "Shadow":
            want, as_method = name, is_method
        else:
            given = re.findall(r"\"([^\"]*)\"", arg)
            if given:
                want = given[0]
            else:
                m = re.match(r"(?:get|set|is|call|invoke)(\w+)", name)
                want = (m.group(1)[0].lower() + m.group(1)[1:]) if m else name
            as_method = kind == "Invoker"
        if not member_exists(want, as_method):
            problems.append(f"{where}: @{kind} {'method' if as_method else 'field'} '{want}' not in {', '.join(targets)}")


def main(argv):
    if len(argv) != 2:
        raise SystemExit(__doc__)
    mod, mc = argv[0].rstrip("/"), argv[1]
    src = Path(f"{mod}/build-mc/{mc}/src")
    if not src.exists():
        raise SystemExit(f"{src} missing: run build.sh {mod} {mc} first")
    classes = Classes(jars(mod, mc))
    problems = []
    n = 0
    for p in sorted(src.rglob("*.java")):
        if "/mixin" in str(p):
            n += 1
            check_file(p, classes, problems)
    for p in problems:
        print("  " + p)
    print(f"{os.path.basename(mod)} {mc}: {n} mixin file(s), {len(problems)} problem(s)")
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main(sys.argv[1:])
