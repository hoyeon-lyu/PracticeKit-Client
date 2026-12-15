# Eval JSONL validator

`validate.py` checks exported evaluation round summaries and
`eval_wall_recovery` event JSONL files offline. It verifies per-round attempt
limits, A/B attempt counters, per-bot cooldowns, same-tick A/B order, success
and failure counters, and the separation between natural teleport telemetry
and wall-recovery events.

Run it with the round summary first and the event file second:

```sh
python3 tools/eval-jsonl-validator/validate.py ROUNDS.jsonl EVENTS.jsonl
```

Exit status is 0 when no invariant violations are found, 1 when the input is
invalid, and 2 for incorrect command-line usage. A warning that priority order
is unverified means the input had no same-tick A/B attempt pair; it does not
make otherwise valid input fail.

Run the fixture-only self-test with:

```sh
python3 tools/eval-jsonl-validator/validate.py --self-test
```

For a recursive offline scan of an explicitly supplied export directory, use
`validate_batch.py`:

```sh
python3 tools/eval-jsonl-validator/validate_batch.py /path/to/eval-export
python3 tools/eval-jsonl-validator/validate_batch.py /path/to/eval-export --report /tmp/eval-report.json
python3 tools/eval-jsonl-validator/validate_batch.py /path/to/new-export \
  --report /tmp/new-report.json --compare /tmp/previous-report.json
```

The batch command recognizes only `eval-YYYYMMDD-HHmmss[-tag].jsonl`, where
tag characters follow EvalRunner's `[A-Za-z0-9_.-]` sanitization, and the
matching `-events.jsonl` companion. It recursively scans only the supplied
root. Other JSONL files are ignored. EvalRunner creates an event file lazily,
when it first emits an event, so a round file with no companion is valid when
there were no events. The batch validator checks that round file against an
empty event stream; round recovery counters must therefore still agree with
zero logged recovery attempts. A missing companion is reported as a warning.
An event file with no exact round-file match, or any validator error, is a
failure. Output names the relative file and, when the validator identifies
one, the run and round. Exit status is 0 when validation succeeds (warnings
are allowed), 1 when validation or pairing fails, and 2 for a bad invocation
or unreadable report/root.

`--report PATH` writes a JSON report with the backward-compatible
`checked_pairs` list (round files that had a companion), plus
`checked_round_files` / `checked_round_count`, `checked_event_files` /
`checked_event_count`, and `missing_event_files` / `missing_event_count`.
Missing companions and validator advisories appear in `warnings`; validation
and orphan-event errors appear in `failures`. `--compare PREVIOUS_REPORT`
classifies failures by the same relative filename, run, and round as newly
failing, resolved, or persistent. Diagnostic text may change without changing
that identity. The comparison is also included in the current report JSON.

Run the batch discovery/comparison self-test with:

```sh
python3 tools/eval-jsonl-validator/validate_batch.py --self-test
```

It uses a temporary directory and the checked-in synthetic valid fixture to
check paired logs, a round-only file with zero recovery counters, a round-only
file whose positive recovery counters fail against the empty stream, an
orphan event file, tagged filenames, unrelated JSONL exclusion, and comparison
deltas.

Each directory under `fixtures/` contains `rounds.jsonl` and `events.jsonl`.
Directories with an `expected-valid` marker must pass validation; other
directories must be rejected. The fixtures cover ordinary valid events,
`recovery_limit` telemetry, natural teleports alongside recovery events, and
each currently enforced violation. They are small synthetic records shaped
like `EvalRunner` round summaries and wall-recovery events, not exported world
or model data.
