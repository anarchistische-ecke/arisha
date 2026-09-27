# Report comparison tooling — 23 September 2026

`tools/discovery/compare_reports.py` compares one expected/actual TGK01 file pair
and writes a machine-readable difference report. It implements the file-level
checks needed for later numerical and formatting reconciliation. It neither runs
a generator nor accepts a new golden baseline. Current verification uses synthetic
reports only; trusted installed-generator outputs remain outstanding.

## Comparison behavior

- SHA-256 hashes, exact bytes and filenames are compared independently.
- UTF-8 (with or without BOM) and BOM-marked UTF-16 LE/BE are decoded strictly.
  BOM-less UTF-16 and invalid text are rejected instead of guessed.
- Encoding, BOM, CRLF/LF/CR counts and final line termination remain visible.
- All eleven metadata header tokens must occur once. Header lines, column labels
  and unit rows are compared exactly, without trimming or normalizing them.
- The data markers must occur once in the correct order. СИ-1/4/5 rows must have
  20/26/33 fields respectively, including empty trailing fields. Empty periods are
  accepted if the surrounding structure is complete.
- Date/hour keys must be valid dates and report hours 1–24. Duplicate keys are
  rejected because row reconciliation would be ambiguous. Missing/unexpected rows
  are counted separately. Common rows are aligned by key while original row order
  is still compared explicitly.
- Changed cells are classified as numeric spelling, numeric value, missing-token
  or value changes, or other text changes. Decimal arithmetic avoids binary-float
  tolerance masking. Numeric spelling equality never grants byte parity.
  Extreme numeric strings that Decimal cannot compare remain explicitly unpaired
  numerically (`NUMERIC_UNCOMPARED`). Dash, blank and zero remain distinct.

Difference locations use data-row numbers and one-based column positions, capped
at 100 examples while retaining complete category counts. The output contains no
source header contents, dates, serials or measurement values. Input reports remain
unchanged; an output path resolving to either input path is rejected.

`valid` means structurally parseable under this comparator, not an approved report.
`exactFileMatch` requires valid structures, identical bytes and identical filenames.
Even then `approved` and `sourceTrustVerified` stay false: matching two files does
not verify their provenance, source database, period, configuration or business
correctness. Headers and units are checked for equality, not semantic accuracy.
No interval timezone or timestamp-convention interpretation is inferred.

## Usage

Keep reference and candidate files in separate directories under their original
filenames. Run with the explicitly selected scheme:

```sh
python3 tools/discovery/compare_reports.py artifacts/reference/device.txt artifacts/candidate/device.txt --scheme SI-1 --output artifacts/comparison/device.json
```

Exit status is 0 for an exact valid file match, 1 for valid reports with differences,
and 2 for invalid report structure. File access/CLI errors also fail the command;
they are not comparison evidence. Complete multi-device reconciliation still needs
file-set/filename inventory, generator version/configuration, approved bindings,
period provenance, and review of intentional differences.

## Verification

All 46 discovery tests pass. Ten added tests exercise all three widths and empty
periods, UTF-8/UTF-16/BOM/line-ending changes, exact decimal differences, blank/dash/
zero distinction, row reordering and missing rows, duplicate keys, invalid markers,
headers/date/hour/width validation, invalid encoding, filename/header/unit changes,
bounded diagnostics, CLI exit codes and input overwrite protection.

No database was started or queried. No runtime export implementation or integration
flag changed. This tooling is ready for reference files; numerical/format parity
has not yet been established and status decoding remains deferred.
