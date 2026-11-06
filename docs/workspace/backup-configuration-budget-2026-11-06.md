# Backup staging admission — 6 November 2026

The live V20 release and archived recovery pass. Its retained native policy and
original baseline now contribute 72 copied configuration files / 82,666,384 bytes.
The old `ensure_space` only allowed a fixed 16 MiB beyond database, application
artifacts and proxy data, so it could admit a low-space backup that could not
stage that configuration safely.

Backup capture and admission now share the same configuration roots and bounded
file validation: production environment, Compose file, the complete deploy tree
and optional discovery credential file. Admission includes their actual logical
size and the optional host status-history snapshot, including committed WAL data.
The existing 16 MiB safety overhead, four-copy multiplier and 1 GiB free reserve
remain. Invalid links/special files or oversized inputs fail before capture.
The encrypted source-size budget also includes these copied bytes.

Eleven focused tests pass. A sparse 80 MiB synthetic configuration reproduces the
old unsafe admission and verifies rejection below the new reserve and acceptance
at its exact boundary. The copied file set and byte count agree; actual SQLite
backup preserves uncheckpointed history within the estimated upper size. A
configuration failure during capture still restarts app and proxy and publishes
no recovery archive. Tests use only temporary synthetic files and mocked Docker
probes; live data and credentials remain on Linux.

Source `a76f323a917c86859801aeb3e229b91bd7f439a6` passes the complete gate
`20261106T121856Z-bigwork-verify-13c1be44b24d`: 437 backend tests without skips,
153 discovery, 369 operator, 157 frontend and 17 Chromium workflows, runtime-role
checks and a matching 660-file source manifest / six static assets.

The two operator files are installed on Linux from that verified source. A fresh
interpreter verifies the installed hashes and admits the actual configuration:
82,666,384 configuration bytes and 380,928 status-history bytes, with a
133,237,327-byte total estimate and 1,606,691,132-byte required free reserve.
The application image, frontend assets and source/write capabilities are unchanged.
The first installation canary encountered a stale Python import; it restored both
old files before backup. The retry used a fresh interpreter and passed.

A new encrypted point, `20261106T124043.357687Z.tar.gz.age`, finishes
`VERIFIED_LOCAL` at 12:41:35 UTC: 74,881,459 bytes, SHA-256
`db3cf75cb80dbd993bba3218654e573238857854dde318fea4cb66390270a84e`.
Encryption was verified by streaming decryption against the plaintext archive
hash; staging was removed and the app/proxy restarted successfully. This is a
fresh backup check, not an additional restore drill. The already exercised V20
standalone bundle retains operator source `c70950e…`; it has not been repackaged
with this guard yet.

External checks at 12:48 UTC pass trusted HTTPS, all six static assets, anonymous
session behavior, readiness and every public component state. Sanitized evidence
is retained in `artifacts/deployment/backup-config-budget-20261106/`; data, keys
and encrypted archives remain on Linux. The host still reports `DISK_80_PERCENT`;
this guard does not retire historical archives or claim to solve disk capacity.

A read-only application-database recheck at 12:55 UTC reconciles all topology
counts, 182 reviewed bindings / reference profiles / import rows, one import,
8,008 source cells and all 182 original approval instants. FULL ownership is
ACTIVE epoch 9 with valid source/audit evidence, generation 2,156 and 45-second
source age without an error. This check queried no vendor database and changed
no business rows. The deployed environment still enables inventory scheduling
and pilot reading refresh, with bootstrap and outbox dispatch disabled.

## Bounded cache reserve

A read-only image plan verifies seven retained encrypted points and saved release
archives. Fourteen unused, singly tagged project images are unloaded with
non-forced removal and parent-image pruning disabled; current containers,
native current/fallback permits and all retained standalone bundle images are
protected. One removed image is actually reloaded from its hash-verified archive,
its exact configuration/filesystem identity checked, then unloaded again. Two
additional candidates are retained because old recovery bundles reference them.
All saved image/proof archives and volume identities are preserved.

Unloading these images initially recovers only 217,088 observed bytes because
BuildKit retains their content. A separate exact-ID cleanup then verifies and
removes 22 immutable, unshared, reclaimable project JAR-copy/chown cache entries,
leaves first. Every nonselected cache ID and all 54 loaded image IDs remain;
the installed CLI's ID filter is verified before pruning. No global prune,
forced image removal or volume deletion runs. The first image-maintenance attempt
stopped before any removal: unrelated autonomous restarts and Docker's variable
mount order invalidated an overly broad lifecycle comparison. The successful
retry canonicalizes mount order, preserves every container/image/mount identity
and checks this project's lifecycle without controlling unrelated services.

The cache cleanup increases observed free space by 2,047,631,360 bytes, leaving
about 7.11 GB available. The monitor's utilization remains 85.46%, so disk capacity
is still open. At 13:04 UTC the complete local monitor, including the encrypted
backup hash check, has no deferred checks and only `DISK_80_PERCENT`. Final
external HTTPS, six assets, anonymous session, readiness, overall status and all
public component states pass. The immutable detailed journals, runtime/mount snapshots
and archive inputs remain on Linux; the committed evidence contains counts,
IDs and hashes only. These checks do not add a new recovery-bundle exercise or
close full-host/human acceptance.
