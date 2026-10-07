# Reusable Linux release build — 6 October 2026

`tools/operations/release_build.py` replaces the candidate-specific build scripts
with one command consuming a `release-source-v1` preparation. Source validation
can run locally; runtime image creation and inspection require Linux and the
local Unix Docker socket. The project owner has said the production server will
remain unavailable for some time. This increment makes no production connection
or deployment and contains no real images/recovery material on the Mac.

The builder verifies all four prepared artifact hashes, the full-gate success and
source MATCH records, identical source member/hash sets, and frontend evidence.
It independently unbundles Git and compares the pinned commit with the source
archive, including executable bits and directory membership. Rewriting source
tar/gate/manifest hashes cannot silently replace the pinned Git source.

A nonblocking workspace build lock serializes release builds. Existing image
tags and retained build attempts are refused. The Docker image carries the exact
source revision label; inspection requires Linux, UID 10001 and the ordinary
`java -jar /app/app.jar` entrypoint. A named, labelled, network-disabled container
is created solely to copy the JAR and is never started. Cleanup removes its
anonymous volumes as well, including when copy or JAR validation fails.

Packaged static files must match the complete frontend set, with no missing,
changed or additional files. Packaged application configuration must match the
tested source bytes; default-off SQL/native/outbox/source-write settings and the
required V16/control resources are checked. Saved image configuration, layers,
architecture and identity are reconciled through the existing exact-image
validator. Inputs are revalidated before and after image save. A successful
`release.json` is published only after all checks pass, with source/gate IDs,
image/archive/JAR hashes, revision metadata and BUILT_VERIFIED_NOT_DEPLOYED status.
`nativeActivationAllowed` remains false. This tool performs no app start, source
call, migration, ownership operation or deployment.

After a tested source preparation is transferred to a fresh Linux release
directory, the operator command is:

```sh
python3 tools/operations/release_build.py \
  --release artifacts/releases/<fresh-prepared-release> \
  --image vzljot-operations:<fresh-versioned-tag>
```

Prerequisites are Linux, Python 3.12 or newer, Git, Docker and access to the local
Docker socket. The ordinary source Dockerfile still pins the base images. Failed
build logs and incomplete image archives remain on Linux for diagnosis; no
successful release status is fabricated. A retained failed attempt is preserved,
so another attempt uses a fresh preparation and unused tag.

Twelve local tests use real synthetic Git bundles and small synthetic JARs. They
cover source/gate/hash drift, rewritten evidence, executable/directory changes,
unsafe/duplicate archive members, frontend/configuration/migration drift, Linux
UID/entrypoint/revision identity, Mac refusal, concurrent-build refusal and
cleanup after copy/inspection failure. The validator also reconciles the actual
487-file `d6d2cc0` source preparation and all three frontend hashes locally.
Source `4d29602915de672f94a9243720b79f653b3be43e` passed full gate
`20261006T203615Z-bigwork-verify-7a0ed55f8117`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 139 operations and six verification
checks, plus contract/lint/build/security/runtime-role checks, source MATCH.
The actual source-preparation CLI then packaged all 490 committed members and
three frontend hashes into `artifacts/deployment/release-build-source-proof-20261006`.
The builder's independent validator reconciled that actual package against its
Git bundle and gate. Source archive SHA-256 is
`c75adaebde2f4a97af571ac547f0bddc76550d8992b0a280786e15f332b8dc68`.
An actual Linux build/save/inspection remains required while the server is
unavailable; synthetic Docker/JAR checks do not prove that integration.

The builder is one part of release automation. General deployment/rollback
enforcement, measured bootstrap, the pending XLSX startup image/load run and
hosted CI/branch protection remain separate requirements in the execution ledger.


## Complete source runtime contract — 7 October 2026

The [runtime package contract](runtime-package-contract-2026-10-07.md) replaces
the fixed V16/two-class presence list with each release's independently verified
source resource/class sets. All twenty-six current runtime resource hashes and
128 top-level class names are required; unreviewed resources/top-level classes,
missing members, unsafe names and changed migration/profile/policy files refuse.
Candidate and fallback each prove their own source, so newer resources are not
forced into an older reviewed fallback. Full packaged frontend and existing
configuration/image/revision/default-off guards remain required. The ordinary
full gate now inspects its actual backend-only JAR; Linux image inspection and
integration remain pending while the server is unavailable.
