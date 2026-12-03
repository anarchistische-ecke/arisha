# Thirty-one-day reading capacity — 7 October 2026

The offline implementation extends the bounded SPT940 hourly snapshot adapter
from seven to thirty-one days. Enabled configuration still requires one to three
unique positive device IDs and exact whole-hour start/end values. Application
configuration defaults and the existing deployment's selected period are unchanged.
This capacity change does not approve a wider live source period or mapping.

The source query now requests at most configured hours plus one sentinel row:
745 rows at thirty-one days, 169 at seven days, and four for a three-hour scope.
Device ID and Moscow-local period endpoints remain bound JDBC arguments, with
the existing five-second statement timeout. Duplicate source keys, duplicate or
off-hour timestamps, rows outside the exclusive configured endpoints and excess
rows refuse capture. The transactional store independently rejects malformed
hour/key sets before publishing. At most 2,232 actual hourly readings can belong
to the three configured devices; gap rows are rendered by the existing provider.
No vendor write or new source scheduling behavior is introduced.

V17 replaces the original seven-day database CHECK with a named thirty-one-day
CHECK. V4 remains unchanged. The migration changes no snapshot rows or current
pointer. The provider still requires exact equality between saved and configured
periods, so a seven-day configuration cannot expose an unrelated thirty-one-day
snapshot. Screen requests remain limited to thirty-one days, exports to 366 days
and pages to 500 rows. UNKNOWN quality remains UNKNOWN; no source status is
inferred. Null values, missing hours and true zero values remain distinct.

## Local verification

The focused run uses a public pinned PostgreSQL container, synthetic Java/JDBC
fixtures, real application services, MockMvc security checks and actual durable
CSV/XLSX workers/downloads. The archive gateway is mocked for integration;
separate JDBC tests verify its exact query/bounds and fail-closed behavior. No
production connection, SQL Server call, retained capture or application image is
used. The synthetic PostgreSQL container is independently confirmed removed.

Twenty-five focused tests pass with no skips. The new six-test integration suite
stores 2,154 actual source rows across three devices (718 per device) and
reconciles all 744 hourly positions and both channels, including gaps, nulls,
zeros, UNKNOWN quality, final-hour inclusion and UTC/Moscow provenance. It
reconciles six downloaded artifacts and hashes, checks HTTP permission and
500/244 pagination boundaries, concurrent complete reads from 25 threads, failed
refresh retention and cursor invalidation after successful refresh. Those threads
are correctness evidence, not 25 actual TLS accounts or a latency acceptance run.
A separate actual V16-to-V17 migration test preserves an existing seven-day
snapshot/pointer, accepts exactly thirty-one days and refuses an extra hour.

Focused evidence is retained at
`artifacts/deployment/reading-capacity-proof-20261007/focused-verification.json`.
The first full gate passed all 351 backend tests but intentionally stopped at
the inventory health drill's V16 schema-review guard. V17 only changes the reading
period CHECK; all source-health, audited ownership, collector and transition SQL
was reviewed against that migration. The synthetic health drill now applies
through V17. Saved-image drill bootstrap accepts only reviewed V16/V17 and the
month workload independently requires exactly V17 before seeding; future schemas
still refuse. The final gate and committed source-package binding are recorded
below once terminal and independently validated.

## Representative Linux workload

`representative_load_drill.py` defaults to `--reading-days 31`. Explicit
`--reading-days 7` reproduces the historical period, including saved V16 capacity.
The fixture, seed, request oracle, admission totals and workbook checks all derive
hours/end from the selected period. Invalid or inconsistent fixture periods
refuse before seeding. Full pagination uses 37 rows per page: twenty-one pages
for 744 hours or five for 168. Repeated cursors, premature ends and missing rows
refuse. Shifted periods outside the snapshot, oversized screen/export ranges
and the actual migrated database period constraint are checked separately.
The period-verification flag establishes reconciled thirty-one-day pagination;
full acceptance also requires the load report's successful performance and export
results.

The timed reading route requests the first 200 rows of the complete selected
period; the separate full pagination pass verifies every hour. Twenty-five distinct
TLS accounts, ten requests per route per account, twice measured source volume,
adverse UUTE topology, all fifty concurrent workbooks, worker limits and original
deadlines are retained. Reading p95 remains 5,000 ms and other routes 2,000 ms.
Every reading workbook must now reconcile 744 rows in the default workload,
including source update time and all value/quality cells.

For a split-host measurement, start `tools/operations/representative_offhost.py`
on the client machine. Set `--fixture-forward-port` to the client's loopback
forward to the Linux fixture proxy, and connect the Linux runner to the client's
loopback bridge through a reverse SSH forward. Use the same one-time, private
token file at both ends. The Linux runner takes `--fixture-port`,
`--client-bridge-port`, and `--client-token-file` together. Both SSH listeners
bind to loopback. The client's HTTPS session checks the generated fixture CA
and uses a new TLS connection for every request. The client also runs the
interactive response oracle and sends route timings back to Linux. SQL and
workbook verification run on Linux. Only synthetic fixture data and traffic
cross the tunnel.

The report records `OFF_HOST_SSH_LOOPBACK` for this configuration. The request
counts, export overlap check, deadlines, and p95 targets are the same in
both configurations. The client's measured HTTPS time includes the forward.

Ten representative fixture/oracle tests pass, including exact month/week SQL
bounds, inconsistent periods, complete pagination and repeated/lost-page refusals,
and historical migrated-capacity reporting. The earlier seven-day measurements
remain historical evidence; they are not relabeled as a thirty-one-day pass.

Linux candidate build, saved-image V16-to-V17 upgrade/rollback compatibility,
actual 25-account load, all-fifty workbook completion, source-specific failure
recovery and live source-period review remain open while the server is unavailable.


## Final committed evidence

Implementation source `017eb6e5feefd35fb0795d0dadfc1ecb37a43175` passes final
full gate `20261007T092702Z-bigwork-verify-d51cae60c597`: 351 backend tests with
zero skips, 306 operations, 119 frontend, 14 Chromium, 146 discovery, three
security and six verification checks. PostgreSQL runtime/migration role boundaries,
OpenAPI generation, lint and build also pass. Independent complete-workspace
comparison reconciles all 523 tested names and hashes and three frontend files,
with no tracked source changes during the gate.

The actual source CLI completed successfully before independent Git/gate/archive
validation. Package `artifacts/deployment/reading-capacity-source-proof-20261007`
reconciles all 523 committed source members, three frontend hashes and all twenty
current recovery tools. Its source archive SHA-256 is
`78e674e72ecfacfaa2460c91701d611d9473494c1425522f452f2d6ce9557761`;
Git bundle SHA-256 is
`dc0a0a4db032c248007e8f996dc75b2bb90c92c007535e245d2c8543b79acef9`;
verification archive SHA-256 is
`cdd383ae57b0ba830450882758559dd74b397a783c284f84010e2b80898c14dc`.
The independently audited focused report SHA-256 is
`607b2af7ba6b32aab0a59a54684dff9e6d289a03a033e73f24e6207b8e6903e9`.
These are code/synthetic correctness scopes. No real application image,
production/vendor connection, retained Linux source material or deployment is
part of this Mac proof. Linux image/migration/rollback/load and live period
acceptance remain required, alongside all other open ledger rows.
