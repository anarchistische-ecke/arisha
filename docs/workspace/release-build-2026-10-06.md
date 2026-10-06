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
All 139 operations tests pass. Full-gate verification of this increment and an
actual Linux build/inspection still remain required.

The builder is one part of release automation. General deployment/rollback
enforcement, measured bootstrap, the pending XLSX startup image/load run and
hosted CI/branch protection remain separate requirements in the execution ledger.
