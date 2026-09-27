# Trusted reference-run request

Compatibility reference selected by the project owner:
`/Users/freddycooper/Documents/report-generator`, commit
`22e9b4c80c78a8ccfb68062248d5013ed7f25823`. Source/build hashes are in
[generator-local-reference.json](generator-local-reference.json).

## Requested bundle

For every type/scheme present in the current installation and supported by the
selected Java generator, retain:

1. Deployed executable/distribution SHA-256, source commit if known, build identity,
   JDK/JDBC versions and JVM timezone. If deployment differs from the selected
   source, record that difference before declaring its files golden.
2. Exact `--from`/`--to` values, selected equipment IDs/filter, source installation,
   capture/run time and timezone. Include the expected device/file set independently
   of which files were successfully generated.
3. Effective non-secret output settings: headers, contract marker, parameters,
   scheme headers/units and naming behavior. Exclude credentials and endpoints;
   do not submit an unredacted config file.
4. Original output filenames and raw TXT bytes, per-item failures and complete
   run log with sensitive details removed. Hash files before transfer; do not open
   and re-save them through Excel/text editors.
5. Matching source identity/TGK01 selection rows and **all source rows needed for
   that period**, including terminal boundary rows. A current query made after
   readings changed is not proof of the historical run's inputs.
6. One representative device-list XLSX and its source rows, plus representative
   verification-import formats/results. Existing historical verification evidence
   is sufficient; do not execute `update-checking` to collect examples.

Private original artifacts must retain access restrictions. Public test fixtures
must be sanitized consistently and labelled derived; arbitrary value masking does
not preserve numerical golden parity.

## Coverage to request

The [decision matrix](reading-report-decision-matrix.json) enumerates all 18
type/scheme plans and their supported state. For each supported combination that
is present, capture normal-period, no-data and start/end-boundary cases, with
null/blank/dash, numeric zero and scientific notation where those values actually
occur. Record unavailable cases as missing evidence rather than inventing them.

Include a multi-device run with both successful and unsupported/error items.
Review filename collisions separately: the reference derives filenames from names,
so equal normalized names can overwrite a preceding output. A file set alone
cannot prove that every expected device produced a distinct file. Use disjoint
single-device reference runs to preserve evidence when collisions exist, and
record the collision as an explicit compatibility decision.

TSRV-024M SI-4 and SI-5 are unsupported by the reference. They need an expected
unsupported result if present, not a fabricated successful TXT file. Current
production presence and approved device/scheme bindings remain unresolved.

## Contract established from source

- UTF-8 without BOM, CRLF, tab-separated fields and existing header/data markers.
- Null/blank/dash become dash; scientific notation expands to plain decimal;
  ordinary numeric spellings are otherwise retained after trimming.
- Inclusive JDBC-date `SourceTime BETWEEN` filtering, per-template end-hour
  exclusion, and source-time ordering. Equal source-time ordering needs evidence.
- Source-name filename transformation and per-device exception isolation.
- Existing SQL-procedure UTF-16/ordering differences are not the selected target.

These are source facts. Actual execution still establishes JDBC/timezone, source
query, formatting and deployed-build compatibility.

## Comparison and acceptance

Use the existing `compare_reports.py` for individual pairs and
`compare_report_runs.py` with the declared expected run manifest for complete runs.
Keep manifests outside flat report directories. The tools check missing/unexpected
files, exact names/bytes, BOM/encoding, CRLF, headers and row/cell differences.
Declare intentional differences explicitly; do not normalize bytes until tests pass.

Phase 0 needs trusted baseline inputs/outputs and approved reference scope. The
new application generator and two full production-cycle comparisons remain later
delivery work. Matching two copies of the same reference output is not candidate
implementation parity.
