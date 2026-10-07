# Verified release application — 7 October 2026

`tools/operations/release_apply.py` executes the prepared Linux release contract
from [release preparation](release-preparation-2026-10-07.md). It requires Linux,
the local Docker engine, a fresh private execution directory and the same
nonblocking release lock used by preparation. The retained preparation, encrypted
points, recovery executable/key inputs, complete tested operations source,
saved candidate/fallback releases, current schema, runtime, configuration and
native ownership/decision inputs are independently revalidated before execution.
The server is unavailable; implementation and synthetic verification proceed
locally without connecting to production.

Before stopping services, the runner verifies the running fallback over trusted
HTTPS, including every packaged frontend asset and the root entrypoint,
readiness and an anonymous session. The current Caddy root must match the root
bound to both verified encrypted recovery exercises. Preparation is checked
again after these probes so slow checks cannot consume its expiry unnoticed.

Application/proxy stop is explicitly verified. The candidate migration runs in
a uniquely named, owned Compose container with no dependency startup or image
pull, using `MIGRATION_ONLY=true` and `vzljot_migrator`. Its image, project/service
labels, role/environment, UID 10001, entrypoint and arguments are checked. A
successful `docker wait` command cannot hide a nonzero container exit. Owned
container removal and absence are confirmed before any application restart,
including after timeout or interruption. Migration container logs are retained
privately with a bounded tail before
removal; diagnostic capture failure cannot prevent owned cleanup and is recorded.
The resulting complete versioned migration contract must exactly match the
isolated upgrade. Tested role SQL is
reapplied without changing credentials and runtime/audit role boundaries checked.

The new `deploy/compose.release.json` is an atomic private override containing
only immutable application/dependency image IDs, refused pulls, and the existing
native running-image binding when native registration was already enabled.
Base/host configuration and source flags remain unchanged. Backup, collection,
monitoring, native controls, release preflight and recovery installation share
the same Compose resolver and explicit project name. Replacement-host recovery
retains any prior override in its private recovered-configuration archive but
removes it from active configuration before generating source-disabled settings.
An unrelated edit of the persistent override during execution is refused.
The override is ignored by Git and retained by the normal encrypted configuration
backup. Any direct Compose maintenance invocation must also include
`-f deploy/compose.release.json` when it exists; the Python operational commands
include it automatically.

The application is recreated with `--no-deps`, `--no-build`, refused pulls and a
bounded health wait. The existing proxy is started. PostgreSQL/proxy container
identities and every application/dependency volume/bind identity must remain
unchanged. The candidate must pass trusted HTTPS, every static hash, readiness,
session, current schema and final configuration/tool/native guards. Recovery
expiry is checked during the candidate switch. Only then is the retained status
`DEPLOYED_VERIFIED` published.

On failure after the stop attempt, application/proxy are stopped and the owned
migration is removed before inspecting the database contract. Fallback is allowed
only before any migration attempt with the original database contract, or after
the migrator exits successfully, is removed and its complete resulting contract
matches the tested upgrade. Unchanged Flyway history alone cannot prove that a
failed/interrupted migration left no partial DDL; any such attempted migration
requires explicit recovery investigation. The immutable inputs/configuration/native
guards must still pass. The
saved fallback is started against that database and passes the same health,
mount, image, role, trust and complete static checks. The outcome is
`FAILED_ROLLED_BACK_VERIFIED`; the original command still exits unsuccessfully.
A partial/unknown migration, failed cleanup, changed controls/configuration or
failed fallback retains `FAILED_RECOVERY_REQUIRED` and confirms whether app/proxy
were stopped. Database/artifact volumes and encrypted points are retained.
Automatic restoration of an older database is not part of application fallback.

Run only with the actual tested Linux preparation paths:

```sh
python3 tools/operations/release_apply.py \
  --prepared 'artifacts/releases/<verified-preparation>' \
  --output 'artifacts/releases/<fresh-execution>'
```

Execution records, phase logs, the prior override, public trust certificate and
owned migration identity are retained privately. Failed stages and fallback
failure stages are separate. An existing execution output is never overwritten.
Native activation/handoff/resume still requires the existing independent owner
review and authenticated controls; this command changes neither source flags nor
ownership. Actual Linux saved-image migration/switch/fallback integration and
production deployment remain open, together with the other outstanding
readiness deliverables and hosted CI/branch protection. The excluded later-phase
issue, notification, Sheet conflict and report orchestration work remains outside
this increment.

Implementation `ef5ab58e0868bce006ca6ed3e2d954dbca7d790f` passes final full gate
`20261007T085626Z-bigwork-verify-a013db95d047`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 302 operations, three security and six
verification checks. Independent complete-workspace comparison verifies all 519
source members and hashes, three frontend hashes and source MATCH. The actual
code-only source CLI completed; a separate validator reconciles the pinned Git
bundle/commit/archive/full-gate evidence and all twenty current recovery tool
members. Source archive SHA-256:
`1b20a2335ac7a11090855c80b538fdd10dbcecbcf3814a419954d259fb5452d8`.

Twenty-one runner/web/ownership tests cover verified switching and fallback,
nonzero exit and timeout refusal despite matching original/upgraded history,
unknown migration, cleanup failure, interruption, failed fallback, changed
configuration/ownership/override/CA/storage/dependency identity, expiry, a falsely
successful stop, private diagnostic retention and diagnostic failure cleanup.
Additional tests cover the shared resolver, recovered override removal and
missing/changed recovery trust. An independent migration failure audit exposed
the original history-only fallback assumption; the final implementation refuses
both ambiguous cases, confirms cleanup and retains app/proxy stopped.

Actual public-Caddy HTTPS and Docker Compose rendering checks use only synthetic
assets, configuration and TLS material. The real client verifies all three assets,
entrypoint, readiness and anonymous session, and refuses changed CSS, an untrusted
CA and a wrong hostname. Actual rendering exactly matches both persistent and
native-image target graphs with existing source flags preserved. Helper source
bytes and container/network/volume removal were independently checked. The actual
macOS CLI refuses before files or Docker. These are local helper and synthetic
orchestration checks; no application runtime image or production material was
executed/transferred on the Mac, and production was not contacted. Evidence is
retained under `artifacts/deployment/release-apply-proof-20261007/`; the code-only
package is `artifacts/deployment/release-apply-source-proof-20261007/`. Linux
saved-image integration and every other outstanding readiness row remain open.
