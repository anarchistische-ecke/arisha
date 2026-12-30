# Standalone Linux recovery bundle — 7 October 2026

`tools/operations/recovery_bundle.py` packages a tested source preparation,
verified encrypted recovery point, exact application image and the pinned
PostgreSQL/Caddy images with a Linux `age` executable. `recovery_bootstrap.py`
is copied into the bundle as a standalone launcher. The original checkout and
preexisting image cache are not inputs to its isolated recovery command.
The December V39 bundle passed packaging and isolated recovery on Linux.
See the [current operator runbook](../../deploy/HARDENING.md#standalone-recovery-bundle)
for the verified result and the remaining replacement-host checks.

Packaging requires a full-gate-bound source containing the recovery tools and
independently reconciles it with its Git bundle. It checks encrypted backup hashes,
decrypts privately, verifies complete backup contents/credentials/CA material,
and binds the saved application to the backup's immutable image identity.
Dependencies are saved from their pinned repository digests and exact inspected
IDs. Every image archive must contain one image and no repository tags, so loading
cannot replace existing release tags. Source archives, backup bytes, saved images,
launcher and executable have a complete size/hash/permission manifest.

Only the `age` executable has owner execute permission; bundle directories/files
are private 0700/0600. The recovery identity is required separately with owner-only
permissions and is neither copied nor recorded in the bundle. No decrypted dump,
CA private key or plaintext environment survives packaging. Real material stays
on Linux, including failed attempts. Fresh output directories, a workspace pack
lock, metadata/member bounds and disk reserve protect retained attempts. A failed
package is removed and no success manifest is published.

The bundle status is `PACKAGED_VERIFIED_NOT_EXERCISED`; native activation remains
false. Content verification cannot change this into recovery success. An exercise
writes a separate fresh report/log, loads only verified tag-free image archives,
uses actual loaded image IDs, and invokes the archived restore tools. PostgreSQL
and Caddy defaults now match the immutable production Compose pins. Restore run
and create commands use `--pull=never` and accept only immutable dependency IDs or
digests; the bundle provides loaded IDs so recovery does not rely on retained
registry digest aliases. No dependency download or application build is attempted.

The ordinary isolated restore checks trusted HTTPS, login/logout, protected
inventory and selected XLSX, runtime/migration role boundaries, metrics/history,
account/search/session behavior and V16 durable export/restart/database-artifact
recovery. SQL/source registration remains disabled. Its app/database resources
use disposable names/internal networks and its HTTPS endpoint binds to loopback.
The existing owned-process runner waits for child cleanup before temporary
plaintext/source directories are erased. Reports preserve failure stage/type and
elapsed time without including raw failure text or credentials. Loaded images
remain cached; running production services and their saved tags are not changed.

Linux host prerequisites remain explicit: a compatible CPU (amd64/arm64), Python
3.9 or newer, Git, local Docker Engine, curl and OpenSSL with working ARGON2ID
support (OpenSSL 3.2 or newer). Tools probe ARGON2ID before decryption/loading.
The packaged Linux `age` binary must match the image/host architecture and execute
on that OS. The identity must decrypt the chosen retained recovery point. Docker,
OS packages, filesystem capacity, Docker-at-boot/service scheduling and host or
client trust administration are host prerequisites, not included installers.

### When the server checkout differs from the release

The packer compares its recovery tools, SQL and `compose.prod.yml` with
the verified release source. A mismatch stops packaging. On 30 December
the installed Compose file was older than the release. Keep the live
configuration intact and use a private checkout on the same Linux host.

1. Confirm the running image ID and the retained release hashes against
   the rollout receipt. Verify the source archive before extracting it.
   Use a fresh mode-0700 checkout of that exact source and `umask 077`.
2. Within that checkout, stage the five verified source inputs under
   `artifacts/releases/<release>/`. They are `source-manifest.json`,
   `source.tar.gz`, `source.bundle`, `verification.tar.gz` and
   `expected-static.json`. Stage the verified `latest.json`, the encrypted
   archive it names and the matching `.sha256` under `backups/encrypted/`.
   The original identity stays in its protected location.
3. Hold the host’s `backups/.recovery-bundle.lock` while packaging in
   the separate checkout.
   Use the checkout's packer and the absolute path of the saved image.
   Retain the completed bundle in a fresh host recovery directory, verify
   it with the matching source and remove only the temporary checkout.
   Use the retained bundle's own launcher for the exercise.

Keep the archived runtime configuration in the encrypted recovery point.
Review host-specific Compose differences separately before installing on
a new host or activating optional integrations.

### Package and exercise on Linux

Run the first two commands from the verified source checkout. Run the
launcher from the host directory containing the retained bundle.

```sh
python3 tools/operations/recovery_bundle.py pack \
  --source artifacts/releases/<tested-source-preparation> \
  --image vzljot-operations:<exact-retained-release> \
  --image-archive artifacts/releases/<exact-retained-release>/image.tar \
  --age /path/to/linux/age \
  --identity-file /path/to/private/linux/identity.agekey \
  --output backups/recovery-bundles/<fresh-bundle>

python3 tools/operations/recovery_bundle.py verify \
  --bundle backups/recovery-bundles/<fresh-bundle>

python3 backups/recovery-bundles/<fresh-bundle>/bootstrap.py \
  --identity-file /path/to/private/linux/identity.agekey \
  --output /path/to/fresh/linux/exercise-report
```

The launcher also accepts `--bundle` for an explicitly located bundle. It verifies
payload hashes/private permissions before extracting tools, then executes the
archived runner. The runner validates source/gate/image/architecture bindings and
rechecks the bundle after success. Reports distinguish isolated bundle bootstrap
from full-host replacement. Clean-host service/configuration installation and
managed backup/monitor schedules now have [local installer tooling](recovery-install-2026-10-07.md),
with separate prepare/apply launcher operations. Their actual Linux integration
and measured bootstrap remain open.

Twenty-five tests exercise real synthetic Git bundles, actual ephemeral test
CA/key/chain checks, synthetic image/ELF metadata, source/launcher/backup/image
mutation refusals, pin/architecture/tag/private-permission guards, disk and crypto
prerequisites, Mac/remote-engine refusals, standalone archived-code dispatch,
failed-decryption/failed-restore cleanup, and retained failure reports. Docker,
`age` and restore command stubs contain no real runtime material and do not prove
actual Docker save/load or database/HTTPS recovery. Source `fd0a430d9f5af1b383e131fc7547a883c772f627` passed full gate
`20261006T211346Z-bigwork-verify-80b95ae9f994`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 187 operations and six verification
checks, plus contract/lint/build/security/runtime-role checks, source MATCH.
The actual preparation CLI packaged all 498 committed members and three frontend
hashes into `artifacts/deployment/recovery-bundle-source-proof-20261007`.
The recovery source-contract validator independently reconciled that real code
preparation with its Git bundle/gate and current tool bytes. No actual recovery
bundle, executable/image save/load or runtime restore was performed on the Mac.
Actual Linux integration remains required; earlier recovery timings do not
validate this increment.
