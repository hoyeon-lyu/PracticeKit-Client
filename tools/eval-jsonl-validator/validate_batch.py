#!/usr/bin/env python3
"""Discover and validate EvalRunner round/event JSONL pairs offline."""

from __future__ import annotations

import argparse
import importlib.util
import json
import re
import sys
import tempfile
from pathlib import Path


VALIDATOR_PATH = Path(__file__).with_name("validate.py")
ROUND_NAME = re.compile(r"^eval-(\d{8}-\d{6})(?:-([A-Za-z0-9_.-]+))?\.jsonl$")
EVENT_NAME = re.compile(r"^eval-(\d{8}-\d{6})(?:-([A-Za-z0-9_.-]+))?-events\.jsonl$")
ROUND_ID = re.compile(r"run (\d+), round (\d+)")


def load_validator():
    spec = importlib.util.spec_from_file_location("practicekit_eval_validator", VALIDATOR_PATH)
    if spec is None or spec.loader is None:
        raise RuntimeError(f"cannot load validator: {VALIDATOR_PATH}")
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


def relative(path: Path, root: Path) -> str:
    return path.relative_to(root).as_posix()


def add_failure(failures: list[dict], filename: str, message: str, run=None, round_number=None):
    failures.append({"filename": filename, "run": run, "round": round_number, "message": message})


def batch(root: Path) -> dict:
    validator = load_validator()
    root = root.resolve()
    if not root.is_dir():
        raise ValueError(f"input root is not a directory: {root}")
    rounds: dict[str, Path] = {}
    events: dict[str, Path] = {}
    for path in root.rglob("*.jsonl"):
        if not path.is_file():
            continue
        name = path.name
        # Check events first: the permitted tag alphabet includes hyphens, so
        # the round-name expression could otherwise absorb the "-events" suffix.
        if EVENT_NAME.fullmatch(name):
            events[relative(path, root)] = path
        elif ROUND_NAME.fullmatch(name):
            rounds[relative(path, root)] = path

    failures: list[dict] = []
    warnings: list[dict] = []
    checked_rounds = []
    checked_pairs = []
    checked_events = []
    missing_events = []
    # validate.py accepts paths rather than event records. Reuse one temporary
    # empty stream for valid round-only exports without touching the export.
    with tempfile.TemporaryDirectory(prefix="practicekit-eval-empty-events-") as temp:
        empty_events_path = Path(temp) / "empty-events.jsonl"
        empty_events_path.write_text("", encoding="utf-8")
        for round_rel, rounds_path in sorted(rounds.items()):
            event_rel = f"{round_rel[:-6]}-events.jsonl"
            if event_rel in events:
                events_path = events[event_rel]
                checked_pairs.append(round_rel)
                checked_events.append(event_rel)
            else:
                events_path = empty_events_path
                missing_events.append(round_rel)
                warnings.append({
                    "filename": round_rel,
                    "message": f"missing event companion {event_rel}; validating against an empty event stream",
                })
            checked_rounds.append(round_rel)
            errors, pair_warnings = validator.validate(rounds_path, events_path)
            for error in errors:
                match = ROUND_ID.search(error)
                run, number = (int(match.group(1)), int(match.group(2))) if match else (None, None)
                add_failure(failures, round_rel, error, run, number)
            for warning in pair_warnings:
                warnings.append({"filename": round_rel, "message": warning})

    for event_rel in sorted(events):
        round_rel = f"{event_rel[:-len('-events.jsonl')]}.jsonl"
        if round_rel not in rounds:
            add_failure(failures, event_rel, f"unpaired event file; expected matching round file {round_rel}")

    return {
        "schema_version": 1,
        "input_root": str(root),
        # Keep the original field: it lists round files that had a real pair.
        "checked_pairs": checked_pairs,
        "checked_round_files": checked_rounds,
        "checked_round_count": len(checked_rounds),
        "checked_event_files": checked_events,
        "checked_event_count": len(checked_events),
        "missing_event_files": missing_events,
        "missing_event_count": len(missing_events),
        "failures": failures,
        "warnings": warnings,
        "valid": not failures,
    }


def failure_key(item: dict) -> tuple:
    return (item.get("filename"), item.get("run"), item.get("round"))


def compare(current: dict, previous: dict) -> dict:
    old: dict[tuple, list[dict]] = {}
    new: dict[tuple, list[dict]] = {}
    for failure in previous.get("failures", []):
        old.setdefault(failure_key(failure), []).append(failure)
    for failure in current.get("failures", []):
        new.setdefault(failure_key(failure), []).append(failure)
    keys = old.keys() | new.keys()
    categories = {"newly_failing": [], "resolved": [], "persistent": []}
    for key in sorted(keys, key=lambda k: tuple("" if v is None else str(v) for v in k)):
        kind = "persistent" if key in old and key in new else "newly_failing" if key in new else "resolved"
        categories[kind].append({"filename": key[0], "run": key[1], "round": key[2],
                                 "previous_messages": [f["message"] for f in old.get(key, [])],
                                 "current_messages": [f["message"] for f in new.get(key, [])]})
    return categories


def self_test() -> int:
    """Exercise discovery and comparison with isolated synthetic JSONL files."""
    validator = load_validator()
    fixture = Path(__file__).parent / "fixtures" / "valid_normal"
    with tempfile.TemporaryDirectory(prefix="practicekit-eval-batch-") as temp:
        root = Path(temp) / "input"
        root.mkdir()
        # Copy only the checked-in synthetic valid fixture into the temp tree.
        (root / "eval-20261213-120000.jsonl").write_bytes((fixture / "rounds.jsonl").read_bytes())
        (root / "eval-20261213-120000-events.jsonl").write_bytes((fixture / "events.jsonl").read_bytes())
        (root / "eval-20261213-120001-smoke.tag-1.jsonl").write_bytes((fixture / "rounds.jsonl").read_bytes())
        (root / "eval-20261213-120001-smoke.tag-1-events.jsonl").write_bytes((fixture / "events.jsonl").read_bytes())
        # No events is valid when all round counters are zero.
        zero_recovery_round = json.loads((fixture / "rounds.jsonl").read_text(encoding="utf-8"))
        for field in ("wall_recovery_attempts", "wall_recovery_attempts_a", "wall_recovery_attempts_b",
                      "wall_recovery_successes", "wall_recovery_failures"):
            zero_recovery_round[field] = 0
        (root / "eval-20261213-120002-round-only.jsonl").write_text(
            json.dumps(zero_recovery_round) + "\n", encoding="utf-8"
        )
        # With no events, positive summary counters must still fail validation.
        recovery_round = json.loads((fixture / "rounds.jsonl").read_text(encoding="utf-8"))
        (root / "eval-20261213-120003-recovery-only.jsonl").write_text(
            json.dumps({**recovery_round, "wall_recovery_attempts": 1,
                        "wall_recovery_attempts_a": 1, "wall_recovery_attempts_b": 0,
                        "wall_recovery_successes": 0, "wall_recovery_failures": 1}) + "\n",
            encoding="utf-8",
        )
        (root / "eval-20261213-120004-orphan-events.jsonl").write_text("{bad json\n", encoding="utf-8")
        (root / "unrelated.jsonl").write_text("not json\n", encoding="utf-8")
        first = batch(root)
        assert len(first["checked_pairs"]) == 2
        assert first["checked_round_count"] == 4
        assert first["checked_event_count"] == 2
        assert first["missing_event_count"] == 2
        assert not any(failure["filename"].endswith("round-only.jsonl") for failure in first["failures"])
        assert any(failure["filename"].endswith("recovery-only.jsonl")
                   and "wall_recovery_attempts is 1, but events show 0" in failure["message"]
                   for failure in first["failures"])
        assert any("unpaired event file" in failure["message"] for failure in first["failures"])
        assert any("missing event companion" in warning["message"] for warning in first["warnings"])
        # Compare stable identity independent of changed diagnostic text.
        previous = {"failures": [
            {"filename": "same.jsonl", "run": 1, "round": 1, "message": "before"},
            {"filename": "old.jsonl", "run": 7, "round": 2, "message": "old"},
        ]}
        current = {"failures": [
            {"filename": "same.jsonl", "run": 1, "round": 1, "message": "after"},
            {"filename": "new.jsonl", "run": 1, "round": 1, "message": "new"},
        ]}
        delta = compare(current, previous)
        assert len(delta["persistent"]) == 1 and len(delta["newly_failing"]) == 1 and len(delta["resolved"]) == 1
        # Ensure the validator itself is invoked and the valid synthetic pair passes.
        errors, _ = validator.validate(root / "eval-20261213-120000.jsonl", root / "eval-20261213-120000-events.jsonl")
        assert not errors
    print("PASS batch self-test: paired logs, zero-event round-only, recovery counter mismatch, orphan event, unrelated JSONL, tagged pair, comparison deltas")
    return 0


def main(argv: list[str]) -> int:
    if argv == ["--self-test"]:
        return self_test()
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path, help="explicit root to recursively scan")
    parser.add_argument("--report", type=Path, help="write machine-readable JSON report")
    parser.add_argument("--compare", type=Path, help="compare with a previous JSON report")
    args = parser.parse_args(argv)
    try:
        report = batch(args.root)
        if args.compare:
            previous = json.loads(args.compare.read_text(encoding="utf-8"))
            report["comparison"] = compare(report, previous)
        rendered = json.dumps(report, indent=2, sort_keys=True) + "\n"
        if args.report:
            args.report.parent.mkdir(parents=True, exist_ok=True)
            args.report.write_text(rendered, encoding="utf-8")
        print(
            f"Checked {report['checked_round_count']} round file(s); "
            f"{report['checked_event_count']} event file(s) present; "
            f"{report['missing_event_count']} event file(s) absent; "
            f"{len(report['failures'])} failure(s), {len(report['warnings'])} warning(s)."
        )
        for failure in report["failures"]:
            where = failure["filename"]
            if failure["run"] is not None:
                where += f" run {failure['run']} round {failure['round']}"
            print(f"FAIL {where}: {failure['message']}")
        if "comparison" in report:
            delta = report["comparison"]
            print("Comparison: " + ", ".join(f"{key.replace('_', ' ')} {len(value)}" for key, value in delta.items()))
        if args.report:
            print(f"Report: {args.report}")
        return 1 if report["failures"] else 0
    except (OSError, ValueError, json.JSONDecodeError, RuntimeError) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
