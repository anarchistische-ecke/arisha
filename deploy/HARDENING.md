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

`backup.py` serializes concurrent backup runs using a file lock, stops the app,
dumps PostgreSQL and copies exports, then restarts the existing container even
when capture fails. It waits for healthy status before publishing an archive.
Each archive contains SHA-256 checksums and the immutable app image ID. The
operation entails brief application downtime. No retention deletion is automatic.

`restore_drill.py` verifies checksums, restores into a disposable PostgreSQL
container with no network and no published ports, checks every active artifact
against database size/hash metadata, and exercises allowed and denied runtime
operations. It removes only its own container/volume and records a private JSON
report. It does not boot the application or prove full machine/disaster recovery.

Backup directories contain private data and are mode 0700. Archives must be
encrypted and copied to an agreed off-server destination before this recovery
criterion is complete. Back up secrets, public SQL truststore, Caddy state/CA,
and the release image through a separate protected recovery process. Database
archives intentionally contain no deployment secrets. Off-server scheduling,
retention and alert routing still need destination configuration.

## Release record

Keep a clean Git commit, its `git archive`, image ID, and `docker image save`
archive together with release verification evidence. Restore the saved image by
identity for an exact executable rollback. PostgreSQL, Caddy and all Docker build bases are pinned
by digest. Remote Maven dependencies are versioned but not vendored or checksum
locked; a source rebuild is not claimed to be byte-for-byte reproducible.
