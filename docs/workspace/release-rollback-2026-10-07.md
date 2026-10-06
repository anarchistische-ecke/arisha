# Isolated application fallback verification — 7 October 2026

The release preflight verifies retained inputs and current configuration. The
new `--rollback-release` restore option supplies its next engineering prerequisite:
exercise a saved fallback against the candidate-upgraded database and return to
the candidate. It performs no production deployment.

Both images undergo independent retained Git/full-gate/source/archive/JAR checks.
The fallback must match the encrypted backup's application image; both images
must be distinct and have the same Linux architecture. Each switch rechecks the
saved bytes and loaded image identities. Resources must have generated restore
names, an internal network, the exact PostgreSQL identity and the owned artifact
volume. Application startup uses immutable image IDs, UID 10001, the production
profile and the isolated runtime database role. Vendor SQL, native refresh,
pilot auto-refresh, bootstrap and outbox delivery stay disabled.

After the initial candidate recovery workflow, three phases exercise candidate
restart, fallback and candidate return. Each phase starts with workers, sampling
and technical delivery paused. A read-only database transaction fingerprints
every durable public table inside PostgreSQL; hashes retain duplicate row counts.
A pinned reader on network `none` fingerprints the read-only artifact volume.
Links and special files are refused. All unexpired reading and inventory artifacts
must match their database size/checksum. Trusted HTTPS authentication, protected
inventory and administrator metrics must work without changing those fingerprints.

The same image then runs the active durable inventory workflow: queue persistence,
cancellation, immutable retry, two fully reconciled workbooks, a second real
database/artifact recovery, restored pending generation, operational history and
simulated receipt deduplication. Existing business rows, frozen inputs, History,
outbox messages and artifact bytes must survive that work. New work may append
rows; documented mutable job/incident/signal columns are projected out only for
this active retention check. Quiescent checks include those columns. Only session,
reauthentication, login audit and login throttle tables are excluded. Login
bookkeeping normalization is restricted to the two newly generated probe accounts.
The secret-free worker property fixture is the only artifact excluded.

Repeated probes identify their own alert transitions, account for an existing
non-stale queue, pin the selected device across phases and use a fresh live-name
change. Original name/normalization values are restored after the two workbooks
prove that frozen inputs remain unchanged. Recovery pairs have fresh private
directories rather than overwriting earlier dumps.

This is a conservative compatibility gate: retention pruning or any other removal
of a baseline durable row/file refuses success. An existing stale queue incident
also refuses the probe rather than attributing its recovery to the fixture. The
operator must use a recovery point that permits the complete bounded exercise;
these refusals do not authorize bypassing retention or changing production data.
The fallback must support the current durable export and monitoring APIs. Merely
booting an older image is insufficient.

Run on Linux only, with a verified encrypted backup and both saved images already
retained/loaded. Replace the placeholders with their actual retained paths/tag:

```sh
python3 tools/operations/run_encrypted_restore.py \
  --age /path/to/verified-age \
  --identity-file /external/private/identity \
  --app-image 'vzljot-operations:<candidate-tag>' \
  --candidate-release 'artifacts/releases/<candidate>' \
  --rollback-release 'artifacts/releases/<backup-image-release>' \
  --output 'artifacts/releases/<fresh-exercise>' \
  --https-workflow --metrics --durable-inventory
```

The fresh output directory is required for a rollback exercise. The wrapper owns
the child process group with a one-hour bound, preserves sanitized failure/phase
evidence before erasing decrypted material and binds the report to the encrypted
archive name/checksum. The archive is rechecked after the exercise. Restore success
is written only after app/database/volume/network cleanup succeeds. A child or
cleanup failure always leaves an outer `FAIL`, even if an earlier phase passed.
Representative inventory load remains a separate drill with its original targets.

Local validation uses synthetic transport/resource fixtures and a cached public
PostgreSQL dependency only. Actual candidate/fallback application execution,
fresh encrypted production recovery evidence, release execution and Linux
integration remain open while the server is unavailable. This work does not
implement the excluded business notifications or other later-phase modules.

Committed source `b1d6b040cf3fc5b437b1ae4da7d9d417c26d8857` passes full gate
`20261006T223640Z-bigwork-verify-ebbae69375a0`: 340 backend tests with zero skips,
119 frontend, 14 Chromium, 146 discovery, 254 operations, three security-tool and
six verification-tool checks, plus contract/lint/build/role checks. All 509 source
members were independently compared to the frozen gate bytes with exact member
coverage and source MATCH. Twenty-three added operations cases cover repeated
durable probes, pinned device selection, duplicate-aware retention, input/file
loss, release tampering, resource boundaries, owned-reader failures/timeouts,
fresh evidence, child cleanup acknowledgement and encrypted archive changes.

The real synthetic helper check uses cached public PostgreSQL on the local Linux
Docker engine. Nine tables/ten synthetic rows prove transaction fingerprints,
scoped probe-login normalization, owner identity/frozen-input change detection,
mutable job-state projection, duplicate loss and oversized-input refusal before
metadata aggregation. The same shell script verifies a read-only network-`none`
volume, space/newline filenames, referenced checksum mismatch and symlink refusal
with actual container exit status inspection. Helper bytes and absence of all
owned containers/networks/volumes were independently rechecked. No application
image or production material was involved. Evidence is retained under
`artifacts/deployment/rollback-helper-proof-20261007/` on this checkout.

The actual source CLI packages the exact committed gate source in
`artifacts/deployment/release-rollback-source-proof-20261007/`. Independent
Git/archive/gate validation confirms 509 source members, three frontend hashes
and all eighteen current recovery tool members. Source archive SHA-256 is
`f5e55bfd7ca1c1dd4e2fd41cb17904a7e87ec067f2ff97c79c7181012e8d26ed`.
This is code/evidence preparation only; application build, saved-image round trip,
fresh real encrypted restore and deployment execution have not been performed.
