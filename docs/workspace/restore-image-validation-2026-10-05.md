# Backup image and candidate upgrade validation — 5 October 2026

The first native-baseline encrypted recovery attempt was correctly refused:
its image differs from the image recorded by the current production backup.
That refusal proves the identity guard, not candidate recovery compatibility.
The original encrypted archive/manifest remains unchanged. Production continues
on its existing image with native registration disabled.

## Separate recovery scopes

Without `--candidate-release`, `restore_drill.py` and `run_encrypted_restore.py`
retain exact backup-image validation. A different Docker storage backend may have
a different loaded manifest identity, but the supplied saved config digest must
match the original backup identity, and config, layers, architecture and OS must
match the loaded image. A different candidate release cannot satisfy this check.

`--candidate-release artifacts/releases/RELEASE` explicitly selects an isolated
upgrade-compatibility exercise. The release must be inside the repository's
artifacts directory without symlink ancestors. It must have a supported verified
status, immutable Docker image ID, matching saved-image SHA-256, source commit and
matching source archive, Git bundle, verification archive and static-file manifest.
The selected image/tag must match that release; an independently supplied image
archive must be the release's archive. Saved config/layers/architecture/OS must
match the loaded image. This checks retained trusted operator artifacts; it does
not authenticate a reviewer or create business approval.

Docker inspection may add empty container defaults absent from the saved image
configuration. An exact config digest equal to the loaded image ID proves the
configuration bytes directly; layer/architecture/OS checks still apply. When
comparing a different storage-backend identity, only known empty inspection
defaults are normalized. Nonempty values, unknown fields and incorrect value
types remain differences. The Linux baseline exhibited this representation
difference with matching config and image digest `bccda47`; the check now accepts
that cryptographic identity without weakening candidate/source/archive binding.

Validation runs before disposable database creation and again immediately before
starting the application. A changed image/tag/evidence refuses boot. The report's
`image_validation` records `EXACT_BACKUP_IMAGE` or `CANDIDATE_UPGRADE`, original
backup image identity, loaded image identity and any saved config/archive hashes;
upgrade reports also bind source commit and release metadata hash. No backup
manifest is relabelled and upgrade validation never counts as exact-image recovery.

## Linux execution

Run the existing encrypted recovery command and append the release path when
testing a candidate, for example:

```sh
python3 tools/operations/run_encrypted_restore.py \
  --age /home/appserver/.local/share/vzljot-backup-tools/package/usr/bin/age \
  --identity-file /home/appserver/.local/share/vzljot-backup-tools/identity.agekey \
  --app-image vzljot-operations:RELEASE \
  --candidate-release artifacts/releases/RELEASE \
  --https-workflow --metrics --inventory-metrics
```

Use the actual retained tag/path and required workflow checks for the release.
Real image archives, private backups, certificates, keys, decrypted files and
records stay on Linux. Report only technical aggregate/hash evidence. Existing
exact-image recovery uses its backup image and omits `--candidate-release`.
The restored app has external source connections and automatic refresh disabled.
A PILOT backup exercise still cannot prove native FULL image rollback; that
requires the separate actual candidate/fallback four-state FULL drill.

Explicit candidate upgrades now run the pinned image's `MIGRATION_ONLY=true`
entry point as `vzljot_migrator` against the generated internal restore network
before starting the runtime-role application. The actual migration container exit
code, successful schema version and absence of failed migrations are checked;
role grants are reapplied. Exact backup-image exercises do not perform upgrades.
The report retains before/after versions and the immutable migration image ID.

For a V16 candidate, append `--durable-inventory --https-workflow --metrics`.
This enables one-second sampling and simulated operational delivery only inside
the disposable app. It verifies anonymous/viewer denial, queued export retention
across restart, same-snapshot retry after a registry change, workbook values and
provenance, and a stale-queue incident's opened/recovered receipts across restart.
The original admitted timestamp stays immutable; a separately inserted, aged
exercise job triggers the queue incident.

The exercise also stops the app, dumps the disposable database and copies its
artifact volume, erases that guarded private volume, restores both members, and
reapplies role grants. Hashes of all six export/operational tables must match before
restart. It downloads the previously completed workbook again and generates a
previously pending job from its restored snapshot. Container names, actual pinned
app identity, private volume and internal network membership are checked before
destructive steps. All dumps, snapshots and workbook bytes remain in the private
Linux exercise directory and are removed with it. This is a same-host recovery
check; it does not prove a clean replacement host or native FULL rollback.

Full gate `20261005T214917Z-bigwork-verify-6718d88f9162` passed 331 backend tests
without skips, 119 frontend, 14 Chromium, 146 discovery and 86 operations tests;
the source matched throughout the gate. New synthetic cases cover pinned
migrations, actual failed container exits, generated-resource isolation, workbook
value/provenance/formula checks and SIGINT/SIGHUP cleanup. That gate preceded actual Linux V16
execution; the completed candidate recovery evidence is recorded below.

When installing these tools, include `isolated_upgrade.py`,
`durable_inventory_restore.py`, `owned_process.py`, both restore entry points and
their existing imported modules. Retain the unchanged role SQL and the activation
audit/source SQL resources used by the monitoring helpers; a Python-only package
is insufficient. The original image archive and source evidence remain bound to
the candidate release, while the recovery-tool source is recorded separately.

## Interruption and evidence

The encrypted wrapper owns each decryption/drill process group. On timeout or
termination it sends SIGTERM, waits for cleanup and reaps the child before its
temporary plaintext directory is removed. The restore drill handles SIGTERM by
unwinding its container/volume/network cleanup; Docker cleanup commands have
bounded waits. A nonzero child exit is an error, not a successful observation.
An unresponsive child is forcibly stopped after the grace period and is not
reported as recovered; inspect and remove only that exercise's resources before
starting another run.

The initial background user-systemd launch lost its unit without a retained
result and left a disposable database/plaintext directory. Actual process and
resource checks established that it was stopped. Its exact generated container,
internal network and owner-only plaintext directory were removed; production
resources were not touched. Subsequent long commands use a live retained SSH
session handle, not an assumed background job. A missing unit or zero default
status is not completion evidence.

Sixteen new operations cases use synthetic JSON archive metadata and owned
process fixtures: exact/upgrade separation, config/manifest identity, changed
archive/source evidence, wrong tag/path/status/source identity, symlink refusal,
unsafe/multiple archive entries, timeout, parent termination and nonzero exit.
Full gate `20261005T211236Z-bigwork-verify-46dd2023ca4e` passed 331 backend tests
with zero skips, 119 frontend, 14 Chromium, 146 discovery and 73 operations tests;
the tested source matched the worktree.

The actual Linux baseline upgrade from deployed backup image `017ae67` to saved
native-baseline image `bccda47` passed as `CANDIDATE_UPGRADE`. The retained report
is `artifacts/releases/native-runtime-baseline-20261005/pilot-upgrade.json` on
Linux. The encrypted exercise took 228.54 seconds (inner restore 224.71 seconds),
using recovery point `20261005T124800.705922Z.tar.gz.age`, 30,374.81 seconds old at
start, and verified three retained artifacts. Trusted HTTPS, permissions, account
and password controls, History/jobs/SSE, search, metrics, inventory restart/audit
diagnostics and immediate/reading/selected workbook checks passed. The original
backup image identity and member hashes were not changed.

The actual generated container/network/volume set and all decrypted exercise
directories were verified absent afterwards. Production stayed healthy on
`017ae67`; the host monitor returned OK. This proves a same-host PILOT baseline
upgrade. Native FULL rollback and reproducible isolated bootstrap remain open;
V16 candidate migration/export/monitoring recovery is recorded below.

## Verified V16 Linux exercise — 6 October 2026

Recovery tools `7243390` added pinned migration and durable recovery checks.
The first Linux attempt correctly failed readiness: `docker cp` replaced the
settings file with root-owned mode 0600 under the encrypted wrapper's 0077 umask.
An isolated Linux check confirmed UID 10001 could not read mode 0600 and could
read mode 0644. Source `57d89c9` makes this secret-free exercise file readable;
full gate `20261005T220013Z-bigwork-verify-d8404de705a4` again passed 331 backend
(zero skips), 119 frontend, 14 Chromium, 146 discovery and 86 operations checks
with MATCH. The original failed log/result remain on Linux as
`v16-upgrade-attempt1.*`; its resources and plaintext were removed.

The rerun passed against pinned V16 image `f3dba0b` from application source
`c42aa9e`, with recovery-tool source recorded separately as `57d89c9`. It used
the unchanged `20261005T124800.705922Z.tar.gz.age` recovery point, 33,401.26 seconds
old at start, and took 414.13 seconds including decryption/cleanup. Actual
migration-role execution advanced V14 to V16; the runtime role retained its
History/DDL denials. All existing trusted-HTTPS workflow checks and three original
artifacts passed. Two generated inventory workbooks verified frozen values/hash/
capture-time provenance; queued restart, same-snapshot retry despite a live
registry change, restored pending generation, six-table database state retention,
artifact recovery, operational history and two deduplicated simulated receipts
passed. Source capture remained disabled.

Linux retains `artifacts/releases/operational-readiness-candidate-20261006/`
`v16-upgrade.json` and `v16-upgrade-cleanup.json`. Report SHA-256 is
`c98284ae5ba971673e23518c3c6c07052dc0452a7e26343a0c0e413332521744`.
Seventy-seven operations/discovery/SQL files and their retained gate/Git evidence
matched the `v16-recovery-tools-20261006-r2` tooling manifest. Generated resource
prefix `vzljot-restore-cfade43442ee` and all decrypted exercise directories were
verified absent. Production remains healthy on `017ae67`, V14, 168 readings,
one active device and zero FULL/runtime/control/snapshot rows; monitor is OK.

This completes the same-host PILOT V16 upgrade/restart/database-artifact exercise.
Production V16 deployment and its new encrypted recovery point, native FULL
four-state rollback and reproducible isolated/replacement-host bootstrap remain
separate requirements.

## Verified production V16 release and exact recovery

The candidate is now DEPLOYED_VERIFIED at 22:41:51 UTC on 5 October
(01:41:51 Moscow, 6 October). Preflight revalidated the candidate's saved/source
evidence and the actual prior image/archive. A fresh predeployment encrypted
backup `20261005T222231.612610Z.tar.gz.age` passed exact recovery on `017ae67` in
212.38 seconds, with three artifacts and the existing trusted-HTTPS workflows.

Cutover held backup/monitor/collector locks, retained previous configuration/source
files, preserved certificate-directory mode 0711 and all 77 newer recovery-tool/
SQL member hashes. It applied the actual pinned candidate's V15/V16 migrations
with the migration role, reapplied runtime grants and started `f3dba0b` as UID
10001. Bootstrap-admin creation was disabled; native registration, outbox
consumers and external alert delivery remain disabled. Existing pilot/source
configuration was retained. Three served static files matched both the tested
manifest and running jar; trusted HTTPS/readiness/session and privileged anonymous
denials passed. Actual production telemetry stored OK samples and the retained
narrow pilot refreshed successfully after cutover. Runtime History update/delete,
Flyway reads and public-schema creation remain denied.

The new production backup `20261005T223435.799518Z.tar.gz.age` passed
EXACT_BACKUP_IMAGE recovery on `f3dba0b` in 393.74 seconds, starting 35.21 seconds
after capture. This ran no upgrade migrations. All existing HTTPS checks, three
original artifacts, frozen export restart/retry, two reconciled workbooks, the
second database/artifact restore, pending generation and operational history/two
deduplicated simulated receipts passed. Report SHA-256 is
`9af7de93c2f0be3bd4003a89e426266c63144802607bacc9deffb1923b5fb374`.
Final app health and monitor are OK; all restore resources/plaintext are absent.
Seven encrypted recovery points remain Linux-local; off-server recovery is not
claimed.

The candidate directory retains `production-preflight.json`, pre/post backup and
restore reports, `cutover-result.json`, `live-verification.json`, static/source
hashes and `deployment-verification.json`. The original built metadata is retained
read-only as `release-built.json`, preserving historical upgrade metadata hash
`7276f3041ec3216a53e5959841b40001968467a906c944b4849659bf224d0338` while
`release.json` now records DEPLOYED_VERIFIED. Final counts are V16, 168 current
readings, one active device, zero active UUTE bindings/FULL owners and unchanged
PILOT epoch-zero ownership/pointer. Native FULL rollback, representative failure/
load, host aggregate integration and bootstrap/release automation remain open.


## Actual native FULL pair — 6 October 2026

The [native FULL rollback record](native-full-rollback-2026-10-06.md) now proves
all four actual image phases for V16 `f3dba0b` and native baseline `bccda47` in
176.70 seconds. A fresh pinned V16 migration/runtime-role bootstrap and actual
native authenticated handoff/pause preceded synthetic retained-state seeding.
Both images preserved the same canonical FULL PAUSED audit/topology/attachment/
History/outbox/counter/reading-pointer state while serving reconciled inventory,
source History and selected XLSX over trusted HTTPS. This is distinct from the
real encrypted backup recovery and does not claim vendor-source publication.

The Linux-only compatibility report SHA-256 is
`bd45be66897ca606e2752c3050b309107bcc86b91fbd3185fbddac78f7ecf029`.
All owned resources/temporary fixture files were removed; independent report
`fe4c4225331b7cd23a3e05099f7ee8f28dafe2429d49ab7d99c6b11d6ecb6d27` rechecks actual
saved images, state bytes, cleanup, healthy unchanged narrow production and an
OK backup-hash monitor. Full gate `20261005T233032Z-bigwork-verify-79d3c675cd53`
passes 331 backend tests (zero skips), 119 frontend, 14 Chromium, 146 discovery
and 92 operations checks with source MATCH. Reproducible bootstrap bundle and
replacement-host recovery remain separate deliverables.
