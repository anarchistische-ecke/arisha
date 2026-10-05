# Durable inventory XLSX exports — 5 October 2026

Status: implemented and full-gate verified; isolated Linux V16 upgrade/restart and
database/artifact recovery passed. V16 is DEPLOYED_VERIFIED on homeserver-ts;
its new production backup passed exact-image durable recovery.
This is the inventory export deliverable in the remaining-engineering ledger.
It does not activate native ingestion or implement later-phase reports/workflows.

## Request and frozen snapshot

The device registry retains its immediate XLSX downloads and adds background XLSX
for the applied filters or the exact selected devices retained across pages. The
jobs tray offers a separate inventory type with persisted progress, cancellation,
retry and download. Successful admission identifies the captured row count.

`POST /api/v1/inventory-export-jobs` requires `inventory.read`, a current enabled
application account without required password rotation, CSRF and an idempotency
key. SELECTED accepts 1–500 distinct current device UUIDs, with no filter fields;
a stale selection fails as a whole. FILTERED accepts the existing search/type,
attachment, name order and inclusive verification-date filters, up to 10,000 rows.
An empty filtered result produces a workbook containing its headers and provenance.

One local PostgreSQL REPEATABLE READ transaction captures the exact projected rows
and installation/ownership/mapping/publication provenance. No vendor query runs.
A separate READ COMMITTED admission transaction rechecks current permissions,
serializes request-key and queue-limit decisions and commits the immutable snapshot,
request, snapshot hash, History event and outbox message together. Capture releases
its database connection before admission; concurrent requests cannot consume a
second connection while holding the first. Canonical request replay returns the
original job without recapturing a changed registry.

Snapshots are limited to 15 MiB of compact JSON and public source metadata to
900 KiB, with independent database limits. Listing/get responses contain source
metadata, hashes and the selected count, without frozen rows or selected UUIDs.
Requester-only access applies to get/cancel/retry/download; current administrators
may act on other jobs and list all. Downloads also require `reports.download`.
Worker permission checks use current database roles and account state at start
and publication. History exposes only its supported personal event metadata.

## Execution and retention

The queue admits at most 100 active jobs globally and 10 per requester. Claims
serialize a maximum of two RUNNING jobs across processes; each process writes one
inventory workbook at a time. SXSSF retains 100 in-memory workbook rows. The frozen
JSON itself is read as one bounded snapshot. A 60-second cooperative generation
deadline and run-token/heartbeat checks fence delayed or cancelled workers. Physical
I/O must return before the process's execution slot is released.

Cancellation covers QUEUED and RUNNING jobs and is idempotent. It invalidates the
run token before returning. A lost five-minute heartbeat becomes FAILED once and
cannot be revived by an old worker. FAILED/CANCELLED jobs can retry the original
snapshot under a new job UUID and idempotency key until the original input expiry;
retry does not extend that expiry or read current registry rows.

V15 adds separate inventory job/artifact tables. Frozen fields are protected by a
database trigger; terminal snapshot payloads can be cleared only after expiry.
The shared configured retention defaults to 1,826 days (five years), matching
the project policy for bulk source/output artifacts. Expired queued inputs fail;
expired terminal payloads are erased while source metadata and hashes remain.
Files publish atomically under `inventory/`, with digest/size verification before
audit and download. Failed publication transactions can leave inaccessible orphan
files; the separate inventory cleanup removes unreferenced files after 24 hours.
Hourly maintenance handles input/file expiry. Reading cleanup does not traverse
inventory files, and storage readiness probes both publication directories.

The data sheet preserves the existing immediate workbook's eleven columns,
formatting and literal text cells. Multiple attachments retain their count and
existing address-display projection; neither constitutes an approved unique
placement. A separate provenance sheet contains capture time, request/snapshot
hashes and source versions. Long Unicode metadata is split across Excel text cells.

## Deployment and recovery work still required

The implementation is deployed on homeserver-ts. The distinct
Linux candidate is retained and its actual V14-to-V16 migration, runtime grants,
trusted HTTPS queue/generation/download and queued/cancelled/completed restart
and database/artifact recovery are verified. The new encrypted production
backup also passed exact-image recovery; see the deployment evidence below. Interrupted
worker recovery has PostgreSQL test evidence; representative Linux failure checks
remain part of the failure/load deliverable. Representative concurrent workbook/load
and failure evidence remains part of the wider engineering objective.

Older compatible native images cannot claim these separate jobs or traverse the
inventory artifact directory. During a fallback to an image without inventory
export endpoints, inventory processing and downloads are unavailable; restore the
candidate to recover them. Retention is not claimed to run during such a fallback.
The separate FULL topology/ownership compatibility drill must still prove retained
state with actual distinct images. No owner acceptance or reference XLSX parity is
inferred from synthetic workbook checks.

## Verified evidence

Full gate `20261005T194225Z-bigwork-verify-54cb27ef930a` passed with 315 backend
tests and zero skips, 115 frontend tests, 13 real-backend Chromium tests,
146 discovery checks and 57 operations checks. The copied verification source
matched the working tree throughout the run. API generation, lint, build and
PostgreSQL runtime/migration role checks passed. The V15 operations health drill
retains its explicit migration-version guard.

The 15 inventory export integration cases exercise frozen/formula-looking rows,
multiple attachments and inclusive dates, empty workbooks, canonical replay,
current permission/owner boundaries, cancellation fencing, preserved retry/expiry,
interrupted recovery, immutable inputs, input/file expiry, outbox rollback,
verified download, HTTP authentication/CSRF, keyset paging and claim/queue limits.
Twenty-five simultaneous requester threads admit exactly ten jobs; different
requesters racing at 99 active jobs admit exactly one more. Concurrent replay
commits one snapshot and one requested audit. These bounded synthetic checks do
not replace the representative two-times-source load/recovery deliverable.

Chromium creates an actual job through the registry and exercises jobs-tray type
selection, cancellation, retry with unchanged hash/time/expiry and active filtering.
The browser gate disables workers; real XLSX generation and HTTP download are
exercised by the PostgreSQL integration suite, not inferred from the browser UI.
Large Unicode provenance and both publication-directory symlink refusal paths
have additional regression checks.

On 6 October, actual Linux candidate `f3dba0b` migrated an encrypted PILOT backup
from V14 to V16. A queued export survived restart; cancellation and retry retained
the original frozen snapshot despite a restored-registry change. Its workbook
matched all eleven frozen columns and hash/capture-time provenance. The stopped
app's database/artifact pair was then dumped, the guarded private volume cleared,
and both members restored. Export/operational table hashes matched before restart;
the completed workbook downloaded with the same digest and a pending job generated
a second reconciled workbook. All raw data stayed in the private Linux exercise
and was removed. See the [recovery evidence](restore-image-validation-2026-10-05.md).
Production deployment/new-backup recovery is verified below. Representative
concurrent generation/load and external workbook parity remain open.

Production V16 image `f3dba0b` is DEPLOYED_VERIFIED at 01:41:51 Moscow on
6 October. Served assets matched the tested manifest, protected export endpoints
denied anonymous access, and runtime role boundaries passed. New encrypted point
`20261005T223435.799518Z.tar.gz.age` passed exact-image recovery in 393.74 seconds,
including queued restart/cancellation/frozen retry, two workbooks and actual
database/artifact recovery with resumed pending generation. All exercise data and
resources were removed on Linux. Real production retains its one-device narrow
pilot; no wider ingestion or owner/reference acceptance is inferred.
