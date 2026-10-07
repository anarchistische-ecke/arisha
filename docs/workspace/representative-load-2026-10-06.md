# Representative inventory and export load — 6 October 2026

This work exercises the saved production application profile in generated,
network-confined Linux resources. SQL Server access, native inventory registration,
automatic pilot refresh, outbox delivery and real alert delivery remain disabled.
Synthetic UUTE bindings cannot approve actual mappings or wider source activation.
Real images, retained source captures and generated workbook evidence stay on Linux.

## Workload and oracle

The retained `artifacts/discovery/native-inventory-20261005-handoff-v1` capture is
validated through its projection, evidence/summary/snapshot hashes, consistent
read-only transaction and reference/count checks. Its aggregate volume is 2,247
devices, 386 nodes, 40 addresses, 2,269 attachments and 385 schemes. The attachment
distribution is 12 unattached, 2,201 singly attached and 34 multiply attached
devices. These are measured source facts; the adverse cases below are synthetic.

The deterministic fixture contains twice those entity counts: 4,494 devices,
772 nodes, 80 addresses and 770 schemes, with 816 synthetic UUTE content rows.
Additional adverse relationships produce 5,561 active attachments and a shared
node with 544 devices. It includes hidden nodes, excluded schemes, nodes without
addresses, inactive links, unattached devices and devices with 13/14 attachments.
The UUTE fixtures include both review states and absent scheme bindings. Names
and reference strings beginning with `=` exercise XLSX formula safety.

Twenty-five distinct authenticated REPORT_MANAGER sessions each issue ten
requests for every device/address/node/UUTE list/detail relationship route and
the supported seven-day reading route: 250 measured requests per route. Each
request establishes trusted TLS. Results must match the fixture's counts,
identities, attachment membership, reference values, hidden/excluded flags,
nullable addresses, hourly timestamps, zero/null/gap values and UNKNOWN quality.
Success statuses or empty responses alone cannot pass the harness.

Before generation, the same 25 accounts concurrently admit 25 complete filtered
inventory XLSX requests and 25 seven-day reading XLSX requests. An actual app
restart enables the ordinary workers; interactive requests then run while the
jobs generate. Database job start/finish times must prove overlap for both export
types. Queue sampling observes running jobs and runtime database connections.
All 50 completed downloads must match their stored SHA-256. Every inventory cell
in eleven columns and frozen snapshot provenance, and every reading value,
quality, UTC/Moscow timestamp and source provenance cell, is reconciled.

The inventory/detail/UUTE p95 target is 2,000 ms; the supported reading p95 target
is 5,000 ms. Exceeding a target produces `PERFORMANCE_TARGET_FAILED`, even if
workbooks reconcile. No threshold, user count or corpus is reduced to obtain a pass.

## Connection starvation reproduced and fixed

The original unmodified deployed V16 image `f3dba0b` failed concurrent warm-up.
Composite device, node and UUTE row mappers held an outer JDBC connection while
borrowing another for their related rows. Concurrent readers exhausted the
ten-connection pool. Actual Linux application logs retain sixteen
`SQLTransientConnectionException` occurrences. This is a count of logged
exceptions, not a completed latency benchmark or a count of distinct requests.

The failed attempt is retained at
`artifacts/releases/representative-load-tools-20261006/isolated-attempt1/artifacts/releases/representative-load-20261006-attempt1`.
Independent audit verified all ninety staged source members, unchanged original
image/archive, healthy production, and absence of generated prefix
`vzljot-restore-a429ffc253f5`, private roots and the temporary image archive link.
Application log SHA-256 is
`2a132f351a6d7f90544d5c6c1c2336d2379740727751e9d6576fca1f973a0bbc`;
independent failure record SHA-256 is
`fb4569633792a1f7d9e77c187bd16e596d9083ffc2b385d50ebe316df8f85bdb`.

Source `9c1c888cb52494df0eae284ea175ec5e6fdc11f3` binds repository reads to a
read-only transaction, so related JDBC queries reuse the connection. Four new
real PostgreSQL regression cases failed on the original code and passed after
the fix: device, node and UUTE details with a single application connection, and
25 concurrent composite readers sharing that same bounded pool. No enclosing
test transaction hides the nested borrow. Flyway bootstraps with two connections;
the pool is explicitly reduced to one before the actual reader checks.

Full gate `20261006T012113Z-bigwork-verify-a92e3d98ba01` passed 335 backend tests
with zero skips, 119 frontend tests, 14 Chromium checks, 146 discovery and 119
operations tests, plus contract, lint, build, security and runtime-role checks.
The gate source comparison is MATCH. A Linux-only candidate was built, saved and
inspected from that commit:

- Tag: `vzljot-operations:inventory-detail-candidate-20261006`.
- Image: `sha256:e07c581779dc0c10c69c631338989cd9f5bea87dc9feb14747146d037741070f`.
- Saved archive SHA-256: `da80865d76db30a44be2aa6da35a70a149c5d65ff8512ba1a040b26748071126`.
- Directory: `artifacts/releases/inventory-detail-candidate-20261006`.
- All three static files match the full-gate build; the compiled repository
  retains the transaction annotation and V16 migration.

The candidate is BUILT_VERIFIED_NOT_DEPLOYED. Its first rerun exposed a harness
filter error: `NONE` was not the API's `UNATTACHED` enum. The corrected harness
now checks its filters against the Java enum. The following run completed all
2,500 measured HTTP requests and proved that connection starvation was removed:
its application log contained zero `SQLTransientConnectionException` occurrences.
It still failed the required UUTE-detail p95 (2,090.01 ms against 2,000 ms) and an
inventory job hit the unchanged 60-second `EXPORT_DEADLINE_EXCEEDED` limit. This
run does not prove that all fifty workbooks completed or reconciled.

The failed runs remain under `isolated-attempt2` and `isolated-attempt3` in the
Linux tools directory. Independent audits verified all ninety source files,
resource/private-root removal, temporary image-link removal, unchanged saved
image archives and healthy production. Attempt-three application log SHA-256 is
`f89d2d9fcbaa84f9a5fde78368cbacfe22d6998e3f176e8508cf16a87b950e82`;
independent failure record SHA-256 is
`8f39e077e36fbdcadd8822f996ae27d30762b657384cba30163e3f38aa2df254`.

Source `01c63e9e6e609ec28ecde4f3d9104a396e445915` reduces export progress database
writes to at most one per thousand additional rows or two seconds, with a
mandatory final claim check. The writer still checks the original deadline every
hundred rows; token fencing, cancellation, snapshot integrity and publication
checks remain enforced. UUTE detail now reads scheme fields from its existing
join instead of issuing a redundant lookup. Four progress tests and a fifth real
single-connection PostgreSQL case verify lost claims, monotonic progress and all
scheme dates, flags and its own source timestamp. Full gate
`20261006T014442Z-bigwork-verify-addc7d77a4ff` passed 340 backend tests with zero
skips, 119 frontend, 14 Chromium, 146 discovery and 120 operations tests, plus
contract, lint, build, security and runtime-role checks; source comparison MATCH.
The new Linux-only candidate was built, saved and inspected successfully:

- Tag: `vzljot-operations:inventory-throughput-candidate-20261006`.
- Image: `sha256:ea932fde5a36a66633ef6c8c3735f7b134c1896f7855a8c156cd0c00382e8661`.
- Archive SHA-256: `eb39f8ce96f27cb0c5b5450b7db4114a06c76220cd21e88b01eabfd36c60bb77`.
- Source: `01c63e9e6e609ec28ecde4f3d9104a396e445915`.
- Directory: `artifacts/releases/inventory-throughput-candidate-20261006`.

Its three static files match the full-gate build, and inspection confirms the
compiled progress helper, repository transaction and V16 migration. Status is
BUILT_VERIFIED_NOT_DEPLOYED. The unchanged attempt-four workload completed all 2,500 reconciled HTTP requests
in 102.59 seconds. All ten p95 targets passed:

| Route | Requests | p95 ms | Target ms |
| --- | ---: | ---: | ---: |
| Devices | 250 | 1736.04 | 2000 |
| Device detail | 250 | 1239.52 | 2000 |
| Addresses | 250 | 1386.44 | 2000 |
| Address detail | 250 | 1066.20 | 2000 |
| Address nodes | 250 | 1340.92 | 2000 |
| Node detail | 250 | 1258.03 | 2000 |
| UUTE list | 250 | 1436.53 | 2000 |
| UUTE detail | 250 | 1890.17 | 2000 |
| UUTE devices | 250 | 1788.71 | 2000 |
| Seven-day readings | 250 | 1788.87 | 5000 |

An inventory export nevertheless hit the original 60-second deadline. This run
proves interactive route performance under the admitted/generated export load;
it does not prove that all fifty workbooks completed or reconciled. The export
item remains open. Attempt four is retained under `isolated-attempt4` in the Linux
tools directory. Its independent audit confirms all ninety source hashes,
zero connection-timeout exceptions, resource/private-root/image-link removal,
unchanged retained images and healthy production. Application log SHA-256 is
`f5479fca0916576c292786f53e4cda411a214f5b19308f8e88d2ef8f1e9cb4ad`;
independent failure record SHA-256 is
`f27155864422231c87dea838a91576dcad18061ecece71b72d547dde2cfa0a00`.

A separate diagnostic pass retains progress/state timestamps and requests one
JVM thread dump while generation runs. It uses the same saved image and workload;
its additional observation is explicitly diagnostic evidence. The first job stayed
at zero persisted rows for over thirty seconds, first reached 100 rows at 39.43
seconds and failed after persisting 1,800 of 4,494 rows. The scheduled thread dump
shows Apache POI's XMLBeans `SchemaTypeSystemImpl$StringPool.readFrom` during
`SXSSFWorkbook` construction. This establishes a cold initialization cost in the
first job; it does not prove that initialization is the only remaining bottleneck.

The diagnostic trace SHA-256 is
`8d3b99d23ed1d7d3a023c39e68cb4055926991d2e58a700cc3e88b35e6af26c4`.
Its independent audit verifies ninety sources, all 198 trace entries, the retained
stack, first-job failure/progress, image preservation and resource removal.
Audit SHA-256 is
`ebc8d215b556650b4c5e9e38c552ebd9fdd26f10f1fc3efdb3056d4c90427ab2`.
This pass had additional observation overhead and is not acceptance evidence for
route latency; several p95 targets failed.

Source `7eb0467f0db1a1476d780e71b4f55cc1517d8636` initializes the ordinary XLSX
writer as a Spring singleton before context refresh starts scheduled workers.
It writes no job/source records, uses an empty workbook and the writer's normal
temporary-file close/disposal path, and fails startup if initialization fails.
The original worker deadline remains sixty seconds. Initialization time is logged
and will count in the measured application startup/recovery scope. Full gate
`20261006T124211Z-bigwork-verify-2f95719c8e8d` passes 340 backend (zero skips),
119 frontend, 14 Chromium, 146 discovery and 120 operations checks, plus contract,
lint, build, security and runtime-role checks, source MATCH. Its new saved-image
build and unchanged acceptance workload still require Linux evidence. Production
remains on `f3dba0b`.

## Reading-period limit

The actual production-profile fixture reconciles 168 hourly readings over five
cursor pages. It distinguishes missing timestamps, null channel values, zeros
and UNKNOWN numerical quality. Requests outside seven days, including a 31-day
request, return `422 PILOT_PERIOD_OUTSIDE_SNAPSHOT`; screen requests over 31 days
return `413 READING_RANGE_REQUIRES_EXPORT`. Export requests over 366 days return
`422 EXPORT_RANGE_TOO_LARGE`. An actual isolated PostgreSQL insertion also proves
the deployed seven-day snapshot CHECK constraint rejects an eight-day snapshot.

These checks establish the current supported limit. They do not meet the plan's
31-day successful reading-view target. That implementation/load gap and the
source-specific failure scenarios remain open, as do live reconciliation and
business approval. This work contains none of the excluded later-phase modules.


## Offline month-sized harness — 7 October 2026

The [V17 reading-capacity implementation](thirty-one-day-readings-2026-10-07.md)
removes the local seven-day engineering limit. The representative harness now
defaults to `--reading-days 31`; explicit `--reading-days 7` preserves historical
V16 reproduction. Selected fixture bounds drive source configuration, SQL seed,
request totals, twenty-one complete pagination pages and every 744-row reading
workbook. Timed requests read the first 200 rows of the full month; independent
pagination reconciles the entire period. Twenty-five accounts, twice measured
volume, all fifty workbooks, original deadlines and p95 thresholds are unchanged.
The measurements above still describe seven-day runs. No thirty-one-day Linux
performance or all-fifty workbook success is claimed until the unavailable server
returns and the saved candidate runs the full workload.


The [offline source-JAR rehearsal](offline-export-workload-2026-10-07.md) now
reconciles the full month and all fifty workbooks on synthetic PostgreSQL with
25 accounts and 2,500 interactive requests. Independent full-cell/hash/timing/
source/process/resource audit passes. Those local Mac/standalone-Java-TLS results
are separate from the Linux saved-image/Caddy/hardware/resource-limited acceptance
run above, which remains required when the server becomes available. No Linux
performance or production readiness claim is changed by the offline evidence.
