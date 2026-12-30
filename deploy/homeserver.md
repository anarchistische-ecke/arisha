# Deployment record — 25 September 2026

- SSH alias: `homeserver`; user: `appserver`; host: `web01`.
- OS: Debian 13.6, x86_64; LAN address: `192.168.1.4`.
- Server project directory: `/home/appserver/vzljot-operations`.
- Application: https://192.168.1.4 (LAN).
- Compose project: `vzljot-operations`; PostgreSQL/app healthy, proxy running.
- Docker enabled at boot; all three services restart unless stopped.
- Image built on Linux: `vzljot-operations:local`, image ID
  `sha256:23d85418161287f7cd01ca608c66de7cd8424340ab35a712f0a9f335637b318f`.
- SQL target supplied: `192.168.1.10`; TCP port 1433 reachable from Linux.
- SQL authentication/database identity/TLS: **not yet verified**; SQL disabled.
- No Windows settings or vendor database records changed.

## First access

Import and trust the public Caddy CA in each client OS/browser. Local workspace
copy: `artifacts/deployment/homeserver-root.crt`; server copy:
`/home/appserver/vzljot-operations/caddy-root.crt`.
Verify its SHA-256 fingerprint:

`E3:DD:38:50:46:EC:58:E7:71:99:70:5B:7A:3C:BE:63:4A:65:24:7B:3A:93:C1:E8:D5:FA:C1:BE:9C:2D:C5:98`

Connect with `ssh homeserver`, then open `~/vzljot-operations/.env.production`
locally on the server. This mode-0600 file contains the generated initial
`BOOTSTRAP_ADMIN_PASSWORD`. Username: `admin`. Change that password on first
login. Disable bootstrap provisioning and clear its password afterward as
explained in [the runbook](README.md). Never share the environment file.

The application has no production inventory yet. To connect SQL, confirm the
database name (currently the unverified `VzljotSp` default), dedicated login and
certificate identity/trust chain. Fill the protected SQL settings and truststore,
enable the connection and recreate the app. Then use the administrator-only
`/api/v1/administration/vzljot-connection` probe. Follow the runbook for Windows
permissions and certificates. Inventory synchronization and live readings
adapters still need implementation against the verified source mappings.

## Verification

Full gate passed in a temporary local copy (the workspace's Maven clean operation
stalled in a macOS filesystem directory read). All 84 backend tests ran, including
database suites; discovery, verification tests, frontend lint/tests/build, API
contract comparison, and 3 browser authentication tests passed. Evidence copied
to `artifacts/verification/deployment-20260925`.

On the deployed server: certificate-validated HTTPS homepage returned 200;
readiness returned UP; HTTP redirected with 308; real initial-admin login,
Secure session cookie and logout passed. The initial password was not changed
by verification. PostgreSQL applied only production migrations V1–V3.

The proxy uses Caddy's [default SNI setting](https://caddyserver.com/docs/caddyfile/options#default_sni)
so clients opening the IP address can receive the correct certificate even when
they omit SNI. No client or SQL certificate validation was bypassed.

## Connection preparation — 27 September 2026

SSH access now uses `homeserver-ts` (`homeserver` closed the SSH connection).
The application and PostgreSQL remained healthy; Windows TCP 1433 was reachable.
The user confirmed instance `VZLJOT`, version `11.0.7001.0`, SQL authentication
and existence of the dedicated login. The actual database name is still unconfirmed.

Imported the supplied self-signed Windows certificate into a PKCS12 truststore
at `deploy/certs/sql-truststore.p12` on Linux. Its SAN is `DESKTOP-MRKCO91`
(letter O before 91), and its SHA-256 fingerprint is
`25:F5:45:8A:A0:24:76:35:BA:BB:2C:30:F3:12:E7:DC:2B:67:11:61:ED:A6:80:AE:9A:5D:88:F3:B2:71:E8:3B`.
The truststore password is saved in the protected server `.env.production`.
Certificate expiry: 25 September 2027, 23:29:28 UTC; arrange renewal before then.

Added `deploy/compose.homeserver.yml` to map that hostname to `192.168.1.10`
inside the application container. Use both Compose files for future operations:

```sh
cd ~/vzljot-operations
docker compose --env-file .env.production -f compose.prod.yml \
  -f deploy/compose.homeserver.yml up -d --wait --wait-timeout 180
```

Configuration was validated but containers were not recreated during this
preparation. SQL remains disabled. Before enabling, confirm the database name,
enter the dedicated SQL login password privately in `.env.production`, and
verify the actual TLS/login connection. Importing a certificate alone does not
prove SQL Server is serving that certificate or that authentication succeeds.

## Successful Windows connection — 27 September 2026

A temporary container using the production Java runtime, JDBC driver, hostname
mapping and truststore authenticated successfully to `VzljotSp` as
`vzljot_operations_read`. TLS encryption and certificate validation remained
mandatory. The login has no sysadmin, db_owner, db_datawriter, CONTROL SERVER
or database CONTROL permission. Database-level effective permissions returned
CONNECT only. Seven visible object EXECUTE permissions were found: SQL Server
`dbo.fn_diagramobjects` and the six `sp_*diagram*` database-diagram procedures.
No visible vendor-table write permissions were detected. This is a scoped
permission check, not an exhaustive DBA audit; do not describe the account as
having no EXECUTE permissions. No procedures were executed or vendor data changed.

`VZLJOT_SQL_ENABLED` was set to true and the application recreated with both
Compose files. This enables the existing database-name connection probe only.
Live inventory/readings adapters are still absent, and no operational SELECT
grants were added by this work.

## Pilot code deployed — 28 September 2026 (local time)

Deployed image `vzljot-operations:pilot-20260927`:
`sha256:dbbe1245a8bade101fffd03f6fe6cd06ab040ae48714f3cb301f3a0e1260a1c4`.
Previous image retained as `vzljot-operations:pre-pilot-20260927`.
Before migration, stopped the app and captured PostgreSQL plus export artifacts
under `backups/pre-pilot-20260927T231005Z` on Linux. `pg_restore --list` verified
the dump catalogue; this is not a full restore drill. Backup bytes remain private
on the server. The new application started healthy.

The administrator integration page now includes the SPT940 pilot candidate list
and refresh controls. Pilot capture is deliberately disabled: no device IDs or
comparison period have been supplied, and the SQL account still receives error
229 on the required identity SELECT. No vendor records or SQL permissions were
changed during deployment. Follow [PILOT.md](PILOT.md) and run the prepared
[column grant script](sql/pilot-read-grants.sql) in Windows SSMS before live testing.

Verification evidence is retained locally under
`artifacts/verification/pilot-20260927`: 97 backend tests, 67 frontend tests,
discovery tests, contract checks, build/lint and three Chromium tests passed.


## Live pilot activation — 28 September 2026

The operator confirmed the Windows column-grant script succeeded. Configured:

- `VZLJOT_PILOT_ENABLED=true`
- `VZLJOT_PILOT_DEVICE_IDS=413` — Ивановская 34, СПТ940, serial 2161
- `VZLJOT_PILOT_START=2026-06-10T00:00:00+03:00`
- `VZLJOT_PILOT_END=2026-06-17T00:00:00+03:00` (exclusive)

Capture produced 168 distinct hourly records. All 336 temperature values and
168 timestamps match the independent SQL reference, paginated API and CSV exactly.
A second capture retained the same version, one snapshot and 168 rows. Chromium
verified login, device navigation, both charts, all table rows and CSV download.
Application recreation preserved readings and an existing CSV with its original hash.
No vendor records were written and no vendor procedures executed.

Current image `vzljot-operations:pilot-20260928`:
`sha256:607f317c1d5de1afcbaaa10a5d82a91f24e1c8e835cf10739868d27f3f41d3e8`.
This image corrects the inventory warning to describe disabled automatic refresh,
while retaining manual pilot capture. It was built successfully and exercised by
live API/browser checks; the prior full verification remains applicable to the
unchanged ingestion/export behavior.

Local private, ignored evidence: `artifacts/deployment/pilot-live/` (source CSV,
API response, exported CSV, parity result, browser screenshot). Server evidence:
`~/vzljot-operations/artifacts/pilot-live/`. Temporary validation credentials are
not part of deployment documentation. The operator's administrator password was
not changed. Open https://192.168.1.4, then **Приборы → Ивановская 34 → Показания**.
This is a manually refreshed historical archive pilot; no full-installation polling,
UUTE mapping, vendor report equivalence or decoded quality status is implied.

Failure/recovery acceptance also passed: disabling only the app SQL connector
made refresh return 503 and integration status UNAVAILABLE, while cached readings
and the previously generated CSV remained accessible and unchanged. Restoring the
connector and refreshing returned PILOT status with 168 rows. Windows SQL Server
was never stopped. The temporary application validation account is now disabled,
its roles removed and sessions revoked; temporary credential files were deleted.
Audit records and export ownership remain intact.

## Runtime role hardening — 28 September 2026

Deployed `vzljot-operations:hardening-20260928`, immutable image ID
`sha256:cadb71d2106876a80cf0747e64ba8bae05da80792660b41a29f045361f985115`.
The production pool now has ten `vzljot_runtime` connections; that login is not
a superuser and cannot create databases or roles. `vzljot_migrator` owns the
application schema and runs only in the explicit maintenance container. The
cluster administrator remains separate. Inspection verified the runtime
container has neither the administrator nor migrator password. Password values
were not emitted. Existing vendor connector settings and source data remain unchanged.

The maintenance process validated all four migrations and exited successfully.
Application health and certificate-validated HTTPS readiness returned UP;
unauthenticated session handling passed and all 168 pilot readings remain.
The prior `pilot-20260928` image remains available. Private pre-cutover config
is in `backups/pre-hardening-config/`; paired pre-cutover recovery data is in
`backups/20260927T234130.026018Z/`.

An isolated PostgreSQL restore recovered 27 public tables, 168 readings and
three active artifacts with matching database SHA-256/size metadata. Effective
runtime DML and default grants passed; DDL, truncate, migration-history writes,
role creation, migration-role escalation and temporary-table creation failed as
expected. The disposable database had no network or published ports and was
removed after verification. This verifies database/artifact recovery, not a
full-host disaster recovery or application login from a restored instance.

Verification: full gate passed with 97 backend tests, no skipped DB suites,
frontend/discovery/contract/lint/build/browser checks; two additional backup
failure/restart regression tests passed. Production Compose configuration and
pinned-base image build passed. See [hardening runbook](HARDENING.md).
Off-server encrypted storage, automation, retention and secret/Caddy recovery
remain pending destination configuration. Priority 1 is not yet complete.

Source baseline commit: `94a42e7`. The server's Dockerfile, backend, frontend and
OpenAPI build inputs were compared byte-for-byte with that commit's source
archive; no differences were found. Its source archive, Git bundle and saved
application image are retained at `artifacts/releases/94a42e7/` on Linux.
The post-cutover backup `backups/20260927T234722.818619Z/` also passed the same
isolated restore, artifact integrity and role-boundary checks. The app returned
healthy after that backup. No off-server database backup is claimed.

## Encrypted off-server recovery and current-source discovery — 28 September 2026

Configured a daily 03:30 Moscow encrypted backup in the existing user's crontab,
and an hourly Mac LaunchAgent pull. The first encrypted transfer succeeded via
the scheduled agent. Recovery includes database, exports, private deployment
configuration, SQL truststore and Caddy state; Linux stores only the public age
recipient. The Mac-held encrypted copy passed authenticated decryption, database
restore, all three artifact integrity checks and isolated application startup
from the exact saved release. Readiness and anonymous session checks passed;
external source connectors were disabled in the restored application. See
[recovery instructions and limitations](HARDENING.md). Independent key escrow,
long-term retention and full trusted-HTTPS/user-workflow disaster exercises remain
open. No automated retention deletion was enabled.

The SQL Server 2012 collector now uses plain rowsets with client serialization.
Live collection confirmed server 11.0.7001.0 and captured limited current schema
and permission evidence. Full metadata visibility is unavailable and identity /
channel queries were denied with SQL error 229. No grants were changed. The
[discovery record](../docs/discovery/current-source-2026-09-28.md) includes the
separate-account DBA grant proposal and clearly distinguishes partial evidence
from a complete, approved discovery bundle.

## Backup location correction — 28 September 2026, 23:45 Moscow

At the user's request, stopped and removed the hourly Mac LaunchAgent. Removed
its encrypted backup directory, recovery key, copied release archives/Git bundles,
imported recovery image and backup-specific local reports. Project source remains.
The recovery identity was moved to Linux (mode 0600 inside a mode-0700 directory)
and decryption was verified before removing the Mac copy. No Mac backup transfer
or hourly backup job remains; previous off-server notes above are historical.

The Linux user crontab now runs daily at 03:30 Moscow with seven copies/seven days
and a 2 GiB encrypted-archive cap. It verifies encryption by authenticated streaming
decryption, removes plaintext staging, verifies checksums before retention deletes
old archives, and reserves staging space plus 1 GiB before capture. The last good
recovery point is preserved on failure. The schedule overwrites its last-run log.

A fresh Linux-local backup passed isolated database/artifact and application-boot
recovery checks (27 tables, 168 readings, three verified artifacts). Removed nine
obsolete plaintext/manual backup copies afterward. Backup directory occupancy was
136 KiB; production remained healthy. Release files remain on Linux only.
These are deliberately server-local backups, not off-server disaster protection.

The grants-only script's missing-user error was a prerequisite failure before
grants. `tools/discovery/dba/discovery-setup.sql` now provides login creation,
database-user mapping and the same scoped grants as one SSMS batch. It requires a
DBA-supplied password on initial creation, preserves existing credentials and
fails on conflicting principal mapping. It has not been executed with DBA rights
by this agent; no Windows account or permissions were changed here.

## Artifact storage readiness — 29 September 2026

Deployed `vzljot-operations:storage-health-20260929`, image
`sha256:28bbb220b5c2ea244d337ae04371c7e2c0bb8d8055f9dde35eab70c90cea17e1`.
Readiness now exercises export storage: write/force, atomic publication, byte
verification and cleanup; it also requires 64 MiB usable space. Storage failure
returns readiness 503 without affecting liveness or exposing filesystem paths.
The previous hardening image remains available; no schema migration was needed.

The full gate passed 102 backend tests with zero skipped database suites, 67
frontend tests, lint/build/contract and three browser checks. Focused discovery
verification subsequently passed 91 tests; operations passed nine. Integration
coverage proved a real filesystem outage causes readiness 503 and recovers to
200 while liveness stays 200. Concurrent health probes preserve existing files.

The scheduled 03:30 Moscow Linux backup succeeded. A separate encrypted
pre-deployment backup also passed verification under the same seven-copy/seven-day
and 2 GiB cap. After deployment, certificate-validated readiness returned UP,
ten pool connections used `vzljot_runtime`, and 168 pilot readings plus three
active artifacts remained. No `.health-*` files were left in the artifact volume.
Mac backup storage and hourly tasks remain absent.

The user reports completing the discovery-account setup in SSMS. Linux now has a
hidden-prompt `configure_discovery.py` helper and collector credential override,
so discovery can use that account without changing the application login. The
private credential file is excluded from Git/Docker builds and included in the
server's encrypted configuration backup when present. At this record's creation
the credential file was not yet supplied; no fresh full discovery capture or
business approval is claimed. The next capture can publish a metadata-only bundle
only after all five fixed dataset queries succeed.

## Current discovery and UUTE review — 29 September 2026

The separate discovery account now connects successfully. After the DBA's
single-column `EquipTGK01.ID` grant, query version 3 captured the complete current
metadata/identity projections on Linux. Integrity and relationship validation
passed: 2,246 devices, 386 nodes, 385 schemes, 85 TGK01 rows and 907 channel rows.
All 630 module definitions were visible. Schema matches the historical baseline;
one device serial differs, and TGK01 has no historical comparison section.

The collector now uses TGK01's actual row primary key and preserves nullable,
repeated device references. Cross-driver scheme datetime formatting is normalized
only during comparison. All 95 discovery tests passed. The refreshed workbook
review has 183 provisional matches, 225 unresolved content rows and 652 exclusions.
No business decisions or source-write capabilities were approved.

See [current evidence](../docs/discovery/current-source-2026-09-29.md) for private
Linux paths, hashes, counts and remaining acceptance inputs. No application image
change was needed. Production stayed healthy. The daily backup job and bounded
retention remain active; four encrypted archives totaled 223,583 bytes. No raw
current-source evidence or backup was transferred to the Mac.

## Backup capacity increase — 29 September 2026

At the user's request, the combined encrypted-backup limit was raised to
15 GB (15,000,000,000 bytes). The live crontab and script default agree. Daily
03:30 Moscow scheduling and seven-copy/seven-day retention are unchanged.
This cap covers retained encrypted archives; temporary staging still needs
additional free space. Earlier 2 GiB policy records above are historical.

## Device observation history — 30 September 2026

The read-only pilot refresh records device and attachment state changes in the
existing append-only `change_event` table as part of snapshot publication. The
inspector exposes the 50 newest events through an `inventory.read` endpoint.
Events describe when a change was observed; the source actor and exact mutation
time remain unknown. Existing devices do not receive invented initial events
until a changed state is observed. No source write or database migration is needed.

Deployed `vzljot-operations:observed-history-20260930` from commit `5b60aa7`,
image `sha256:f1354b3aa5eea4db7f9bf9142c517fe0fc6e557df5f103614ec365836a042155`.
The 30 September predeployment Linux backup verified successfully under the
15 GB combined cap: five retained archives totaling 281,837 bytes. Full clean
verification passed 103 backend tests with no skipped database suites, 68 frontend
tests, contract and Chromium checks. Production readiness and liveness returned
UP. The 168 pilot readings and three active artifacts remained; zero observed
history events existed before a subsequent source change. `.env.production` now
pins this image tag. The source archive and image archive are retained on Linux
under `artifacts/releases/5b60aa7/`; the previous image remains for rollback.

## Automatic pilot refresh — 30 September 2026

Deployed commit `6a0ea46` as `vzljot-operations:pilot-auto-refresh-20260930`,
image `sha256:a014ec3219e7157d937c9a6235aa9f5b04d8bb44cd6a786b5180171fbb7c1f76`.
The protected production environment enables `VZLJOT_PILOT_AUTO_REFRESH_ENABLED`
for the existing one-device read-only pilot. The scheduler waits 30 seconds after
startup, then waits 120 seconds after each completed refresh. It invokes the same
allowlisted SQL capture and atomic PostgreSQL publication as manual refresh.
Failures preserve the last good snapshot and set the existing sanitized status.

Clean verification passed 104 backend tests with no skipped database suites, 68
frontend tests, contract checks and Chromium. No migration was required. The first
scheduled live refresh succeeded (`last_error=OK`); the 168 pilot readings remained
and no external-change event was emitted for the unchanged observed state. The
app stayed ready. The source and image archives under `artifacts/releases/6a0ea46/`
passed SHA-256 checks. The prior `observed-history-20260930` image remains available
for rollback. The 03:30 Moscow backup schedule and 15 GB combined limit remain.

## Audit runtime grant — 30 September 2026

The live `vzljot_runtime` role still had `UPDATE` and `DELETE` grants on
`change_event`. After the 03:30 Moscow encrypted backup reported
`VERIFIED_LOCAL`, the revised role script was copied to Linux and its audit
grant correction was applied without restarting the app. Effective rights are
SELECT and INSERT, with UPDATE, DELETE and TRUNCATE absent. A runtime-role read
succeeded; runtime UPDATE and DELETE attempts with false predicates were denied.
Application readiness stayed UP. This changed only PostgreSQL grants and the
server copy of the role script; the application image and schema were unchanged.

## Shared History and outbox release — 30 September 2026

Deployed commit `964cfaa` as `vzljot-operations:history-outbox-20260930`, image
`sha256:be726b13fe0f7a9f89d35902251b7c057cd7060dd6153621130cee29c9e9b5e8`.
The full gate passed 106 backend tests with no skipped database suites, the
production-role boundary check, frontend lint/tests/build, contract comparison
and Chromium. The fresh encrypted Linux backup
`20260930T004335.363137Z.tar.gz.age` verified under the seven-copy/seven-day/
15 GB policy. Its isolated restore drill passed table, artifact-hash, runtime
permission and application-start checks. Source/image archives and checksums
are retained on Linux under `artifacts/releases/964cfaa/`; the prior image is
still available for rollback.

Flyway applied V5 while the app was stopped. The migration command consumed the
remaining shell input, so role provisioning and app startup were run separately
immediately afterward. The new app became healthy; certificate-validated HTTPS
readiness is UP, the pilot still has 168 readings and three active artifacts,
and scheduled refresh reported OK. Runtime audit UPDATE/DELETE remain denied.
`OUTBOX_DISPATCH_ENABLED=false` because no production consumer is registered.
The shared History writer is active for new events, while pending outbox events
remain retained for future reviewed consumers.

## Local operations monitor — 30 September 2026

Installed `tools/operations/monitor.py` on `homeserver-ts` without restarting the
application. The preserved backup cron entry is joined by a once-per-minute local
check and a daily 05:03 Moscow encrypted-backup checksum check. The monitor checks
Compose PostgreSQL/app/proxy state, readiness-based app health, pilot refresh
failure/age, backup presence/age and disk thresholds. A held backup lock suppresses
expected service downtime; a lock older than 30 minutes alerts. Status and
raise/clear events are private under `artifacts/operations/`; event transitions
also go through `logger` with the `vzljot-monitor` tag. Cron logs use umask 077.

Live initial check, full encrypted-backup hash and scheduled check each returned
`OK` with no failures; pilot automatic refresh monitoring was confirmed enabled.
The complete verification gate passed 106 backend tests with zero skipped database
suites, plus role, discovery/operations, frontend, contract and Chromium stages.
This is a server-local signal and audit trail. Remote alert delivery and a support
escalation destination remain unconfigured and are not claimed.

## Isolated encrypted HTTPS recovery — 30 September 2026

A fresh encrypted Linux recovery point `20260930T103952.137684Z.tar.gz.age` was
taken after the current `history-outbox-20260930` release. The production app and
proxy restarted healthy. The earlier backup's manifest rejected this newer image,
correctly preventing a mismatched restore.

`run_encrypted_restore.py` verified the new archive, decrypted it only in a private
temporary directory and invoked the disposable restore drill using the matching
saved image. PostgreSQL tables and all three active artifacts passed, as did the
runtime role boundaries and restored application readiness. The restored Caddy
data served HTTPS on a host-loopback port. `curl` validated the backed-up CA and
site certificate, then a temporary account logged in, read protected inventory
and logged out; anonymous access was denied before and after the session. The
temporary account existed only in the disposable database.

The final private report is `backups/encrypted/restore-verification.json` (mode 0600):
backup age at start 707.43 seconds, database/app/HTTPS drill 49.06 seconds, and
full encrypted exercise 52.35 seconds. The runner removed decrypted material and
all disposable Docker resources. Subsequent production readiness over trusted
HTTPS returned `UP`, and the local monitor returned `OK`. This measures a
same-server isolated restore; loss of this server's local backup and key, browser
trust-store setup and production-scale RTO/RPO remain untested.

## Device snapshot XLSX release — 30 September 2026

Deployed commit `a5880ba` as `vzljot-operations:device-xlsx-20260930`, image
`sha256:d78eed1dfcd1844cdfbad663e03ceb276fd13e6ed61f240a7410841dff696957`.
The full predeployment gate passed 110 backend tests with no skipped database
suites, frontend lint/tests/build, contract comparison and Chromium. Source and
image archives with verified checksums are stored privately on Linux under
`artifacts/releases/a5880ba/`; the previous image remains available for rollback.
No database migration was needed (Flyway remains at V5).

The predeployment encrypted backup `20260930T114721.918839Z.tar.gz.age` passed
verification and an isolated restore with CA-validated HTTPS login, protected
inventory and logout. After deployment, encrypted backup
`20260930T115357.025039Z.tar.gz.age` verified under the seven-copy/seven-day/
15 GB policy. Its isolated restore used the new saved image and passed the same
HTTPS workflow plus an authenticated XLSX download. The workbook ZIP and sheet
contained inventory rows; anonymous requests were denied before login and after
logout. The temporary account and downloaded file existed only in the isolated
restore. The full encrypted exercise took 57.55 seconds, with a 50-second-old
recovery point at start.

Production's certificate-validated readiness returned `UP`, the XLSX route denied
an anonymous request with HTTP 401, and the app container ran the expected image
with healthy status. The local monitor including full encrypted-backup hash
returned `OK`; the pilot still had 168 readings and one active device. The XLSX
contains the current local registry snapshot, which is limited by the pilot
scope; it is not a complete Vzljot inventory or an approved UUTE mapping.

## Selected-device XLSX release — 30 September 2026

Deployed commit `c37c77d` as `vzljot-operations:selected-xlsx-20260930`, image
`sha256:db73da9be895c9e3cac334e260234f4de67177650e3a23752f2111b1c289a75e`.
The full gate passed 111 backend tests without skipped database suites, role,
discovery and operations checks, frontend lint/tests/build, API contract and
Chromium. Source/image archives and verified checksums are private on Linux
under `artifacts/releases/c37c77d/`; the prior image remains for rollback.
No schema migration was needed (Flyway V5).

The predeployment encrypted backup `20260930T153156.658410Z.tar.gz.age` passed
an isolated restore of the prior image and trusted HTTPS XLSX workflow. The
postdeployment encrypted backup `20260930T153513.830204Z.tar.gz.age` passed
verification under the seven-copy/seven-day/15 GB policy. Its isolated restore
used the new image and temporary viewer account to download both the full and
one-device selected XLSX through CA-validated HTTPS. Workbook integrity and
row counts passed, and the selected POST was denied after logout. The account
and downloads existed only in the disposable restored database. The encrypted
exercise took 57.15 seconds with a 53.81-second-old recovery point at start.

Production readiness and the local monitor with full backup hash returned `UP`
and `OK`; the running container matched the new image. The pilot still had 168
readings and one active device. Selected export rejects missing/inactive IDs as
a whole and remains limited to the current local snapshot. Wider inventory,
compatibility formatting and UUTE decisions are still open.

## Isolated device inventory load — 30 September 2026

The verified postrelease backup `20260930T153513.830204Z.tar.gz.age` was restored
on the server with the saved `selected-xlsx-20260930` image. In the disposable
database only, the load drill expanded the active device count to 4,492 (twice
the 29 September 2,246-device source capture) and added 772 synthetic nodes.
Twenty-five temporary viewer accounts ran 250 device-list and 250 device-detail
requests through CA-validated HTTPS. Warmup verified the total count and detail
IDs. Device-list p95 was 1,265.61 ms and detail p95 was 1,103.58 ms, both below
the two-second target. The complete load stage took 19.94 seconds. Full results
and limitations are in the [performance record](../docs/performance/device-inventory-load-2026-09-30.md);
the private machine-readable report remains on Linux. Disposable resources were
removed, and production readiness and the local monitor stayed healthy.

The load exercise was then expanded to address and node routes using the same
disposable restored image and 25 temporary viewer accounts. The fixture held
4,492 devices, 774 addresses and 773 nodes. Across six routes, 250 requests
each completed in 51.23 seconds; p95 values were 1,028.06 ms for device list,
841.94 ms for device detail, 855.27 ms for address list, 706.46 ms for address
detail, 770.71 ms for nodes at an address and 764.85 ms for node detail. All
met the two-second target. The encrypted exercise took 115.16 seconds; its
private report replaced the earlier load report. Production readiness and
the local monitor remained healthy, and no disposable resources remained.

## Pilot refresh metrics and administrator diagnostics — 30 September 2026

Deployed commit `9bd9f20` as `vzljot-operations:pilot-metrics-20260930`, image
`sha256:e3e7b11ed0fc6ae27778412313a33e3449a937cb45093a6deb05fcefe4284615`.
The full gate passed 115 backend tests with no skipped database suites, role,
discovery/operations, frontend lint/tests/build, OpenAPI comparison and Chromium.
Evidence is local at
`artifacts/verification/20260930T162910Z-bigwork-verify-5b3b3fa684ed`.
Verified source/image archives are private on Linux under
`artifacts/releases/9bd9f20/`; the selected-XLSX image remains for rollback.
No database migration was needed (Flyway V5).

The release records refresh success/failure counts and duration, consecutive
failures and age since this process last published a successful snapshot.
The age remains unknown until a successful refresh and does not describe the
recency of the historical readings. Metrics reset at restart. Failure-status
persistence no longer masks the original refresh exception when PostgreSQL
is unavailable.

`/actuator/metrics` and its metric-detail routes require the normal application
session with `integrations.manage` and no pending password change. Viewers are
denied. Public health probes bypass session authentication. This release does
not configure a collector, remote alerts or a service account for scraping.

The predeployment encrypted recovery point
`20260930T163042.143203Z.tar.gz.age` passed the isolated prior-image restore with
CA-validated HTTPS login, both XLSX downloads and logout (74.49 seconds). The
postdeployment backup `20260930T163441.407944Z.tar.gz.age` verified under the
seven-copy/seven-day/15 GB policy. Production readiness and the local monitor
returned `UP` and `OK`, anonymous metric access returned 401, and the expected
image was healthy with 168 pilot readings and one active device.

The postdeployment isolated restore passed the same workflow plus anonymous and
viewer metric denial, temporary-administrator metric discovery/detail reads,
and denial after logout, all through CA-validated HTTPS. All three active
artifacts and runtime role boundaries verified. The encrypted exercise took
57.55 seconds; the recovery point was 74.17 seconds old at start. Temporary
accounts, downloads, decrypted material and disposable Docker resources were
removed. This remains a same-server drill; full-host recovery and remote
alerts remain open.

## Durable reading XLSX release — 30 September 2026

Deployed commit `c9d82ca` as `vzljot-operations:reading-xlsx-20260930`, image
`sha256:586ee351a1ea237ee39e7193471ce1b5541aacf69a490dac1f69623609dad9b7`.
The full gate passed 120 backend tests with no skipped database suites, role
checks, discovery/operations tests, frontend lint/tests/build, OpenAPI comparison
and Chromium. Local evidence:
`artifacts/verification/20260930T170231Z-bigwork-verify-7889a2731075`.
Verified source/image archives are private under `artifacts/releases/c9d82ca/`
on Linux; the previous metrics image is retained.

The predeployment encrypted backup
`20260930T170435.916976Z.tar.gz.age` passed isolated recovery with the prior
image, trusted HTTPS, administrator metrics and both device XLSX paths
(71.90 seconds). V6 ran through the maintenance-only migration container while
the app was stopped. Runtime grants were reapplied separately before startup.
The three legacy jobs all defaulted to CSV; runtime History rights remained
SELECT/INSERT, with UPDATE/DELETE denied. The new image became healthy and the
local monitor returned OK.

The postdeployment encrypted backup
`20260930T170917.740400Z.tar.gz.age` verified under the Linux-only
seven-copy/seven-day/15 GB retention policy. The new format shares CSV's durable
job, permissions, snapshot checks, retention, hashes and audit. The live pilot
continues to use its existing seven-day snapshot scope. The pre-V6 paired
backup is the rollback recovery point, subject to review of changes since that
backup. Keep the postdeployment recovery point before restoring an earlier state;
switching images alone does not undo V6 or convert artifacts.

The postdeployment encrypted isolated restore passed trusted HTTPS metric
permissions, both device XLSX downloads, and a newly created durable reading
XLSX job using the restored allowlisted pilot snapshot. Its workbook SHA-256
matched the artifact response, and every exported timestamp, source kind, value
and per-channel quality code matched the local readings API. Download was
denied after logout. SQL Server connections and automatic pilot refresh remained
disabled in the disposable restore. All three backed-up artifacts and runtime
role checks verified. The exercise took 64.32 seconds, with a 60.10-second-old
recovery point at start. Temporary accounts, generated workbook, database,
containers, volumes and decrypted material were removed. This is pilot-scope
restored-source evidence; wider family/time semantics and owner acceptance
remain open.

## Shared History reader release — 30 September 2026

Deployed commit `8edc81d` as `vzljot-operations:history-reader-20260930`, image
`sha256:3d24bcd5a739c4d3146cd74de067ee0db2008883a040c179fcb12fb99170e86f`.
The full gate passed 126 backend tests with zero skips, 78 frontend tests,
role/discovery/operations/contract checks and four Chromium scenarios. The
1280-pixel History screen was visually checked; actual saved-view changes and
completed-logout denial passed in the browser. Evidence:
`artifacts/verification/20260930T202359Z-bigwork-verify-5fb0d59efc0a`.
An identical temporary checkout bypassed a stalled local build-output cleanup;
test-context cache limits now prevent pooled integration connections exhausting
disposable PostgreSQL.

Verified source/image archives and the private rollout record are on Linux under
`artifacts/releases/8edc81d/`. Source archive SHA-256:
`d0ba30a6e15411762fdd03178d134b57e2af279b1d41d85464572fe93fb41546`;
image archive SHA-256:
`7619a23caad1b412ef74d57fe512baa18f67618c6f77c80a8d231f17dfad6f1e`.
The prior reading-XLSX image and private predeployment environment remain there
for recovery. V7 adds only timeline indexes and is compatible with the prior
application's event schema; reverting the image does not remove these indexes.

The predeployment recovery point `20260930T202001.541713Z.tar.gz.age` verified
and passed isolated restoration with the prior image, trusted HTTPS, administrator
metrics and both device XLSX paths plus durable reading XLSX reconciliation
(56.64 seconds). V7 ran through the maintenance-only container with the app
stopped. Runtime grants were reapplied before healthy startup. Audit rights
remain SELECT/INSERT, with UPDATE/DELETE denied. CA-validated production readiness
returned UP; anonymous History access returned 401. The pilot still has 168
current readings and one active device, with zero imported UUTE bindings. The
local monitor returned OK after cutover.

The postdeployment recovery point `20260930T203454.718180Z.tar.gz.age` verified
under the Linux-only seven-copy/seven-day/15 GB policy. The 183 owner-approved
binding decisions and original packet hashes remain unchanged. History exposes
existing pilot observations and only the current user's personal operations,
including deleted-view values; administrators receive the same personal scope.
External events retain unknown source actor/change time and explicit observation
references. Wider source coverage and operational/issue/Sheet/command timelines
remain open.

The postdeployment encrypted restore passed CA-validated HTTPS anonymous and
logout denial, an isolated viewer's owner-only History, deleted-view before-values
and two keyset pages. Administrator metric permissions, both device XLSX paths
and durable reading XLSX value/quality reconciliation also passed. All three
backed-up artifacts and runtime role boundaries verified. The encrypted exercise
took 60.26 seconds; the recovery point was 64.33 seconds old at start. External
connectors and automatic refresh were disabled in the disposable restore; its
temporary accounts, generated files, containers, networks, volumes and plaintext
were removed. Production readiness and the local monitor remained healthy. This
is same-server recovery evidence, not full-host-loss acceptance.

## Shared reading export jobs tray release — 1 October 2026

Deployed commit `c297fe6` as `vzljot-operations:export-jobs-20261001`, image
`sha256:35fb554fa2c48aecfa31b577b04c54bfc924a998639e06ea981c95fab9429528`.
The full gate passed 129 backend tests without skips, 84 frontend tests,
role/discovery/operations/contract checks and five Chromium scenarios. The tray
was visually checked at 1280 pixels. Source bytes matched the temporary tested
checkout before documentation-only updates. Evidence:
`artifacts/verification/20260930T205811Z-bigwork-verify-3e7ff6e8f06a`.

Source/image archives are protected on Linux under `artifacts/releases/c297fe6/`.
Source archive SHA-256:
`b2e7820ba62c4700cf5be3c37cbb7aff66ec58969c2eb228145db93c5b11edfd`;
image archive SHA-256:
`4543b19aca7287fb1abb67aac28c368c94034b45101c81771941c0957ec15338`.
The private predeployment environment and prior History image are retained.
V8 adds an owner/keyset index only; switching to the prior image does not remove
it, and existing export formats/schema remain compatible.

The predeployment encrypted recovery point
`20260930T205717.755514Z.tar.gz.age` passed isolated restoration with the prior
History image, CA-validated HTTPS, owner-only History, administrator metrics,
both device XLSX paths and durable reading XLSX reconciliation (57.18 seconds).
V8 ran in the maintenance-only container with the app stopped; runtime grants
were reapplied before startup. The running image matched the archived identity.
Production CA-validated readiness returned UP/200 and anonymous `/jobs` returned
401. The database retained 168 current pilot readings, one active device and
zero UUTE bindings. Runtime audit grants remained SELECT/INSERT, with UPDATE/
DELETE denied. No source grant, binding decision or external write changed.

The postdeployment encrypted recovery point
`20260930T210718.109149Z.tar.gz.age` verified under the Linux-only seven-copy/
seven-day/15 GB policy. Its capture restarted the app to healthy before returning.
The new-image restore was dispatched with `--history --jobs` alongside metrics
and all XLSX checks. After Tailscale connectivity returned on October 1, its
saved result was confirmed PASS for this exact recovery point, including
own/shared jobs with keyset pages/logout denial, trusted HTTPS, owner-only
History, administrator metrics and all XLSX paths. The encrypted exercise took
63.03 seconds; backup age was 67.53 seconds. No restore processes, disposable
containers/networks/volumes or decrypted exercise directories remained. The
active production image still matched and trusted readiness returned UP.

The resumed monitor reported `PILOT_REFRESH_FAILED`. Bounded diagnostics using
the existing application SQL account verified the strict TLS connection, all
168 configured archive rows and the actual gateway; PostgreSQL publication also
passed in a rollback-only diagnostic transaction. The diagnostic ran as root,
while the application runs as UID 10001/GID 101. The app could not read its
public trust store: staging the archive under a restrictive umask had changed
`deploy/certs` to `0700` owned by UID/GID 1000. Restored directory traversal with
`0711`; the public store remains `0644` and other private file modes/certificate
bytes are unchanged. Runtime readability passed. Future source staging uses
`tar --no-overwrite-dir` and checks runtime trust-store readability before
cutover. No certificate-verification bypass, source grant or scope change was made.
After the directory fix, the existing automatic refresh succeeded and the local
monitor returned OK. The rollout record is `DEPLOYED_VERIFIED`, with restore
cleanup, certificate readability and resumed source monitoring confirmed.

## Authenticated reading-export events release — 1 October 2026

Deployed commit `7f3f0f689cc835bc1d61e4658741a7dd15874baf` as
`vzljot-operations:job-events-20261001`, image
`sha256:f80a73ba5330fa20ac42de7a746c62c35ba2b1c38daad45610b023be7ee969f5`.
The full gate passed 142 backend tests without skips, 89 frontend tests,
role/discovery/operations/contract checks and six Chromium scenarios. Real HTTP
streams also delivered a committed invalidation to 25 concurrent sessions in
about two seconds. Evidence:
`artifacts/verification/20261001T120405Z-bigwork-verify-10b60b8ca2aa`.

Saved Linux release artifacts are under `artifacts/releases/7f3f0f6/`.
Source archive SHA-256:
`148b6a2942e55c2738d19e660ca8afb258149a1646a23b933579bdbf86d83b6d`;
image archive SHA-256:
`fa07498de45a6b016d22fa0f18b3c37a6a512f753a540e71bb45fdbb4ba97859`.
The prior image and private predeployment environment remain available.
Staging used `tar --no-overwrite-dir`; `deploy/certs` retained mode `0711`,
and the app's non-root user could read its public SQL trust store before and
after cutover. Private certificate files and source grants were unchanged.

The predeployment encrypted recovery point
`20261001T120409.468276Z.tar.gz.age` passed isolated prior-image restoration,
trusted HTTPS History/job pages/logout, metrics and all XLSX paths (59.81
seconds; backup age 324.1 seconds). V9 ran in the maintenance container while
production app traffic was stopped; runtime grants were reapplied before startup.
V9 adds transactionally updated global/owner notification revisions and triggers;
existing job rows remain compatible with the prior image. Image rollback does
not remove the V9 notification table/triggers.

The running image matched its saved identity. CA-validated production HTTPS
readiness returned UP/200; anonymous `/events` and `/jobs` returned 401. The
schema is V9, with 168 current pilot readings, one active device and zero imported
UUTE bindings. Runtime audit SELECT/INSERT remain granted, UPDATE/DELETE denied.
Automatic source refresh succeeded and the local monitor returned OK.

Postdeployment recovery point `20261001T121747.722914Z.tar.gz.age` passed local
encrypted verification with seven retained copies under the seven-day/15 GB
policy. Its exact saved image then passed isolated restoration with
`--history --jobs --events`, metrics and all XLSX workflows. CA-validated HTTPS
verified owner-scoped initial SSE resync, committed job hints, authoritative
refetch, logout stream closure and denied reconnect. Owner-only History, shared
job keyset pages, viewer-denied/admin metrics, selected/all device XLSX and
reading XLSX value/quality reconciliation also passed. Three artifact hashes
verified. The encrypted exercise took 66.68 seconds; backup age was 49.71 seconds.
External connectors and automatic refresh were disabled in the disposable
restore. This is same-server recovery evidence under the chosen Linux-only
policy. Wider report/import/integration/conflict events and Phase 1 acceptance
remain open.

After the exercise, no disposable restore processes, containers, networks,
volumes or decrypted exercise directories remained. The local monitor again
returned OK with no failures. The release record is `DEPLOYED_VERIFIED`.

## Grouped inventory search release — 1 October 2026

Deployed commit `f0468e290047151e989dae92b268b2668cb424de` as
`vzljot-operations:global-search-20261001`, image
`sha256:37aa8f642bce0f714b589255feaf69fcd3087574b301a21085bc1abbff5ecc10`.
The header now searches saved addresses, reviewed UUTEs and devices and opens
UUID-based authoritative details. UUTE approvals that have not been imported
produce no search entries; issue matches await the issue module.
The full gate passed 149 backend tests without skips, 94 frontend tests and
seven Chromium scenarios, plus role/discovery/operations/contract checks.
The grouped result panel was visually checked at 1280 pixels. Implementation
bytes matched the tested temporary checkout before documentation-only updates.
Evidence: `artifacts/verification/20261001T134324Z-bigwork-verify-ae12baed4c51`.

Saved Linux release artifacts are under `artifacts/releases/f0468e2/` (0700).
Source archive SHA-256:
`ac638077d8a865f69878dd6d1887d3dce4c53b5a056ce79d93bb0a10e6fb618e`;
image archive SHA-256:
`99dc579528a83323a71067c746014060eb2a07f2f85fa6e12517f069d82b3d13`.
The prior image and private predeployment environment remain available.
Source extraction preserved existing directories with `tar --no-overwrite-dir`;
`deploy/certs` remains 0711 and runtime trust-store readability passed.
No new schema migration is required; the maintenance container validated V9
while the app was stopped, and runtime grants were reapplied before startup.
Switching back to the preceding job-events image remains schema-compatible.

Predeployment recovery point `20261001T133828.076156Z.tar.gz.age` passed isolated
prior-image restoration through trusted HTTPS, including History, job pages,
scoped SSE, metrics and all XLSX paths (62.09 seconds; backup age 135.41 seconds).
Production then matched the saved new image. CA-validated readiness returned
UP/200 and anonymous `/search?q=413` and `/events` returned 401. The schema remains
V9, with 168 current pilot readings, one active device and zero imported UUTE
bindings. Runtime audit SELECT/INSERT remain allowed, UPDATE/DELETE denied.
Automatic pilot refresh succeeded and the local monitor returned OK.

Postdeployment recovery point `20261001T135044.713069Z.tar.gz.age` verified under
the Linux-only seven-copy/seven-day/15 GB policy. The exact new image passed
isolated restoration with `--search --history --jobs --events`, metrics and all
XLSX paths. A temporary viewer's grouped search reconciled the source device ID,
UUID detail and attached address/path, respected group bounds, rejected blank
input and denied anonymous/post-logout access through CA-validated HTTPS. This
verifies the current saved pilot; reviewed UUTE navigation remains synthetic
browser/database evidence because no business bindings are imported in production.
Three backed-up artifacts, History, job pages, SSE logout closure, metrics and
reading/device XLSX reconciliation passed. The encrypted exercise took 66.87
seconds; backup age was 58.5 seconds. External connections and automatic refresh
were disabled in the disposable restored app. Its processes, containers, networks,
volumes and plaintext directories were removed; the local monitor again returned
OK. The release record is `DEPLOYED_VERIFIED`. Wider workspace/load/owner acceptance
and source-access/mapping decisions remain open.

## Administrator account-management release — 1 October 2026

Deployed source commit `024ced95e385f2e81da8aeb05301d07f029a5c1a` as
`vzljot-operations:user-admin-20261001`, image
`sha256:6e2f62074ffbd4230a0f4dabe7a028cd4185ee37e185fcdb855bfda4e0444224`.
**Администрирование → Пользователи и роли** now provides local staff creation,
role/name/state changes, password reset, session revocation and an admin-only
before/after journal. Mutations require a reason, confirmation and one-use
current-password reauthentication. Created/reset accounts require password change;
role/state changes, reset and revocation invalidate old sessions. Self-disable,
self-role changes and self-reset are blocked. Competing administrator mutations
are serialized, and audit/outbox failure rolls back account/proof changes.

The full gate passed 159 backend tests without skipped database suites, 99
frontend tests and eight Chromium scenarios, plus PostgreSQL role, discovery,
operations, verification and generated-contract checks. UI creation and audit were
visually checked at 1280 pixels. Implementation bytes matched the final tested
checkout before documentation-only changes. Evidence on Mac and Linux:
`artifacts/verification/20261001T191243Z-bigwork-verify-ed0b4330ef86`.

Saved Linux release artifacts are in `artifacts/releases/024ced9/` (0700).
Source archive SHA-256:
`64511f29fab835b2d7aeccf9f157d882bc8dd08692126c53c8cce06e2e40cd4e`;
image archive SHA-256:
`5ac52b3801f06ee8c08875fb6bf823bb749fadb2f84243245859ff2e11494727`.
The preceding global-search image and private predeployment environment are
retained. Source extraction used `tar --no-overwrite-dir`; `deploy/certs` kept
0711 and the non-root runtime could read its SQL trust store before/after cutover.
V9 was validated in the maintenance container while the app was stopped, with
no new migration; runtime grants were reapplied. Rollback to global-search remains
schema-compatible, but the earlier UI will not expose account administration.

Predeployment encrypted recovery point `20261001T190737.736331Z.tar.gz.age`
passed prior-image isolated restoration with trusted HTTPS search, History,
job pages/SSE, metrics and all XLSX workflows (62.88 seconds; backup age 75.81
seconds). The new running image matched its saved identity, trusted HTTPS
readiness returned UP/200, and anonymous `/administration/users`, `/search` and
`/events` returned 401.

The production application SQL login was independently rechecked at 18:55 UTC.
Identity/channel collection still returns error 229 and its effective pilot
selection remains exactly 25 columns. The discovery collector now runs with the
operator UID/GID so it can read private query files, preserving their permissions.
It changes no SQL Server rights. See the
[permission recheck](../docs/discovery/application-permissions-2026-09-30.md#recheck--1-october-2026).

Postdeployment recovery point `20261001T192128.742781Z.tar.gz.age` verified locally
with seven retained copies under the seven-day/15 GB policy. Its exact saved
image passed isolated restoration using `--users --search --history --jobs
--events`, metrics and all XLSX paths. The CA-validated HTTPS account drill created
a disposable staff account, rotated its password, denied viewer administration,
changed roles, revoked sessions, reset its password and disabled it. Old cookies
failed after each authority change; audit pages were bounded, nonoverlapping
and omitted credentials, and admin logout revoked access. All account mutations
were in the disposable restored database; no production staff fixture was created.

Three restored artifacts verified. The encrypted exercise took 73.82 seconds;
backup age at exercise start was 34.63 seconds. External SQL connections and
automatic refresh were disabled in the isolated app. Its processes, containers,
networks, volumes and decrypted directories were cleaned up.

Production remains V9 with 168 current pilot readings, one active device and
zero imported UUTE bindings. Runtime audit SELECT/INSERT remain allowed and
UPDATE/DELETE denied. Automatic source refresh succeeded at 19:24:23 UTC,
with no source error; the local monitor returned OK. The release is
`DEPLOYED_VERIFIED`. Application source-read expansion, unresolved UUTE mapping,
source-address throttling, compromised-password screening and wider Phase 1
acceptance remain open.

## Login source-limit release — 2 October 2026

Deployed source `3c5dd5b5a859bc9eb574ce1755d3da72eccb3ff0` as
`vzljot-operations:login-source-20261002`, image
`sha256:25b6c4d6e12495423ef82525b3d5c100bca3e2251dbb8273e6d7f0d79219d5d1`.
The original implementation commit is `48160db470df9566d7b25a1592b2f92d782bd24c`;
the subsequent commit changes only recovery verification and its tests. A cached
build of the final source confirmed the same application image identity.

Login now has a persistent budget shared across usernames: 60 attempts per source
address in a five-minute window. It commits a reservation before password hashing,
returns HTTP 429 / `LOGIN_SOURCE_THROTTLED` when exhausted and records a rejected
login audit without creating a session. Blocked requests do not extend the window.
The existing account lock applies independently. Caddy strips RFC `Forwarded`
and supplies the peer-derived `X-Forwarded-For`; the controller uses the resolved
remote address. The application port remains private. See the
[runbook](HARDENING.md#login-source-limits) for NAT scope and configuration.

The full gate passed 164 backend tests with no skips, 99 frontend tests and eight
Chromium scenarios, plus role, discovery, operations and contract checks.
Evidence on Mac and Linux:
`artifacts/verification/20261001T224814Z-bigwork-verify-48d91f92366e`.
The prior-image restore exposed an existing SSE checker race where a queued job
hint could precede logout revocation. The corrected checker validates these hints,
rejects extra payloads and still requires revocation; 16 operations regressions
passed afterward. Application/backend/frontend inputs remained unchanged.

Private release artifacts are in `artifacts/releases/48160db/` (0700), including
the final source archive/Git bundle, saved image, previous private environment,
build/cutover logs, live aggregate state and both restore reports. Source archive
SHA-256: `213355e3d11cd1d7222f1e03529e7335f11d75ae34551505721e5710d9ccf276`;
image archive SHA-256:
`742114adc8b2275b8ba35fd542a5dd9064fb491cda339be834de112d3d2e5435`.
The preceding user-admin image remains available for rollback.

Predeployment backup `20261001T225205.314909Z.tar.gz.age` passed the corrected
prior-image HTTPS restore, including account lifecycle, search, History, jobs/SSE,
metrics and all XLSX workflows (71.6 seconds; backup age 279.05 seconds).
The app was stopped for the additive V10 migration, runtime grants were reapplied,
then the tested app and recreated proxy were started. Extraction used
`tar --no-overwrite-dir`; the SQL trust store remained readable by the non-root
app and `deploy/certs` stayed 0711. The previous app is schema-compatible with V10;
keep Caddy sanitization when rolling back the app image.

Postdeployment backup `20261001T230024.176037Z.tar.gz.age` verified locally with
seven retained copies under the seven-day/15 GB Linux-only policy. Its exact-image
restore passed `--login-source --users --search --history --jobs --events`, metrics
and all XLSX workflows. The new test used forged RFC/X-Forwarded address headers,
proved an exhausted source could not bypass the limit, restarted the disposable
app and confirmed the block persisted, then expired its isolated window and
logged in successfully. Three artifacts verified. The full encrypted exercise
took 93.83 seconds; backup age at start was 35.43 seconds. All fixtures/mutations
were confined to the isolated database; its containers, networks, volumes and
plaintext directories were removed. External SQL connections and automatic
refresh were disabled in the restored app.

The running image matched its saved identity, CA-validated readiness returned UP,
and the monitor returned OK. Production is V10 with 168 current pilot readings,
one active device and zero imported UUTE bindings. Runtime has throttle DML;
shared History `change_event` UPDATE/DELETE remain denied. Automatic pilot refresh succeeded at
22:59:45 UTC. The release record is `DEPLOYED_VERIFIED`. Source read permissions
were independently completed earlier on 2 October; this release adds no mapping
approval or wider ingestion. Offline compromised-password screening and wider
business/Phase 1 acceptance remain open.

## Offline password-policy release — 2 October 2026

Deployed source `eb5e7f2144a41e2e257e46ddcbbeff837c35b136` as
`vzljot-operations:password-policy-20261002`, image
`sha256:2ac4cfc4709bcbae11fc6f32ab8e0da513b8f2b3dd0bea5bd5bf154e7d643c61`.
All new credential-setting paths share an offline common-password policy,
including bootstrap, administrator creation/reset and personal rotation.
Rejected passwords leave credential/account/session/proof state unchanged.
The 999,996-entry bundled SHA-256 index is checked at startup, with no HTTP/API
lookup or external transmission for screening; no plaintext corpus is packaged. Argon2id remains the
credential-storage algorithm. Existing login credentials remain usable; the
existing forced-change policy still applies. Source/license/finite coverage and
the approximately 32 MB per-instance index cost are in the
[policy record](../docs/security/password-policy-2026-10-02.md).

The full gate passed 176 backend tests with no skipped suites, 99 frontend tests
and eight Chromium scenarios, plus PostgreSQL roles, discovery, operations,
security-builder and generated-contract checks. Twelve new backend tests cover
corpus integrity/search, Unicode/length/blank handling, redacted diagnostics,
bootstrap behavior and rejection state in creation/reset/personal rotation.
The browser rotation test verifies rejection without cookie replacement and a
successful retry. Evidence on Mac and Linux:
`artifacts/verification/20261001T232415Z-bigwork-verify-960098991637`.

Saved Linux release artifacts are in `artifacts/releases/eb5e7f2/` (0700),
including source/Git bundle, image, previous private environment, build/cutover
logs, live aggregate state and both restore reports. Source archive SHA-256:
`2242e323ffe63faf01a7014c4633509023639f55f92d0e7a567c2245bb661e2d`;
image archive SHA-256:
`d63929107b5a63aa0b03335c509039d00210909eb9e9a919c4cc79bc40dea826`.
The preceding login-source image remains available for rollback. This release
adds no migration; the maintenance container validated V10 while the app was
stopped, with runtime grants reapplied. Extraction used `tar --no-overwrite-dir`;
the certificate directory stayed 0711 and non-root trust-store readability passed.

Predeployment backup `20261001T233008.508989Z.tar.gz.age` passed prior-image
isolated recovery including source-limit restart/expiry, account lifecycle,
search, History, jobs/SSE, metrics and all XLSX paths. The encrypted exercise took
151.13 seconds with a 37.23-second-old backup, while the next image was building.
These are same-server exercise measurements, not a production-scale RTO promise.

Postdeployment backup `20261001T233559.669245Z.tar.gz.age` verified under the
seven-copy/seven-day/15 GB Linux-only policy. Its exact saved image passed
`--password-policy --users --login-source --search --history --jobs --events`,
metrics and all XLSX recovery workflows. The new check rejected a known common
password in creation, reset and personal rotation, verified preserved account/
session/forced-change state and reuse of the unconsumed administrator proof, then
accepted replacements. All credential/account fixtures were confined to the
disposable restored PostgreSQL; no production staff fixture was created. Source
connections and automatic refresh were disabled in the restored app. Three
artifacts verified; the encrypted exercise took 98.47 seconds with a 34.4-second-old
backup. Containers, networks, volumes and decrypted directories were removed.

The running image matched its saved identity and trusted HTTPS readiness/monitor
checks passed. Production is V10 with 168 current pilot readings, one active
device and zero imported UUTE bindings. Shared History `change_event` UPDATE/
DELETE remain denied; automatic pilot refresh succeeded at 23:36:54 UTC. The
release is `DEPLOYED_VERIFIED`. This closes the offline-policy implementation
item; corpus freshness/ownership and broader departmental/security acceptance
remain operations work. It adds no UUTE mapping approval or wider source ingestion.


## Registry navigation release — 2 October 2026

Deployed source `1b111d94bc4736410a90da2beb8cc7c182d94f08` as
`vzljot-operations:registry-navigation-20261002`, image
`sha256:c2748bef8606cb3b2e61ecdeb04d6e1d10e7afec85286fbe36838145758a5abd`.
Both registries have keyboard cell navigation, bounded scrolling with sticky
header/selection/primary identity, visible focused cells, native modal details
and focus/scroll-preserving return from detail/readings. Device readings retain
the underlying registry DOM, filters, sort, layout, cursor and selection without
refetching it. The complete compatibility identity/column groups and remaining
filters are still open; see the
[interaction record](../docs/workspace/registry-navigation-2026-10-02.md).

The final full gate passed 176 backend tests with zero skips, 104 frontend tests
and 10 Chromium scenarios, plus roles, discovery, operations, security-builder,
verification and generated-contract checks. Evidence on Mac and Linux:
`artifacts/verification/20261002T003426Z-bigwork-verify-f5ea1e71e01f`.
Browser checks cover both registries, modal focus/Escape/native controls, a full
50-row browser-only fixture, frozen identity, viewport movement and readings
return without list requests. Deployed index/JS/CSS hashes match all three
browser-tested frontend files byte for byte (`static-verification.json`).

Saved Linux artifacts are in `artifacts/releases/1b111d9/` (0700), including source,
Git bundle, image, previous private environment, build/cutover logs, static-file
verification, live aggregates and pre/post recovery reports. Source archive SHA-256:
`43942252093c06936739e7f08ecabac3218faf92022ea260d35bf0e36860be06`;
image archive SHA-256:
`946c52cd6a394cd52472e7c0db590477a4c222b75b6c8200f9fdacbddfadad36`.
The preceding password-policy image and `artifacts/releases/eb5e7f2/` remain
available for rollback. This release adds no migration; maintenance validated
V10 with the app stopped, runtime grants were reapplied and the app was restarted.
The cutover held the existing backup lock to avoid overlap with scheduled backup.
Extraction used `tar --no-overwrite-dir`; certificate-directory mode stayed 0711
and non-root trust-store readability passed before and after.

Predeployment backup `20261002T002722.593009Z.tar.gz.age` passed the previous
password-policy image's full isolated HTTPS recovery, including account lifecycle,
source-limit restart/expiry, exports, History, jobs/SSE, search and metrics.
The encrypted exercise took 94.54 seconds with a 34.66-second-old backup.

Postdeployment point `20261002T004248.990991Z.tar.gz.age` passed exact saved-image
recovery with `--password-policy --users --login-source --search --history --jobs
--events`, metrics and all XLSX workflows. Three artifacts verified; the encrypted
exercise took 91.29 seconds and backup age was 34.33 seconds. These are same-server
exercise measurements. All fixtures/mutations stayed in the disposable restored
PostgreSQL; external SQL and automatic refresh were disabled there. Containers,
networks, volumes and decrypted directories were removed. Seven encrypted copies
remain under the existing seven-day/15 GB Linux-only policy.

The release record is `DEPLOYED_VERIFIED`. Its running image matched the saved
identity and was healthy; CA-validated homepage/readiness returned 200 and
anonymous administration/search returned 401. The monitor returned OK.
Production is V10 with 168 current pilot readings, one active device and zero
imported UUTE bindings; shared History UPDATE/DELETE remain denied. Automatic
pilot refresh succeeded at 00:43:43 UTC. No source mapping or wider ingestion was
activated. Broader inventory snapshots and remaining workspace/Phase 1 evidence
are next in the current plan.


## Inventory snapshot foundation release — 2 October 2026

Source `097ad892bf1f9603600e64632cc314a7374ffaf8` built on Linux as
`vzljot-operations:inventory-foundation-20261002`, image
`sha256:8ee1e6bdf103b3a5b27feabf7291082d5b0219921b72818d3d864e10ed21bcc2`.
The complete topology adapter/publisher is implemented against synthetic fixtures;
its coordinator/state/publisher beans are absent in production, including when
verification is also requested. No live route or scheduler was added. The
[contract and activation boundary](../docs/workspace/inventory-snapshots-2026-10-02.md)
records native SQL Server 2012 mapping/isolation evidence, source-local date/time
semantics and shared ownership with the pilot as remaining prerequisites.

V11 adds exact source payloads, independent snapshot health/generation state and
active-pair attachment uniqueness so retired/recreated source IDs can be retained.
Maintenance applied V11 with the app stopped, the role script reapplied runtime
permissions, and the new production app started successfully. The cutover held
the backup lock and used `tar --no-overwrite-dir`; certificate-directory mode
remained 0711 and non-root truststore readability passed before/after. The prior
registry-navigation image remains available in `artifacts/releases/1b111d9/`.
Production Flyway stays disabled during app runtime; the prior pilot's
transactional deactivate/upsert remains compatible with the new active-pair index.

The full gate passed 201 backend tests with no skips, 104 frontend tests and
10 Chromium scenarios, plus role, discovery, operations, security-builder,
verification and contract checks. Final backend hardening passed 204 tests with
no skips and the PostgreSQL role boundary again. Frontend/OpenAPI were unchanged.
Evidence on Mac and Linux:
`artifacts/verification/20261002T012029Z-bigwork-verify-5f509ac6c253` and
`artifacts/verification/20261002T012407Z-inventory-final-backend`. All three
new-image frontend hashes match the browser-tested build byte for byte.

Private saved artifacts are in `artifacts/releases/097ad89/` (0700): source,
Git bundle, saved image, build/cutover logs, previous environment/Caddyfile,
verification evidence, static hashes, live aggregates and recovery reports.
Source archive SHA-256:
`68c2bac2aea32ebe0d8ac67b5da4467d29c2924cbc63fd65c7431978c222c647`;
image archive SHA-256:
`7de8a1fc31ce28da843180937bc8a7198cf7c8b6fa5568d9c3100bd73230c636`.

Predeployment backup `20261002T012606.734226Z.tar.gz.age` passed prior-image
isolated trusted-HTTPS recovery of staff/account/password/source-limit behavior,
exports, History, jobs/SSE, search and metrics. The encrypted exercise took
94.91 seconds with a 34.62-second-old backup; three artifacts verified. These
are measured same-server drills, not a production-scale RTO promise.

Postdeployment recovery point `20261002T013247.698961Z.tar.gz.age` passed
exact saved-image recovery with `--https-workflow --password-policy --users
--login-source --search --history --jobs --events`, metrics and all XLSX paths.
The encrypted exercise took 95.98 seconds with a 34.92-second-old backup; three
artifacts verified. All credentials/account fixtures and mutations stayed in the
disposable restored PostgreSQL with external sources and automatic refresh
disabled. Restore containers, networks, volumes and decrypted directories were
removed. Seven encrypted Linux-only copies remain under the existing
seven-day/15 GB policy.

The release is `DEPLOYED_VERIFIED` at 01:35:55 UTC. The running saved image is
healthy; CA-validated homepage/readiness return 200 and anonymous administration/
search return 401. The monitor is OK and pilot refresh succeeded at 01:35:42 UTC
without errors. Production is V11 with 168 current pilot readings, one active
device, zero imported UUTE bindings and **zero broader snapshot state rows**.
Shared History UPDATE/DELETE remain denied. This deploys the schema/software
foundation; broader source ingestion and its mapping/consistency approval remain
pending. Next work is the remaining registry filters and reviewed compatibility
column groups, followed by the native source/shared-writer activation gates.


## Registry filter release — 2 October 2026

Source `23389ca0a31614435de87a375e3737c75d6b503a` built on Linux as
`vzljot-operations:registry-filters-20261002`, image
`sha256:52aa687720d41908b295e1c247a577d30743f94a50bbe13e1ed4356e1e887f04`.
Exact ЖЭС/РСО/type and inclusive next-verification date/known/unknown filters
are deployed with draft application, reset, saved-view restoration and matching
filtered XLSX. See the [filter contract](../docs/workspace/registry-filters-2026-10-02.md).
No migration or broader source ingestion was introduced; maintenance validated
V11 with the app stopped and runtime roles were reapplied. The cutover held the
backup lock and used `tar --no-overwrite-dir`; certificate-directory mode stayed
0711 and non-root truststore readability passed before and after.

The final full gate passed 210 backend tests with zero skips, 108 frontend tests
and 11 Chromium scenarios, plus PostgreSQL role, discovery, operations,
security-builder, verification and generated-contract checks. Evidence is retained
on Mac and Linux in
`artifacts/verification/20261002T101310Z-bigwork-verify-1d626c8244ee`.
All three frontend files in the deployed image match the browser-tested build.

Private Linux evidence in `artifacts/releases/23389ca/` (0700) includes source,
Git bundle, saved image, prior private environment/Caddyfile, build/cutover logs,
static-file verification and pre/post backup/recovery reports. Source archive
SHA-256: `a61444a2cf5ebb31a14601790a678aa350a373c825a424a402c138c529bd9cb8`;
image archive SHA-256:
`56db94a03a08282324f890ce255cad694e79109649caa7ec1b4b88dd0385dc42`.
The prior inventory-foundation image and `artifacts/releases/097ad89/image.tar`
remain available for rollback.

Predeployment point `20261002T102057.967168Z.tar.gz.age` passed prior-image
isolated trusted-HTTPS recovery in 100.39 seconds with a 35.02-second-old backup.
Postdeployment point `20261002T102407.655432Z.tar.gz.age` passed exact saved-image
recovery in 99.50 seconds with a 34.49-second-old backup. Each verified three
artifacts and exercised staff/accounts/password/source limits, search, History,
jobs/SSE, metrics, reading XLSX and filtered/selected device XLSX. These are
same-server exercise measurements. Production was not modified by the recovery
workflows; all recovery fixtures/mutations stayed in disposable PostgreSQL with
external sources and automatic refresh disabled. Temporary containers, networks,
volumes and decrypted restore directories were removed. Seven encrypted Linux-only
copies remain under the existing seven-day/15 GB policy.

The release is `DEPLOYED_VERIFIED` at 10:26:26 UTC. Its running image is healthy;
CA-validated homepage/readiness return 200, and anonymous administration and the
new device-filter endpoint return 401. The monitor is OK; pilot refresh succeeded
at 10:25:02 UTC without errors. Production remains V11 with 168 current pilot
readings, one active device, zero imported UUTE bindings and zero broader snapshot
state rows. Shared History UPDATE/DELETE remain denied. Full Sheet-compatible
frozen identity/column groups are next; native source mapping/consistency and
shared pilot ownership still gate broader activation. Phase 1 remains unaccepted.


## Sheet-style registry column release — 2 October 2026

Source `1156611267cbc2c978f838089eb43ba68ea823fb` built on Linux as
`vzljot-operations:registry-columns-20261002`, image
`sha256:49037a5015e66e214624e93be731b638aba7a86c5b7deaf8102bbfcc1ea72cc3`.
The mandatory selection/№/ЖЭС/РСО/canonical address/UUTE block and available
calculator/reference/node/scheme/provenance groups are deployed. Group state
persists in saved views; older identity preferences normalize safely. Desktop
identity is horizontally frozen, headers stay vertically sticky, and narrow panes
keep all fields reachable. The toolbar wraps at narrow widths. See the
[column contract](../docs/workspace/registry-columns-2026-10-02.md) for exact
scope, raw-reference ownership and responsive behavior.

The final full gate passed 212 backend tests with zero skips, 110 frontend tests
and 12 Chromium scenarios, plus PostgreSQL role, discovery, operations,
security-builder, verification and generated-contract checks. A hash-checked
identical temporary source checkout avoided a Mac build-directory clean stall.
Final evidence is retained on Mac and Linux:
`artifacts/verification/20261002T133628Z-bigwork-verify-2a0236791766`.
Visual inspection covered default, fully expanded/scrolled and narrow-pane grids.
All three deployed frontend files match the browser-tested build byte for byte.

Private Linux evidence is in `artifacts/releases/1156611/` (0700): source,
Git bundle, saved image, prior private environment/Caddyfile, build/cutover logs,
static-file verification, live aggregates and pre/post backup/recovery reports.
Source archive SHA-256:
`b5c137e4a2eecf8780470b73e3a123620e23bcb419d37d6103f8f8c1be472f49`;
image archive SHA-256:
`fd4573d1696b9ad94b3744cdeb9fa90b37b59ebc12895579798d3a07fcae7522`.
The prior registry-filter release and `artifacts/releases/23389ca/image.tar`
remain available for rollback. No new migration was required; maintenance
validated V11 with the app stopped, and runtime roles were reapplied. Cutover
held the backup lock. Extraction used `tar --no-overwrite-dir`; certificate mode
stayed 0711 and non-root truststore readability passed before and after.

Predeployment point `20261002T134300.829247Z.tar.gz.age` passed previous-image
isolated trusted-HTTPS recovery in 96.94 seconds with a 34.81-second-old backup.
Postdeployment point `20261002T134607.110456Z.tar.gz.age` passed exact saved-image
recovery in 99.67 seconds with a 34.58-second-old backup. Each verified three
artifacts and exercised account/staff/password/source limits, search, History,
jobs/SSE, metrics and reading/filtered/selected XLSX workflows. These are
same-server exercise measurements. Production was not modified by recovery;
fixtures/mutations stayed in disposable restored PostgreSQL with external sources
and automatic refresh disabled. Temporary restore containers, networks, volumes
and decrypted directories were removed. Seven encrypted Linux-only copies remain
under the existing seven-day/15 GB policy.

The release is `DEPLOYED_VERIFIED` at 13:48:27 UTC. Its saved image is running
healthy; CA-validated homepage/readiness return 200, anonymous administration/UUTE
list return 401 and the monitor is OK. Pilot refresh succeeded at 13:47:03 UTC
without errors. Production remains V11 with 168 current pilot readings, one active
device, zero imported UUTE bindings and zero broader snapshot state rows. Shared
History UPDATE/DELETE remain denied. This releases the layout and reference
projection; operational/work groups and full compatibility XLSX still await their
modules and reviewed data. Next is pilot/wider-inventory writer coexistence and
activation/health gates against fixtures, then native source consistency/mapping
review before broader activation. Phase 1 remains unaccepted.


## Inventory writer ownership release — 2 October 2026

Source `c5d1e6f2c01a8675e57c0521615b6a577d977637` built on Linux as
`vzljot-operations:inventory-ownership-20261002`, image
`sha256:386dceb8176385f5b985e14de056fd76aaae7330751e7816deed3ac7e3c01cbd`.
V12 adds durable installation ownership/epochs and an independent pilot reading
pointer. Shared transaction locks and epoch fencing protect the fixture wider
publisher from narrow pilot topology replacement; FULL-owned fixtures publish
pilot readings without rewriting native topology/history. Full installation mapping
metadata now commits atomically with inventory state. One-way handoff and wider
health/status remain verification-only, permission-checked and restricted to
labelled synthetic fixtures. Real/unknown sources and production profiles remain
blocked. See the [ownership contract](../docs/workspace/inventory-ownership-2026-10-02.md).

The full gate passed 224 backend tests with zero skips, 110 frontend tests and
12 Chromium scenarios, plus PostgreSQL role, discovery, operations, security-builder,
verification and generated-contract checks. Disposable PostgreSQL tests cover
V11-to-V12 selected-pointer backfill and conflicting-state refusal, concurrent
writers, independent reading lookup, native payload/history preservation, scope/
identity refusal, rollback, epoch fencing and separate inventory health/recovery.
Evidence is retained on Mac and Linux:
`artifacts/verification/20261002T204503Z-bigwork-verify-457a694d5964`.
The source was hash-checked against the temporary checkout used to avoid the Mac
build-directory clean stall. Frontend source and API contracts were unchanged.

Private Linux release evidence in `artifacts/releases/c5d1e6f/` (0700) includes
source, Git bundle, saved image, prior private environment/Caddyfile, build/migration/
cutover logs and encrypted backup/recovery reports. Source archive SHA-256:
`5a9859317f137121b6aa959e01c387cf81ac6f8a41584b7d748bdd0ff439da0a`;
image archive SHA-256:
`d61ac5776b309e5307873b1113231f81c41aaa53e224b3a829e7af76fb33f099`.
The app was stopped while the shared backup lock was held, V12 was migrated using
the maintenance role, runtime grants were reapplied and the new non-root image
was started. Extraction used `tar --no-overwrite-dir`; certificate-directory mode
stayed 0711 and truststore readability passed before and after startup.

Predeployment point `20261002T205240.458125Z.tar.gz.age` passed prior-image
isolated trusted-HTTPS recovery in 95.23 seconds with a 35.08-second-old backup.
Postdeployment point `20261002T205623.397004Z.tar.gz.age` passed exact saved-image
recovery in 97.56 seconds with a 34.65-second-old backup. Three artifacts verified
per drill, with account/staff/password/source limits, search, History, jobs/SSE,
metrics and reading/filtered/selected XLSX workflows. These are same-server
exercise measurements; production was not modified by recovery. All recovery
fixtures/mutations stayed in disposable restored PostgreSQL with external sources
and automatic refresh disabled. No original production rows or secrets were
transferred to Mac. The standard restore tool requires the immutable backup image identity; a
previous-image request against the V12 recovery point is correctly refused.
A separately labelled compatibility exercise selects the prior image only in a
disposable, hash-verified copy. Its original encrypted backup and database dump
remain unchanged, and its report does not claim exact-image recovery. Final
compatibility and live verification are recorded below.


The separately labelled prior-image/V12 compatibility exercise passed in 93.10
seconds using the same postdeployment point, 304.20 seconds old at its start,
and verified three artifacts. Original encrypted bytes, database dump and all
backup member hashes were unchanged. The old registry-column image and
`artifacts/releases/1156611/image.tar` remain available for rollback while the
live installation is PILOT-owned. This does not prove rollback after a future
FULL ownership transfer: previous pilot-only versions lack the shared writer
boundary and must not run against a handed-over installation.

The release is `DEPLOYED_VERIFIED` at 21:03:51 UTC (3 October, 00:03 Moscow).
Its saved image is running healthy, production profile only; all three deployed
frontend hashes match the tested build. CA-validated homepage/readiness return
200 and anonymous administration/UUTE access returns 401. Monitor and backup-hash
checks are OK. Pilot refresh succeeded after cutover at 21:03:19 UTC with no error.
Production is V12 with 168 current pilot readings, one active device, zero imported
UUTE bindings and zero broader snapshot states. Inventory owner is PILOT, epoch
zero, and the new reading pointer matches the existing pilot selection. Shared
History UPDATE/DELETE remain denied. Certificate mode and non-root truststore
readability remain correct. All restore containers/networks/volumes and decrypted
directories were removed; seven Linux-only encrypted copies remain under the
seven-day/15 GB policy. Native source evidence/mapping review, governed production
activation/monitoring and the remaining operational/work modules are still open.
Phase 1 remains unaccepted.


## Native inventory evidence — 3 October 2026

The standalone diagnostic source `e70c035` verified the exact running image's
inventory-topology-v1 projections against SQL Server 2012 and Microsoft JDBC 13.4.
Existing SNAPSHOT isolation is ON, all five JDBC type contracts match and a bounded
read-only transaction validated 40 addresses, 386 nodes, 2,247 devices, 2,269
attachments and 385 schemes. An independent bounded SNAPSHOT transaction verified
all non-null checking/scheme local dates against native SQL ISO text with zero
mismatches. No source setting, permission or vendor data changed; no wider
PostgreSQL snapshot was published or installation handed off.

The [review record](../docs/discovery/native-inventory-mapping-2026-10-03.md)
contains scope, candidate fingerprint, date/profile aggregates, hashes and limits.
Original rows stay private on Linux under
`artifacts/discovery/native-inventory-20261003-capture-v2/` (0700); snapshot,
evidence and logs are 0600. Temporary adapter/driver/credential directories were
removed. Probe stdout allows only technical metadata, counts, hashes and sanitized
statuses. Its flags retain mappingReviewed=false/capabilityApproved=false/published=false;
a capture does not approve or activate the production mapping.

The full gate passed 224 backend tests with zero skips, 130 discovery tests, 110
frontend tests and 12 Chromium scenarios plus PostgreSQL roles, operations,
security-builder, verification and generated-contract checks. Evidence:
`artifacts/verification/20261002T212141Z-bigwork-verify-826b7d0551b9`.
Native collector/probe hashes match the tested source. Backend/frontend/OpenAPI
and the running app image were unchanged, so no migration/image cutover or new
recovery exercise was needed. Existing exact-image/V12 recovery evidence remains
in the ownership release record.

At 00:27:39 Moscow the app remained healthy on
`vzljot-operations:inventory-ownership-20261002`, image
`sha256:386dceb8176385f5b985e14de056fd76aaae7330751e7816deed3ac7e3c01cbd`.
Trusted HTTPS readiness is 200; monitor/backup-hash checks are OK. Production is
V12, PILOT epoch zero, 168 readings, one device, zero UUTE bindings and zero broader
snapshot states. Pilot refresh succeeded at 00:27:21 with no error; shared History
UPDATE/DELETE remain denied. Next is governed production activation/handoff and
health/metrics/retries with explicit mapping/scope/date and rollback-policy review.
The source access step is complete and no additional permissions/settings were
needed for these native reads. Wider ingestion remains disabled and Phase 1 is
unaccepted.


## Inventory ownership and refresh monitor — 3 October 2026

Published source `a532d874bfbc953cd1ad964d89927f9321b06c9a` as a tools-only overlay;
no app restart, image change, migration or new production/source permission. The
[monitoring contract](../docs/workspace/inventory-monitoring-2026-10-03.md) describes
the read-only aggregate query, 180-second success-age warning, ownership/epoch
checks and durable alerts retained during deferred backup/database checks. Probe
collection and transition writes share one monitor lock. The existing one-minute
cron entry consumes the new script. Raw rows, names and error messages are not
selected or exported. Wider publication/activation remains disabled.

Full verification: 224 backend tests with zero skips, 130 discovery, 22 operations,
110 frontend and 12 Chromium checks, plus all role/security/contract stages. Gate
evidence: `artifacts/verification/20261002T214830Z-bigwork-verify-4edac0fffeec`.
The Linux drill used actual V1–V12 migrations in isolated pinned PostgreSQL
containers with no network/ports and synthetic state. Fast ownership/epoch/failure/
clock/missing-evidence/backup-deferral tests and a disposable database stop/start
outage passed. Real-time stalled-success detection took 239.667 seconds despite
new attempt timestamps; recovery took 60.221 seconds, both below five minutes.
This is local monitoring evidence; native vendor outage, wider ingestion recovery,
representative load and remote escalation remain unproved.

Private Linux release: `artifacts/operations/inventory-monitor-20261003/`. It retains
previous monitor/test files, source overlay/bundle, gate archive, both drill
reports and `deployment-verification.json`. Source overlay SHA-256:
`9ed72c9e295ee66ebaefbdfaed1234bf0f66d3a265c925342ec16b88dbaee179`;
gate archive SHA-256:
`9da933e0bf9e04df4ce09835eb0ded44f2aab1184d7c7edccc1011cb0fa4f1ca`.
The health query SHA-256 is
`18c0ba9476332235b3ab83f05eab2d6de3e0b05950b2cc2b87ecfd050864a264`.
Three installed source files were checked against the tested hashes and replaced
atomically while holding the monitor lock. For a tools rollback, restore the saved
previous monitor/test files under that same lock; remove only the new drill file
if desired. This does not transfer inventory ownership or roll back application
images. Older pilot-only images remain forbidden after any future FULL handoff.

MONITOR_DEPLOYED_VERIFIED at 00:57:17 Moscow: scheduled monitor at 00:57:01 is OK,
no deferred/failing checks; live backup-hash check and trusted HTTPS readiness
(200) passed. Running image remains
`sha256:386dceb8176385f5b985e14de056fd76aaae7330751e7816deed3ac7e3c01cbd`,
V12/PILOT epoch zero, 168 readings, one active device, zero wider states and UUTE
bindings. Pilot success at 00:55:24 has no error; History UPDATE/DELETE are denied.
Both drill containers/volumes and the temporary Linux source checkout were
removed. Saved release archives remain private. Existing exact-image encrypted
recovery evidence still applies. Next are governed scheduling/retries/attempt
metrics and reviewed scope/date/rollback activation. Phase 1 remains unaccepted.

## Production inventory diagnostics release — 3 October 2026

Source `a8c96d3dff2a92cb81661158fdacf6d57c304b3c` is deployed on `homeserver-ts`
as `vzljot-operations:inventory-diagnostics-20261003`, saved image
`sha256:1d4e7f8bae5faf6b857d6d784550222a8b26c21d31b655f7edbcbf877b77f09d`.
V13 adds constant-size durable attempt storage for the fixture coordinator's
leases, retry deadlines and counters. Production registers read-only Micrometer
aggregates independently of that coordinator: FULL ownership/publication health,
success age, lease/evidence conditions and durable attempt counters. Only fixed
state/outcome tags and aggregate values are selected. Collection failure makes
domain values unknown and availability zero. Administration requires the existing
live-session `integrations.manage` boundary. No production writer, capture caller,
ownership transfer, source grant or UUTE import was introduced.

The full gate passed 240 backend tests with zero skips, 110 frontend tests and
12 Chromium scenarios, plus PostgreSQL roles, 130 discovery, 25 operations,
security-builder, verification and generated-contract checks. Local/Linux evidence:
`artifacts/verification/20261002T224353Z-bigwork-verify-cafc73e6b20c`.
The fixture retry increment's earlier complete gate is retained alongside it.
Implementation bytes were hash-checked against the disposable Mac checkout;
frontend/OpenAPI source is unchanged. New tests cover durable retry/lease behavior,
actual read-only aggregates, stale publication despite new attempts, scope/epoch/
clock/evidence refusal, cache failure/recovery and metric permission/logout denial.

Private Linux release evidence in `artifacts/releases/a8c96d3/` (0700) includes
source/Git bundle, both verification runs, saved image, prior deployment files,
build/cutover logs, aggregate live checks and encrypted backup/recovery reports.
Source archive SHA-256:
`c6030b1ae2667d5adad19dc1b114e117ed694fb8817fd5428c29962c7f7806aa`;
image archive SHA-256:
`4e6f695d7970be4611a18dcec20206308d36ed70d597be6de4ba39fc4fa3cab7`.
Cutover held the shared backup lock, stopped the app, extracted source with
`tar --no-overwrite-dir`, migrated as the maintenance role, reapplied runtime
grants and started the non-root saved image. Certificate-directory mode remains
0711 and SQL truststore readability passed before/after startup.

Predeployment recovery point `20261002T224957.330608Z.tar.gz.age` passed prior-image
trusted-HTTPS recovery in 101.64 seconds, 34.47 seconds old at exercise start.
Postdeployment point `20261002T225348.682986Z.tar.gz.age` passed exact-image
recovery in 137.79 seconds, 37.10 seconds old at start. Three original artifacts
verified per drill, alongside account/password/source-limit, search, History,
jobs/SSE, metrics and reading/filtered/selected XLSX workflows. The postdeployment
`--inventory-metrics` drill seeds only disposable FULL state and reconciles stale/
failed publication and durable counters across a real restored-app restart.
External connectors and automatic refresh remain disabled in all restored apps.

The separately labelled previous-image/V13 compatibility exercise passed in
95.72 seconds, using the same postdeployment point 205.03 seconds old at start.
Original encrypted bytes, database dump and member hashes were unchanged. This
is schema compatibility, not exact-image recovery. The preceding ownership image
and `artifacts/releases/c5d1e6f/image.tar` remain available for rollback only while
the installation retains its present PILOT-owned scope. Compatibility after a
future FULL handoff is not established by these exercises.

The release is DEPLOYED_VERIFIED at 22:59:48 UTC (3 October, 01:59:48 Moscow).
Its running image matches the saved digest and production-only profile; all
three frontend file hashes match the tested build. CA-validated homepage/readiness
return 200; anonymous administration/UUTE/inventory metrics return 401. Monitor
and backup-hash checks pass. The exact diagnostic aggregate executed as the real
runtime role in a read-only rollback transaction returns zero monitored FULL
scope/counters and unknown success age, without fabricating a publication.

Production is V13 with PILOT epoch zero, 168 selected readings, one active device,
zero UUTE bindings, zero wider snapshot states and zero runtime attempt rows.
The independent reading pointer matches the existing pilot selection; pilot
refresh succeeded at 22:58:46 UTC with no error. History UPDATE/DELETE remain denied.
All restore containers/networks/volumes, decrypted directories and temporary Linux
build source are removed. Seven Linux-only encrypted backups remain under the
seven-day/15 GB policy. No production rows, recovery keys or saved images were
transferred to Mac. These remain same-server drills, not full-host recovery.

Next: governed production driver and handoff/rollback audit with mapping/scope/date
review, metrics collection/remote escalation, representative source reconciliation/
performance and measured live outage/recovery. Wider ingestion remains disabled;
Phase 1 remains unaccepted. See the [diagnostic contract](../docs/workspace/inventory-diagnostics-2026-10-03.md).

## Local metrics history release — 4 October 2026

Source `9e6cb7d348c7aea84fd68c11a95daa0bb7f14d97` is deployed as a tools-only release in
`artifacts/releases/metrics-collector-20261004/` on `homeserver-ts` and is
`DEPLOYED_VERIFIED` at 00:11:52 Moscow. The app remains
`vzljot-operations:inventory-diagnostics-20261003`, image
`sha256:1d4e7f8bae5faf6b857d6d784550222a8b26c21d31b655f7edbcbf877b77f09d`.
No application restart or schema migration was required. The collector runs each
minute, with `METRICS_COLLECTOR_ENABLED=true`; existing backup/monitor cron entries
are preserved.

Initial collection and 2 subsequent scheduled samples succeeded across
59.396 seconds. The latest sample reported no pilot error or clock anomaly,
zero broader-inventory scope/counters and unknown broader snapshot age. The private
history was 12288 bytes at verification. Collection uses the exact aggregate SQL
as the real runtime role in a read-only transaction. Trusted HTTPS returned 200
for the application/readiness and 401 for unauthenticated inventory metrics; the
monitor and encrypted-backup hash check passed with no failures or deferred checks.
Production remains V13, PILOT-owned, with 168 selected readings, one active device,
zero UUTE bindings and zero broader snapshots/runtime rows. History UPDATE/DELETE
remain denied.

The release directory retains source, full-gate evidence, the 17-scenario Linux
synthetic drill, sanitized `deployment.json`, and private prior tools/configuration/
crontab for rollback. The source archive SHA-256 is
`0eab475d0d793529d2ecaa4e5ad7c044640785c8c84b2e19fd0bd167f37edb36`. The incremental Git bundle requires
`3a6fca7be9bd24498234e6636c9c443670735241`, retained in the preceding release's
documentation bundle; the full source tar is independently usable. Uploaded archive
and installed file hashes match. Temporary Linux drill/source checkouts and the
disposable PostgreSQL container/volumes were removed.

The full gate passed 240 backend tests with zero skips, 110 frontend tests,
12 browser scenarios, 130 discovery tests and 36 operations tests plus role,
security, verification and contract checks. Evidence:
`artifacts/verification/20261003T210103Z-bigwork-verify-b37ace2ca566`.
SQLite metric history is bounded Linux-local operational telemetry, outside the
application encrypted backup set. See the [collector contract](../docs/workspace/local-metrics-collector-2026-10-04.md)
and [operations/rollback instructions](HARDENING.md#local-metrics-collector).
Wider ingestion, mapping/scope/date review and governed scheduling/handoff/rollback
remain pending; Phase 1 remains unaccepted.

## Fixture scheduling source retention — 5 October 2026

Source `821d24128b425c5379064dd5c78066911eb77ded` adds opt-in disposable-fixture
timers with immutable registration, expected-epoch admission, durable retry/cadence,
independent bounded workers and failure/shutdown handling. The production profile
excludes the scheduler even when verification and the opt-in setting are enabled.
See the [scheduling contract](../docs/workspace/fixture-inventory-scheduling-2026-10-04.md).

The full gate passed 256 backend tests without skips, 110 frontend tests and
12 Chromium scenarios, plus 130 discovery, 36 operations, role, security,
verification and generated-contract checks. Evidence:
`artifacts/verification/20261004T181203Z-bigwork-verify-545782cb39d9`.
All tested implementation hashes match. The source tar, incremental Git bundle,
full-gate archive and sanitized `source-verification.json` are retained in the
owner-only Linux directory `artifacts/releases/fixture-scheduling-20261004/`.
Archive hashes and code members were verified there at 10:29:46 UTC (13:29:46
Moscow). The tar is complete source; the bundle requires the previously retained
bounded-capture commit `5da14a9c07f5fc92e79e9ae93f65e2a1e9fc9bd2`.

Status is `SOURCE_VERIFIED_NOT_DEPLOYED`. Production is healthy on
`vzljot-operations:inventory-diagnostics-20261003`, V13, with 168 selected pilot
readings, zero FULL owners, zero wider snapshot states and zero runtime rows.
CA-validated HTTPS readiness returned 200 and anonymous inventory-metric access
returned 401. The local monitor and encrypted-backup hash check passed without
failures or deferred checks. No application restart, source grant, schema change
or ownership handoff was needed for source retention.

The configured Tailscale SSH proxy stalled; the interrupted archive transfer was
replaced and all final archive hashes verified. Transfer and verification succeeded
via the LAN using `ssh -o ProxyCommand=none -o Hostname=192.168.1.4
-o StrictHostKeyChecking=yes homeserver-ts`, retaining the existing
`homeserver.taild0c017.ts.net` host-key alias and account. No permanent SSH settings
or host keys were changed. Live driver/configuration, audited handoff/rollback and
mapping/scope/date review remain open; wider ingestion stays disabled.

## Audited handoff source retention — 5 October 2026

Source `55e44db13ff7b4349d3c3089bf987bca8eca6b6b` adds a bound fixture descriptor,
V14 empty activation-control storage and transactional handoff/pause/resume linked
to immutable History and outbox. Recovery retains FULL ownership and published
data while advancing epochs to fence older attempts and timer registrations.
Admission/publication reject altered or missing audit/control binding and capture
fingerprints outside the descriptor. See the
[handoff contract](../docs/workspace/audited-inventory-handoff-2026-10-05.md).

The full gate passed 265 backend tests with zero skips, 110 frontend tests and
12 Chromium scenarios, plus 130 discovery, 36 operations, role, security-builder,
verification and generated-contract checks. Evidence:
`artifacts/verification/20261005T104914Z-bigwork-verify-43f9110462cf`.
The targeted PostgreSQL run passed all 44 tests. Tested implementation hashes
match; temporary gate containers, volumes and source checkout were removed.

The complete source tar, incremental Git bundle, full-gate archive and sanitized
`source-verification.json` are retained in the owner-only Linux directory
`artifacts/releases/audited-handoff-20261005/`. Archive/member hashes and tested
code hashes were verified at 10:54:43 UTC (13:54:43 Moscow). The tar is complete
source; the bundle requires the prior retained documentation commit
`281996f19d2a8fcda4f62bc32d6b3961617b4dbb`. Transfer used the LAN route with the
existing configured SSH host-key alias and strict verification, with bounded
connection/transfer timeouts and no SSH configuration changes.

Status is `SOURCE_VERIFIED_NOT_DEPLOYED`. Production remains healthy on
`vzljot-operations:inventory-diagnostics-20261003`, V13, with 168 selected pilot
readings, zero FULL owners, zero wider snapshot states and zero runtime rows.
The activation-control table is absent; V14 was not applied. History UPDATE and
DELETE remain denied. CA-validated HTTPS readiness returned 200 and anonymous
inventory-metric access returned 401. Monitor and encrypted-backup integrity checks
passed without failures or deferred checks. Source retention required no application
restart or schema migration.

The descriptor is synthetic evidence, not live source approval, running-image
verification or a production rollback exercise. The governed live driver, reviewed
scope/date policy, actual image/provenance and compatible rollback evidence,
legacy-process retirement and production operator/configuration controls remain
open. Wider ingestion stays disabled; Phase 1 remains unaccepted.

## Source admission release — 5 October 2026

Source `d541d8e048ff1d6cfe9b53678f251491933a62ef` is deployed on `homeserver-ts`
as `vzljot-operations:source-admission-20261005`, saved image
`sha256:b73c0c6eb421d838e985fbe265d1ebe27066fee3af74fd259aed6e46b062e7f9`.
SQL reads/probes and complete pilot refreshes now refuse competing calls
immediately; interrupted callers do not connect/start an attempt. The source slot
stays occupied through physical return and resource cleanup, and pilot busy
refusals preserve active attempt status and outcome metrics. Admitted operations
retain their existing behavior and driver limits. See the
[admission contract](../docs/workspace/source-admission-2026-10-05.md).

The full gate passed 273 backend tests with zero skips, 110 frontend tests,
12 Chromium scenarios, 130 discovery and 36 operations tests, plus role, security,
verification and generated-contract checks. Evidence:
`artifacts/verification/20261005T111752Z-bigwork-verify-fe87359b58ac`.
Tested implementation hashes match; documentation alone changed during the gate.
Temporary gate services and checkout were removed.

The private Linux release directory `artifacts/releases/source-admission-20261005/`
retains complete source, incremental Git bundle, full-gate evidence, saved image,
prior deployment configuration, helper/build/migration logs and recovery reports.
Source archive SHA-256:
`325ac4b4a7a35e6e355b94a7655f08780b763f20ffb19849116b2a961b343d5b`;
image archive SHA-256:
`673584627d1ec98ea75b0ef4f37895adf2ca5007d2fa84724bf9463ebb880d77`.
The bundle requires retained documentation commit `080f239`; the source tar is
independently usable. Upload hashes matched. Transfer used the LAN with the
configured SSH host-key alias and strict verification, bounded transport timeouts
and no persistent SSH changes.

Predeployment encrypted point `20261005T112357.725170Z.tar.gz.age` passed saved
prior-image trusted-HTTPS recovery in 197.19 seconds; it was 50.86 seconds old at
exercise start. The separately labelled pre-cutover compatibility drill loaded
the retained diagnostics image archive after checking its retained SHA-256,
restored that original backup, then ran the new image's actual Flyway migrations
as the maintenance role only in the disposable database. The unchanged saved
prior image completed the authenticated workflows against V14 in 151.62 seconds,
with zero activation-control rows and three verified original artifacts. The
original manifest, database dump and encrypted archive were unchanged.

This compatibility result applies to the current PILOT-owned deployment, with
empty activation control. It does not establish compatibility after a future FULL
handoff. The prior image `vzljot-operations:inventory-diagnostics-20261003` and
`artifacts/releases/a8c96d3/image.tar` remain retained for this scoped rollback.
V14 creates empty control storage; fixture capture/scheduling/handoff beans
remain excluded from production. Wider ingestion and UUTE import stay disabled.

Cutover checked the expected prior image/V13 and saved source/image hashes, held
the backup lock, stopped the app, extracted source preserving directory modes,
migrated V14 with the maintenance role, reapplied runtime grants and started the
saved non-root image. UID 10001, SQL truststore readability and certificate-directory
mode 0711 passed. The consistent pre/post backup procedure briefly pauses app and
proxy and checks healthy recovery afterward.

Postdeployment point `20261005T113358.612242Z.tar.gz.age` passed exact saved-image
trusted-HTTPS recovery in 134.61 seconds; it was 34.75 seconds old at start.
Each drill verified three original artifacts and account/password/source-limit,
search, History, jobs/SSE, pilot/reading/filtered/selected XLSX and metric workflows.
Inventory-metric checks used disposable synthetic FULL rows and reconciled counters
across restored-app restart. Source connectors and automatic refresh were disabled
in all restored apps. These are same-server exercises, not full-host recovery.

Status is `DEPLOYED_VERIFIED` at 11:37:34 UTC (14:37:34 Moscow). The running image
matches the saved digest and production profile. All three frontend file hashes
match the tested build; all 401 deployed source members matched the source tar
before the later documentation update. CA-validated homepage/readiness return 200;
anonymous pilot administration/UUTE/inventory metrics return 401. Monitor and
encrypted-backup hash checks pass.

Production is V14 with 168 selected pilot readings, one active device, PILOT epoch
zero, no active UUTE bindings, no wider snapshots/runtime rows and empty activation
control. The independent reading pointer matches the pilot selection. Refresh
succeeded at 11:36:54 UTC with no error; History UPDATE/DELETE remain denied.
All restore containers/networks/volumes and decrypted directories were removed,
as was temporary Linux build source. Seven Linux-only encrypted backups remain;
production data, keys and image archives were not transferred to Mac.

Next are the governed production driver/configuration, reviewed mapping/scope/date
and evidence binding, FULL handoff/rollback and legacy-process retirement, plus
representative live outage/reconciliation/load evidence. Wider ingestion remains
disabled and Phase 1 remains unaccepted.

## Audited activation diagnostics release — 5 October 2026

The initial source `f9e120ba471925c0c8d70c560769acde1bd7503b` was installed on `homeserver-ts`
as `vzljot-operations:activation-diagnostics-20261005`, saved image
`sha256:3040a9ccffa0a4d8f4efe6520104fe34bd9eca6bdfeba2c35c94ba4b898e58e4`.
Read-only metrics, Linux monitoring and the collector now report PAUSED or
ACTIVATION_CONFLICT ahead of snapshot health. Shared packaged SQL validates
immutable audit linkage/event kind, fixed policy and canonical SHA-256 binding.
Deleted control cannot hide audited scope; a fixture descriptor cannot approve a
native source. Old SQLite samples retain unknown new fields without fabricated
zeros. See the [contract](../docs/workspace/activation-diagnostics-2026-10-05.md).

The initial full gate passed 278 backend tests with zero skips, 110 frontend tests,
12 Chromium scenarios, 130 discovery and 42 operations tests, plus PostgreSQL
roles, security-builder, verification and generated-contract checks. Evidence:
`artifacts/verification/20261005T121525Z-bigwork-verify-fa39b662ada0`.
Five additional PostgreSQL regressions and a real disposable database operations
drill exercise audit/control/epoch/fingerprint refusal, pause/resume, retained
scope, canonical hash forgery and monitor/collector parity. History compatibility
and alert-deferral tests pass. Tested implementation hashes match; documentation
alone changed during the gate. Gate containers, volumes and checkout were removed.

Private Linux release evidence under `artifacts/releases/activation-diagnostics-20261005/`
includes complete source, incremental Git bundle, full-gate archive, saved image,
prior configuration, helpers/build/schema-validation logs and recovery reports.
Source archive SHA-256:
`2147e37305a41a973758de3ec60f2c6cfbb8e02fabe35030702c891cac2d6d60`;
image archive SHA-256:
`4b71afc225c51f2d51227e6fa99c04414695af298f397c4531f3154d40565d7a`.
The incremental bundle requires retained documentation commit `3fe17f7`; the full
source tar is independently usable. Uploaded hashes matched. Transfer used the
LAN with the existing host-key alias, strict verification and bounded transport
timeouts; no persistent SSH setting or key changes were made.

Before cutover, the source-admission image archive was hash-checked and loaded,
then predeployment encrypted point `20261005T121649.078231Z.tar.gz.age` passed
exact prior-image trusted-HTTPS recovery in 133.87 seconds, 34.49 seconds old at
exercise start, with three original artifacts verified. The prior image
`vzljot-operations:source-admission-20261005` and saved archive under
`artifacts/releases/source-admission-20261005/image.tar` remain available for
rollback within the present PILOT-owned scope. It lacks these new activation
checks and is not approved for a future FULL handoff.

Cutover required the successful pre-restore and expected prior image/V14, checked
saved source/image hashes, held the backup lock, stopped the app, extracted source
preserving directory modes, validated existing V14 with the maintenance image,
reapplied runtime grants and started the saved non-root image. No migration or
schema change was added. UID 10001, SQL truststore readability and certificate
directory mode 0711 passed. Pre/post consistent backups briefly pause app/proxy
and check healthy service recovery. The initial expanded restore failed because
the diagnostic aggregate exceeded its five-second guard during JIT compilation.
Its image, source, gate evidence, backup metadata and logs are retained under
`attempt-1/` with status `RESTORE_FAILED`; no wider data or control was activated.
The runtime-role prototype with JIT disabled passed in 0.274 seconds. Its plan
estimate enabled 150 JIT functions with inlining/optimization even at zero scope.
The correction scopes JIT disabling to diagnostic transactions/sessions and keeps
ordinary database/role defaults.

Corrected source `16978cf3e6acc28f6d1b7237add04219fd298622` replaced the initial
image under the same release tag. Saved image digest:
`sha256:017ae67e87e39d408c9917e013fa5012bdca4247d2cbe298c8957016bab28491`.
Corrected source archive SHA-256:
`979c6704ba9691cd094cae321d4412c7efbdcb1acaf6397b946099fa3c2f33db`;
image archive SHA-256:
`f27146099b8dd1135f771ac773a1cad5884ac00945d64fbb4564f9391debb531`.
The corrected full gate passed 279 backend tests with zero skips, 110 frontend,
12 Chromium, 130 discovery and 42 operations tests, including an additional
transaction-local JIT reset regression. Evidence:
`artifacts/verification/20261005T123634Z-bigwork-verify-e8c3c076d0ba`.
Tested implementation hashes match; only documentation changed during the gate.

Corrected postdeployment point `20261005T124800.705922Z.tar.gz.age` passed exact
saved-image encrypted trusted-HTTPS recovery in 208.22 seconds, 35.09 seconds old
at exercise start. Three original artifacts and account/password/source-limit,
search, History, jobs/SSE, readings/filter/selected XLSX and metric workflows passed.
The expanded exercise verified audited pause across restart, altered/deleted
control rejection, resume publication/epoch/fingerprint fencing and exact Linux
monitor/collector parity through read-only queries using the actual runtime role.
Source connectors and automatic refresh were disabled; production was not modified.
This is same-server recovery evidence; FULL handoff approval remains open.

Status is `DEPLOYED_VERIFIED` at 12:52:31 UTC (15:52:31 Moscow). Running image,
saved digest, UID 10001 and production profile match. All three frontend hashes
and all 407 deployed source members matched their tested/saved artifacts before
the later documentation update. CA-validated homepage/readiness return 200;
anonymous pilot administration, UUTE and inventory metrics return 401. A fresh
collector observation reports zero paused/conflicting scopes. Monitor and
encrypted-backup hash checks pass; certificate-directory mode remains 0711.

Production remains V14 with 168 selected pilot readings and one active device,
PILOT epoch zero, no active UUTE bindings, no wider snapshots/runtime rows and
empty activation control. The reading pointer matches the pilot selection.
Refresh succeeded at 12:50:56 UTC with no error; History UPDATE/DELETE remain
denied. Restore containers/networks/volumes and decrypted directories were
removed, as was temporary build source. Seven Linux-only encrypted backups remain;
production data, keys and image archives were not transferred to Mac.

The saved source-admission image remains the recovery target for current PILOT
scope; retain the upgraded host diagnostics on that rollback. Governed production
driver/configuration, reviewed mapping/scope/date and evidence binding, FULL image
rollback, legacy-process retirement and measured live outage/reconciliation/load
remain open. Wider ingestion stays disabled and Phase 1 remains unaccepted.


## Native handoff review preflight — 5 October 2026

The Linux-only [scope/date review preflight](../docs/workspace/native-inventory-handoff-review-2026-10-05.md)
binds complete current/prior native captures, fixed projection policy and the actual
saved deployed image archive into a private owner-review packet. It rehashes and
reconstructs every packet fact during validation. The template is deferred;
record validation does not authenticate a reviewer or authorize runtime activation.
Existing PILOT recovery remains explicitly insufficient for FULL image compatibility.

The full gate passed 279 backend tests with zero skips, 110 frontend tests,
12 Chromium scenarios, 145 discovery and 42 operations tests, plus role/security/
verification/contract checks. Evidence:
`artifacts/verification/20261005T132130Z-bigwork-verify-3313df2cf5e0`.
Fifteen new discovery regressions exercise input/image/policy/fact binding,
complete consistent native capture/date checks, identity drift, explicit decisions,
private immutable storage and path/symlink/JSON/privacy refusals. Tested source
hashes match; only documentation changed after the gate. Temporary gate resources
were removed. No backend/frontend/OpenAPI or application-image change is involved.

At 13:20:28 UTC (16:20:28 Moscow), the existing Linux native probe used the exact
healthy saved activation-diagnostics image
`sha256:017ae67e87e39d408c9917e013fa5012bdca4247d2cbe298c8957016bab28491`,
existing SELECT grants and SNAPSHOT settings. The bounded topology capture passed
in about 0.346 seconds, with the unchanged projection fingerprint
`711dcedd8a3335a58af86e7075c7a77f5463f83cf5c61b2c8f75773419dd3906`.
Counts: 40 addresses, 386 nodes, 2,247 devices, 2,269 attachments and 385 schemes;
12 unattached and 34 multiply attached devices; no hidden/excluded rows in this
capture. All five groups have zero added/changed/no-longer-observed rows compared
with the retained 3 October capture. Zero date-conversion mismatches were observed
across all four fields. Date checks are a separate transaction from topology.
This is refreshed technical evidence; it does not approve mapping or activation.

Private Linux capture `artifacts/discovery/native-inventory-20261005-handoff-v1/`
retains evidence SHA-256
`96f1f21141d77023a8261a5c3dfa6a01d3e4d95d159a27f24aac1ac7016aeb8a`
and private snapshot SHA-256
`1ccc3f0db438e184ca54474e87664c61fa659784ecccf4d556fefc05223e11b8`.
Review directory `artifacts/discovery/native-handoff-review-20261005-v1/` contains
packet SHA-256
`b198444b52178e0d2fdac155b72896d4afbcb8e1861ee5a769b70f78fee28aef`
and policy SHA-256
`d73cf71b45aa3ee3e496417129647db7ca6ae6ad733e4c3a6454e19e68fecba6`.
The template starts at DEFER; no owner decision was fabricated. Files are 0600,
directories 0700. Source, incremental Git bundle, complete gate evidence and
aggregate review/live reports are retained under
`artifacts/releases/native-handoff-review-20261005/`.

Live checks at 13:26:34 UTC (16:26:34 Moscow) passed CA-validated homepage/readiness
200, anonymous protected pilot/UUTE/metrics 401, collector, monitor and encrypted
backup hashes. Production retains the exact activation-diagnostics image, UID10001,
production profile and readable truststore; certificate directory remains 0711.
V14, 168 selected readings, one active device and PILOT epoch zero remain; FULL
owners, wider snapshots/runtime/control and UUTE bindings are empty. The reading
pointer matches; pilot refresh succeeded at 13:25:00 UTC with no error. History
UPDATE/DELETE remain denied. Packet revalidation passed and native temporary
adapter/credential directories were removed. Seven Linux-only encrypted backups
remain. Raw rows, image archives and credentials were not copied to Mac.

This source/tools increment requires no restart, migration, ownership transfer or
application-image cutover. Scope/date review, governed production driver and source/
installation binding, FULL rollback, legacy retirement, operator authorization and
measured live outage/reconciliation/load remain open. Wider ingestion stays disabled
and Phase 1 remains unaccepted.


Source `2c999875290c9f870d5ef24b1372d4f6c51a8d67` is
`SOURCE_VERIFIED_NO_IMAGE_CHANGE` at 13:30:41 UTC (16:30:41 Moscow).
Source archive SHA-256:
`985fc7f788740b5e9ff2ff4ce353181986a7a20acf2b744dbb51ac11169a0e09`;
Git bundle SHA-256:
`9b7cc18bc92aa7694ad921d8d8feef1fce5da839f8601906834f1d1ce1751588`;
full-gate archive SHA-256:
`cf40a26a088a45c899c8f7f7e16a45a8c6f4516ac2bbd9850daf5e63a0dacd92`.
The bundle requires retained documentation commit `96334d4`; the full source tar
is independently usable. All 410 source members matched before this later
record update. The new read-only tool matches its tested/preparation bytes;
installed-tool packet revalidation passed and temporary preparation source was
removed. Source extraction preserved directory modes. Bounded LAN transport used
the existing host-key alias and strict verification without SSH configuration
changes. The application image remains unchanged. The scope/date decision is
pending; the deferred template does not record owner authorization.
# Operational readiness candidate and recovery tooling — 6 October 2026

The normal `homeserver-ts` SSH route became reachable again; the old LAN fallback
still timed out. Source `c42aa9e70aed1358b58ac771ef1fc4a4026b856e` and full gate
`20261005T205801Z-bigwork-verify-b8bdf1851f8f` are retained on Linux in
`artifacts/releases/operational-readiness-candidate-20261006/`. Source archive SHA-256
is `a752dc2c31621fd6f573c0dbe033bd4c868f967b7ae362e04eaa7a129f394ea1`;
Git bundle SHA-256 is `8e5bd897776fa99b0be92fffd160537c3b33ab73c74ae029330cf8a13c462a64`.

Linux built and saved `vzljot-operations:operational-readiness-candidate-20261006`
as `sha256:f3dba0be4aa9de68272eaa6966bec052d6d4592e476a689535f31926437fd3c2`.
Saved image SHA-256 is
`c17fbad8535e671855a34a4bcbdd452a1b815e5179eaacc0c5f68eb86cce279c`.
The three static members match the tested manifest; the jar contains native
permit registration, operational telemetry and V16 migration. Status is
`BUILT_VERIFIED_NOT_DEPLOYED`. All images, real backups and records remain on Linux.

Eighty-six verified operations/discovery source files were installed under the
backup/monitor/collector locks, with original code retained in `prior-tools/` and
per-file hashes in `installed-tools.json`. The initial source-only installation
missed the shared activation SQL resource; the matching audit/source resources
were then installed and the monitor returned OK. Their SHA-256 values are
`41c60e1b9d452af9fa2d819fd324c1fc3bc895a01fcdde55e33e238c5160a1f1` and
`e9a7f2e9d6924c911828fdc7678a95cf317ce068acc1cbbb4f4bc53de52ee140`.
The subsequent verified restore-image projection patch is separately recorded
as `02ebfe32196d87e1b7cb88ed31a62f89d1514e48c48354cb038d57f35f53e389`.
Its full gate `20261005T211236Z-bigwork-verify-46dd2023ca4e` passed 331 backend
(zero skips), 119 frontend, 14 Chromium, 146 discovery and 73 operations checks.

Production remains on image `017ae67e87e39d408c9917e013fa5012bdca4247d2cbe298c8957016bab28491`,
healthy on V14 with 168 readings, one active device, PILOT ownership and zero
FULL owners/runtime/control/snapshot/UUTE rows. Seven encrypted backups remain
with verified local status; monitor returned OK. No application cutover or native
activation occurred. Actual candidate-upgrade recovery and FULL four-state image
compatibility still require retained completed results and cleanup verification.

The native baseline's explicit `CANDIDATE_UPGRADE` subsequently passed from
backup image `017ae67` to `bccda47`, without changing the original backup's
identity or member hashes. Retained Linux report:
`artifacts/releases/native-runtime-baseline-20261005/pilot-upgrade.json`.
Recovery point `20261005T124800.705922Z.tar.gz.age` was 30,374.81 seconds old at
start. Encrypted exercise elapsed 228.54 seconds, inner restore 224.71 seconds;
three backed-up artifacts verified. Trusted HTTPS, runtime/migration permissions,
account/password/source-limit controls, search, History/jobs/SSE, administrator
metrics, inventory restart/audit/counter diagnostics and immediate/reading/selected
workbook checks passed. Source access and automatic refresh stayed disabled.

The generated `vzljot-restore-cf309a7698e3` container, network and volume set, and
all decrypted exercise directories, were verified absent afterwards. Production
retained image `017ae67` and healthy status; monitor returned OK. This is same-host
PILOT baseline upgrade evidence. The built `f3dba0b` V16 candidate still requires
its own migrations/export/monitoring upgrade and recovery checks; native FULL
four-state candidate/fallback retention remains open.

## V16 isolated upgrade and durable recovery — 6 October 2026

Recovery-tool source `57d89c9df2b55f376978521df3bed84ad38f3eec` and full gate
`20261005T220013Z-bigwork-verify-d8404de705a4` are retained on Linux under
`artifacts/releases/v16-recovery-tools-20261006-r2/`. Seventy-seven source/SQL
members and retained source/Git/gate archive hashes matched. SQL dependencies
were included with Python modules; installation held backup/monitor/collector
locks and retained prior files. The image/application source remains pinned to
`f3dba0b`/`c42aa9e`, independently of the newer recovery-tool source.

The first exercise failed readiness because replacing the secret-free settings
file made it unreadable by UID 10001 under umask 0077. A Linux file-permission
check reproduced the failure at 0600 and successful read at 0644; corrected
source passed the full gate (331 backend, zero skips; 119 frontend; 14 Chromium;
146 discovery; 86 operations). The original failure log/result are preserved as
`v16-upgrade-attempt1.*`. Its resources and plaintext were removed.

The rerun passed as CANDIDATE_UPGRADE in 414.13 seconds using original encrypted
recovery point `20261005T124800.705922Z.tar.gz.age`, 33,401.26 seconds old at start.
The actual pinned migration image ran as `vzljot_migrator`, advanced V14 to V16
and reapplied role grants. Runtime History/DDL denials, all prior trusted-HTTPS
workflow checks and three original artifacts passed. Durable inventory checks
proved queued restart, cancellation/retry with unchanged frozen snapshot, exclusion
of a subsequent registry change from the original workbook, database/artifact
recovery and resumed pending generation; two workbooks reconciled. Operational
history and two deduplicated simulated stale-queue receipts survived both restart
and recovery. The second pair restore compared all six export/operational table
hashes before restarting the app. Vendor capture remained disabled.

Retained candidate evidence: `v16-upgrade.json`, SHA-256
`c98284ae5ba971673e23518c3c6c07052dc0452a7e26343a0c0e413332521744`,
and `v16-upgrade-cleanup.json`. The tooling manifest SHA-256 is
`cd534d0af9f342c3bc33d6e108702dd76849deaa12bd6cb727e6073ad4fe6a06`.
Actual generated prefix `vzljot-restore-cfade43442ee` container/network/volume
resources and all decrypted exercise directories were verified absent.

Production remains healthy on original image `017ae67`, V14, 168 readings, one
active device and zero FULL/runtime/control/snapshot rows; monitor reports OK
without failures or deferred checks. This is same-host PILOT candidate migration
and durable recovery evidence. Candidate production cutover/new recovery point,
native FULL four-state rollback and reproducible bootstrap remain open. All real
images, records, certificates, keys, dumps and workbooks remain on Linux.

## Operational V16 production deployment — 6 October 2026

`vzljot-operations:operational-readiness-candidate-20261006` is DEPLOYED_VERIFIED
at 22:41:51 UTC on 5 October (01:41:51 Moscow on 6 October). Running/saved image
is `sha256:f3dba0be4aa9de68272eaa6966bec052d6d4592e476a689535f31926437fd3c2`,
from application source `c42aa9e`; recovery tools remain verified source `57d89c9`.
Image archive SHA-256 remains `c17fbad8535e671855a34a4bcbdd452a1b815e5179eaacc0c5f68eb86cce279c`.
The prior `017ae67` image/archive remain retained for this PILOT scope; this is
not native FULL rollback certification.

Preflight verified candidate/source/archive identity, actual prior image/archive,
separate generated role credentials and rendered app/migrator configuration.
Bootstrap-admin creation was found enabled in the old configuration and was
explicitly disabled at cutover. Native registration, outbox consumers and real
external alert delivery remain disabled; existing narrow pilot/source settings
were retained. Fresh encrypted predeployment point
`20261005T222231.612610Z.tar.gz.age` passed exact-image recovery in 212.38 seconds.

Cutover started at 22:28:47 UTC and was healthy at 22:29:41 UTC. It held the
backup/monitor/collector locks, retained previous configuration/source files,
copied 366 regular source files while preserving existing directory modes,
and retained all 77 newer recovery-tool/SQL hashes. Actual maintenance migrations
advanced V14 to V16, role grants were reapplied, and the runtime app started as UID
10001 with certificate-directory mode 0711 and readable truststore. The helper
retained a prior-app recovery path; no fallback was needed.

Live trusted-HTTPS readiness/session passed; inventory-job and operational-admin
endpoints denied anonymous access. All three served static files matched the
tested manifest and running jar. Actual production telemetry persisted OK local
samples; the narrow pilot refreshed after cutover. Counts remain 168 current
readings, one active device, PILOT epoch zero with matching legacy pointer and
zero active UUTE bindings/FULL owners/runtime/control/snapshot rows. Runtime
History update/delete, Flyway reads and schema creation are denied. The collector
and independent monitor returned OK. A release-verifier check was adjusted for
the existing NON_NULL JSON contract; no application fix was required.

New encrypted production point `20261005T223435.799518Z.tar.gz.age` is
VERIFIED_LOCAL. Exact-image V16 recovery passed in 393.74 seconds with that point
35.21 seconds old at start; no upgrade migrations ran. Existing HTTPS workflows,
three original artifacts, frozen inventory queue/retry, two reconciled workbooks,
the second database/artifact restore, resumed pending generation and operational
history/two deduplicated simulated receipts passed. Post-restore report SHA-256:
`9af7de93c2f0be3bd4003a89e426266c63144802607bacc9deffb1923b5fb374`.
Final Docker/SQL checks reconfirmed healthy `f3dba0b`, V16, unchanged narrow counts
and actual telemetry rows. All restore resources/plaintext were absent; final
backup-hash monitor was OK. Seven encrypted points remain Linux-local with no
off-server claim.

The candidate directory retains preflight/pre/post backup and restore reports,
cutover/live/static/source evidence and `deployment-verification.json`, SHA-256
`975183c539ddbdf115a32fbccefd271e4ca9143abd930c6ec4cdd1e1b6e9b4b3`.
`release-built.json` retains the original built metadata/hash for the earlier
upgrade report; `release.json` now records DEPLOYED_VERIFIED. Previous configs
and source are private under `production-prior-files/`. Real images, backups,
records, keys and private certificates never left Linux. Native FULL rollback,
representative failure/load, host aggregate integration and bootstrap/release
automation remain required; no wider activation or Phase 1 acceptance is claimed.


## Isolated native FULL image compatibility — 6 October 2026

Actual saved V16 `f3dba0b` and native baseline `bccda47` passed all four native FULL
image phases in 176.70 seconds. The exercise used a fresh disposable V16 database,
original image entrypoints/UID 10001, authenticated native handoff/pause and seeded
synthetic retained topology. Protected inventory/source History/selected XLSX,
native PAUSED scheduling and complete retained-state hashes passed before,
after candidate restart, on rollback and after candidate return. All twelve
compatibility checks and six source/image/file/runtime refusal probes passed.
The obsolete `017ae67` image was refused without booting it against FULL state.

Proof/state files are Linux-only at
`artifacts/releases/native-full-rollback-20261006-attempt4`; compatibility SHA-256
`bd45be66897ca606e2752c3050b309107bcc86b91fbd3185fbddac78f7ecf029`.
Independent audit SHA-256
`fe4c4225331b7cd23a3e05099f7ee8f28dafe2429d49ab7d99c6b11d6ecb6d27` revalidated actual
archive/daemon identities and state bytes, absence of all generated resources/
temporary fixtures, healthy production V16, 168 readings and zero FULL/control/
active UUTE rows. The actual production disabled-registration preflight and
backup-hash monitor passed. No production source/configuration/ownership changed.

Installed tool/fixture source `7a93508` matches the final local full gate
`20261005T233032Z-bigwork-verify-79d3c675cd53` (331 backend, zero skips; 119 frontend;
14 Chromium; 146 discovery; 92 operations; source MATCH). Prior tool revisions
and unsuccessful-attempt diagnostics remain Linux-only under
`artifacts/releases/native-full-tools-20261006`. No real image/backup/certificate/
record was transferred to the Mac. The [FULL record](../docs/workspace/native-full-rollback-2026-10-06.md)
and [operator procedure](INVENTORY.md) document repeatable execution and fixture
limits. Enabled full-packet prepare/preflight, representative failure/load, host
integration and bootstrap/release automation remain open; wider activation and
acceptance still require their independent evidence.


## Enabled native CLI integration — 6 October 2026

An isolated real CLI integration passed nineteen commands in 417.67 seconds.
Source/configuration lived in a private root; actual Docker Compose config/exec
read only generated project `vzljot-restore-8998edc23617`. Real saved image archives
were temporarily hard-linked on Linux without writes/chmods and left unchanged.
Complete technical capture/decision/retirement fixtures prepared a read-only
native permit; authenticated app controls created native FULL PAUSED audit.
Candidate, compatible rollback and candidate-return preflights passed; thirteen
invalid-input/control/image cases were refused. Both actual images served matching
protected inventory/History/selected XLSX and retained identical state bytes.
Native authenticated resume/pause reached epoch four with correct ACTIVE refusal
and PAUSED preflight. No actual source/owner/retirement decision changed.

Retained Linux evidence:
`artifacts/releases/native-cli-guard-20261006-attempt1/integration.json`, SHA-256
`1261a8134a9224e4124acc1de1be0c509289f612284e035c700fd63620654de0`,
and `independent-verification.json`, SHA-256
`8cca9a6f84a532a309f0a0df07b6b08723a9d5380617c299d0ec3cd88c1bab75`.
Actual saved archives/daemon IDs, prior FULL proof, nineteen command logs and copied
source/state bytes were revalidated. All generated containers/networks/volumes,
private root and temporary image links were removed. Production stayed healthy on
`f3dba0b`, with 168 readings and zero FULL owners/control/active UUTE bindings.
Actual disabled-registration production preflight and backup-hash monitor are OK.

Tool source `5e62658` passed full gate `20261005T234746Z-bigwork-verify-a9c05a3aa84a`
(331 backend, zero skips; 119 frontend; 14 Chromium; 146 discovery; 95 operations;
source MATCH). Installed tools and original run output remain under
`artifacts/releases/native-cli-tools-20261006`. The [CLI integration record](../docs/workspace/native-cli-integration-2026-10-06.md)
and [operator procedure](INVENTORY.md) describe repeatable execution and limits.
Representative failures/load, host integration and bootstrap/release tooling
remain open; live source-bound approvals and acceptance remain independent.


The follow-up source `5a7edcc` makes installation/fingerprint bindings explicit
validated image-drill inputs and lets complete CLI fixtures inherit them from a
validated compatibility report. Actual nondefault synthetic binding passed all
four image phases in 175.49 seconds and all nineteen real CLI checks in 398.15
seconds. Linux reports are `artifacts/releases/native-full-binding-20261006` and
`artifacts/releases/native-cli-binding-20261006`. Compatibility SHA-256:
`f1db4aa8c2bcdd78d5807e01f68a37b6c2fec92da9454ad9294929034565d0e7`;
integration SHA-256:
`e84eea4ce16542db8a300b3944d4aefcc00363baf7dbe8792a90a97812869162`;
independent audit SHA-256:
`5c606f5de10e8b90e0a0b32f298efa8c4fd8b0d53eec9ec57f07359a7d815a1e`.
All saved archive/daemon and command/log/state bytes revalidated; both generated
resource/private-root sets were absent and production remained healthy, narrow
and default-off with an OK backup-hash monitor. The latest full gate
`20261006T000440Z-bigwork-verify-86cface301bb` passes 331 backend (zero skips), 119
frontend, 14 Chromium, 146 discovery and 98 operations checks, source MATCH.
Prior tools/source and both run logs remain at
`artifacts/releases/native-cli-tools-20261006/r2`; current-source/owner review and
wider activation remain separate from technical metadata binding.


## Independent host application telemetry — 6 October 2026

Host tooling source `168a531` is TOOLS_DEPLOYED_VERIFIED. Six tested Python files
were installed under backup/monitor/collector locks, with prior code and a consistent
SQLite snapshot retained in
`artifacts/releases/host-monitor-tools-20261006/prior-installed/`. The app image
remains `f3dba0b`; no app restart, environment, role, certificate or cron change
was needed. Initial collector and backup-hash monitor returned OK.

The unchanged minute cron subsequently stored an OK aggregate at
00:52:01.955548 UTC and an OK monitor observation at 00:52:01.614686 UTC.
Independent production verification at 00:52:30.350075 UTC rechecked installed
hashes, both fresh watchdogs, healthy V16, 168 current pilot readings and zero
FULL owners/native controls/active UUTE bindings. Actual disabled-registration
release preflight passed. Wider source registration and external delivery remain
disabled. Installation/production report hashes and safe operator commands are
in the [host integration record](../docs/workspace/host-operational-monitoring-2026-10-06.md).

The Linux-only saved-image exercise passed fourteen checks through twenty-six
actual CLI commands in 289.28 seconds. Database pause detection was 1.04 seconds;
stopped-app sample detection was 180.48 seconds, with 3.71/33.15-second recovery
bounds. Native aggregates, missing older-schema tables, retained private history,
queue incident deduplication, backup deferral and app restart passed. Independent
verification confirmed every source/log/history hash, original archive/daemon
identity and generated resource/private-root/image-link cleanup. Evidence is
`artifacts/releases/host-monitoring-20261006-attempt3/`; real images/records/keys
remain Linux-only. Final gate `20261006T004434Z-bigwork-verify-6464d6b7ef87` passes
331 backend (zero skips), 119 frontend, 14 Chromium, 146 discovery and 114
operations checks with source MATCH. Representative source/load and bootstrap/
release work remain open.


## Verified V17 deployment and recovery — 3 November 2026

V17 is `DEPLOYED_VERIFIED` at `https://192.168.1.4`, completed at 19:26:51 UTC.
Source `f394ced060153af9c81894a3f3ec89ea56e38756` passes full gate
`20261103T181644Z-bigwork-verify-7dde166008b2` (364 backend, zero skips; 318
operations; all other stages and source MATCH). Active immutable image:
`sha256:02bad1ba9900e69e7f15f0df812da1fe27cbcbb1174175353b734ad9db65edd9`.
The persistent `deploy/compose.release.json` pins the application and dependency
images. Migration role/schema, original-root HTTPS, all three served frontend
assets, runtime role/storage/source/owner guards and dependency identities pass.
The original four managed schedules remain; native registration is false and
FULL owners=0. Equip 413 retains its original seven-day/168-row pilot.

Current saved-image Linux 31-day load/all fifty workbook checks, native FULL
rollback, actual SQL/cron failures, host monitoring and selected-point
upgrade/fallback/return pass. The new encrypted point
`20261103T192652.405960Z.tar.gz.age` is packaged in
`backups/recovery-bundles/readiness-v17-20261103-r2`. The bundle's own archived
bootstrap exercised exact V17 database/artifact/application recovery in 423.79
seconds with trusted HTTPS and the full selected API/export/identity workflow.
Live collector and backup-hash monitor are OK, no failures/deferrals; independent
final audit passes. Real runtime/evidence/secret material stays on Linux.

Release commands use a task-local official Compose 2.39.4 client because system
2.26 rejects `compose run --pull`. Set `DOCKER_CONFIG` to
`/home/appserver/vzljot-operations/artifacts/releases/linux-resume-20261103/compose-cli-v2.39.4`
and `DOCKER_HOST=unix:///var/run/docker.sock` for release/bootstrap commands.
Its official binary checksum and unchanged prepared graph were verified. The
ordinary backup/monitor schedules retain the system client. Earlier failed
application attempts and schema-verified V16 recovery are retained.

The [detailed execution record](../docs/workspace/linux-readiness-resume-2026-11-03.md)
contains exact proof paths/hashes, timelines and limits. A fresh deployed-image
scope/date review packet is ready at
`artifacts/discovery/native-handoff-review-20261103-v17r2/packet.json`; the decision
template remains deferred and grants no activation. Broader source/business and
legacy-retirement approval, real alert delivery, reference/report parity, hosted
CI protection and clean-host/reboot/browser/support acceptance remain open.
### Proxy LAN address at startup

The proxy publishes ports 80 and 443 on `APP_BIND_IP`. When Docker restores
containers at startup, the optional `vzljot-wait-bind@.service` checks that the
specific IPv4 address is available locally before Docker starts. It polls the
Linux interface table for up to 60 seconds. A timeout is logged by the unit and
Docker can still start. [systemd dependency behavior](https://www.freedesktop.org/software/systemd/man/latest/systemd.unit)

Install and enable the unit during approved host maintenance. Use the exact
IPv4 address configured as `APP_BIND_IP`. The current homeserver uses
`192.168.1.4`.

```sh
bind_ip=192.168.1.4
sudo install -D -m 0644 tools/operations/wait_for_bind_address.py /usr/local/lib/vzljot/wait_for_bind_address.py
sudo install -m 0644 deploy/systemd/vzljot-wait-bind@.service /etc/systemd/system/
sudo systemctl enable "vzljot-wait-bind@${bind_ip}.service"
```

During the approved reboot, capture `systemd-analyze critical-chain docker.service`
and the boot journal for the unit and Docker. Check that the proxy starts
automatically on the published address and that trusted HTTPS reaches application
readiness from the LAN and the public hostname. Record the normal database,
monitor and backup status afterward. To remove the startup dependency, disable
the exact unit instance with `sudo systemctl disable "vzljot-wait-bind@192.168.1.4.service"`.
Cold-boot timing and staff browser trust still require the maintenance exercise.

Manual Compose commands include `-f deploy/compose.release.json` last (after
`compose.prod.yml` and `deploy/compose.homeserver.yml`) to retain the verified
immutable image pins. Operational tools resolve these files through
`tools/operations/compose_runtime.py`.

## Public hostname — 3 November 2026

Public access is **https://arisha.188-143-156-30.sslip.io/**. The existing
`https://192.168.1.4/` LAN site and original internal CA remain intact. The user
added TCP 80/443 forwarding; established router rules were not changed by this
work. Caddy imports `/data/caddy/public-access/*.caddy`; the actual public site
is `arisha.caddy` in that persistent directory. Its public Let's Encrypt
certificate renews automatically, independently of the retained internal CA.

Public system-trusted HTTPS, all three frontend hashes, anonymous/protected API
boundaries, forwarded-header protection, preserved containers/configuration and
post-backup health/monitoring pass. Fresh encrypted point
`20261103T202123.963388Z.tar.gz.age` includes the imported site and matching
certificate/key, checked by private decrypt/preflight on Linux. The IP-embedded
hostname must be updated if the ISP changes the public address.

The [public-access record](../docs/workspace/public-access-arisha-2026-11-03.md)
retains the exact scope, verification and recovery limitations. The previous V17
bundle predates this public-site configuration; full-host/reboot and human
outside-network/browser acceptance remain separate.

## 4 November 2026 — public service status

The login indicator now refreshes and links to
[the status page](https://arisha.188-143-156-30.sslip.io/status/). Independent minute
observations provide overall and component history. V17 remains deployed; source,
image, backup/restore and browser checks are in the
[execution record](../docs/workspace/public-service-status-2026-11-04.md).

## 4 December 2026 — V39 first cutover and V20 recovery

The approved V39 release rehearsal verified the encrypted compatibility point
`20261204T154253.862955Z.tar.gz.age` and the separate exact V20 recovery point
`20261204T161200.393018Z.tar.gz.age`. The production migrator completed and the
resulting schema 39 matched the rehearsed contract.

At 19:30 Moscow, the production role check stopped the release. The older host
copy of `deploy/sql/postgres-roles.sql` omitted protections for Sheet observation,
resolution and checkpoint tables. The automatic fallback stopped at the same
check before it could restart the service. The operator applied the exact role
SQL from the V39 source archive, reran the role and schema checks, and started
the existing V20 app and Caddy containers. Trusted LAN readiness passed at
19:33 Moscow and a separate public HTTPS readiness check passed. The database
and data volumes stayed in place. The approved FULL inventory control remained
paused for the retry.

The host now retains the verified role SQL with SHA-256
`fbe4ac8231d1e367a28db9d547f4d0ac7133d7c17ce2e78e5b6c66ad5dc94e02`.
The original execution and recovery receipts remain in private Linux release
staging. A sanitized summary is available in
`artifacts/verification/arisha-v39-owner-gate-bb634ff/live-v39-first-cutover.json`.

The retry preparation completed at 20:20 Moscow using the corrected role SQL
and schema 39. The compatibility rehearsal used
`20261204T163843.967836Z.tar.gz.age`. The exact V20 recovery used the newer
`20261204T170825.966699Z.tar.gz.age`. Both passed before the administrator
signed in for the retry. Sanitized recovery proof is available in
`artifacts/verification/arisha-v39-owner-gate-bb634ff/retry-v39-schema39-recovery-proofs.json`.

## 4 December 2026 — V39 live

The guarded retry completed at 20:38 Moscow with schema 39 and image
`sha256:893a600e8a25d1757b03cd837016e67ea364c2823bf9174e2f3a7180d7004653`
from source `97e61eb`. The running application passed the database role and
container checks. The reviewed LAN and public Caddy configurations were
validated and reloaded. Independent checks verified trusted readiness on both
routes, all ten public release assets and the anonymous session and protected
inventory boundaries.

At 20:39 Moscow, the audited FULL inventory control was ACTIVE at owner epoch
25 with automatic refresh enabled. The authenticated refresh published
generation 39077. Scheduled FULL refresh advanced to generation 39079, the
pilot readings refresh passed, and the 20:41 monitor sample showed only the
`DISK_80_PERCENT` capacity warning. The effective Vzljot access remains
read-only. V20 remains the verified compatible fallback through the retained
recovery points.

Release, runtime and public smoke evidence is under
`artifacts/verification/arisha-v39-owner-gate-bb634ff/` in
`live-v39-release-summary.json`, `live-v39-postcheck.json` and
`live-v39-public.json`.

The scheduled backup now uses the verified restart guard from `a9ffe5d`.
It waits for the application to report healthy before starting the proxy.
The restart-order regression failed against the earlier host code, and all
12 focused Linux checks passed against the installed version. The operator
retained the original file and verified the active container start times,
trusted readiness, the latest archive checksum and the staging space budget.
The daily backup remains scheduled for 03:30 Moscow. The latest verified
archive at installation was the pre-cutover V20 fallback point. See the
[first scheduled V39 restore](#5-december-2026--first-scheduled-v39-restore).
Evidence is in
`artifacts/verification/arisha-v39-owner-gate-bb634ff/live-backup-restart-guard.json`.

At 23:57 Moscow, the backup job also received the recovery-pointer fix from
`d5cb8b7`. The job now commits the verified archive, checksum and latest
pointer before pruning older recovery points. A synthetic Linux rehearsal
using real age encryption verified that the previous archive still decrypted
after a forced pointer failure, followed by a successful retry and retention
of the newest archive. The 28 focused Linux backup and recovery checks passed.
The installed code hash, unchanged container start times and schedule are
recorded in
`artifacts/verification/arisha-v39-owner-gate-bb634ff/live-backup-pointer-guard.json`.

## 5 December 2026 — V39 account recovery exercise

The exact live V39 image was restored in isolation from the verified
pre-cutover fallback archive. Schema 39 and the original HTTPS trust root
matched. The drill verified account creation, password change and reset,
role changes, session revocation, account disablement and bounded audit.
Offline password screening rejected compromised credentials while preserving
account, session and reauthentication state. Three retained artifacts and
two generated inventory workbooks passed verification.

The drill took 422.89 seconds. The disposable resources and plaintext were
removed, and independent checks confirmed trusted public readiness and the
same running production containers. Evidence is in
`artifacts/verification/arisha-v39-owner-gate-bb634ff/v39-account-recovery.json`.
The [first scheduled V39 restore](#5-december-2026--first-scheduled-v39-restore)
used an archive captured after cutover.

## 5 December 2026 — Follow-up Linux build

Source `5aaf364` passed gate
`20261204T211016Z-bigwork-verify-eb78e2127e44` with 542 backend tests and zero
skips, 456 operations tests, 56 Sheets tests, 161 frontend tests and 28
Chromium workflows. The source matched before and after verification.

The Linux build verified all 11 packaged assets, including the shared tab
icon and updated public refresh description, and saved the amd64 image
`sha256:e6073094126cb404a02167146cc31294b1ad40fb52357680f3cfa600a6b9482a` at
`artifacts/releases/arisha-5aaf364-source/image.tar`. The archive SHA-256 is
`a15e74b6802dc2559fe2349be94740f52f9698504fb6b474b97378ca847a7d9a`.
The build record is `BUILT_VERIFIED_NOT_DEPLOYED`. The running V39 app,
proxy and PostgreSQL retained their container IDs and start times, and
public readiness returned UP.

The follow-up image passed all twelve native FULL compatibility checks in
226.65 seconds. Candidate startup, restart, live V39 fallback and return to
the candidate preserved the synthetic inventory state and issue history.
The compatibility report matched the approved installation and projection,
and all 23 protected inventory source files matched the live V39 release.
The technical carry-forward check used the identical retained read-only copy
of the live permit. It verified an inactive permit with only the candidate
image, fallback image and compatibility proof changed. Live FULL remained
ACTIVE at epoch 25, and the three live containers kept their start times.
The reports are under
`artifacts/releases/native-full-compatibility-arisha-5aaf364/` on Linux.

## 5 December 2026 — First scheduled V39 restore

The 03:30 Moscow backup published verified archive
`20261205T003013.964805Z.tar.gz.age` at 03:31. The isolated exact-image
restore finished in 414.58 seconds. It verified schema 39, the saved V39 image
and HTTPS trust root, database role boundaries, three retained artifacts and
two generated inventory workbooks. The recovery point was 9 hours 34 minutes
old at exercise start. Generated resources and plaintext were removed, and
public readiness stayed UP with the same live container identities and start
times. A transient metrics warning cleared at the next monitor sample. The
disk capacity warning remains active.

Sanitized recovery evidence is in
`artifacts/verification/arisha-v39-owner-gate-bb634ff/first-scheduled-exact-v39.json`.

The follow-up package now includes the guarded synchronization of standalone
Caddy status assets. The regression reproduced the stale status response on
candidate switch. An isolated Caddy check served the exact candidate files
and the exact fallback files while preserving the summary feed. Source
`d8f959e` passed gate `20261204T213810Z-bigwork-verify-3013b4236f4c` with
542 backend tests and zero skips, 458 operations tests and 28 Chromium
workflows. The Linux builder verified all 11 static assets and saved image
`sha256:a1816028fb08ebbcc15ed6dbbaf65ad1b8223f61b3d9f18771c5ecdb4dda842e`.
This package is staged at `artifacts/releases/arisha-d8f959e-source/`.

The staged image passed a populated rollback rehearsal using scheduled V39
archive `20261205T003013.964805Z.tar.gz.age`. Candidate restart, exact V39
fallback and return to the candidate preserved schema 39, retained artifacts
and two inventory workbooks. The exercise took 1,856.19 seconds, matched the
trusted HTTPS root and removed its disposable resources. Independent
verification confirmed the live container start times were unchanged.
Sanitized evidence is in
`artifacts/verification/arisha-v39-owner-gate-bb634ff/follow-up-populated-rollback.json`.

The same saved image and live V39 fallback also passed an isolated native
FULL inventory rehearsal in 224.99 seconds. All 12 checks passed, all 23
protected inventory source files matched live V39, and the release-specific
inventory permit was verified and staged inactive. Live FULL stayed ACTIVE
at epoch 25. The detailed report is retained on Linux at
`artifacts/releases/native-full-compatibility-arisha-d8f959e/compatibility.json`.
Sanitized evidence is in
`artifacts/verification/arisha-v39-owner-gate-bb634ff/follow-up-d8-native-compatibility.json`.

Before the follow-up rollout, the verified operator package was staged on Linux at
`artifacts/releases/arisha-d8f959e-operator-stage/`. The installed role SQL
already matched. Four operator scripts and the inventory review module needed
replacement during the maintenance window. The exact candidate tools reproduced
the staged inventory permit and checked both sets of public status assets
against the saved release manifests. The live Caddy assets matched V39 and the
summary feed was present. The verification receipt is `precheck.json` in the
staged directory. Formal preparation followed in the
[6 December rollout](#6-december-2026--v39-follow-up-live).

The root filesystem monitor measured 82.54% utilization around 18:00 Moscow, with
11.49 GB available. Clearing the 80% warning requires approximately 1.67 GB
of additional available space at that sample. The cache inventory found no
eligible older Arisha JAR or application-permissions layers under the
existing narrow cleanup rules. The superseded `5aaf364` image had a verified
archive, zero containers and zero exclusive image bytes reported by Docker.
The root logical volume is on `vg0`. Confirming free extents for an expansion
requires a privileged host check.

## 5 December 2026 — Standalone V39 recovery and credential rotation

The Linux bundle at `backups/recovery-bundles/arisha-v39-20261205/` combines
the first scheduled V39 backup, the exact live image and the tested operator
tools from `d8f959e`. The archived launcher completed an isolated restore in
608.37 seconds. Schema 39, the HTTPS trust root, three retained artifacts,
two inventory workbooks and database role boundaries passed verification.
The exercise removed its temporary resources. The live containers kept their
start times and public readiness returned UP. The Linux receipt is
`artifacts/releases/recovery-bundle-arisha-v39-20261205-exercise/verification-receipt.json`.
Recovery on the approved physical replacement host and a trusted staff-browser
session remain open.

The separate V39 rotation rehearsal used a disposable PostgreSQL service and
the production role provisioner. Both old credentials were rejected by fresh
connections and both replacements worked. The recreated app reached readiness,
schema 39 was preserved and the runtime role was denied an audit update. The
test took 115.06 seconds. The Linux receipt is
`artifacts/releases/arisha-v39-db-credential-rotation-20261205/receipt.json`.

## 6 December 2026 — V39 follow-up live

The guarded rollout verified `d8f959e` at 00:56 Moscow on schema 39.
The rehearsal used encrypted point `20261205T205846.002698Z.tar.gz.age`
for the candidate restart, fallback and return. The separate exact recovery
check used `20261205T212906.711732Z.tar.gz.age`. The previous V39 image
from `97e61eb` is the tested fallback.

Trusted LAN and public HTTPS passed, all 11 public assets matched, and the
database role checks passed. Inventory resumed at 00:58 Moscow at FULL owner
epoch 29. The scheduler published generation 40608 and continued to 40617
under the same epoch. Two later full refreshes took 3.60 and 3.32 seconds
from start through publication. The runtime scheduled the next pull 60
seconds after success. The Linux verification receipt is
`artifacts/releases/arisha-d8f959e-live-20261205/final-verification.json`.
Recovery starting from the first scheduled backup of the new image remains
an open verification step.

## 6 December 2026 — Inventory write reduction live

The guarded rollout verified `0e513d2` on schema 39 at 03:45 Moscow.
Database role checks, trusted LAN HTTPS, public readiness and all 11 public
assets passed. `d8f959e` remains the tested fallback. The Linux receipt is
`artifacts/releases/arisha-0e513d2-live/final-verification.json`.

Inventory resumed at 03:47 Moscow at FULL owner epoch 33. One unchanged
refresh on the previous image updated 10,694 reference rows and generated
8,944,949 bytes of PostgreSQL write-ahead log (WAL). On the new image,
generations 40697 and 40698 each updated zero reference rows. Their observed
WAL deltas were 572,687 and 44,052 bytes across the database. The two
publications were about 61 seconds apart.

The release passed candidate restart, fallback and return using encrypted
recovery point `20261205T234417.106828Z.tar.gz.age`. A separate exact
recovery passed with `20261206T001448.027959Z.tar.gz.age`, which is the
latest verified backup at handoff. The 03:30 scheduled capture encountered
the release lock. The first scheduled backup of `0e513d2` remains a check of normal backup
operation.

The 14:44 Moscow on-demand backup `20261206T114406.921902Z.tar.gz.age`
captured the running `0e513d2` image. Its standalone recovery bundle
passed isolated restore on Linux in 573.54 seconds. Trusted HTTPS,
schema 39, database role boundaries, three retained artifacts and two
generated inventory workbooks passed. The exercise removed its temporary
resources. Production containers kept their identities and start times
throughout the restore. The Linux receipt is
`artifacts/releases/arisha-0e513d2-recovery-bundle-exercise/verification-receipt.json`.
Arisha currently has no replacement host for a separate recovery exercise.


### Representative load on the live image

The isolated 25-account test of `0e513d2` met all 20 interactive latency
targets on the first run. One inventory export exceeded its 60-second
generation deadline, so the overall run failed. The same workload passed
on fallback image `d8f959e`.

The repeat of `0e513d2` passed all 20 latency targets, verified 25 inventory
and 25 reading workbooks, and reconciled 1,000 issue commands and 250
replayed creates. Exports overlapped the staff workload and the application
stayed within its ten PostgreSQL runtime connections. The live containers
kept their identities and start times through each exercise. The first
timeout remains recorded alongside the repeat result.

The Linux records are
`artifacts/releases/arisha-0e513d2-representative-load-control/exercise.log` and
`artifacts/releases/arisha-0e513d2-representative-repeat-20261206/representative-load.json`.

## 11 December 2026 — V39 workspace update

The retained installation receipt for `b2aca89` records a verified rollout,
11 public assets and ACTIVE FULL inventory at epoch 37, generation 42934.
The application journal records unchanged schema 39, trusted LAN HTTPS and
passing role checks. The recorded rollback release is `0e513d2`.
The Linux evidence is in `artifacts/releases/arisha-b2aca89-live/final-verification.json`
and `artifacts/releases/arisha-b2aca89-live-application/execution.json`.

On 20 December the running image matched the release record and active
inventory permit. Public HTTPS passed for the entrypoints, all 11 assets,
readiness, anonymous session and fresh component status. The seven retained
local backups included the 20 December scheduled capture. The current checksum
matched. The private monitor reported DISK_80_PERCENT. The queue check found
no pending release. Main at `06c4c63` changed CI and release tools only.
[Full verification](https://github.com/anarchistische-ecke/arisha/actions/runs/48879717752)
covered 545 backend tests with zero skips and 29 browser workflows.

## 20 December 2026 — Archived image cache maintenance

Two dry runs selected the same three unused Arisha images. The verified run
at 12:40 UTC unloaded those images and reclaimed two exact private BuildKit
layers. Available space increased by 376,123,392 bytes to 7,933,681,664 bytes.
The application, database and proxy retained their container IDs and start
times. All 11 public files matched the verified manifest before maintenance.
This pass removed no archive or volume. The disk warning persisted until the expansion below.
See the [maintenance procedure](../tools/release/README.md#reclaim-unused-arisha-cache).

## 20 December 2026 — V39 scheduled refresh rollout

Arisha switched to `0a79f86` at 16:34 UTC. The recorded fallback is `b2aca89`.
The approved change lets scheduled pilot and FULL reads wait up to five
seconds for a busy local slot within their existing deadlines. The release
preserved schema 39, database roles and the approved source scope. FULL
publication resumed at epoch 41, generation 55464. LAN and public HTTPS
passed for all 11 release files. The Linux operator receipt is
`artifacts/releases/arisha-0a79f86-operator/receipt.json`.
[Main verification](https://github.com/anarchistische-ecke/arisha/actions/runs/50667310338)
passed for the same revision.

A 24 GiB root volume expansion cleared the disk warning. Expiring 26
reviewed image archives subsequently recovered 8.78 GiB. Both weekly
maintenance jobs completed on 27 December with no candidates for removal.
The Linux archive job uses the tool from the separate retention branch
`b428805`.

## 30 December 2026 — V39 follow-up

### Scheduled refresh results

The first seven days from 20 December at 16:38 UTC covered 10,080 distinct
minutes. The collector deferred 10 samples during scheduled backup windows.
Every other sample showed a single FULL owner, a fresh inventory snapshot
and a successful pilot refresh less than three minutes old.

| Measure | First seven days after rollout |
| --- | ---: |
| Pilot / FULL read-slot warnings, previously 18 / 8 | 0 / 0 |
| FULL successes between first and last collected samples | 9,939 |
| Increase in failed FULL attempts | 0 |
| Longest observed FULL failure streak | 0 |
| Oldest observed FULL / pilot snapshot, seconds | 61.57 / 120.33 |

Repeated warnings can coalesce, so the log counts can understate actual
failures. The independent FULL failure counter stayed at 975. Pilot and FULL logs remained free of
read-slot warnings through 30 December at 08:50 UTC. Two subsequent
read-only checks showed epoch 41, generations 69223 and 69224, and advancing
pilot success times. The private aggregate evidence is in
`artifacts/verification/rollout-followup-0a79f86-20261230/scheduler.json`.

The monitor raised `BACKUP_JOB_STALLED` on 23 December at 04:26 UTC and
cleared it one minute later. Metrics collection succeeded during that
minute. In a local reproduction, the monitor and collector each requested
an exclusive lock just to check for a writer. One could then mistake the
other for a stalled backup. The historical event did not identify the
lock holder. Commit `ac3327f` makes the probes use shared locks and updates
the lock timestamp only after a backup wins exclusive access.
The live scripts stayed unchanged until the [backup and monitoring update](#backup-and-monitoring-update).

### Isolated restore of the live image

All seven retained daily archives from 24–30 December passed checksum
verification. The seven-copy window no longer covered the first
scheduled point after rollout, due 21 December. The app journal shows a restart during that window.
The archive and its verification receipt were unavailable, so this check
cannot establish whether the first point was recoverable.

The 30 December 03:30 Moscow archive `20261230T003013.624457Z.tar.gz.age`
passed an exact-image restore using the standalone Linux bundle for
`0a79f86`. The exercise took 650.58 seconds. The database dump was
8 hours 26 minutes 22 seconds old at the start of the restore. The preflight verified
162 files and two certificate pairs. The exercise confirmed schema 39
with unchanged migration history, database role boundaries, trusted HTTPS,
three retained artifacts, two generated inventory workbooks and reading
exports. Incident receipts were simulated. The isolated app had no vendor
source access.

The installed base Compose file matched `969079f`. It lacks the newer
environment mappings for webhook delivery, reassignment and TGK01
comparison. The running app had those features disabled. Review the
effective Compose configuration before any future activation. Packaging
used a [private checkout of the verified release](../docs/workspace/recovery-bundle-2026-10-07.md#when-the-server-checkout-differs-from-the-release)
and preserved the installed configuration.

The exercise removed its temporary resources. The production container
IDs, image IDs, start times, restart counts and Docker network and volume
sets matched before and after. The monitor returned OK, all 11 public
assets passed again and about 36.8 GiB remained free. The bundle stays on
the original Linux host. Replacement-host recovery and staff browser
trust still require a separate exercise.

The Linux bundle is `backups/recovery-bundles/arisha-0a79f86-20261230/`.
The report is `artifacts/releases/arisha-0a79f86-recovery-20261230/exercise.json`
with SHA-256 `c0f15f3d1eea9242f3903df69806721dc330eafd7f90f228736e9d990acff208`.

### Backup and monitoring update

On 30 December 2026 at 09:27 UTC the Linux host received four scripts
from `2115552` under release, monitoring and backup locks. They cover
backup capture, encryption, the monitor and metrics collection. The
installer verified the previous release, saved the original scripts and
matched all 55 installed Python modules and the role SQL to the tested
source. All 99 focused tests passed on Linux. The application stayed at
`0a79f86` with the same image, schedule, configuration and FULL owner
epoch 41.

A manual run of the daily command published
`20261230T092808.468764Z.tar.gz.age` at 09:29 UTC. The proxy was stopped
for 65.5 seconds and started after the application became healthy.
The 09:29 scheduled monitor and collector both deferred. Both returned
OK at 09:30 with no new alert. Public readiness, the anonymous session,
status and all 11 assets passed. FULL and pilot refreshes advanced.

The job retained seven archives including the morning scheduled point
and rotated out 24 December. The archive checksum matched the first
private receipt. A separate decryption on Linux verified the live image
ID, 162 files, database credential consistency and two certificate pairs. Temporary plaintext was removed. This was a content check. The
[full restore](#isolated-restore-of-the-live-image) used the earlier
scheduled point. The [32-entry history](HARDENING.md#current-backup-policy-linux-only)
starts with this manual capture and cannot recover expired files.

The host keeps `installed.json`, `verified.json`, the verified source and
`prior/` under `artifacts/releases/arisha-2115552-operations/`. For a
rollback, first confirm the image and installed hashes still match the
receipt. Under the same locks, verify and restore the four prior scripts
with their original modes, replacing `backup.py` last. Preserve the
recovery points and telemetry. Release the locks and verify the collector,
the monitor with `--check-backup-hash` and the next scheduled samples.
An older backup writer will drop the history at the next publication.

The frontend queue checks all installed tools against the candidate.
A frontend build based only on the earlier application source will fail
that check. Include the updated tools in the next reviewed application
release before resuming frontend-only releases.
