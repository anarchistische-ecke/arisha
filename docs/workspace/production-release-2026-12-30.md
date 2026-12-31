# Arisha V39 production release of 30 December 2026

The Linux service runs [`1713a47`](https://github.com/anarchistische-ecke/arisha/pull/13).
The verified fallback is `0a79f86`. The database remains at migration 39.
All times below are UTC.

## Staff changes

- **Адреса и УУТЭ** now filters by operating state, readiness, communication
  and issue state. Missing values are searchable. Staff can sort by dictionary
  labels or the number of open issues and save a view.
- **Фоновые задания** now includes paged TGK01 history for authorized
  staff. Report managers can find partial results, download available ZIPs
  with the right permission and cancel active runs. Comparison execution
  remains disabled in production.
- The December trial layout is opt-in. The [trial script](sheets-edit-capture-2026-11-29.md#december-trial-layout)
  is configured for access and lighting notes, plus issue descriptions,
  required actions and work results. Owner authorization, reviewed row
  bindings and an ordinary-editor exercise remain open. Email capture,
  production workbook sync and Vzljot writes are disabled.

## Release checks

The local gate `20261230T105451Z-bigwork-verify-12b01d989971` matched the
published source tree. It passed 558 backend tests with zero skips, 467
operations tests, 165 frontend tests, 29 browser workflows, 65 Sheets reader
tests and 12 Apps Script tests. [Main verification](https://github.com/anarchistische-ecke/arisha/actions/runs/52736472227)
passed. The application changes required a reviewed release.

The operator compared 89 changed files with the previous release. All 24
protected inventory sources matched. The installed 55 operations modules and
role SQL matched the verified source. The only effective Compose change was
23 additional configuration entries at their reviewed defaults. Delivery,
the outbox dispatcher, reassignment writes and TGK01 comparison execution
stayed off.

| UTC | Result |
| --- | --- |
| 11:13 | The isolated candidate, restart, fallback and return checks passed. The drill removed its resources without accessing the vendor source. |
| 11:23 | Permit verification passed after referencing the read-only archived copy of the previous permit. Its bytes matched the active file. The new permit changed only the two image hashes and compatibility proof. |
| 11:25–12:29 | With FULL paused, two encrypted backups passed the candidate and fallback round trip and exact recovery of the previous image. |
| 12:49 | The switch verified the unchanged migration history, role boundaries, trusted HTTPS and 11 static files. No production database restore was required. |
| 12:50 | FULL resumed at owner epoch 45 and published generation 69366. |
| 13:30 | All 18 read-only УУТЭ requests and three report requests passed. Public readiness, anonymous session, status and all 11 assets passed. FULL reached generation 69406 with no additional failures. The pilot was current. |
| 13:31 | The operator installed the [launcher correction](https://github.com/anarchistische-ecke/arisha/pull/14) after 40 local and 40 isolated Linux tests. The release status check and queue dry run succeeded. |

## Operator records and recovery

The initial permit check rejected a reference under `deploy/inventory-permit/`.
The verifier accepts only archived evidence under `artifacts/`. The on-host
operator preserved the rejected record and used the previous operator's
`prepared-permit.json`. The [corrected launcher](../../tools/release/README.md#production-operation)
retains a read-only digest-checked copy for subsequent frontend releases.
[Verification of the launcher merge](https://github.com/anarchistische-ecke/arisha/actions/runs/52740784885)
passed. The application image is unchanged by the launcher update.

The private Linux records are under `artifacts/releases/`.

- `arisha-1713a47-source/` holds the source, static manifest and saved image.
  The live image ID is `sha256:0df7def34e7946c37ea0f6251dd17418318c429e8a5ed5059b131159e9b0a125`.
- `arisha-1713a47-operator/` holds the prior configuration, permit evidence,
  compatibility, preparation and application journals, `receipt.json` and
  `registry.json`. Preserve the approval chain and the preceding release.
  Use the [guarded fallback procedure](release-application-2026-10-07.md)
  with [audited inventory controls](../../deploy/INVENTORY.md#pause-compatible-rollback-and-reviewed-replacement).
- `arisha-cf35962-launcher/` holds the tested launcher, `installed.json`
  and the previous launcher. For a launcher-only rollback, hold the poll
  and release queue locks, compare both digests against the receipt, and
  atomically restore the previous file and mode. Verify status and dry-run
  the queue before scheduling another release. The previous launcher has
  the archived-permit defect.

### New image recovery

The manual encrypted archive `20261230T133147.836992Z.tar.gz.age` was
verified at 13:32 UTC. Its checksum and captured image matched the new release.
Seven local archives were retained. The [isolated exercise](recovery-bundle-2026-10-07.md)
used `backups/recovery-bundles/arisha-1713a47-20261230/` and took 607.94 seconds.
The backup was 210.77 seconds old at the start of the restore.

The exercise verified the exact image, 163 files, database credentials, two
certificate pairs, 39 unchanged migrations, database roles, three artifacts
and two inventory workbooks. It removed its temporary resources. Production
was unchanged by the exercise. At 13:45 the private monitor and metrics
were healthy, FULL had reached generation 69420 and all public checks passed.
The Linux report is
`artifacts/releases/arisha-1713a47-recovery-20261230/exercise.json`,
SHA-256 `1149cf9d367613451016f732b222044bf6876bbe8680ed70cd0180a7d0244e57`.

### First scheduled backup restored

The 31 December 03:30 Moscow job captured the first daily backup of
`1713a47`. The isolated restore used `20261231T003014.514231Z.tar.gz.age`
and the exact image from that backup. The backup was 17 minutes 37 seconds
old when the exercise started. The check passed in 617.83 seconds.

The exercise verified 163 files, two certificate and key pairs, database
credentials, database role boundaries, three artifacts and two inventory
workbooks. Schema 39 stayed unchanged. The exercise removed its temporary
resources without contacting the vendor or modifying production.

The operator directory holds `scheduled-capture.json`, `scheduled-restore.log`
and `scheduled-restore.exit` (0). The report is
`artifacts/releases/arisha-1713a47-scheduled-recovery-20261231/exercise.json`,
SHA-256 `8f19d5b34fd81c9d785676a15c2c6d382d61f79f925b8a961924cbdb3447f8b8`.

Recovery after loss of the server and browser trust on a replacement host
still require a separate exercise. Follow the [recovery instructions](../../deploy/HARDENING.md#existing-installation-upgrade).
