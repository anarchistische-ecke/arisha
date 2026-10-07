# Recovery content preflight — 6 October 2026

`tools/operations/recovery_preflight.py` now validates backup contents before
restoration can query or start Docker. Both exact-backup and candidate-upgrade
paths use it. Real recovery entrypoints require Linux; local tests use synthetic
backup bytes and fresh ephemeral test certificates/keys only.

The version-one manifest must identify an immutable application image, contain
valid relative member paths and SHA-256 values, and include the database dump,
environment, Compose file and role provisioning SQL. Duplicate JSON keys,
missing/extra files, changed bytes, linked/special members and unsupported
formats are refused. Metadata is limited to 16 MiB; extraction is bounded to
200,000 members and 64 GiB of uncompressed contents. These bounds do not change
the encrypted-backup retention policy of seven copies/seven days/15 GB.

Before extraction, the archive's complete member set and every declared file
hash are reconciled. Absolute/traversal/noncanonical paths, duplicate members,
links, special files, extra roots and file/directory conflicts are refused.
Recovered directories/files have private 0700/0600 modes and no archive-provided
ownership is applied. Original file timestamps are preserved so backup-age/RPO
reporting measures the captured dump rather than its extraction time.

Before any Docker operation, the extracted contents are checked again. The dump
must have the PostgreSQL custom-format header; successful PostgreSQL restoration
remains a separate runtime check. Hostname and database credentials are checked,
including distinct generated runtime/migration passwords. Compose/role bytes are
covered by the backup manifest; this preflight does not claim a full Compose
syntax or clean-host service bootstrap test.

HTTPS recovery additionally requires the backed-up Caddyfile and root/intermediate
CA certificate/key pairs. OpenSSL checks current root validity, matching
public keys and the retained CA chain. An expired intermediate is verified at
its original issuance time and marked `intermediateRenewalRequired=true`; the
root must still be valid and both retained key pairs must match. A future-dated
intermediate or expired root is refused. This preserves recovery of retained
backups whose shorter-lived intermediate needs renewal. Caddy's
[internal CA documentation](https://caddyserver.com/docs/caddyfile/directives/tls)
describes its separate root/intermediate lifetimes and
[PKI configuration](https://caddyserver.com/docs/caddyfile/options) describes
intermediate maintenance. Actual renewal in the isolated Linux restore remains
required; the preflight does not modify certificate material. Diagnostics are captured privately;
errors/report fields contain no credential or private-key contents. Successful
reports retain checked file/byte counts, image identity, database-credential check,
certificate-pair count and intermediate-renewal requirement. Native/source writes are not enabled by the check.

The encrypted wrapper extracts under its own temporary private directory and
removes plaintext on preflight failure as well as after the exercise. It records
the preflight in the recovery report. Standalone restore expects a pristine
extracted backup: generated exercise reports or other additions are refused as
unlisted files. Use a fresh extraction for another standalone exercise; the
encrypted wrapper already creates one on every run.

Twenty-three local tests cover complete manifests, bounds, unsafe members, missing or
changed files, invalid database/environment data, retained dump age, actual
synthetic CA/key/chain verification, wrong keys/untrusted chains, expired-root/future-intermediate refusal and expired-intermediate renewal classification,
private OpenSSL diagnostics, Linux-only entrypoints, refusal before Docker and
plaintext cleanup on failed encrypted preflight. Encrypted-wrapper command stubs
exercise reporting/cleanup and are not actual database recovery evidence.
Source `0e1effa17aa4f5fc95adfe9e4e3a233a56539ce8` passed full gate
`20261006T205503Z-bigwork-verify-ec701761167e`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 162 operations and six verification
checks, plus contract/lint/build/security/runtime-role checks, source MATCH.
The actual source CLI prepared all 493 committed members and three frontend
hashes into `artifacts/deployment/recovery-preflight-source-proof-20261006`;
the release builder independently reconciled that package against its Git bundle
and full gate. Actual Linux recovery integration remains required.
The server is unavailable by the owner's report; no production connection,
backup, certificate/key transfer, runtime image build or deployment occurred.

Reproducible bootstrap-bundle assembly and measured isolated bootstrap remain
open in the execution ledger. Previous Linux recovery timings describe the prior
verified tools; they are not evidence for this offline increment.


The [7 October offline renewal proof](offline-ca-renewal-2026-10-07.md) now
validates actual synthetic extraction/preflight followed by the pinned public
Caddy process. An expired intermediate renews under the unchanged valid root;
original-root trusted HTTPS survives restart, and wrong-hostname/valid unrelated
root probes refuse. Independent public-chain/log/source/resource verification
passes with complete owned-resource/private-key cleanup. This establishes the
local public-proxy renewal behavior only; actual retained-material Linux recovery,
application restore and replacement-host installation remain required.
