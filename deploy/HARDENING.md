# Deployment hardening

Production uses `vzljot_runtime` (DML only) and `vzljot_migrator` (public-schema
owner). The existing `vzljot_app` cluster administrator stays in the PostgreSQL
service for administration and backups; its password is absent from the app and
migration containers. Runtime cannot create/drop/truncate tables, create roles,
assume the migration role, or change Flyway history. Migration credentials are
available only to the explicitly invoked maintenance container, which exits
without starting Spring, workers, a web server, or vendor connectors.

## Existing installation upgrade

1. Run the full gate and build the exact candidate. Retain the current
   application image, configuration, and encrypted recovery points.
   [Source preparation](../docs/workspace/release-source-2026-10-06.md) ·
   [Linux image build](../docs/workspace/release-build-2026-10-06.md)
2. For active FULL inventory, use the approved permit for the candidate and
   fallback. Rebind through the authenticated inventory controls with scheduling
   disabled, then leave inventory paused for preparation. A change to protected
   inventory source requires the owner's approval for the exact review packet.
   [Inventory pause and replacement](INVENTORY.md#pause-compatible-rollback-and-reviewed-replacement) ·
   [Protected-source review](../docs/workspace/native-image-upgrade-2026-11-06.md#review-of-protected-source-changes)
3. Run guarded release preparation in the maintenance window. It creates and
   tests two encrypted backups with separate purposes. The first exercises the
   candidate and fallback in isolation. The second proves exact recovery of the
   running release. Start the live switch from the successful preparation before
   it expires, with no scheduled backup running concurrently. The guarded switch
   applies migrations with the migration role, verifies grants, verifies HTTPS,
   and checks the fallback when the migration state permits an image rollback.
   [Release preparation](../docs/workspace/release-preparation-2026-10-07.md) ·
   [Release application and fallback](../docs/workspace/release-application-2026-10-07.md)

After the switch, verify live readiness and release assets, restore inventory
scheduling, and use the authenticated resume action. Check that a generation
publishes in the new owner epoch. Record the first scheduled backup of the new
image and run an isolated exact-image restore from it.
[Latest verified rollout](homeserver.md#20-december-2026--v39-scheduled-refresh-rollout)

Record the archive name, UTC completion time, checksum and image ID on
Linux after the next 03:30 Moscow run. Check them against the new image and
preserve the point in a [standalone bundle](#standalone-recovery-bundle)
before the seven-copy rotation expires it. Check the restore receipt before
closing the rollout. The latest pointer and scheduled log are both replaced
on subsequent runs. If the first point has already expired, record that gap
and identify the later point actually restored.

For a fresh install, start PostgreSQL first, provision its roles, run migrations,
reapply role grants, then start the app and proxy. The role provisioner is
`tools/operations/provision_roles.py`. Production startup leaves Flyway
execution to the maintenance container. If a migration fails, keep the app
stopped until the previous image is verified against the actual schema.

## Outbox delivery

Migration V5 adds bounded claims and retry scheduling to `outbox_event`.
`OUTBOX_DISPATCH_ENABLED` defaults to false. Keep it false until a concrete
consumer is registered and its idempotency and recovery behavior are accepted;
the application refuses to start with dispatch enabled and no consumer. Pending
events are retained. The dispatcher claims one supported event at a time,
retries failed delivery with backoff, and records attempts, the next retry time
and a sanitized error code. The `vzljot.outbox.delivery` metric counts published
and retried attempts.

Operators can inspect backlog without reading event payloads:

```sql
SELECT event_type, count(*) AS pending, max(attempt_count) AS max_attempts,
       min(next_attempt_at) AS next_attempt
FROM outbox_event WHERE published_at IS NULL GROUP BY event_type ORDER BY event_type;
```

## Current backup policy: Linux only

The Mac transfer was removed at the user's request on 28 September 2026. There
is no hourly backup/transfer task. The Mac backup directory, recovery key, launch
agent, copied release archives, imported recovery image and temporary restore
reports were removed. Current backups and recovery material reside on Linux.

User crontab: daily at **03:30 Moscow**, running `encrypted_backup.py`. It keeps
at most **seven copies / seven days**, with a **15 GB total encrypted-archive
cap (15,000,000,000 bytes)**. Older copies and their checksum files are deleted automatically. If a
failure leaves only an old last-known-good backup, that final copy is retained.
Checksums are verified before retention removes anything; corrupt/incomplete
sets cause failure instead of erasing previous recovery points.
The job publishes the new verified recovery pointer atomically before pruning
older archives. A failed pointer update leaves the previous archive available
through the last successful pointer.

The job checks space before stopping the app/proxy, reserving estimated staging
space plus 1 GiB free. If the source exceeds the configured budget or space is
insufficient, it fails without starting a new capture. After capture, encryption
is authenticated by streaming decryption and comparing the plaintext archive
hash. Plaintext staging directories/tar files are removed on success and failure.
A too-large encrypted archive is rejected without replacing previous backups.

Backup content: PostgreSQL, exports, Caddy data/CA, protected deployment environment,
Compose configuration and SQL truststore. Services are restarted even on capture
failure, and health is checked. Backups entail brief planned application downtime.
The recovery identity is mode 0600 under the server's mode-0700 directory
`~/.local/share/vzljot-backup-tools/identity.agekey`; archives live in
`~/vzljot-operations/backups/encrypted/` (mode 0700). These are server-local
recovery points; they do not cover loss of the server/storage itself.

`backups/encrypted/latest.json` records the latest verified local backup, retained
count/bytes and policy. Its private `verifiedCaptures` list keeps the last
32 successful publications, newest first, including manual runs. Each entry
records the archive name, finish time in UTC, immutable application image ID
and SHA-256 of the encrypted file. The first new run starts the history.
A missing or legacy pointer starts an empty list. Invalid history produces a
fixed warning and the next successful publication starts a fresh list.
Only the newest verified pointer and actual retained files count for recovery.
A receipt can outlive its archive and cannot prove a restore or identify the
scheduler that launched it. Retention and recovery ignore this list.

`backups/scheduled-backup.log` contains the last scheduled run and is overwritten
on the next run. Existing cron jobs are kept.
No remote transfers, Mac notifications or Mac recovery key are required.

## Local operations monitor

The application's separate operational-alert queue supports delivery to an
approved HTTPS receiver. Keep `OPERATIONS_ALERT_DESTINATION=DISABLED` until
the support owner has verified the receiver and its escalation path.
`SIMULATED` writes local test receipts. For real delivery, set
`OPERATIONS_ALERT_DESTINATION=WEBHOOK`, `OPERATIONS_ALERT_WEBHOOK_URL` and
`OPERATIONS_ALERT_WEBHOOK_TOKEN` in the private production environment file.
The URL accepts a hostname and path over HTTPS without credentials or query
parameters. Use a certificate trusted by the application JVM. The token is a
dedicated bearer credential.

The receiver accepts a JSON POST with `alertId`, `code`, `transition` and
`createdAt` (UTC). It must deduplicate by the `Idempotency-Key` header and
acknowledge a durable acceptance with HTTP 2xx. Arisha retries failed or
unacknowledged attempts with the same key. The administration dashboard shows
queued, retried and accepted events. A 2xx confirms receiver acceptance.
Separately verify that the intended person received both the incident and
recovery notices. Before falling back to an application image that predates
webhook support, set the destination to `DISABLED`.

`tools/operations/monitor.py` checks the current encrypted recovery point (present,
verified metadata, at most 26 hours old), disk use (80/90 percent), Compose
PostgreSQL/application/proxy state, and the pilot refresh error/age when automatic
refresh is enabled. It uses the application's readiness-based Docker health check;
the proxy check confirms its process is running. The monitor and metrics
collector can probe the backup lock concurrently in shared mode. An exclusive
backup writer temporarily defers service and pilot checks. Only the writer
that acquired the lock resets the 30-minute stall timer. Run the checksum
mode daily to rehash the encrypted archive. See the
[Linux installation and rollback record](homeserver.md#backup-and-monitoring-update).

The monitor writes private `artifacts/operations/monitor-status.json` and an
append-only `monitor-events.jsonl` with raise/clear transitions. Transitions also
go to the host journal under `vzljot-monitor`. Repeated failures do not flood the
journal. The files contain only codes and timestamps. These are **local alerts**;
no remote notification destination or support escalation is configured yet.
Inspect with `sudo journalctl -t vzljot-monitor` and `cat
artifacts/operations/monitor-status.json` on the server. The scheduled run log is
overwritten each minute. The status includes the event journal's committed byte
offset. The next check replays complete transitions after that offset if an
earlier run stopped before saving status. Keep the two files together during
recovery. The monitor repairs an incomplete final line and rejects invalid
journal cursors or complete malformed records.

Production crontab includes these entries alongside the backup job:

```cron
* * * * * umask 077; cd /home/appserver/vzljot-operations && /usr/bin/python3 tools/operations/monitor.py > artifacts/operations/monitor-run.log 2>&1 # vzljot-operations-monitor
3 5 * * * umask 077; cd /home/appserver/vzljot-operations && /usr/bin/python3 tools/operations/monitor.py --check-backup-hash > artifacts/operations/monitor-hash.log 2>&1 # vzljot-operations-monitor-hash
```

## Remote host alerts

The host sender reads the Linux monitor log independently of the app and
PostgreSQL. It stays idle until an operator configures a receiver and schedules
it. Use a mode-0600 JSON file owned by the Linux service account with
`url` for the approved HTTPS endpoint, `token` for its dedicated bearer
credential and `codes` for the approved monitor transitions, such as
`APP_DOWN`, `POSTGRES_DOWN`, `PROXY_DOWN` and `BACKUP_STALE`.

Run the sender once with `--initialize` as the service account to create its
checkpoint and include selected incidents already open. After that, run
`python3 tools/operations/host_alert_delivery.py --config /private/host-alert.json`
from the installation directory once per minute. Keep output in a private
operator log. Exit status 75 means another monitor or sender held the lock, or
initialization is waiting for the monitor to replay pending journal transitions.
The sender retries unacknowledged transitions on later runs with the same
idempotency key. The receiver must deduplicate and confirm durable receipt
with HTTP 2xx. Confirm that the assigned recipient receives both incident
and recovery notices before relying on escalation.

The sender detects replacement or truncation of the source log at its
checkpoint. Investigate before resetting the cursor. Preserve the log and
checkpoint together when moving an active sender. Keep the job disabled in
restore drills. If the entire host is unreachable, an external check is
required to detect the outage. [Public monitoring scope](../docs/17-public-service-status.md)

## Restore drills

Run the current encrypted Linux recovery point through the isolated database,
artifact, app and trusted-HTTPS workflow drill:

```sh
python3 tools/operations/run_encrypted_restore.py \
  --age /home/appserver/.local/share/vzljot-backup-tools/package/usr/bin/age \
  --identity-file /home/appserver/.local/share/vzljot-backup-tools/identity.agekey \
  --app-image vzljot-operations:history-outbox-20260930 \
  --image-archive artifacts/releases/964cfaa/image.tar \
  --https-workflow
```

The runner verifies the encrypted archive checksum, decrypts into a private
temporary directory, safely extracts it, invokes `restore_drill.py`, writes a
mode-0600 summary to `backups/encrypted/restore-verification.json`, and removes
plaintext on success or failure. Use the image tag and saved archive matching the
backup's manifest. A mismatched image is rejected before application startup.
The HTTPS option requires host OpenSSL with Argon2id KDF support and `curl`.

For an isolated candidate upgrade, append
`--candidate-release artifacts/releases/RELEASE` and select that retained
release's actual image tag. The candidate's source, verification, saved archive
and loaded content are checked independently; the original backup manifest is
never changed. Its report is `CANDIDATE_UPGRADE`, distinct from
`EXACT_BACKUP_IMAGE` recovery. Both modes revalidate the image immediately before
boot. See the [image validation contract](../docs/workspace/restore-image-validation-2026-10-05.md).
This does not prove native FULL rollback or authorize live source activation.

Run long exercises in a retained terminal/session and inspect the actual process,
result file and disposable-resource cleanup. A missing transient systemd unit is
not proof of completion. The encrypted wrapper waits for its owned drill process
group to finish cleanup on timeout/termination before erasing temporary plaintext.

For a manually extracted backup, run:

```sh
python3 tools/operations/restore_drill.py /private/extracted/backup \
  --app-image MATCHING_SAVED_IMAGE --image-archive MATCHING_IMAGE_ARCHIVE \
  --https-workflow
```

The drill checks manifest hashes, restores into a disposable PostgreSQL instance,
verifies all active artifact sizes/hashes and tests runtime permission boundaries.
With `--app-image`, it checks the saved image identity and boots the application
on an internal Docker network, with external connectors disabled. With
`--https-workflow`, the restored Caddy data serves a loopback-only HTTPS port.
The client validates the backed-up CA and original site identity, then tests
anonymous denial, a temporary restore-only account's login, protected inventory
and logout. Only the disposable proxy joins the second network needed for the
loopback port. All disposable containers, networks, volumes and the test account
are removed. The report measures elapsed restore time and recovery-point age.
This is a same-server isolated exercise; loss of the entire host or its local
recovery material, browser trust-store setup and human support handover remain
outside this drill.

For releases with the shared History reader, combine `--history` with
`--https-workflow`. The disposable restore verifies anonymous/logout denial,
owner-only personal events, retained deleted-view values and keyset pagination
using a temporary viewer's saved-view operations. These operations run only in
the isolated restored database.

For releases with the shared reading export jobs API/tray, add `--jobs` to the
`--https-workflow --metrics --reading-xlsx` restore exercise. It verifies a
new viewer's empty own scope, shared operational metadata, keyset pagination
when multiple jobs exist, changed-scope cursor rejection, and completed XLSX
job/artifact metadata in the temporary administrator's own scope. Anonymous
and completed-logout requests are denied. The tray itself is exercised against
the real verification backend by Chromium; this restore check covers its API.

For reading-export event releases, add `--events` to the `--jobs` exercise.
A temporary viewer receives only its own initial resync; logout closes that
stream. The temporary administrator receives a committed XLSX job hint and
refetches authoritative job/artifact state; logout revokes that stream too.
Events carry collection revisions and optional job IDs, never credentials or
reading/source payloads. These checks run through the restored CA-validated proxy.

For grouped inventory search releases, add `--search` to the HTTPS exercise.
The temporary viewer searches by the restored device's exact source ID and opens
its UUID detail; an attached address is searched/opened by UUID and reconciled
against its stored path. Group bounds, blank-input rejection, anonymous denial
and denial after logout are checked. Reviewed UUTE search/navigation is covered
by synthetic PostgreSQL/browser tests; the production pilot has no imported UUTE
bindings. All exercise accounts and data stay in the isolated restored database.

For inventory diagnostic releases, add `--inventory-metrics` alongside `--metrics`.
The restored PILOT-only baseline must have zero monitored wider scope. The drill
seeds a separate FULL fixture in the disposable database, reconciles aggregate
health and durable attempt counters through trusted HTTPS, restarts only the
restored application, checks stale/failed publication and removes the fixture.
The later audited-control checks also seed synthetic immutable History/outbox and
control, retain pause across restart, reject altered/deleted control and require
current-epoch/fingerprint publication after resume. The exact monitor/collector
queries run as the runtime role in read-only transactions. Append-only fixture
History remains until the disposable database is destroyed.
It also verifies logout denial. No live ownership transfer or source capture runs.
The [diagnostic contract](../docs/workspace/inventory-diagnostics-2026-10-03.md)
documents fixed tags, the five-second shared cache and unavailable/unknown values.

## Release recovery

When staging a source archive over an existing Linux checkout, use GNU tar's
`--no-overwrite-dir` (for example, `tar --no-overwrite-dir -xf source.tar`).
Preserve existing directory modes/owners, especially ignored `deploy/certs` and
private operational data. A restrictive staging umask can otherwise replace a
runtime-readable directory with `0700`. Before cutover, verify the non-root app
can traverse its certificate directory and read the configured public trust
store with `docker compose ... exec -T app sh -c 'test -r "$VZLJOT_SQL_TRUST_STORE"'`.
On this deployment, `deploy/certs` is `0711` and the public trust store is `0644`;
other private files keep their existing restricted modes. Avoid recursive
permission changes and preserve strict certificate verification.

Source archives/Git bundles and the saved application image remain on Linux under
`artifacts/releases/`. They are not generated every night. Verify the recorded
SHA-256 before loading a saved image. Docker's classic/containerd stores may
report different IDs; `--image-archive` can verify config digest, architecture and
layers against an archived image. All Docker bases, PostgreSQL and Caddy are
pinned by digest; remote Maven artifacts are versioned but not vendored, so a
source rebuild is not claimed to be byte-for-byte reproducible.

## Artifact readiness

The application readiness group includes PostgreSQL and the `artifactStorage`
check. It creates a unique small temporary file, forces its bytes to disk,
atomically moves it into the export directory, verifies the bytes and deletes
both probe paths. Existing exports are never changed. A blocked directory, failed
atomic move, I/O error or less than 64 MiB usable space makes readiness DOWN/HTTP
503; liveness remains independent so a storage outage does not imply a dead JVM.
Anonymous health responses do not expose filesystem paths or exception details.
`app.exports.minimum-free-bytes` controls the threshold (default 67108864).

## Account administration recovery check

Add `--users` to `tools/operations/run_encrypted_restore.py` alongside
`--metrics --https-workflow` to exercise local account management in the
network-isolated restored application. The drill creates a disposable staff
account through the administrator API, changes its temporary password, verifies
viewer denial, changes roles, revokes sessions, resets its password and disables
it. Old cookies must fail after each authority change. Account audit pages must
be bounded, nonoverlapping and exclude credentials; logout must revoke admin
access. These mutations occur only in the disposable restored PostgreSQL.

The administration UI is under **Администрирование → Пользователи и роли**.
Creation, profile/role/state changes, password reset and session revocation each
require the acting administrator's current password, a reason and confirmation.
New/reset accounts must change the temporary password on login. Display names
and reasons are retained in the admin-only journal; do not put passwords in
those fields. Temporary passwords are provided by the administrator and are
never returned in account/audit responses. Deliver them through an approved
private channel; the application does not send account emails.

An administrator cannot disable themselves, change their own roles or reset
their own password through this screen. Use the existing personal password-change
flow. Another enabled administrator can manage their roles/state. Revoking your
own sessions logs you out. A stale account version requires reopening refreshed
information. Account mutation, proof consumption, append-only audit and outbox
publication commit together. No source SQL Server rights are changed by staff
account administration.

## Login source limits

V10 adds a PostgreSQL source-address budget shared across all attempted usernames.
The default is **60 attempts in a five-minute window**, starting at the first
accepted attempt. Successful, unknown-user, disabled-user and wrong-password
attempts all consume the budget. A short committed reservation precedes password
hashing; authentication errors cannot refund it. Once exhausted, login returns
HTTP 429 / `LOGIN_SOURCE_THROTTLED`, records `FAILED_SOURCE_THROTTLED`, and creates
no session or account failure increment. Repeated blocked requests do not extend
the window. The existing five-failure account lock still applies independently.
Existing authenticated sessions continue working during a source block.

Addresses behind the same NAT share this limit. Operators can tune
`app.security.login-source.max-attempts` (1–10,000) and
`app.security.login-source.window` (one second–24 hours); invalid values prevent
startup. The throttle table contains address hashes and expiring counters, with
bounded cleanup every minute. Normal login auditing retains its existing policy.
The budget is shared between application instances and survives restarts.

Production must expose only Caddy, with port 8080 private to the Compose network.
Caddy discards the client's RFC `Forwarded` header and supplies `X-Forwarded-For`
from its transport peer. Spring resolves that trusted proxy address once; the
controller uses the resolved remote address. Do not expose the application
directly or add unreviewed upstream proxies/trusted-proxy settings. For a direct
development server without an edge proxy, set
`server.forward-headers-strategy=none`.

Add `--login-source` to the trusted-HTTPS encrypted restore drill to prove forged
`Forwarded` and `X-Forwarded-For` values cannot evade a seeded limit, restart the
disposable application and verify the same block, then expire the isolated window
and log in successfully. Fixture accounts/counters change only in the disposable
restored database. V10 is additive; the preceding V9 application image can run
against this schema when rolling back, though its login path will not enforce
source limits. Keep the new Caddy sanitization when rolling back the image.
Offline common/compromised-password screening was subsequently implemented on
2 October; see [the policy and corpus record](../docs/security/password-policy-2026-10-02.md).

## Offline password checks

Bootstrap creation, administrator account creation/reset and personal password
change use the same bundled policy. Known corpus matches return HTTP 422 /
`PASSWORD_COMPROMISED`; creation/reset/rotation changes do not commit on rejection.
No password or hash prefix is sent outside the application. Existing login
credentials continue to work and existing forced-change requirements remain.
The corpus is a finite SecLists common-password snapshot with 999,996 entries;
an unlisted password is not proof against compromise. Case/whitespace/Unicode
are preserved, with a shared 12–1024-code-point bound.

The packaged manifest/index are checked at startup; missing/corrupt resources
fail startup rather than disabling screening. The index adds approximately 32 MB
of memory per application instance. A new image is required to refresh it; the
source, license, build command and checksums are in the
[policy record](../docs/security/password-policy-2026-10-02.md). The complete saved
image/source archive includes these resources, so backup recovery stays offline.
Add `--password-policy` alongside `--users --metrics --https-workflow` in an
isolated encrypted restore to test denial in all API credential-setting paths
and retained account/session/proof state. It changes only disposable fixtures.
This release requires the existing V10 schema; no new migration is added.

## Local metrics collector

Run `python3 tools/operations/metrics_collector.py --summary` to inspect the latest
pilot/inventory/application aggregate without touching the vendor source. Enable collection
and its monitor watchdog with `METRICS_COLLECTOR_ENABLED=true` in `.env.production`
and exactly one `vzljot-metrics-collector` cron entry each minute. The release
installer preserves the existing backup and monitor cron entries. The private
SQLite history retains at most fourteen days/20,160 samples, with a 64 MiB database
cap. Capacity pressure transactionally retires oldest samples and can shorten
history; other write failures preserve the previous transaction. Query errors
and backup deferrals contain no preceding successful values.

`METRICS_COLLECTOR_FAILED`, `METRICS_COLLECTOR_STALE`,
`METRICS_COLLECTOR_STATUS_INVALID` and `METRICS_COLLECTOR_CLOCK_INVALID` are durable
monitor transitions. Check the collector cron entry, enabled flag, permissions,
free space and local PostgreSQL availability when raised. Do not delete history
to clear an alert: successful collection clears failures; backup deferral preserves
them. No source secrets or raw error messages are written to history or cron logs.
This telemetry remains Linux-local and is not included in the application encrypted
recovery set. See the [contract and verification](../docs/workspace/local-metrics-collector-2026-10-04.md).

Inventory health includes `INVENTORY_REFRESH_PAUSED` and
`INVENTORY_ACTIVATION_CONFLICT`. Pause is a retained-data recovery warning;
control/audit or fingerprint inconsistency requires investigation. Neither is
fresh inventory. Do not edit control directly to clear a warning. The governed
live handoff/resume remains pending the recorded source-bound scope/date and
legacy-retirement decisions.
Older history has null (unknown) `paused`/`activation_conflict` fields; new samples
include exact counts. Keep the upgraded host tools when reverting the application
to a saved PILOT-compatible image. Downgrading tools also loses these checks.
See the [audited diagnostics contract](../docs/workspace/activation-diagnostics-2026-10-05.md).

V16 HTTP/JVM/queue/outbox aggregates and delivery counts now enter the same private
host history. `APP_TELEMETRY_MISSING`, `APP_TELEMETRY_UNAVAILABLE`,
`APP_TELEMETRY_STALE` and `APP_TELEMETRY_CLOCK_INVALID` warn about application
observation; fresh fixed reasons produce `APP_` incident codes. Unknown/stale
samples preserve prior incidents until observed recovery. For databases without
V16 tables, inventory/pilot collection continues with null application telemetry.
Keep `operational_metrics.py`, collector and monitor together when installing or
restoring tools. See the [host contract and measured exercise](../docs/workspace/host-operational-monitoring-2026-10-06.md).

For the 6 October host integration, hold backup/monitor/collector locks and restore
collector and monitor together from
`artifacts/releases/host-monitor-tools-20261006/prior-installed/`.
Environment and cron were unchanged by that installation. Preserve the newer
SQLite history separately before restoring the consistent prior snapshot, because
older parsers cannot read its application fields. Release the locks before running
the restored collector and monitor, then verify scheduled collection. No application
image or schema rollback is needed. For an earlier collector release that changed
environment or cron, use that release's saved configuration copies as well.


## Standalone recovery bundle

Create the bundle on Linux with the exact saved application image, its verified
source package, the matching verified encrypted backup, and the pinned
PostgreSQL and Caddy images. Keep the private age identity separate. Use the
archived bootstrap for the isolated exercise. To verify contents without a
restore, run the verifier from the exact source retained in the bundle.
[Bundle procedure](../docs/workspace/recovery-bundle-2026-10-07.md)

The [30 December restore](homeserver.md#isolated-restore-of-the-live-image)
of `0a79f86` took 10 minutes 51 seconds. It checked schema 39, the HTTPS
trust root, database role boundaries, three retained artifacts and two
generated inventory workbooks. The [5 December receipt](homeserver.md#5-december-2026--standalone-v39-recovery-and-credential-rotation)
covers the earlier V39 release.

Recovery on the designated replacement host and trusted HTTPS in a staff
browser remain handover checks. Use preparation and installation as separate
steps on the replacement host.
[Replacement-host installer](../docs/workspace/recovery-install-2026-10-07.md) ·
[Staff and support handover](../docs/18-staff-and-support-guide.md#handover-evidence)
