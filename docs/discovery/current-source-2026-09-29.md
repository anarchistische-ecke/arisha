# Current source and binding review — 29 September 2026

Collected on `homeserver-ts` from `VzljotSp-DESKTOP-MRKCO91`, SQL Server
11.0.7001.0, with the separate `vzljot_operations_discovery` principal. The
application keeps its existing pilot account. The DBA applied the additional
`EquipTGK01.ID` read grant; the collector performed no source writes.

The accepted metadata capture ran 14:34:53–14:35:01 UTC. Private evidence lives
under `/home/appserver/vzljot-operations/artifacts/discovery/` on Linux only:

- `current-20260929-discovery-account-v3/`: original files and manifest.
- `current-intake-20260929-v3-normalized.json`: integrity, relationships and drift.
- `review-20260929/reconciliation.json`: workbook reconciliation.
- `review-20260929/bindings/review.html`: owner review, with 48 decision templates.

## Validation and differences

All five metadata queries succeeded. The bundle passes integrity and relationship
validation with no errors. All 630 module definitions are visible.

| Evidence | Rows |
| --- | ---: |
| Columns / index columns / foreign-key columns | 10,304 / 1,104 / 157 |
| Addresses / nodes | 40 / 386 |
| Devices / attachments | 2,246 / 2,269 |
| Schemes / scheme catalogue / device types | 385 / 95 / 352 |
| TGK01 selections / channel definitions | 85 / 907 |

The schema matches the retained September 22 baseline after documented metadata
normalization. Schema evidence fingerprint:
`497933aa6b39280ae46b9fc0b5b29b92aed249204865c39c783e7a7dd0af5b9b`.
Inventory comparison against the September 23 historical export finds one changed
device serial number and no other changes in comparable sections. Details remain
private on Linux. TGK01 was absent from that baseline, so parity is unknown.

The first capture exposed a collector assumption: `EquipTGK01.EquipID` is nullable
and not unique. The source primary key is `ID`. Query version 3 preserves all 85
rows, including one null device link and six repeated non-null link occurrences
beyond their first occurrence. Earlier evidence remains unchanged. Historical
packets lacking row IDs are explicitly incomparable for TGK01.

JDBC omits zero seconds in timestamps while the older collector includes them.
Comparison now canonicalizes only scheme datetime fields, preserving actual
timestamp changes and timezone presence. The 385 formatting differences do not
represent source changes.

## Workbook review

The September 22 workbook was reconciled against the fresh inventory without
editing the workbook or importing records. All headers are compatible. Of 1,060
rows, 408 contain primary content: 183 provisional matches and 225 unresolved
rows. Another 652 blank/helper rows remain explicit exclusions for review.

| Review category | Rows |
| --- | ---: |
| Provisional match | 183 |
| Address alias | 119 |
| Unmatched | 54 |
| Type differs only by hyphen | 32 |
| Type specificity | 10 |
| Duplicate workbook serial | 8 |
| Other ambiguity | 2 |
| Excluded | 652 |

The packet is bound to source, field-map and row hashes. No decisions were recorded.
Packet SHA-256: `f9adaa6ac983b3089e3a6d9327eed50a31d8e01670f067231e30e78a3372bf39`.
The workbook is older than the source capture, so temporal mismatch remains explicit.
The [30 September owner handoff](current-owner-review-2026-09-30.md) records the
current private review path, batch order and validation command.

## Remaining evidence

Metadata validity is not capability approval. Intake deliberately remains nonzero
because product/build identification, application-account permission review,
cross-query consistency and samples from eleven archive families are outstanding.
UUTE identities and channel/time/quality semantics still require explicit review.
No wider inventory polling scope or source writes were enabled by this capture.

Verification: 95 discovery tests passed, including actual TGK01 row keys, repeated
and null device links, legacy packet limitations, malformed legacy sections,
duplicate-key rejection and cross-driver timestamp comparisons.

Production stayed healthy. Linux backups retain the daily 03:30 Moscow schedule,
seven copies/seven days and a 2 GiB archive cap. Four encrypted archives totaled
223,583 bytes at verification. No current evidence or backup was copied to Mac.
