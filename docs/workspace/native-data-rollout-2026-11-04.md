# Proposed live read-only inventory and reviewed УУТЭ rollout

The V19 application is deployed and verified. This proposal is prepared for the
owner's scope/date decision; it has not been applied. Production still has the
one-device pilot and zero business УУТЭ records.

## Concrete effect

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

The scope/date decision template remains DEFER. Hash-bound scope approval is a
separate owner decision from the earlier identity matches; it does not accept
reading/channel/quality semantics, reporting parity or the full readiness plan.
No reviewer signature or new owner decision is fabricated by these tools.
