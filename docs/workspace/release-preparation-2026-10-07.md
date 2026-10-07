# Verified release preparation — 7 October 2026

`tools/operations/release_prepare.py` connects the retained release preflight to
owned encrypted backup and isolated recovery commands. Its successful status is
`PREPARED_NOT_DEPLOYED`. Production migration, the image switch, trusted HTTPS
and static asset checks, and verified fallback on failed health remain separate
execution requirements.

The command runs on Linux against the local Docker engine. It serializes release
preparation with `artifacts/releases/.release.lock`, requires a fresh private
output directory, verifies the recovery identity's permissions and the age
executable's Linux architecture, and binds every installed operations Python
tool to the candidate's independently verified Git/full-gate source. Changed or
additional execution tools refuse preparation.

Preparation performs the existing healthy runtime/configuration/retained image
and native owner/decision preflight. It then creates a new encrypted backup and
executes candidate migration, restart, fallback and candidate return against its
isolated recovery. After that longer compatibility exercise, it creates another
new encrypted backup and verifies exact recovery of the currently running saved
image. Each child receives an explicit archive name, so a changed `latest.json`
pointer cannot select a different recovery point. Each report is bound to its
encrypted checksum, application/source/archive identities, trusted HTTPS,
administrator metrics, durable export/technical monitoring checks and successful
disposable resource cleanup.

The existing backup capture briefly stops and restarts app/proxy to obtain a
consistent pair. This preparation command does not run a production migration,
change its application image/configuration, change source flags or alter native
ownership. It is intended to execute on the live Linux host when available; the
current offline work exercises only synthetic transport and public PostgreSQL.

Versioned migration contracts contain the ordered versions, descriptions, types,
scripts, signed checksums and successful status. Host execution time, installation
timestamp and installer identity are excluded, allowing an isolated migration to
be compared with its production counterpart. Empty, failed, repeated, unexpected
or oversized histories are refused. Production before/after preparation and both
backup histories must match; the candidate's upgraded contract is separately
retained for the eventual migration check.

The final preflight must equal the initial runtime, graph, configuration, native
controls/decisions and retained releases. Tool, key/executable, proof and encrypted
archive bytes are checked again. Exact recovery must satisfy the readiness plan's
24-hour RPO and four-hour RTO limits; compatibility evidence also has a 24-hour
age bound. The new exact point is captured after compatibility work to preserve
fresh recovery evidence. The prepared record has an explicit expiry.

`validate_prepared()` is the reusable gate before a future production switch. It
rechecks expiry, all file/proof/point/crypto hashes, candidate tool provenance,
independent saved release inspection, schema contracts, current runtime/graph and
native decisions. A retained `PREPARED_NOT_DEPLOYED` string alone cannot authorize
execution. Missing rollback phases, state fingerprints, current durable workflows,
fallback backup binding, cleanup acknowledgement or correct image/scope are
refused. Source flags and native ownership remain under their existing guards.

Run with actual retained Linux paths, not these placeholders:

```sh
python3 tools/operations/release_prepare.py \
  --candidate 'artifacts/releases/<tested-candidate>' \
  --fallback 'artifacts/releases/<currently-running-release>' \
  --output 'artifacts/releases/<fresh-preparation>' \
  --age /path/to/verified/Linux-age \
  --recipient /private/recipients.txt \
  --identity /external/private/identity
```

For enabled native registration, supply the same independently reviewed
`--packet`, `--decision`, `--retirement` and `--compatibility` inputs required by
the retained release preflight. Preparation does not approve or resume ingestion.

The preparation journal and stage logs remain private on Linux. Child failure
retains `FAILED_NOT_DEPLOYED` and its exact failed stage. Encrypted backup now
installs the shared termination handler so capture cleanup runs on interruption.
Its owner allows 240 seconds for application recovery, including the existing
180-second health wait; isolated recovery children receive a separate bounded
cleanup allowance. These waits do not launch overlapping replacement processes.

Current verification covers synthetic orchestration, refusal cases, actual owned
process cleanup and a real public-PostgreSQL migration metadata query. Actual
application-image/backup preparation on Linux, production-scale recovery evidence,
the deployment runner and its integration remain open while the server is
unavailable. No excluded later-phase module is implemented by this work.

Implementation source `c06afc4d5baffd56630105363f94211063bd2450` passes full gate
`20261006T230337Z-bigwork-verify-5211cd752d4c`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 277 operations, three security and six
verification checks. An independent comparison reconciles the complete 514-file
workspace member set and every tested hash, with three frontend asset hashes and
source MATCH. The actual code-only source CLI completed, and a separate validator
reconciled its pinned Git bundle/archive/full-gate evidence and all nineteen
current recovery tool members. Retained source archive SHA-256:
`7833ee7e44f525f25d2176959627f9bcadc95a020f3d728e85b612548a4a8f26`.

The public PostgreSQL helper exercise ran the actual bounded migration query:
execution bookkeeping changes preserve the contract, checksum changes alter it,
and failed or 513-member histories are refused. Its helper bytes and synthetic
container removal were independently checked. A subsequent report-shape audit
exposed Boolean HTTPS evidence and negative exercise duration acceptance; both
were fixed and independently refused before the final full gate. Thirteen
preparation tests include those refusals, malformed rollback/state evidence,
changed tools/keys/proofs/schema/runtime and expiry, child failure preservation,
fresh recovery point selection and serialization. These are synthetic
orchestration and actual metadata/process checks, not saved application-image
execution or measured production recovery. Ignored local evidence is retained in
`artifacts/deployment/release-prepare-proof-20261007/` and the code-only package in
`artifacts/deployment/release-prepare-source-proof-20261007/`.
