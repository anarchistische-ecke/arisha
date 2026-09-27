# Whole-run report reconciliation — 23 September 2026

`tools/discovery/compare_report_runs.py` reconciles two complete, flat report-output
directories against an explicit expected-file manifest. It builds on the
single-file comparator and closes a gap in pairwise checks: a report missing from
both runs must still be detected, while extra output cannot be silently ignored.

## Manifest and matching

The manifest declares every expected filename and its SI-1/SI-4/SI-5 layout.
It must contain at least one expected report. A file absent from either side is
`MISSING_FILE`, including absence from both. Files present on either side but not
listed are `UNDECLARED_FILE`, even when their bytes match each other.

Common declared files are compared with the existing strict file comparator and
classified as `MATCH`, `DIFFERENT`, or `INVALID_REPORT`. File read failures become
`READ_ERROR`. A malformed or unreadable item does not prevent checking the others.
Renamed files appear as missing/unexpected names; no fuzzy matching is performed.
Duplicate case/Unicode-equivalent manifest names are rejected before comparison,
as are such collisions within a source directory. Directories must contain regular
files only: nested directories and symlinks are rejected rather than skipped.
Keep logs, manifests and helper files outside these dedicated report directories.

The manifest also declares period endpoints, Europe/Moscow timezone, source
snapshot/configuration SHA-256 and both generator versions. The comparator
validates their shape and carries the declarations into the result. It does not
verify that the generators actually used these inputs, or reinterpret whether a
period endpoint is inclusive. Reviewers must retain the supporting run evidence.
The configuration hash should identify the report configuration used for both
runs, excluding operational secrets from any shared evidence bundle.

Each result includes the manifest hash, hashes of readable files, per-file details
and run totals. Output filenames may contain identifying information, so keep
these run reports private. Cell values and original header content are omitted.
Output must be outside both source directories and cannot overwrite the manifest.
The tool never edits the report files or removes unexpected outputs.

## Running the comparison

Start from the [manifest example](report-run-manifest.example.json), replacing its
synthetic dates, placeholder hashes, versions, names and schemes with retained run
evidence. Do not treat the example as a reference baseline.

```sh
python3 tools/discovery/compare_report_runs.py artifacts/run-manifest.json artifacts/reference-reports artifacts/candidate-reports --output artifacts/run-comparison.json
```

Exit status 0 requires every declared report to match exactly and no extra files.
Status 1 means differences or missing/unexpected files. Status 2 means an invalid
report, unreadable item, invalid manifest/directory or CLI error. Invalid inputs
before comparison do not produce a new result file; do not treat an old output as
a successful result after a failed command. `valid` only describes parse/read
success, not file-set completeness; use `exactRunMatch` and the exit status.

A successful comparison keeps `approved` and `sourceTrustVerified` false. It does
not approve bindings, golden outputs, intentional differences or retirement of the
standalone generator. Unsupported-device/failed-generation outcomes must still be
reconciled against the generator run records; absence of a required report is not
accepted as an expected failure by this tool.

## Verification

All 53 discovery tests pass. Seven new tests cover mixed schemes and empty-period
reports, missing-on-both-sides reports, identical undeclared files, case-only
renames, malformed-item isolation, invalid/path-traversing/colliding manifest names,
nested/symlink inputs, CLI exit codes and input-output separation.

Verification used synthetic reports only. No database or generator was started,
and no application integration setting changed. Trusted report outputs and run
provenance remain outstanding for actual numerical/format parity.
