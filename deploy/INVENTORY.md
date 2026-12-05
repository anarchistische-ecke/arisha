# Governed wider inventory — Linux operator procedure

Wider registration is disabled by default. The saved native baseline is
`vzljot-operations:native-runtime-baseline-20261005`, image
`sha256:bccda47cc88aa56b6eef829187e83336255c3d10c43d8660ab86247a13594930`.
Its archive, complete committed source and successful gate evidence are retained
at `artifacts/releases/native-runtime-baseline-20261005` on homeserver-ts.
It is saved as the compatible baseline for the isolated synthetic native FULL
drill against deployed V16 `f3dba0b`; all four image phases passed. The running
operational V16 release continues the narrow PILOT with wider registration disabled.

All production captures, decisions, permits, private configuration and images stay
on Linux. No credentials, private data, image archive or backup key is transferred
to the Mac. The owner decision currently remains deferred; do not edit its
meaning to make the following commands pass.

## Isolated native FULL image exercise

Run on Linux from `/home/appserver/vzljot-operations`, with a new report directory:

```sh
python3 -u tools/operations/native_full_rollback.py \
  --candidate-release artifacts/releases/operational-readiness-candidate-20261006 \
  --rollback-release artifacts/releases/native-runtime-baseline-20261005 \
  --obsolete-release artifacts/releases/activation-diagnostics-20261005 \
  --report-directory artifacts/releases/NEW-NATIVE-FULL-DRILL
```

The tool hashes actual saved archives and inspects daemon identities before
creating resources. It migrates a fresh disposable PostgreSQL from the candidate,
uses the original production-profile native image registration, authenticates
handoff/pause, seeds synthetic retained topology and checks candidate/restart/
rollback/return through trusted HTTPS and complete canonical SQL state hashes.
Its native scheduler remains paused, source hostname is confined to app loopback,
and app/DB use an internal bridge. No production Compose mutation or source call
is performed. The synthetic native-format permit is not an owner decision.
Do not copy it into the live deployment.

For a proof that will accompany a separately reviewed source packet, also pass
`--installation-id` with its canonical installation UUID and
`--projection-fingerprint` with its lowercase 64-character projection SHA-256.
Defaults use the original synthetic binding. Both inputs are validated before
image/resource access and are retained in the permit, native controller requests,
fixture installation/snapshot and compatibility report. A wrong installation in
retained SQL or a wrong fingerprint from the actual native API fails the exercise.
These metadata inputs do not perform a source capture or approve mapping, dates
or retirement. The synthetic dataset, endpoint and process isolation remain.

The report becomes VERIFIED only after owned resources are removed; it retains
four distinct state files, actual image identities, twelve mandatory checks and
guard refusal probes. A failed attempt preserves bounded Linux diagnostics and
cleans only generated resources. Retain the process output on Linux as well as
the report; recheck the process and resource identities after an SSH interruption
before starting another attempt. Use a new report directory, never overwrite an
unsuccessful attempt.

The 6 October run passed in 176.70 seconds; its evidence and limitations are in
the [FULL rollback record](../docs/workspace/native-full-rollback-2026-10-06.md).
Its synthetic fingerprint does not bind a current-source review packet. Live
permit preparation still requires every independent record below and a compatible
proof with matching installation/fingerprint/images.

## Isolated complete-packet CLI exercise

The enabled CLI integration can be repeated on Linux with a new report directory:

```sh
python3 -u tools/operations/native_release_guard_drill.py \
  --candidate artifacts/releases/operational-readiness-candidate-20261006 \
  --rollback artifacts/releases/native-runtime-baseline-20261005 \
  --obsolete artifacts/releases/activation-diagnostics-20261005 \
  --compatibility artifacts/releases/native-full-rollback-20261006-attempt4/compatibility.json \
  --report-directory artifacts/releases/NEW-NATIVE-CLI-DRILL
```

This uses a private source/configuration root and generated Compose project, real
CLI prepare/preflight subprocesses, actual saved images and authenticated native
application controls. Docker Compose reads that project's actual controls/config;
no production environment or Compose mutation is involved. Synthetic complete
packet/decision/retirement fixtures exercise positive and refusal paths without
creating an actual owner decision. Only the app-loopback synthetic source can
match their identity. The temporary permit must not be installed live.

The CLI exercise takes installation/fingerprint from its validated compatibility
report, including an explicitly bound report from the image exercise above.
It carries them into its technical packet, prepared permit and actual native
controls. No source constant edit is needed. Continue to use the real independently
reviewed source packet and retirement record for live preparation; the generated
technical input records are discarded.

The first Linux run passed nineteen commands in 417.67 seconds, including enabled
FULL PAUSED candidate/rollback/return checks, thirteen invalid-input refusals and
authenticated resume/pause to epoch four. Original archive bytes remained intact
after temporary hard links were removed. Private input/configuration roots and
all owned resources were removed; retained output logs/state and independent
verification are described in the [CLI integration record](../docs/workspace/native-cli-integration-2026-10-06.md).
Retain stdout on Linux, use a fresh report directory and inspect the actual process
before retrying after an interrupted observation.

## Required evidence

1. A current native capture packet made by `inventory_handoff_review.py`, with its
   source/image bytes revalidated and an explicit scope/date decision bound to the
   packet and policy hashes. The packet's application image must be the candidate.
   Both captures must carry the same configured source identity from the actual
   deployed Docker environment and truststore. Historical unbound captures remain
   reviewable, but cannot produce a production permit; collect a new bound pair.
2. A separate `inventory-full-image-compatibility-v1` report from an isolated
   Linux drill against distinct saved candidate and fallback images. Both actual
   Docker IDs and archive hashes must match. The report names four retained state
   files: before, candidateRestart, rollback and candidateReturn. Their actual
   bytes must match, retaining FULL ownership, PAUSED control, canonical native
   audit, topology/attachment History/outbox, durable counters and pilot reading
   pointer. Authenticated inventory, History and selected workbook checks and
   obsolete-image refusal are also required. Synthetic compatibility evidence
   never approves source mapping or live capability.
3. A separate operator-installed `inventory-legacy-retirement-v1` record with
   exactly installationId, sourceIdentitySha256, status RETIRED, reviewer, reason
   and offset decidedAtUtc in addition to its version. It must describe actual
   retirement of the former publisher for the same installation and SELECT
   principal/truststore identity. A fixture or owner scope decision cannot replace
   this evidence.

Decision and retirement records are trusted operator artifacts. The tools validate
structure, hashes and bindings; they do not authenticate their reviewers or create
business approval. Authenticated application controls are a separate requirement.

## Prepare the permit

Run from `/home/appserver/vzljot-operations`, using actual retained artifact paths:

```sh
python3 tools/operations/inventory_production_release.py prepare-permit \
  --packet artifacts/discovery/REVIEW/packet.json \
  --decision artifacts/discovery/REVIEW/decision.json \
  --compatibility artifacts/releases/FULL-DRILL/compatibility.json \
  --retirement artifacts/discovery/REVIEW/legacy-retirement.json \
  --candidate artifacts/releases/CANDIDATE \
  --rollback artifacts/releases/COMPATIBLE-FALLBACK \
  --output artifacts/releases/CANDIDATE/permit.json
```

This revalidates the whole source packet/decision, actual saved and Docker image
identities, FULL retained-state evidence and the configured source/truststore.
It creates a new mode-0444 permit and returns its SHA-256 and canonical runtime
policy hash. Existing output is never replaced. It neither changes ownership nor
starts source calls. Deferred, changed, incomplete or PILOT-only evidence fails.

Install only that reviewed file into `deploy/inventory-permit/permit.json`, retain
mode 0444, and give the directory traversal/read permission for application UID
10001 (0711 or 0755). Compose mounts it read-only at `/app/inventory-permit`.
Set the five documented `VZLJOT_INVENTORY_*` configuration fields in the private
Linux environment: enabled true, schedule-enabled as chosen, absolute container
permit path, exact permit hash, and actual candidate Docker ID without `sha256:`.
Do not replace the running image until the configuration preflight below passes.

## Deployment/image preflight

```sh
python3 tools/operations/inventory_production_release.py preflight \
  --release artifacts/releases/CANDIDATE \
  --packet artifacts/discovery/REVIEW/packet.json \
  --decision artifacts/discovery/REVIEW/decision.json \
  --compatibility artifacts/releases/FULL-DRILL/compatibility.json \
  --retirement artifacts/discovery/REVIEW/legacy-retirement.json \
  --candidate artifacts/releases/CANDIDATE \
  --rollback artifacts/releases/COMPATIBLE-FALLBACK
```

The check reads local PostgreSQL ownership/audit and rendered Compose configuration
without printing private environment values. All FULL installations must have
canonical native audit, matching epochs and PAUSED control. The target must be
explicitly reviewed as candidate or compatible fallback; the referenced FULL
report and source fingerprint must match. Enabled native registration also checks
actual Compose image identity, running-image environment pin, exact reconstructed
permit, source/truststore identity, read-only mounts and file permissions.
An enable flag or environment image claim cannot replace these checks.
With registration disabled and PILOT-only ownership, source decisions are not
required for an ordinary application update. Saved image/archive identity and the
selected Compose image still must match. Preflight never alters ownership.

Follow the encrypted backup/isolated restore and migration/runtime-role procedures
in `HARDENING.md`. Re-run preflight immediately before replacing the image while
holding the deployment/backup lock. Keep the prior compatible image archive.
After startup inspect actual container `.Image`, secure readiness, protected
metrics and immutable History grants; never infer correctness from its mutable tag.

## Authenticated handoff and control

Use a current administrator session with `integrations.manage`; complete any
required password change first. Retain its CSRF token. Read
`GET /api/v1/administration/inventory/{installation}` for the current epoch,
policy hash and fingerprint. Registration disabled yields no operator endpoints.

Request a password proof through `POST /api/v1/session/reauthenticate` for exactly
`inventory.handoff`, `inventory.pause`, `inventory.resume` or `inventory.refresh`.
Use the same browser/session and current CSRF token for the corresponding POST.
Proofs expire after five minutes and are consumed once. Do not put credentials or
proofs in shell command arguments or retained logs.

Handoff/pause/resume bodies contain expectedEpoch, expectedPolicyHash,
reauthenticationProof and a human reason (1–500 characters). Refresh omits
expectedPolicyHash. Use the current policy hash for pause/resume, and the prepared
candidate policy for the initial handoff. A stale/missing epoch, revoked role,
password rotation or wrong/expired/foreign-session proof is refused. Ownership,
control, real actor History, outbox and proof consumption commit atomically.

Handoff moves an existing PILOT owner to FULL. Verify its linked History event,
then require a successful current-epoch publication before claiming freshness.
Native scheduling sets the next attempt 60 seconds after a successful refresh
and uses bounded retry/backoff after a failure.
PILOT and PAUSED states perform no full capture. Source failures retain the last
good topology and reading pointer. Stop and investigate an activation conflict.

## Pause, compatible rollback and reviewed replacement

Pause with the current epoch/policy and a fresh inventory.pause proof. Confirm
PAUSED and the advanced epoch. Late captures are fenced; FULL ownership and data
remain retained. A compatible application-image rollback never rewrites ownership
to PILOT or deletes/backfills audit/control/counters. Preflight the fallback image
with the original report; select its actual ID in the private running-image pin.
Restore/restart only using the compatible fallback, then verify retained state and
metrics. Resume requires an explicit authenticated operation and a successful
publication at the new epoch. An older PILOT-only release is refused for FULL.

For a newly reviewed third image, first pause on an image permitted by both the
old and replacement permit. Install/restart with the replacement permit, resume
using the old current policy hash (the new descriptor is committed atomically),
then pause again under the new descriptor before deploying the new candidate.
The source identity must remain unchanged. Reconfiguration alone cannot replace
an ACTIVE policy or authorize a new source. An incompatible source identity needs
separate engineering and review; no migration of ownership is inferred.
