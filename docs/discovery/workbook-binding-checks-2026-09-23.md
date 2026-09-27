# Workbook binding checks — 23 September 2026

The reconciliation tool now identifies repeated workbook serials before checking
whether the serial exists in the backup. Previously, repetitions without a source
match were classified only as unmatched, concealing the duplicate condition.
Every repeated occurrence is now marked duplicate, retains the no-source-match
reason when applicable, and lists all participating source row numbers.

Candidate evidence now retains every matching device's attachment IDs and every
scheme on the candidate nodes, including ambiguous and duplicate rows. No winner
is selected. A provisional unique match additionally requires the scheme's
NodeEquipId to equal the device's sole attachment ID. Sharing a node with a scheme
is insufficient. Missing scheme attachment evidence, another device's scheme,
or missing source node/address evidence remains ambiguous.

These checks implement the distinction between node, device attachment and
measurement scheme. They do not sever stale attachments or select a new current
location. All multiple-attachment cases still require an explicitly reviewed
binding, consistent with the owner's reassignment requirement.

## Retained workbook recheck

The existing XLSX was opened read-only with formulas and cached values retained
separately. It was not recalculated, modified or re-exported. Its SHA-256 remains
`511e888fce56e89496fd7b65b463839e3977eb4ee3820750d85decf8ff23a72a`.
The same A:AR primary range and AS:AZ helper exclusion were used, and all expected
headers remain compatible. The identity snapshot is now hashed in the report.

The corrected edge cases did not change this snapshot's dispositions or reasons:

| Disposition | Rows |
| --- | ---: |
| Provisional match, unapproved | 182 |
| Ambiguous | 163 |
| Unmatched | 55 |
| Duplicate | 8 |
| Excluded blank/helper-only rows | 652 |

All 1,060 rows remain accounted for. The 408 primary-content rows contain 7,828
populated primary cells, including 81 formulas; no populated primary cells are
unmapped. All eight duplicate rows now list their related source rows. The 226
unresolved rows retain the existing category totals: 119 address reviews, 55
unmatched, eight duplicates, 32 hyphen-only type reviews, ten type-specificity
reviews and two other ambiguous serial matches.

The private exception page now displays device attachment IDs, scheme-to-attachment
links and duplicate row references. Missing nodes are shown explicitly instead
of crashing review generation. Source text remains HTML-escaped. The refreshed
page is verified through render-content tests; it has not received a new browser
visual review. No binding was approved and no workbook, Sheet or Vzljot record
was changed.

## Verification and evidence

All 58 discovery tests pass. Five new tests cover duplicates absent from the
backup, another/missing scheme attachment, missing node/address evidence,
complete candidate evidence across duplicates, and review rendering of missing
nodes and differing attachment IDs.

Private refreshed outputs are under `artifacts/discovery/workbook-20260923/`.
The manifest hashes the unchanged XLSX, identity input, field map, reconciliation
and review scripts, and generated JSON/HTML. The previous pass remains retained
separately. No SQL Server container was needed for this recheck.

The newer workbook/older backup mismatch remains unresolved. Owner review of
addresses, type aliases and ambiguous identities is still required before any
import. Stronger candidate checks do not replace that review or establish current
production state.
