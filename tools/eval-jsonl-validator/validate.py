#!/usr/bin/env python3
"""Offline validator for PracticeKit eval rounds and wall-recovery JSONL."""

from __future__ import annotations

import json
import os
import sys
from collections import defaultdict
from dataclasses import dataclass
from pathlib import Path


ACTUAL_FAILURES = {"unknown_last_clear_side", "no_safe_candidate", "post_move_collision"}
ACTUAL_RESULTS = ACTUAL_FAILURES | {"success"}
ATTEMPT_LIMIT = 3
COOLDOWN_TICKS = 20


@dataclass
class Record:
    value: dict
    line: int


def read_jsonl(path: Path, label: str, errors: list[str]) -> list[Record]:
    records = []
    try:
        with path.open("r", encoding="utf-8") as stream:
            for line_number, raw in enumerate(stream, 1):
                if not raw.strip():
                    continue
                try:
                    value = json.loads(raw)
                except json.JSONDecodeError as exc:
                    errors.append(f"{label}:{line_number}: invalid JSON ({exc.msg})")
                    continue
                if not isinstance(value, dict):
                    errors.append(f"{label}:{line_number}: expected a JSON object")
                    continue
                records.append(Record(value, line_number))
    except OSError as exc:
        errors.append(f"{label}: cannot read file ({exc.strerror or 'I/O error'})")
    return records


def integer(record: Record, key: str, path: Path, errors: list[str], *, minimum: int = 0):
    value = record.value.get(key)
    if isinstance(value, bool) or not isinstance(value, int) or value < minimum:
        errors.append(f"{path}:{record.line}: {key} must be an integer >= {minimum}")
        return None
    return value


# Same-tick A/B priority schedule of the build that wrote the files (see the comment in validate()).
PRIORITY = os.environ.get("PK_EVAL_PRIORITY", "cycle4")
if PRIORITY not in ("parity", "cycle4"):
    raise SystemExit("PK_EVAL_PRIORITY must be parity or cycle4")

def validate(rounds_path: Path, events_path: Path) -> tuple[list[str], list[str]]:
    errors: list[str] = []
    warnings: list[str] = []
    rounds = read_jsonl(rounds_path, str(rounds_path), errors)
    events = read_jsonl(events_path, str(events_path), errors)

    round_index: dict[tuple[int, int], Record] = {}
    for record in rounds:
        row = record.value
        if row.get("summary") is True:
            continue
        run = integer(record, "run", rounds_path, errors)
        number = integer(record, "round", rounds_path, errors, minimum=1)
        if run is None or number is None:
            continue
        key = (run, number)
        if key in round_index:
            errors.append(f"{rounds_path}:{record.line}: duplicate round record for run {run}, round {number}")
            continue
        round_index[key] = record

        # Instrument.bodyJson() records natural teleports separately from eval_wall_recovery events.
        for side in ("a", "b"):
            body = row.get(f"body_{side}")
            teleports = body.get("teleports") if isinstance(body, dict) else None
            if isinstance(teleports, dict):
                for kind in teleports:
                    if kind == "wall_recovery" or kind.startswith("wall_recovery:"):
                        errors.append(
                            f"{rounds_path}:{record.line}: body_{side}.teleports contains {kind!r}; "
                            "wall recovery belongs in eval_wall_recovery events"
                        )

    grouped: dict[tuple[int, int], list[Record]] = defaultdict(list)
    simultaneous_evidence = False
    for record in events:
        row = record.value
        if row.get("event") != "eval_wall_recovery":
            continue
        run = integer(record, "run", events_path, errors)
        number = integer(record, "round", events_path, errors, minimum=1)
        tick = integer(record, "game_tick", events_path, errors)
        side = row.get("bot")
        result = row.get("result")
        if side not in ("a", "b"):
            errors.append(f"{events_path}:{record.line}: bot must be 'a' or 'b'")
        if result not in ACTUAL_RESULTS | {"recovery_limit"}:
            errors.append(f"{events_path}:{record.line}: unknown wall-recovery result {result!r}")
        if run is None or number is None:
            continue
        key = (run, number)
        if key not in round_index:
            errors.append(f"{events_path}:{record.line}: no round summary for run {run}, round {number}")
        grouped[key].append(record)
        if tick is not None and side in ("a", "b") and result in ACTUAL_RESULTS:
            same_tick_sides = {
                other.value.get("bot") for other in events
                if other.value.get("event") == "eval_wall_recovery"
                and other.value.get("run") == run and other.value.get("round") == number
                and other.value.get("game_tick") == tick and other.value.get("result") in ACTUAL_RESULTS
            }
            simultaneous_evidence |= same_tick_sides == {"a", "b"}

    for key, summary in round_index.items():
        run, number = key
        row = summary.value
        group = grouped.get(key, [])
        attempts = [event for event in group if event.value.get("result") in ACTUAL_RESULTS]
        successes = sum(event.value.get("result") == "success" for event in attempts)
        failures = sum(event.value.get("result") in ACTUAL_FAILURES for event in attempts)
        attempt_a = sum(event.value.get("bot") == "a" for event in attempts)
        attempt_b = sum(event.value.get("bot") == "b" for event in attempts)

        event_lines = ", ".join(str(event.line) for event in attempts) or "none"
        if len(attempts) > ATTEMPT_LIMIT:
            errors.append(
                f"{rounds_path}:{summary.line}: run {run} round {number} has {len(attempts)} actual attempts "
                f"(maximum {ATTEMPT_LIMIT}; event lines {event_lines})"
            )

        counters = {}
        for field in ("wall_recovery_attempts", "wall_recovery_attempts_a", "wall_recovery_attempts_b",
                      "wall_recovery_successes", "wall_recovery_failures"):
            counters[field] = integer(summary, field, rounds_path, errors)
        total, count_a, count_b = (counters[name] for name in
                                    ("wall_recovery_attempts", "wall_recovery_attempts_a", "wall_recovery_attempts_b"))
        if None not in (total, count_a, count_b) and total != count_a + count_b:
            errors.append(f"{rounds_path}:{summary.line}: wall_recovery_attempts ({total}) != A ({count_a}) + B ({count_b})")
        if total is not None and total != len(attempts):
            errors.append(f"{rounds_path}:{summary.line}: wall_recovery_attempts is {total}, but events show {len(attempts)} actual attempts (lines {event_lines})")
        if count_a is not None and count_a != attempt_a:
            errors.append(f"{rounds_path}:{summary.line}: wall_recovery_attempts_a is {count_a}, but events show {attempt_a} (lines {event_lines})")
        if count_b is not None and count_b != attempt_b:
            errors.append(f"{rounds_path}:{summary.line}: wall_recovery_attempts_b is {count_b}, but events show {attempt_b} (lines {event_lines})")
        if counters["wall_recovery_successes"] is not None and counters["wall_recovery_successes"] != successes:
            errors.append(f"{rounds_path}:{summary.line}: wall_recovery_successes is {counters['wall_recovery_successes']}, but events show {successes} (lines {event_lines})")
        if counters["wall_recovery_failures"] is not None and counters["wall_recovery_failures"] != failures:
            errors.append(f"{rounds_path}:{summary.line}: wall_recovery_failures is {counters['wall_recovery_failures']}, but events show {failures} (lines {event_lines})")

        # recovery_limit is telemetry after the cap and is deliberately excluded above.
        attempts_by_bot_tick: dict[str, list[tuple[int, int]]] = defaultdict(list)
        same_tick_positions: dict[int, list[tuple[str, int]]] = defaultdict(list)
        for event in group:
            ev = event.value
            if ev.get("result") not in ACTUAL_RESULTS:
                continue
            tick = ev.get("game_tick")
            side = ev.get("bot")
            if isinstance(tick, int) and not isinstance(tick, bool) and side in ("a", "b"):
                attempts_by_bot_tick[side].append((tick, event.line))
                same_tick_positions[tick].append((side, event.line))
        for side, ordered in attempts_by_bot_tick.items():
            ordered.sort()
            for (previous, previous_line), (current, current_line) in zip(ordered, ordered[1:]):
                if current - previous < COOLDOWN_TICKS:
                    errors.append(f"{events_path}:{current_line}: bot {side.upper()} attempt is only {current - previous} ticks after line {previous_line}; minimum cooldown is {COOLDOWN_TICKS}")
        for tick, ordered in same_tick_positions.items():
            if {side for side, _ in ordered} != {"a", "b"}:
                continue
            first_side, first_line = min(ordered, key=lambda item: item[1])
            # logged rounds are 1-based. "parity" = builds up to the first 2.8.10 eval run (A first on odd rounds);
            # "cycle4" = 2.8.10 (A, A, B, B first), which balances bot identity and arena side.
            if PRIORITY == "parity":
                expected = "a" if number % 2 == 1 else "b"
            else:
                expected = "a" if (number - 1) % 4 < 2 else "b"
            if first_side != expected:
                errors.append(f"{events_path}:{first_line}: same-tick attempts at tick {tick} start with {first_side.upper()}, expected {expected.upper()} first for logged round {number}")

    if round_index and not simultaneous_evidence:
        warnings.append("priority order unverified: no actual A/B attempts were logged on the same game tick")
    return errors, warnings


def self_test(fixtures: Path) -> int:
    cases = sorted(path for path in fixtures.iterdir() if path.is_dir())
    failed = False
    for case in cases:
        errors, warnings = validate(case / "rounds.jsonl", case / "events.jsonl")
        # "expected-valid" holds for both priority schedules; "expected-valid.<schedule>" only for that one
        expected_valid = (case / "expected-valid").exists() or (case / f"expected-valid.{PRIORITY}").exists()
        passed = (not errors) if expected_valid else bool(errors)
        print(f"{'PASS' if passed else 'FAIL'} {case.name}: {'valid' if expected_valid else 'rejected as intended' if errors else 'unexpectedly valid'}")
        if warnings:
            for warning in warnings:
                print(f"  warning: {warning}")
        if not passed:
            for error in errors[:3]:
                print(f"  {error}")
            failed = True
    if not cases:
        print("FAIL self-test: no fixture cases found")
        return 1
    print(f"Self-test: {'FAILED' if failed else 'passed'} ({len(cases)} fixture cases)")
    return 1 if failed else 0


def main(argv: list[str]) -> int:
    if argv == ["--self-test"]:
        return self_test(Path(__file__).parent / "fixtures")
    if len(argv) != 2 or argv[0] in ("-h", "--help"):
        print(f"Usage: {Path(sys.argv[0]).name} ROUNDS.jsonl EVENTS.jsonl\n       {Path(sys.argv[0]).name} --self-test", file=sys.stderr)
        return 2
    rounds_path, events_path = map(Path, argv)
    errors, warnings = validate(rounds_path, events_path)
    for warning in warnings:
        print(f"WARNING: {warning}")
    for error in errors:
        print(f"ERROR: {error}")
    if errors:
        print(f"Invalid: {len(errors)} error(s)")
        return 1
    print("Valid: no wall-recovery invariant violations found")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
