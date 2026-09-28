# Deployment hardening

Production uses `vzljot_runtime` (DML only) and `vzljot_migrator` (public-schema
owner). The existing `vzljot_app` cluster administrator stays in the PostgreSQL
service for administration and backups; its password is absent from the app and
migration containers. Runtime cannot create/drop/truncate tables, create roles,
assume the migration role, or change Flyway history. Migration credentials are
available only to the explicitly invoked maintenance container, which exits
without starting Spring, workers, a web server, or vendor connectors.

## Existing installation upgrade

Run the full verification gate first. Build the selected image before cutover.
Keep the previous image and deployment files; take a fresh paired backup:

```sh
python3 tools/operations/backup.py
python3 tools/operations/restore_drill.py backups/TIMESTAMP
python3 tools/operations/provision_roles.py
```

Set `APP_VERSION` to the tested image tag in the private `.env.production`.
On this host use both Compose files for all commands below:

```sh
docker compose --env-file .env.production -f compose.prod.yml -f deploy/compose.homeserver.yml stop app
docker compose --env-file .env.production -f compose.prod.yml -f deploy/compose.homeserver.yml run --rm migrate
python3 tools/operations/provision_roles.py
docker compose --env-file .env.production -f compose.prod.yml -f deploy/compose.homeserver.yml up -d --no-deps --wait --wait-timeout 180 app
```

Reapplying grants after migration ensures newly created Flyway history is not
writable by runtime. For a fresh install start PostgreSQL first, provision roles,
run migrations, reapply grants, and then start the app and proxy. Production
startup never runs Flyway automatically. Do not enable the dev profile.
If migration fails, keep the app stopped until schema compatibility with the
previous release has been checked; changing an image does not reverse migrations.

## Backups and restore drills

`backup.py` serializes concurrent backup runs using a file lock, stops the proxy and app,
dumps PostgreSQL and copies exports/Caddy/configuration, then attempts to restart
both existing services even when capture fails. It waits for healthy status before publishing an archive.
Each archive contains SHA-256 checksums and the immutable app image ID. The
operation entails brief application downtime. No retention deletion is automatic.

`restore_drill.py` verifies checksums, restores into a disposable PostgreSQL
container with no network and no published ports, checks every active artifact
against database size/hash metadata, and exercises allowed and denied runtime
operations. It removes only its own container/volume and records a private JSON
report. The optional `--app-image` check also boots the saved application release on an
internal network. Neither mode proves full machine/disaster recovery.

Backup directories contain private data and are mode 0700. Archives include deployment secrets and Caddy CA state and must remain private.
The configured wrapper encrypts them before hourly transfer to the Mac, described
below. Source and saved release images are retained separately. Long-term
retention, independent key escrow and always-on alert routing remain follow-up
operations work.

## Release record

Keep a clean Git commit, its `git archive`, image ID, and `docker image save`
archive together with release verification evidence. Restore the saved image by
identity for an exact executable rollback. PostgreSQL, Caddy and all Docker build bases are pinned
by digest. Remote Maven dependencies are versioned but not vendored or checksum
locked; a source rebuild is not claimed to be byte-for-byte reproducible.

## Automated encrypted off-server recovery — 28 September 2026

The initial off-server destination is the development Mac:
`~/Library/Application Support/VzljotBackups/`. Its directory is mode 0700;
`identity.agekey` is mode 0600. Linux has only the public age recipient. Keep the
private recovery key in an independent protected recovery location: loss of this
Mac without a key backup would make the encrypted archives unusable.

The server's user crontab runs `encrypted_backup.py` daily at **03:30 server local
time (Moscow)**. It stops the proxy and app for a consistent capture of PostgreSQL,
artifacts and Caddy state, includes the protected environment/configuration and
SQL truststore, and restarts the services in a finally block. The resulting tar
archive is encrypted with age and published with a SHA-256 transfer checksum.
All plaintext staging stays under the private server `backups/` directory.
No existing cron entries are removed. The age executable was extracted from the
Debian package into `~/.local/share/vzljot-backup-tools/`; no system privileges or
package changes were needed.

The Mac's `local.vzljot.backup-pull` LaunchAgent runs on user login and every hour.
It copies only encrypted archives/checksums over SSH, verifies each archive and
writes `encrypted/status.json`. It fails if the latest recovery point is more
than 36 hours old and requests a macOS notification on a new failure. macOS
notification settings govern delivery. The Mac must be awake, logged in and able
to reach `homeserver-ts`; it catches up with retained archives when available.
This is an initial off-server destination, not an always-on backup appliance.

Logs: server `backups/scheduled-backup.log`; Mac `transfer.log` and
`transfer-error.log`. Archives currently retain all recovery points: no automated
deletion policy has been applied. Establish long-term capacity/retention and
independent key escrow before relying on this as the sole disaster-recovery copy.

A scheduled Mac transfer passed. The transferred encrypted archive was decrypted
with the Mac-only identity and restored in disposable local Docker resources.
All 27 tables, 168 pilot readings, three artifacts and permission checks passed.
The saved Linux release image started against that restored database and passed
readiness/session checks with source connectors disabled. Caddy/configuration
file hashes were also verified; externally trusted HTTPS/client trust recovery
and authenticated user workflows were not exercised by that isolated boot.
Temporary decrypted files and disposable containers/network/volume were removed.

To repeat, decrypt an archive into a private temporary directory with `age -d`,
verify archive paths before extraction, and run:

```sh
python3 tools/operations/restore_drill.py /private/extracted/backup \
  --app-image vzljot-operations:hardening-20260928 \
  --image-archive artifacts/releases/94a42e7/image.tar.gz
```

The source Git bundle, source tar archive and exact saved image are also held on
the Mac and Linux under `artifacts/releases/94a42e7/`. Compare archive checksums
before `docker image load`. Docker's classic and containerd stores can expose
different image IDs; the drill verifies the original config digest and compares
loaded configuration, architecture and layer content against the saved archive.
