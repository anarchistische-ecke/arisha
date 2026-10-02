# Read-only discovery tools

The [2 October evidence increment](../../docs/discovery/current-samples-and-binding-continuity-2026-10-02.md)
adds bounded JDBC production samples and `revalidate_bindings.py` for continuity
of original owner decisions under fresh identities. The revalidator checks
original hashes and reproduces old candidate evidence from retained workbook
cells, then flags changed/ambiguous current matches. It creates no new approvals
and performs no import. Production data and review pages remain private on Linux.

For a **fresh DBA export**, use the separate [DBA collection package](dba/README.md).
Its offline intake is `discovery_bundle.py`; owner review preparation/validation
is `binding_review.py`; `prepare_phase0.py` pins the selected local report reference
and consolidates the retained evidence. See the
[decision workspace](../../docs/15-phase-0-decision-workspace.md) for commands,
review records and remaining inputs. The restored-database guards below are unchanged.

Run from the repository root. SQL collection targets only the separately restored
`VzljotDiscovery` database in container `vzljot-discovery-20260922` and refuses a
writable database. Credentials stay in the container environment; SQL commands
never select connection secrets. The original backup and external workbook are
not modified. Start the retained container before collection and stop it afterward.

```sh
docker start vzljot-discovery-20260922
python3 tools/discovery/collect_mapping.py artifacts/discovery/mapping-20260922
```

`collect_mapping.py` retains a private identity export, unit catalogue and eleven
archive profiles. Source samples preserve sensitive identity and numeric data;
keep outputs under the ignored, restricted artifacts directory. Exact channel
identifiers are taken from SQL metadata under fixed table allowlists. Collection
requires working SQL Server/sqlcmd and may take time on full archive tables.

`reconcile_workbook.py` needs Python with openpyxl for read-only XLSX extraction
(the desktop bundled Python supplies it). It writes a JSON review report, not a
spreadsheet or import. Full original snapshot and hash must be retained separately.

```sh
python3 tools/discovery/reconcile_workbook.py artifacts/discovery/workbook-20260922/source.xlsx artifacts/discovery/mapping-20260922/identity.json artifacts/discovery/workbook-20260922/reconciliation.json
python3 tools/discovery/build_sanitized_fixture.py artifacts/discovery/mapping-20260922 backend/src/test/resources/discovery/sanitized-vzljot.json
python3 -m unittest discover -s tools/discovery -p 'test_*.py'
docker stop vzljot-discovery-20260922
```

Matching uses exact serial normalization and corroborating address/type evidence.
All results remain unapproved. Review the newer-workbook/older-backup mismatch;
never import these candidates automatically. The sanitized fixture masks floating
measurements and identities while preserving structures and time offsets; it is
not suitable for numerical report parity. Its source backup hash is recorded in
the discovery documents, not a live mapping approval.

TV7 follow-up and exception review (same isolated read-only runtime):

```sh
python3 tools/discovery/investigate_intervals.py artifacts/discovery/intervals-20260922
python3 tools/discovery/review_exceptions.py artifacts/discovery/workbook-20260922/reconciliation.json artifacts/discovery/mapping-20260922/identity.json artifacts/discovery/workbook-20260922
```

The first command also emits sanitized transition pairs under its output directory.
The retained test copy lives in `backend/src/test/resources/discovery/`.
The review page contains private matching inputs; keep it local. It has no network
requests or import/approval actions. Category suggestions never promote candidates.

Publish the latest metadata-only candidates after collection:

```sh
python3 tools/discovery/publish_mapping.py artifacts/discovery/mapping-20260923 artifacts/discovery/backup-20260922/backup-manifest.json docs/discovery/archive-mapping-candidates.json
```

Use the same collection directory for fixture regeneration. Published candidates
remain unapproved and do not affect application runtime mappings.


Per-device hourly continuity (SQL Server 2022 isolated restore):

```sh
docker start vzljot-discovery-20260922
python3 tools/discovery/profile_coverage.py artifacts/discovery/coverage-20260923 artifacts/discovery/mapping-20260923/identity.json artifacts/discovery/backup-20260922/backup-manifest.json
python3 -m unittest discover -s tools/discovery -p 'test_*.py'
docker stop vzljot-discovery-20260922
```

`device-coverage.json` is private; it includes original IDs, date bounds and bounded
examples. `coverage-summary.json` contains only aggregate inventory/continuity
counts and source-backup provenance. `continuity-pairs.json` contains sanitized,
per-table device tokens and shifted date pairs (at most 100 per table). Retained
public copies live in docs/discovery and backend/src/test/resources/discovery.
The manifest hashes these outputs and input identity/backup manifests. Candidate
missing-slot counts assume hourly Time semantics only inside observed spans;
null, reversed or fractional-hour intervals do not yield inferred missing slots.
No collector output authorizes a runtime mapping or interprets quality codes.


Channel occupancy counts (same isolated read-only restore):

```sh
docker start vzljot-discovery-20260922
python3 tools/discovery/profile_values.py artifacts/discovery/values-20260923 artifacts/discovery/mapping-20260923 artifacts/discovery/backup-20260922/backup-manifest.json
python3 -m unittest discover -s tools/discovery -p 'test_*.py'
docker stop vzljot-discovery-20260922
```

`device-value-counts.json` retains private per-device aggregates: column index
`nN` is non-null count and numeric `zN` is zero count, indexed by the accompanying
column list. `channel-value-summary.json` publishes only per-column aggregate
counts and device occupancy counts. Non-numeric zero/non-zero counts are null.
No raw readings are selected. The manifest hashes the evidence inputs and outputs.
Row and device totals must match the preceding archive profile. These counts do
not interpret status codes, approve channels, or turn missing archive rows into
null cells. The retained public summary is in `docs/discovery/`.


Offline report-template audit (JDK 21, no database or JDBC):

```sh
python3 tools/discovery/audit_report_templates.py artifacts/discovery/report-generator docs/discovery/generator-source-manifest.json artifacts/discovery/mapping-20260923 docs/discovery/channel-value-summary.json /path/to/jdk-21 artifacts/discovery/template-audit-20260923
python3 -m unittest discover -s tools/discovery -p 'test_*.py'
```

The JDK argument is the home containing bin/java and bin/javac. On macOS,
`/usr/libexec/java_home -v 21` reports the installed path. The script verifies the
five pure reference template source hashes before compiling them with the local
probe in a temporary directory. It never compiles or invokes the generator entry
point, report writer or updater. Exact plans are retained in template-plans.json;
template-audit.json compares positions with schema and occupancy evidence and is
published as docs/discovery/report-template-audit.json. The manifest hashes the
probe, collector, reference classes and evidence inputs/outputs. Unknown query
shapes fail validation. This is structural evidence, not numerical golden output.


Compare a retained reference/candidate report pair offline:

```sh
python3 tools/discovery/compare_reports.py artifacts/reference/device.txt artifacts/candidate/device.txt --scheme SI-1 --output artifacts/comparison/device.json
```

Use SI-1, SI-4 or SI-5 explicitly. Keep original basenames in separate directories.
Exit 0 means exact valid bytes/name, 1 means differences, 2 means invalid report
structure. UTF-16 requires a BOM; no encoding guesses or numeric tolerances are
applied. Numeric equivalence is diagnostic and does not hide spelling differences.
Output contains hashes, counts and bounded row/column locations, without original
cell values. Input paths cannot be used as the output path. An exact match remains
unapproved and does not prove source trust. See the report-comparison discovery
note for limitations and evidence still needed before numerical parity sign-off.


Compare complete report runs against a declared file manifest:

```sh
python3 tools/discovery/compare_report_runs.py artifacts/run-manifest.json artifacts/reference-reports artifacts/candidate-reports --output artifacts/run-comparison.json
```

Copy docs/discovery/report-run-manifest.example.json and replace every synthetic
placeholder with actual retained context and expected filenames/schemes. Report
directories must be flat, contain only regular files and exclude logs/manifests.
Every extra file is reported; files absent on both sides still count as missing.
Exit 0 requires an exact complete run, 1 indicates differences/incomplete file sets,
and 2 indicates invalid reports/inputs or read failures. Output must be outside
both report directories. It includes filenames and should remain private. Context
is declared, not independently verified; exact matches never approve a baseline.


The latest workbook recheck is retained separately under workbook-20260923. Use
reconcile_workbook.py with the original workbook-20260922/source.xlsx and latest
mapping-20260923/identity.json; then run review_exceptions.py against the new report.
Reconciliation version 2 includes identitySha256, candidateAttachmentIds and
all duplicateSourceRows. Repeated serials are duplicates even with no source
match. A scheme must explicitly reference the candidate device's sole attachment;
sharing a node is insufficient. Missing node/address evidence remains ambiguous.
The review page displays those links without changing any approval or binding.

## Native inventory evidence

`capture_inventory_evidence.py` runs only on Linux against the healthy deployed
production image. It reads the exact image's adapter/driver, never registers the
broader publisher and never changes source settings or permissions. Use a new
private evidence directory for each run:

```sh
python3 tools/discovery/capture_inventory_evidence.py \
  artifacts/discovery/native-inventory-new-metadata \
  --container vzljot-operations-app-1 --mode metadata
python3 tools/discovery/capture_inventory_evidence.py \
  artifacts/discovery/native-inventory-new-capture \
  --container vzljot-operations-app-1 --mode capture
```

Metadata mode requests five TOP(0) projections. Capture mode additionally runs
bounded read-only SNAPSHOT topology and independent local-date conversion checks.
Raw rows, metadata and logs stay in Linux evidence; stdout contains only an
explicit technical/aggregate allowlist. Capture does not approve a mapping or
install its observed fingerprint into runtime configuration. See the
[3 October native review record](../../docs/discovery/native-inventory-mapping-2026-10-03.md)
for scope, conversion evidence and remaining activation/review gates.
