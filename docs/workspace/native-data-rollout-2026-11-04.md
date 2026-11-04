# Live read-only inventory and reviewed УУТЭ rollout

The owner explicitly approved this concrete rollout in the active chat. It was
applied on **5 November 2026 Moscow time** using the existing deployed V19 image;
no V20 issue code was released. Production now has **182 reviewed УУТЭ records**
and complete read-only Vzljot inventory. Source-local timestamps and calendar
dates remain unchanged; vendor and Google Sheets writes remain disabled.

## Applied rollout

- Scope/date approval is retained separately as
  `artifacts/discovery/native-handoff-20261104-v19/owner-approved-20261105.json`.
  The original DEFER template and packet remain unchanged.
- Process, system/user services and scheduler inspection found no separate legacy
  inventory writer. The authenticated FULL handoff atomically fences the in-app
  pilot topology publisher while retaining its reading refresh. Source/image,
  scope/date, technical retirement and actual V19/V18 FULL compatibility evidence
  were validated before registration.
- Handoff and first publication completed at `2026-11-04T21:18:42.277167+00:00`:
  40 addresses, 386 nodes, 2,247 devices, 2,269 attachments and 385 schemes;
  FULL owner epoch 1. Native scheduling stayed disabled during preview/backup/import
  to hold the actual publication pointer stable without inventing an owner epoch.
- All 182 unchanged mappings passed the authenticated live preview. Fourteen
  original input files were reproduced/preserved, then verified byte-for-byte
  inside encrypted recovery point `20261104T212505.374461Z.tar.gz.age`, including
  its backup manifest. Verification streamed decryption without extracting another
  plaintext copy to disk.
- Import committed at `2026-11-04T21:30:35.680820+00:00`, receipt
  `09b2eda4-c8b0-40a5-bf99-4c99dc003991`, plan SHA-256
  `838f8144cd898be393d76a9c05d3577968b4e9bf5b0d24fe5b826b8039c19ab9`.
  Pagination reconciles 182 unique reviewed records and 182 matching History events.
  The initial-import warning is gone. The one changed approval and unresolved rows
  were not imported; original reviewer/timestamps remain provenance.
- Scheduled native refresh is re-enabled and verified through later successful
  generations, retaining all 182 records and the 168 pilot reading rows. No source
  write was enabled and the application image remains `b63fb1da…` on V19.
- Fresh post-import encrypted backup is VERIFIED_LOCAL at
  `2026-11-04T21:38:24.121768+00:00`, archive
  `20261104T213742.596173Z.tar.gz.age`. The populated FULL restore exercise now **passes** in 443.89 seconds at
  `artifacts/releases/native-live-restore-20261105-r3/restore-verification.json`.
  It verifies the committed import against its preserved original files, trusted
  HTTPS, reading/selected XLSX exports, runtime roles, users, History, jobs/events,
  search and durable restart/artifact/receipt recovery, with production unchanged
  and owned resources removed. Its first attempts exposed old reading-marker and
  PILOT-only diagnostic assumptions; their failure evidence remains retained. The reading
  selector now uses the independent reading pointer and an actually retained
  device; a real synthetic PostgreSQL regression passes. The diagnostics exercise
  retains existing FULL rows while scoping faults to its own synthetic UUID.
- Final live verification at `2026-11-04T23:02:04.065639+00:00` observes generation
  82, fresh/error-free native refresh, FULL ACTIVE epoch 1, all approved inventory
  counts, 182 reviewed УУТЭ and 168 retained pilot readings. All **8,008 source
  cell values**, original reviewers/approval instants, reference profiles and 182
  outbox events reconcile. The corrected operator suite passes 338 tests.
- The updated standalone recovery source `fa2da297faffe98df12810680851aefbc773e7e8`
  passes full gate `20261104T231428Z-bigwork-verify-8143659fa4f6`: 401 backend tests
  with zero skips, 153 discovery, 338 operator, 135 frontend and 16 browser flows;
  576 committed source files and six static assets match the frozen gate.
- A fresh populated encrypted recovery point,
  `20261104T233454.650392Z.tar.gz.age`, is packaged with the exact V19 image and
  that verified tools source under `backups/recovery-bundles/full-inventory-20261105/`.
  All 25 required local runner files were matched to the source archive; only the
  recovery-bundle dependency declaration needed updating, with its prior file kept.
  The actual archived `bootstrap.py` passes in **489.12 seconds**, scope
  ISOLATED_BUNDLE_BOOTSTRAP, in
  `artifacts/releases/full-inventory-bundle-exercise-20261105/exercise.json`.
  It verifies one committed import and all preserved original files, retained
  native FULL controls, runtime permissions, HTTPS, users, History, jobs/events,
  search, reading/selected exports and durable restart/database/artifact recovery.
  Production is unchanged and all owned temporary resources are removed.
  Full replacement-host, reboot/support and broader business acceptance remain
  separate readiness requirements.


Private operator evidence is under
`artifacts/releases/native-live-rollout-20261105/` on Linux. Real source rows,
workbooks, plans, credentials and encrypted recovery material remain there.
The broader readiness plan, reading semantics, unresolved mappings, Sheet bridge,
issue delivery, source-write safeguards, reports and handover remain open.


## Original reviewed proposal

The complete read-only Vzljot topology would populate the local application cache:
**40 addresses, 386 nodes, 2,247 devices, 2,269 attachments and 385 schemes** in the
fresh capture. Scope includes hidden, excluded, unattached and multiply attached
objects, rather than silently filtering them. The current capture contains no
hidden nodes or excluded schemes, 12 unattached devices and 34 devices with
multiple attachments. Source-local timestamps remain available and their local
calendar date is displayed without timezone conversion.

The application would then import **182 unchanged, previously reviewed УУТЭ
reference mappings from the retained workbook**. The original 30 September
reviewer/time remains provenance. One earlier approval whose context changed,
225 unresolved content rows and 652 excluded workbook rows stay outside this
import. No new binding is inferred for those rows. Historical operational/issue
cells remain retained evidence; manual operational values are not silently filled
from them. This is not live Google Sheets synchronization.

Vzljot database writes and Google Sheets writes remain disabled. Pilot readings
remain available independently; FULL ownership fences the pilot's topology
publication so it cannot replace the complete cache with a one-device snapshot.
The native publisher uses the governed driver, owner epoch, permit/image/source
binding, bounded snapshots and pause controls. Before import, the actual plan
must be generated against the published pointer, previewed, its complete original
inputs preserved and included in a verified encrypted backup, then applied using
the current administrator's fresh reauthentication proof. Native refresh can be
paused around that operation to preserve the reviewed pointer.

## Verified technical evidence

- Current image `b63fb1da5b52bf1008577a796c0df9373efadfb32dc790e5baac01edd3982967`,
  source `0c0b1a95f218027e6b9a652a17b34a91d8b2bc9e`, schema V19, deployed at
  `2026-11-04T17:06:39.539205+00:00`. Authenticated login, dictionaries, History,
  role boundaries, TLS and all public static assets pass.
- Full verification: 401 backend tests, zero skips; 153 discovery, 337 operator,
  135 frontend and 16 browser workflows.
- Actual retained-data rehearsal imports/reconciles all 182 rows and original
  evidence, performs an operational edit, and retains data/audit/retry receipts
  through V18 fallback and V19 return (178.63 seconds, resources removed).
- Fresh encrypted deployed-image backup is VERIFIED_LOCAL at
  `2026-11-04T17:09:18.741014+00:00`. The actual archived bootstrap exercise passes
  in 441.05 seconds with production unchanged.
- The current V19/V18 FULL compatibility drill passes candidate, restart,
  fallback and return in 177.82 seconds. Its synthetic state is retained exactly,
  source calls were forbidden and owned resources were removed. Compatibility
  SHA-256: `56a4e3470f288a22054c063f092459eb025755ef42fb4446a9dfdb6192534955`.
- Fresh deployed-adapter capture at `2026-11-04T18:05:15.389750437Z` is
  VALIDATED_READ_ONLY and consistent. Five projections match fingerprint
  `711dcedd8a3335a58af86e7075c7a77f5463f83cf5c61b2c8f75773419dd3906`.
  Snapshot SHA-256:
  `1181fcdd1abcb9a18add788e535b1f96bf1277b3a9f2398137f578d5b27a83b9`.
  Date comparisons have zero mismatches. Separate full-identity revalidation
  again finds 182 unchanged approvals and one requiring review.

Private Linux records under `/home/appserver/vzljot-operations`:

- `artifacts/discovery/native-inventory-20261104-v19-review/`
- `artifacts/discovery/current-20261104-v19-review/`
- `artifacts/discovery/review-20261104-v19/`
- `artifacts/discovery/native-handoff-20261104-v19/`
- `artifacts/releases/operational-profiles-native-full-20261104/`
- `artifacts/releases/operational-profiles-bundle-exercise-20261104/`

The retained scope/date template remains DEFER; the separate explicit owner approval
above authorized this applied rollout. It does not accept reading/channel/quality
semantics, reporting parity or the full readiness plan. Tools do not authenticate
a reviewer or fabricate a signature.
