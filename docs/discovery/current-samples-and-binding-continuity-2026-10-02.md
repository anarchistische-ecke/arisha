# Current samples and binding continuity — 2 October 2026

Status: **current evidence collected and technically checked; wider capability approval remains open**.
This continues work package 2 after the production read grants were applied.
The [aggregate summary](current-evidence-summary-2026-10-02.json) retains current
hashes and counts. Source rows, the workbook and the review remain private on Linux.

## Current archive samples

The extended JDBC collector accepts a private `--samples-file` with one to three
explicit equipment IDs per fixed archive. It verifies owners against the new
inventory, derives columns from the reviewed source scope, requires an enabled
unfiltered `(EquipId, TimeStamp, ...)` index, and reads at most 36 lowest plus
36 highest stored keys per owner. Decimal strings, nulls, zeros and raw timestamp
and quality fields are retained. Successful reads do not interpret their meaning.

Selection uses current exact device-type names and indexed archive-presence
corroboration. SPT940 retains the existing Equip 413 pilot. For other families,
the lowest matching current device ID with archive evidence was selected as a
technical sample. This is one-device evidence, not statistical coverage or
approval of a production mapping. Selection and rationale remain under
`artifacts/discovery/archive-selection-20261002/` on `homeserver-ts`.

Collection ran at 01:07:49–01:09:18 Moscow on 2 October
(22:07:49–22:09:18 UTC on 1 October). All eleven Present_Hour families returned
72 rows each: **792 total**, with one selected device per family. All metadata
datasets also succeeded. Integrity and relationships pass with zero schema
changes; identity/schema bytes match the earlier 2 October capture. The schema
evidence fingerprint remains
`497933aa6b39280ae46b9fc0b5b29b92aed249204865c39c783e7a7dd0af5b9b`.

Private bundle: `artifacts/discovery/current-20261002-with-hourly-samples/`.
Manifest SHA-256: `16930d9bcac671ccd6ea795474fbafdf3dcf05d504a5fe302bbb780c4f0fe2b5`.
Readings SHA-256: `b84cb3698fa7d56df456a3301fe1fd089d796f19c0f30848ba42edfb13a1a239`.
The adjacent intake is valid with no errors. Its nonzero exit records product/build,
cross-query consistency and its original account-review flag. Separate actual-login
verification already completes the operational access step; capture flags are
not rewritten. Query and selection hashes are retained. No source writes or
vendor-procedure execution were performed.

## Original owner decisions revalidated

`revalidate_bindings.py` validates the original packet/decisions and workbook/
field-map hashes, reconstructs the original reconciliation from its retained
cell export, and compares new identities. A replay mismatch stops processing.
It checks candidate evidence and the complete selected device/type, attachment,
node, address ancestry, scheme and catalogue context. Duplicate serials,
additional attachments, ended schemes or changed context require review.
Original decisions, reviewers, timestamps and hashes are preserved; the tool
creates continuity evidence, not new approvals or imports.

**All 183 approved matches remain unchanged and unambiguous.** No reconciliation
row changed despite the unrelated added device. The 225 unresolved content rows
and 652 evidence-row exclusions remain pending. The workbook is still the
22 September export.

Current private review:
`artifacts/discovery/review-20261002-revalidation/bindings/review.html`.
Current packet SHA-256:
`e930776f2dad7e5bbc749ee49deb54d2e440447bbb4b8cee756742dfa597e250`.
Revalidation SHA-256:
`75f24cdf0b2f5da0e825c520cb95128c87c776f9634e8137f1da1d4dd26aa65c`.
The original September packet and owner decisions remain separate. New review
batches must use current packet hashes; the HTML and templates stay private.

## Verification and remaining decisions

**126 discovery tests pass on both Mac and homeserver-ts.** Regressions cover
unrelated additions, new ambiguities, changed source context, missing identities,
cached formulas, stale hashes, original/output preservation, explicit sample IDs,
unknown owners, row bounds, wrong columns, unavailable archives and provenance.
The production SQL Server executed all indexed selection and bounded sample
queries through certificate-validated JDBC.

Next: channel/unit/time/interval review with these samples and desktop/vendor
examples, the 225 UUTE rows, product/build and consistency evidence, field
ownership, deployed generator provenance and numerical golden outputs. Phase 0
and department-wide ingestion remain open; runtime still publishes its existing pilot.
