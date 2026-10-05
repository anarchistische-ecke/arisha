# Backup image and candidate upgrade validation — 5 October 2026

The first native-baseline encrypted recovery attempt was correctly refused:
its image differs from the image recorded by the current production backup.
That refusal proves the identity guard, not candidate recovery compatibility.
The original encrypted archive/manifest remains unchanged. Production continues
on its existing image with native registration disabled.

## Separate recovery scopes

Without `--candidate-release`, `restore_drill.py` and `run_encrypted_restore.py`
retain exact backup-image validation. A different Docker storage backend may have
a different loaded manifest identity, but the supplied saved config digest must
match the original backup identity, and config, layers, architecture and OS must
match the loaded image. A different candidate release cannot satisfy this check.

`--candidate-release artifacts/releases/RELEASE` explicitly selects an isolated
upgrade-compatibility exercise. The release must be inside the repository's
artifacts directory without symlink ancestors. It must have a supported verified
status, immutable Docker image ID, matching saved-image SHA-256, source commit and
matching source archive, Git bundle, verification archive and static-file manifest.
The selected image/tag must match that release; an independently supplied image
archive must be the release's archive. Saved config/layers/architecture/OS must
match the loaded image. This checks retained trusted operator artifacts; it does
not authenticate a reviewer or create business approval.

Docker inspection may add empty container defaults absent from the saved image
configuration. An exact config digest equal to the loaded image ID proves the
configuration bytes directly; layer/architecture/OS checks still apply. When
comparing a different storage-backend identity, only known empty inspection
defaults are normalized. Nonempty values, unknown fields and incorrect value
types remain differences. The Linux baseline exhibited this representation
difference with matching config and image digest `bccda47`; the check now accepts
that cryptographic identity without weakening candidate/source/archive binding.

Validation runs before disposable database creation and again immediately before
starting the application. A changed image/tag/evidence refuses boot. The report's
`image_validation` records `EXACT_BACKUP_IMAGE` or `CANDIDATE_UPGRADE`, original
backup image identity, loaded image identity and any saved config/archive hashes;
upgrade reports also bind source commit and release metadata hash. No backup
manifest is relabelled and upgrade validation never counts as exact-image recovery.

## Linux execution

Run the existing encrypted recovery command and append the release path when
testing a candidate, for example:

```sh
python3 tools/operations/run_encrypted_restore.py \
  --age /home/appserver/.local/share/vzljot-backup-tools/package/usr/bin/age \
  --identity-file /home/appserver/.local/share/vzljot-backup-tools/identity.agekey \
  --app-image vzljot-operations:RELEASE \
  --candidate-release artifacts/releases/RELEASE \
  --https-workflow --metrics --inventory-metrics
```

Use the actual retained tag/path and required workflow checks for the release.
Real image archives, private backups, certificates, keys, decrypted files and
records stay on Linux. Report only technical aggregate/hash evidence. Existing
exact-image recovery uses its backup image and omits `--candidate-release`.
The restored app has external source connections and automatic refresh disabled.
A PILOT backup exercise still cannot prove native FULL image rollback; that
requires the separate actual candidate/fallback four-state FULL drill.

## Interruption and evidence

The encrypted wrapper owns each decryption/drill process group. On timeout or
termination it sends SIGTERM, waits for cleanup and reaps the child before its
temporary plaintext directory is removed. The restore drill handles SIGTERM by
unwinding its container/volume/network cleanup; Docker cleanup commands have
bounded waits. A nonzero child exit is an error, not a successful observation.
An unresponsive child is forcibly stopped after the grace period and is not
reported as recovered; inspect and remove only that exercise's resources before
starting another run.

The initial background user-systemd launch lost its unit without a retained
result and left a disposable database/plaintext directory. Actual process and
resource checks established that it was stopped. Its exact generated container,
internal network and owner-only plaintext directory were removed; production
resources were not touched. Subsequent long commands use a live retained SSH
session handle, not an assumed background job. A missing unit or zero default
status is not completion evidence.

Sixteen new operations cases use synthetic JSON archive metadata and owned
process fixtures: exact/upgrade separation, config/manifest identity, changed
archive/source evidence, wrong tag/path/status/source identity, symlink refusal,
unsafe/multiple archive entries, timeout, parent termination and nonzero exit.
Full gate `20261005T211236Z-bigwork-verify-46dd2023ca4e` passed 331 backend tests
with zero skips, 119 frontend, 14 Chromium, 146 discovery and 73 operations tests;
the tested source matched the worktree.

The actual Linux baseline upgrade from deployed backup image `017ae67` to saved
native-baseline image `bccda47` passed as `CANDIDATE_UPGRADE`. The retained report
is `artifacts/releases/native-runtime-baseline-20261005/pilot-upgrade.json` on
Linux. The encrypted exercise took 228.54 seconds (inner restore 224.71 seconds),
using recovery point `20261005T124800.705922Z.tar.gz.age`, 30,374.81 seconds old at
start, and verified three retained artifacts. Trusted HTTPS, permissions, account
and password controls, History/jobs/SSE, search, metrics, inventory restart/audit
diagnostics and immediate/reading/selected workbook checks passed. The original
backup image identity and member hashes were not changed.

The actual generated container/network/volume set and all decrypted exercise
directories were verified absent afterwards. Production stayed healthy on
`017ae67`; the host monitor returned OK. This proves a same-host PILOT baseline
upgrade, not native FULL rollback or V16 candidate migration/export/monitoring
recovery. Those and reproducible isolated bootstrap remain open.
