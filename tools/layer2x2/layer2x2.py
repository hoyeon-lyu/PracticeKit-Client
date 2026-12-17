#!/usr/bin/env python3
"""Analyze PracticeKit's 2x2 Intent-Q / Footwork-Q evaluation.

Python 3, standard library only.

Usage:
  python3 layer2x2.py zq=FILE[,FILE...] zqi=FILE[,FILE...] \\
      zqf=FILE[,FILE...] lr=FILE[,FILE...] [--json OUT]

The last {"summary": true} line in a run file is metadata and is ignored.
"""

from __future__ import annotations

import json
import math
import random
import sys
from pathlib import Path
from typing import Any

CONDITIONS = ("zq", "zqi", "zqf", "lr")
CONDITION_LABELS = {
    "zq": "both Q removed",
    "zqi": "Intent Q removed",
    "zqf": "Footwork Q removed",
    "lr": "both Q kept",
}
# Factor coding used by the factorial contrasts. Intent-Q is present in zqf/lr;
# Footwork-Q is present in zqi/lr.
FACTORS = {
    "zq": (0, 0),
    "zqi": (0, 1),
    "zqf": (1, 0),
    "lr": (1, 1),
}

SEED = 20261218
BOOTSTRAP_RESAMPLES = 20_000
PERMUTATION_RESAMPLES = 20_000
WALL_COUNTERS = (
    "wall_recovery_attempts",
    "wall_recovery_successes",
    "wall_recovery_failures",
    "wall_recovery_attempts_a",
    "wall_recovery_attempts_b",
)
BOOLEAN_INTEGRITY = ("no_movement_60s", "stalled_60s", "timeout")


class AnalysisError(Exception):
    """An input or analysis error that should produce a non-zero exit."""


def usage(program: str) -> str:
    return (
        f"Usage: {Path(program).name} "
        "zq=FILE[,FILE...] zqi=FILE[,FILE...] "
        "zqf=FILE[,FILE...] lr=FILE[,FILE...] [--json OUT]"
    )


def parse_cli(argv: list[str]) -> tuple[dict[str, list[Path]], Path | None]:
    groups: dict[str, list[Path]] = {}
    json_path: Path | None = None
    i = 0
    while i < len(argv):
        arg = argv[i]
        if arg == "--json":
            if json_path is not None or i + 1 >= len(argv):
                raise AnalysisError("--json requires exactly one output path")
            json_path = Path(argv[i + 1])
            i += 2
            continue
        if arg.startswith("--json="):
            if json_path is not None or not arg.partition("=")[2]:
                raise AnalysisError("--json requires exactly one output path")
            json_path = Path(arg.partition("=")[2])
            i += 1
            continue
        key, sep, raw = arg.partition("=")
        if not sep or key not in CONDITIONS:
            raise AnalysisError(f"unrecognized argument: {arg!r}")
        if key in groups:
            raise AnalysisError(f"condition {key!r} was specified more than once")
        names = raw.split(",")
        if not raw or any(not name.strip() for name in names):
            raise AnalysisError(f"{key}= must contain one or more comma-separated file paths")
        groups[key] = [Path(name.strip()) for name in names]
        i += 1

    missing = [key for key in CONDITIONS if key not in groups]
    if missing:
        raise AnalysisError("missing condition argument(s): " + ", ".join(missing))
    return groups, json_path


def is_number(value: Any) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool) and math.isfinite(float(value))


def read_condition(name: str, paths: list[Path]) -> list[dict[str, Any]]:
    rows: list[dict[str, Any]] = []
    hashes: set[str] = set()
    # Run IDs are allocated by the shared server across concurrent arenas, so
    # (run, round) must be unique across every file supplied for this condition.
    # Do not include the path in this key: that would miss an edited copy moved
    # into a second file.
    seen_round_keys: dict[tuple[int, int], str] = {}

    for path in paths:
        if not path.is_file():
            raise AnalysisError(f"{name}: input file does not exist or is not a file: {path}")
        try:
            stream = path.open("r", encoding="utf-8")
        except OSError as exc:
            raise AnalysisError(f"{name}: cannot open {path}: {exc}") from exc

        with stream:
            for line_number, raw in enumerate(stream, 1):
                if not raw.strip():
                    continue
                try:
                    row = json.loads(raw)
                except json.JSONDecodeError as exc:
                    raise AnalysisError(
                        f"{path}:{line_number}: invalid JSON ({exc.msg}, column {exc.colno})"
                    ) from exc
                if not isinstance(row, dict):
                    raise AnalysisError(f"{path}:{line_number}: expected a JSON object")
                if row.get("summary") is True:
                    continue

                run = row.get("run")
                rnd = row.get("round")
                if isinstance(run, bool) or not isinstance(run, int) or run < 0:
                    raise AnalysisError(f"{path}:{line_number}: run must be a non-negative integer")
                if isinstance(rnd, bool) or not isinstance(rnd, int) or rnd < 1:
                    raise AnalysisError(f"{path}:{line_number}: round must be a positive integer")

                round_key = (run, rnd)
                first_source = seen_round_keys.get(round_key)
                if first_source is not None:
                    raise AnalysisError(
                        f"{path}:{line_number}: duplicate round record for run {run}, round {rnd}; "
                        f"first seen at {first_source}"
                    )
                seen_round_keys[round_key] = f"{path}:{line_number}"

                model_hash = row.get("model_sha256")
                if not isinstance(model_hash, str) or not model_hash.strip():
                    raise AnalysisError(f"{path}:{line_number}: missing or invalid model_sha256")
                hashes.add(model_hash)

                # Current EvalRunner emits this on every round. Treat missing as
                # invalid too: otherwise a run with unknown freeze state could
                # silently enter a learning-frozen comparison.
                if row.get("learning_frozen") is not True:
                    raise AnalysisError(
                        f"{path}:{line_number}: learning_frozen must be true "
                        f"(got {row.get('learning_frozen')!r})"
                    )

                winner = row.get("winner")
                if not isinstance(winner, str) or winner.upper() not in ("A", "B", "DRAW"):
                    raise AnalysisError(f"{path}:{line_number}: winner must be A, B, or draw")
                if not is_number(row.get("hp_diff_end")):
                    raise AnalysisError(f"{path}:{line_number}: hp_diff_end must be a finite number")
                side = row.get("a_side")
                if side not in ("west", "east"):
                    raise AnalysisError(f"{path}:{line_number}: a_side must be west or east")

                # Keep source metadata for diagnostics without changing the
                # original fields used by the calculations.
                row["_source_file"] = str(path)
                row["_source_line"] = line_number
                row["_condition"] = name
                rows.append(row)

    if not rows:
        raise AnalysisError(f"{name}: no round records found")
    if len(hashes) != 1:
        joined = ", ".join(sorted(hashes)) if hashes else "(none)"
        raise AnalysisError(f"{name}: mixed model_sha256 values: {joined}")
    return rows


def score_for_round(row: dict[str, Any]) -> float:
    winner = str(row["winner"]).upper()
    if winner == "A":
        return 1.0
    if winner == "DRAW":
        return 0.5
    return 0.0


def outcome_value(row: dict[str, Any], field: str) -> float:
    return score_for_round(row) if field == "score" else float(row[field])


def mean(values: list[float]) -> float:
    return sum(values) / len(values) if values else math.nan


def quantile(sorted_values: list[float], probability: float) -> float:
    """Linear-interpolated empirical quantile (like common percentile CIs)."""
    if not sorted_values:
        return math.nan
    position = (len(sorted_values) - 1) * probability
    lower = int(math.floor(position))
    upper = int(math.ceil(position))
    if lower == upper:
        return sorted_values[lower]
    fraction = position - lower
    return sorted_values[lower] * (1.0 - fraction) + sorted_values[upper] * fraction


def bootstrap_mean_ci(values: list[float], rng: random.Random) -> tuple[float, float]:
    n = len(values)
    estimates = [sum(rng.choices(values, k=n)) / n for _ in range(BOOTSTRAP_RESAMPLES)]
    estimates.sort()
    return quantile(estimates, 0.025), quantile(estimates, 0.975)


def bootstrap_overall_ci(groups: dict[str, list[dict[str, Any]]], field: str, rng: random.Random) -> tuple[float, float]:
    """Pooled descriptive CI; resample observed rounds from the pooled set."""
    values = [float(row[field]) for key in CONDITIONS for row in groups[key]]
    return bootstrap_mean_ci(values, rng)


def contrast_from_means(cell_means: dict[str, float], contrast: str) -> float:
    zq, zqi, zqf, lr = (cell_means[key] for key in CONDITIONS)
    if contrast == "intent_q":
        return ((lr + zqf) / 2.0) - ((zqi + zq) / 2.0)
    if contrast == "footwork_q":
        return ((lr + zqi) / 2.0) - ((zqf + zq) / 2.0)
    if contrast == "interaction":
        return (lr - zqf) - (zqi - zq)
    raise ValueError(f"unknown contrast: {contrast}")


def bootstrap_contrast_ci(groups: dict[str, list[dict[str, Any]]], field: str,
                          contrast: str, rng: random.Random) -> tuple[float, float]:
    values = {
        key: [outcome_value(row, field) for row in groups[key]]
        for key in CONDITIONS
    }
    estimates: list[float] = []
    # Resample rounds independently within each of the four model conditions.
    # The factorial contrast weights the four condition means equally, exactly
    # as stated in TASK.md, even if the realized n differs between conditions.
    for _ in range(BOOTSTRAP_RESAMPLES):
        means = {
            key: sum(rng.choices(values[key], k=len(values[key]))) / len(values[key])
            for key in CONDITIONS
        }
        estimates.append(contrast_from_means(means, contrast))
    estimates.sort()
    return quantile(estimates, 0.025), quantile(estimates, 0.975)


def solve_linear(matrix: list[list[float]], vector: list[float]) -> list[float]:
    """Small Gaussian-elimination solver with partial pivoting (3x3 here)."""
    n = len(vector)
    augmented = [matrix[i][:] + [vector[i]] for i in range(n)]
    for column in range(n):
        pivot = max(range(column, n), key=lambda r: abs(augmented[r][column]))
        if abs(augmented[pivot][column]) < 1e-12:
            raise AnalysisError("permutation model is rank deficient")
        augmented[column], augmented[pivot] = augmented[pivot], augmented[column]
        scale = augmented[column][column]
        for j in range(column, n + 1):
            augmented[column][j] /= scale
        for row in range(n):
            if row == column:
                continue
            factor = augmented[row][column]
            for j in range(column, n + 1):
                augmented[row][j] -= factor * augmented[column][j]
    return [augmented[i][n] for i in range(n)]


def additive_fit(rows: list[tuple[str, float]]) -> list[float]:
    """OLS fitted values for y = intercept + Intent-Q + Footwork-Q."""
    xtx = [[0.0] * 3 for _ in range(3)]
    xty = [0.0] * 3
    design: list[tuple[float, float, float]] = []
    for condition, y in rows:
        intent, footwork = FACTORS[condition]
        x = (1.0, float(intent), float(footwork))
        design.append(x)
        for i in range(3):
            xty[i] += x[i] * y
            for j in range(3):
                xtx[i][j] += x[i] * x[j]
    beta = solve_linear(xtx, xty)
    return [sum(x[i] * beta[i] for i in range(3)) for x in design]


def reduced_model_fit(rows: list[tuple[str, float]], contrast: str) -> list[float]:
    """Fit the reduced null model for a contrast (Freedman-Lane setup)."""
    if contrast == "intent_q":
        # H0: no Intent-Q main effect. Preserve the Footwork-Q nuisance effect;
        # observations are pooled only across the two Intent-Q labels within
        # each fixed Footwork-Q stratum.
        sums = [0.0, 0.0]
        counts = [0, 0]
        for condition, y in rows:
            _, footwork = FACTORS[condition]
            sums[footwork] += y
            counts[footwork] += 1
        fitted_by_foot = [sums[f] / counts[f] for f in (0, 1)]
        return [fitted_by_foot[FACTORS[c][1]] for c, _ in rows]

    if contrast == "footwork_q":
        # H0: no Footwork-Q main effect. Preserve the Intent-Q nuisance effect;
        # observations are pooled only across the two Footwork-Q labels within
        # each fixed Intent-Q stratum.
        sums = [0.0, 0.0]
        counts = [0, 0]
        for condition, y in rows:
            intent, _ = FACTORS[condition]
            sums[intent] += y
            counts[intent] += 1
        fitted_by_intent = [sums[i] / counts[i] for i in (0, 1)]
        return [fitted_by_intent[FACTORS[c][0]] for c, _ in rows]

    if contrast == "interaction":
        # H0: no interaction. Preserve both additive main effects.
        return additive_fit(rows)

    raise ValueError(f"unknown contrast: {contrast}")


def means_by_cell(values: list[float], cells: list[str]) -> dict[str, float]:
    sums = {key: 0.0 for key in CONDITIONS}
    counts = {key: 0 for key in CONDITIONS}
    for condition, value in zip(cells, values):
        sums[condition] += value
        counts[condition] += 1
    return {key: sums[key] / counts[key] for key in CONDITIONS}


def permutation_p_value(groups: dict[str, list[dict[str, Any]]], field: str,
                        contrast: str, rng: random.Random) -> float:
    """Two-sided Freedman-Lane residual-permutation p-value.

    The treatment-cell labels stay attached to their rounds. For the Intent-Q
    test, the reduced fit keeps Footwork-Q labels/effect and removes Intent-Q;
    for Footwork-Q it keeps Intent-Q and removes Footwork-Q; for interaction it
    keeps both additive main effects and removes only the I x F term. Residuals
    from that contrast-specific reduced model are permuted over all round rows,
    added back to the same fitted values, and the requested factorial contrast
    is recalculated. The +1 correction prevents a zero Monte-Carlo p-value.

    This is a model-based permutation test requiring exchangeable round
    residuals under the corresponding reduced model. It is preferable here to
    shuffling all four raw condition labels, which would impose the stronger
    global no-treatment-effect null and give an invalid interaction test when
    main effects are present. The supplied JSONL does not identify matched
    arena/block assignments, so a block-constrained exact randomization test
    cannot be reconstructed from these files alone.
    """
    cells: list[str] = []
    observed: list[float] = []
    for condition in CONDITIONS:
        for row in groups[condition]:
            cells.append(condition)
            observed.append(outcome_value(row, field))

    fitted = reduced_model_fit(list(zip(cells, observed)), contrast)
    residuals = [y - fit for y, fit in zip(observed, fitted)]
    observed_means = means_by_cell(observed, cells)
    observed_effect = contrast_from_means(observed_means, contrast)
    extreme = 0
    total = len(residuals)

    for _ in range(PERMUTATION_RESAMPLES):
        permuted_residuals = rng.sample(residuals, total)
        simulated = [fit + residual for fit, residual in zip(fitted, permuted_residuals)]
        effect = contrast_from_means(means_by_cell(simulated, cells), contrast)
        if abs(effect) >= abs(observed_effect) - 1e-15:
            extreme += 1

    return (extreme + 1) / (PERMUTATION_RESAMPLES + 1)


def summarize_integrity(rows: list[dict[str, Any]]) -> dict[str, int | None]:
    out: dict[str, int | None] = {}
    for key in BOOLEAN_INTEGRITY:
        values = [row.get(key) for row in rows]
        for value in values:
            if value is not None and not isinstance(value, bool):
                raise AnalysisError(f"invalid value for {key}; expected booleans")
        out[key] = None if any(value is None for value in values) else sum(value is True for value in values)
    for key in WALL_COUNTERS:
        values = [row.get(key) for row in rows]
        for value in values:
            if value is not None and (not isinstance(value, int) or isinstance(value, bool) or value < 0):
                raise AnalysisError(f"invalid value for {key}; expected non-negative integers")
        out[key] = None if any(value is None for value in values) else sum(values)
    return out


def summarize_condition(name: str, rows: list[dict[str, Any]], rng: random.Random) -> dict[str, Any]:
    scores = [score_for_round(row) for row in rows]
    hp_diffs = [float(row["hp_diff_end"]) for row in rows]
    wins = sum(str(row["winner"]).upper() == "A" for row in rows)
    losses = sum(str(row["winner"]).upper() == "B" for row in rows)
    draws = sum(str(row["winner"]).upper() == "DRAW" for row in rows)
    west = sum(row["a_side"] == "west" for row in rows)
    east = sum(row["a_side"] == "east" for row in rows)
    score_ci = bootstrap_mean_ci(scores, rng)
    hp_ci = bootstrap_mean_ci(hp_diffs, rng)
    hashes = sorted({row["model_sha256"] for row in rows})
    return {
        "condition": name,
        "label": CONDITION_LABELS.get(name, "all four conditions pooled"),
        "n": len(rows),
        "wins_a": wins,
        "losses_a": losses,
        "draws": draws,
        "score_mean": mean(scores),
        "score_ci95": list(score_ci),
        "hp_diff_end_mean": mean(hp_diffs),
        "hp_diff_end_ci95": list(hp_ci),
        "a_side": {"west": west, "east": east},
        "model_sha256": hashes[0] if len(hashes) == 1 else hashes,
        "integrity": summarize_integrity(rows),
    }


def contrast_summary(groups: dict[str, list[dict[str, Any]]], field: str,
                     contrast: str, rng: random.Random) -> dict[str, Any]:
    values = {
        key: [score_for_round(row) for row in groups[key]] if field == "score"
        else [float(row[field]) for row in groups[key]]
        for key in CONDITIONS
    }
    point_means = {key: mean(values[key]) for key in CONDITIONS}
    estimate = contrast_from_means(point_means, contrast)
    low, high = bootstrap_contrast_ci(groups, field, contrast, rng)
    p_value = permutation_p_value(groups, field, contrast, rng)
    return {
        "estimate": estimate,
        "bootstrap_ci95": [low, high],
        "permutation_p_two_sided": p_value,
        "permutation_method": "Freedman-Lane residual permutation under the contrast-specific reduced model",
    }


def display_num(value: float | None, digits: int = 3) -> str:
    if value is None or not math.isfinite(value):
        return "n/a"
    return f"{value:.{digits}f}"


def display_ci(values: list[float]) -> str:
    return f"[{values[0]:.3f}, {values[1]:.3f}]"


def display_integrity(value: int | None) -> str:
    return "n/a" if value is None else str(value)


def render_text(report: dict[str, Any]) -> str:
    lines: list[str] = []
    lines.append(
        "PracticeKit 2x2 layer-isolation analysis "
        f"(seed={SEED}, bootstrap={BOOTSTRAP_RESAMPLES:,}, permutation={PERMUTATION_RESAMPLES:,})"
    )
    lines.append("Score: A win=1, draw=0.5, A loss=0; intervals are percentile 95% CIs.")
    lines.append("")
    header = (
        f"{'Condition':<6} {'n':>4} {'W/L/D':>9} {'Score [95% CI]':>25} "
        f"{'Mean HP diff [95% CI]':>32} {'A side W/E':>12} "
        f"{'No-move':>8} {'Stalled':>8} {'Timeout':>8}"
    )
    lines.append(header)
    lines.append("-" * len(header))
    for key in (*CONDITIONS, "overall"):
        item = report["conditions"][key]
        wld = f"{item['wins_a']}/{item['losses_a']}/{item['draws']}"
        score_text = f"{item['score_mean']:.3f} {display_ci(item['score_ci95'])}"
        hp_text = f"{item['hp_diff_end_mean']:.3f} {display_ci(item['hp_diff_end_ci95'])}"
        side_text = f"{item['a_side']['west']}/{item['a_side']['east']}"
        integrity = item["integrity"]
        lines.append(
            f"{key:<6} {item['n']:>4} {wld:>9} {score_text:>25} {hp_text:>32} {side_text:>12} "
            f"{display_integrity(integrity['no_movement_60s']):>8} "
            f"{display_integrity(integrity['stalled_60s']):>8} "
            f"{display_integrity(integrity['timeout']):>8}"
        )
    lines.append("")
    lines.append("Arena integrity totals (n/a means one or more input rounds lack that field):")
    counter_header = f"{'Condition':<8} " + " ".join(f"{key:>27}" for key in WALL_COUNTERS)
    lines.append(counter_header)
    lines.append("-" * len(counter_header))
    for key in (*CONDITIONS, "overall"):
        integrity = report["conditions"][key]["integrity"]
        lines.append(f"{key:<8} " + " ".join(f"{display_integrity(integrity[k]):>27}" for k in WALL_COUNTERS))
    lines.append("")
    lines.append("Factorial contrasts (equal-weight condition means; HP difference is secondary):")
    lines.append(f"{'Contrast':<18} {'Outcome':<8} {'Estimate':>11} {'Bootstrap 95% CI':>24} {'Permutation p':>15}")
    lines.append("-" * 82)
    contrast_labels = {
        "intent_q": "Intent-Q main",
        "footwork_q": "Footwork-Q main",
        "interaction": "Interaction",
    }
    for contrast in ("intent_q", "footwork_q", "interaction"):
        for outcome in ("score", "hp_diff_end"):
            result = report["contrasts"][contrast][outcome]
            lines.append(
                f"{contrast_labels[contrast]:<18} {outcome:<8} {result['estimate']:>11.4f} "
                f"{display_ci(result['bootstrap_ci95']):>24} {result['permutation_p_two_sided']:>15.5f}"
            )
    lines.append("")
    lines.append("Permutation note: Freedman-Lane residual permutation under each contrast's reduced model.")
    lines.append("See the script comments / JSON metadata for the exchangeable-residual assumption.")
    return "\n".join(lines)


def build_report(groups: dict[str, list[dict[str, Any]]]) -> dict[str, Any]:
    rng = random.Random(SEED)
    condition_reports = {
        key: summarize_condition(key, groups[key], rng)
        for key in CONDITIONS
    }
    pooled_rows = [row for key in CONDITIONS for row in groups[key]]
    condition_reports["overall"] = summarize_condition("overall", pooled_rows, rng)

    contrasts: dict[str, Any] = {}
    for contrast in ("intent_q", "footwork_q", "interaction"):
        contrasts[contrast] = {
            "score": contrast_summary(groups, "score", contrast, rng),
            "hp_diff_end": contrast_summary(groups, "hp_diff_end", contrast, rng),
        }

    return {
        "title": "PracticeKit 2x2 layer-isolation evaluation",
        "seed": SEED,
        "bootstrap_resamples": BOOTSTRAP_RESAMPLES,
        "permutation_resamples": PERMUTATION_RESAMPLES,
        "score_definition": {"A_win": 1.0, "draw": 0.5, "A_loss": 0.0},
        "interval_method": "round-level percentile bootstrap; resample within each condition for factorial contrasts",
        "permutation_method": (
            "Freedman-Lane residual permutation. For each contrast, fit its reduced null model, "
            "permute round residuals across observations, add them to the fixed fitted values, "
            "and recompute the contrast. Requires exchangeable residuals under the reduced model; "
            "not an exact block randomization because the supplied round files do not encode matched blocks."
        ),
        "conditions": condition_reports,
        "contrasts": contrasts,
        "n_total": len(pooled_rows),
    }


def main(argv: list[str]) -> int:
    if argv in (["-h"], ["--help"]):
        print(usage(sys.argv[0]))
        return 0
    try:
        groups_paths, json_path = parse_cli(argv)
        if json_path is not None:
            output_resolved = json_path.resolve()
            for paths in groups_paths.values():
                if any(path.resolve() == output_resolved for path in paths):
                    raise AnalysisError("--json output path must not overwrite an input round file")
        groups = {key: read_condition(key, groups_paths[key]) for key in CONDITIONS}
        report = build_report(groups)
        print(render_text(report))
        if json_path is not None:
            try:
                json_path.parent.mkdir(parents=True, exist_ok=True)
                json_path.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            except OSError as exc:
                raise AnalysisError(f"cannot write JSON output {json_path}: {exc}") from exc
            print(f"\nJSON written to: {json_path}")
        return 0
    except AnalysisError as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        print(usage(sys.argv[0]), file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
