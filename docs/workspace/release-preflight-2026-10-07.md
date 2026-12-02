# Retained release preflight — 7 October 2026

`tools/operations/release_preflight.py` checks candidate/fallback inputs against
the current Linux deployment and writes a private `preflight.json`. It performs
no production stop/start, build, pull, migration, source call, owner transition,
permit installation or configuration replacement. Application inspection creates
an owned, network-disabled container solely to copy the JAR; it never starts it
and removes it, including anonymous volumes, on success or failure.

The result is `INPUTS_VERIFIED_NOT_DEPLOYED`. It is one stage of the general
deployment/rollback automation work. Fresh encrypted backup/exact restore,
candidate upgrade and fallback execution against the restored database, production
HTTPS/static verification and the deployment runner remain required. A preflight
record alone cannot establish rollback compatibility or deployment completion.
Linux integration is pending while the server is unavailable; current local tests
use synthetic Git/image/JAR/configuration fixtures and Docker command stubs.

The candidate must come from the reusable `release-build-v1` builder. Both saved
releases have independently reconciled source archives, full-gate evidence, pinned
Git bundles and packaged frontend/configuration/control resources. Image tag,
immutable image body/layers, archive hash, Linux CPU architecture and UID 10001
must agree. The candidate also requires the source revision label and recorded
JAR hash. A legacy fallback may lack that newer label/build record, but still
needs its original source/gate/archive hashes, independent Git reconciliation,
ordinary Java entrypoint, UID and complete packaged-asset checks. Missing legacy
version/member counts are derived in a temporary code-only preparation; verified
content, source identity, activation scope and successful gate are never invented.

The fallback must be the actual healthy running application. Container labels
bind each of the app/PostgreSQL/proxy services to the reserved Compose project.
Configured dependency pins must resolve to the actual running Linux images and
the same CPU architecture. The running app's configured environment, UID,
entrypoint and arguments must match the rendered deployment. This refuses a
configuration that would silently enable a source flag on the next restart.
Runtime/migration responsibilities, secure cookies, explicit source/pilot flags,
private environment permissions and disabled bootstrap/outbox delivery are checked.
The normal release path requires reassignment writes and staff confirmation to
be disabled in both rendered Compose and the running container. The apply
runner rechecks the rendered flags even for preparations produced before this
guard. Read-only reassignment source review is allowed.

Candidate rendering replaces only app/migration images, pins current dependency
IDs and sets pull policy to never. Feature flags, credentials, ports, mounts and
other settings are preserved. Native registration, when already enabled, requires
the existing independently reviewed packet/decision/retirement/compatibility
inputs. The established FULL-owner preflight checks both images against valid,
paused, matching-epoch audit/source controls. Both target and fallback must pass
the installed permit/source/image guards; the running-image binding is the only
native environment field adjusted in the temporary rendering. No source scope
or ownership decision is created by this command.

Files, live container/image identities, full controls and the rendered graph are
checked again before a record is published. Changed source/archive/tag/JAR,
configuration, decisions, unhealthy services, foreign project labels and an
unexpected rendering are refused. Existing output directories and symlinked
inputs are refused. Raw environment, source identities, credential values and
decision text are not printed or written into the plan: it stores hashes and
private paths with owner-only permissions. Real runtime material remains on Linux.

Once access returns, use a new built candidate and the retained current release:

```sh
python3 tools/operations/release_preflight.py \
  --candidate artifacts/releases/<verified-candidate> \
  --fallback artifacts/releases/<current-saved-release> \
  --output artifacts/releases/<fresh-preflight-attempt>
```

For an enabled native registration, supply `--packet`, `--decision`,
`--retirement` and `--compatibility`; existing FULL ownership also requires its
bound compatibility record. The command refuses on the Mac before inspecting
deployment material. Its report identifies remaining integration evidence
explicitly; a future deployment runner must revalidate the live state rather
than treating a historical plan as current authorization.

During this work, an existing recovery integration mismatch was found: isolation
guards still required the old floating PostgreSQL tag after restore tools switched
to immutable defaults. `isolated_upgrade.py` now accepts the exact pinned reference
or explicitly supplied verified bundle-loaded ID, and checks the actual loaded
body for an ID. Migration and all destructive V16 artifact/database-pair guards
receive that dependency identity from their caller. The native FULL drill uses
the same PostgreSQL pin, and inspection/migration/native container creation refuses
automatic image pulls. Floating and wrong loaded-body identities are refused.
Actual Linux recovery/native/upgrade runs with this change still remain pending;
earlier timings do not validate the new paths.

An actual local Docker Compose configuration check, using only synthetic
environment values and image IDs, exposed another integration mismatch:
`config` omits the migration service unless the maintenance profile is selected.
Release preflight and recovery installation now select that profile for rendering
only. It is not enabled in their service start commands. Real Compose rendering
passes both native-off/native-on target preservation, and the recovery installer
graph guard accepts the real source-disabled rendering. No image was loaded or
started, and no production material or connection was used in this proof.

The isolation guard also passes against actual Docker metadata for the cached
public PostgreSQL dependency on the local Linux engine, once by the pinned digest
and once by its loaded ID. Both synthetic containers were never started and all
created containers, anonymous volumes and networks were removed. This proves
metadata/ref matching only; no application image, migration, backup or restore
was used in that check.

Source `056da22ed40ce0ff0a915dbbfa59262792508454` passes full gate
`20261006T220642Z-bigwork-verify-050ab43bdac4`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 231 operations, three security-tool and
six verification-tool checks, plus contract/lint/build/runtime-role checks,
source MATCH. Nineteen release-preflight cases and nine isolated-upgrade cases
pass; the 23 recovery-installer cases also pass with explicit profile checks.

The actual source preparation CLI packages all 505 tested members and three
frontend hashes into `artifacts/deployment/release-preflight-source-proof-20261007`.
The preflight source validator independently reconciles it with the pinned Git
bundle and gate, and all 16 current recovery tool members match that source.
Source archive SHA-256 is
`cb0fd632f4dbfc504b9bbc5d3bd2e2e36325d109c2ab01ab78fd39b7086b8d02`.
This is a code/evidence preparation. No Linux deployment or actual application
rollback has been executed, and the full release automation row remains open.
