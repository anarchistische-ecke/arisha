# Channel, time and workbook discovery — 22 September 2026

The six-family counts below record this initial pass. The current catalogue and
fixture have since been expanded in the [eleven-family follow-up](expanded-hourly-coverage-2026-09-23.md).

This is a read-only discovery result, not an approved live adapter or import.
Source database: the isolated August 18 backup documented in
[restore evidence](backup-restore-2026-09-22.md). No Vzljot or Sheet data was changed.

## Channel and unit candidates

`archive-mapping-candidates.json` records 505 non-metadata columns from the six
reference-generator hourly archives. Of these, 414 have a nonblank/non-dash unit
label through the observed relationship `TableField.MeasureUnit → MeasureUnit.Id`.
The remaining columns include status codes and fields without usable unit labels;
none receives a guessed unit. Examples of catalogue labels: temperature `°C`,
mass `т`, pressure `МПа`, heat `Гкал`. These are source unit labels, not evidence
that conversions, channel semantics or all device configurations are approved.

| Archive family | Columns | With usable catalogue unit label |
| --- | ---: | ---: |
| SPT941_11 | 12 | 10 |
| SPT943_Full | 36 | 32 |
| SPT944 | 70 | 65 |
| VKT_7 | 90 | 42 |
| TV7 | 67 | 49 |
| TSRV_024M | 230 | 216 |

The broader private hourly catalogue contains 2,588 columns over 27 tables.
Additional device families are not yet mapped into the application.
`scheme-archive-candidates.json` resolves all 18 dynamic scheme archive names to
exact catalogue GUIDs (seven definitions). This identifies their definitions,
not approved device-channel mappings or operational UUTE bindings.

## Time evidence

Full-table grouping, rather than a handful of sampled rows, establishes:

| Family | SourceTime minute:second | Time minus SourceTime | Rows |
| --- | --- | ---: | ---: |
| SPT941_11 | 00:00 | −1 second | 210,768 |
| SPT943_Full | 00:00 | −1 second | 385,135 |
| SPT944 | 00:00 | −1 second | 148,205 |
| VKT_7 | 59:59 | 0 seconds | 1,486,488 |
| TV7 | 00:00 | +3,599 seconds | 153,728 |
| TV7 | 59:59 | 0 seconds | 12,439 |
| TSRV_024M | 59:59 | 0 seconds | 5,745 |

No duplicate `(EquipId, SourceTime)` groups were found in these six tables.
That does not establish a future uniqueness constraint or absence of gaps.
Native `TimeStamp` remains an opaque integer key; no Unix-epoch interpretation
was adopted. The owner confirmed Moscow device/Vzljot time (`Europe/Moscow`) on 22 September
2026. Start/end interval convention and behavior across configuration changes
still need review. Status-code documentation exists, but decoding was explicitly
deferred by the owner; raw status values remain uninterpreted. In particular, TV7 demonstrates that one timestamp transformation per
family cannot be inferred solely from its table name.

The candidate mapping records `Europe/Moscow` with owner-confirmation provenance,
keeps interval meaning and quality semantics unset, marks quality review deferred,
and marks every complete mapping unapproved. No runtime mapping was
installed and no source timestamp was silently rounded.

## Sanitized fixture

`backend/src/test/resources/discovery/sanitized-vzljot.json` contains 11 devices,
5 addresses, 9 nodes, 11 attachments, 9 metering schemes and 84 archive rows.
It includes an unattached device, multiple-attachment anomalies and dependent
scheme references, plus both TV7 time patterns.

The builder starts from six archive samples and anomaly cases, then includes
complete attachment sets and scheme dependencies for the selected nodes. It
renumbers IDs consistently, replaces entity labels and serials, shifts dates
relative to a year-2000 anchor per archive, omits source edit/version metadata,
and replaces nonzero floating-point measurements with deterministic values
while retaining sign/null/zero. Text channel values are redacted and integer
channel codes retained without interpretation. Catalogue type names and scheme
GUIDs are retained as public structural identifiers. Each sampled device/time
pattern contributes at most 12 rows.

This is a structure/edge-case fixture, not a production numerical golden fixture,
not an approved unit/quality mapping and not an application development seed.
Measurements cannot be used for report parity. It is intentionally not loaded by
the production or dev readings providers. The builder and tests live under
`tools/discovery/`.

## Workbook snapshot and reconciliation

A complete XLSX export was retrieved successfully using the workbook's export
endpoint after the earlier web-page retrieval failed. The retained original is
under ignored `artifacts/discovery/workbook-20260922/source.xlsx`.
SHA-256: `511e888fce56e89496fd7b65b463839e3977eb4ee3820750d85decf8ff23a72a`.
The source file was not edited. Only `Текущее состояние УУТЭ` is analyzed;
other workbook tabs are not baseline sources.

All 44 A:AR header positions match the field catalogue after whitespace
normalization and the explicitly variable date in column P. P now says
15.09.2026. There are 7,828 populated primary cells, 81 primary formula cells,
zero unmapped populated primary cells and 183 populated helper cells excluded
from import. Blank spacer J contains no populated primary cells. Formula text,
types, cached values and original coordinates are retained in private JSON;
formulas were not recalculated or treated as verified business calculations.

| Classification | Rows |
| --- | ---: |
| Provisional matched | 182 |
| Ambiguous | 163 |
| Unmatched | 55 |
| Duplicate calculator number in workbook | 8 |
| Excluded blank/helper-only primary rows | 652 |
| Total examined below header | 1,060 |

408 rows contain primary data. Every examined row receives a disposition; helper
cells do not create UUTEs. Matching is conservative: normalized exact serial,
one device, one attachment and scheme, no ended-scheme binding, exact normalized
address alias and no conflicting supplied calculator type. No fuzzy matching,
first-match duplicate resolution, leading-zero removal, inferred UUTE identity or
automatic import is performed. All eight duplicate rows (not just later copies)
are withheld. Scheme identity remains a proposal requiring business approval.

The 163 ambiguities consist of 119 uncorroborated address aliases, 42 calculator
type disagreements requiring alias review, and 2 non-unique device serials. The
55 unmatched rows have 40 missing calculator numbers and 15 absent exact serial
matches. These are reasons produced by the conservative matcher, not proof that
records are wrong. Case/whitespace normalization is used; punctuation and leading
zeroes remain significant. No Latin/Cyrillic confusable substitution is applied
without review.

The workbook is newer than the database snapshot, so even the 182 matches remain
unapproved. No stable IDs, status fields or sync events were written. A private
human-readable `review.md` and full `reconciliation.json` list source rows,
raw matching inputs, candidate IDs, dispositions and reasons.

## Verification and remaining decisions

Twelve discovery tests pass, covering original-DDL checks, duplicate/missing
identity, stale attachments, address disagreement, leading-zero preservation,
multiple schemes, unapproved match status and fixture dependency integrity.
The collection queries executed successfully against the read-only restore.
Artifact hashes are retained separately for mapping and workbook evidence.
This pass changes discovery tools/test resources/docs only; application tests
were not rerun because runtime application behavior was not changed.

Still required: confirm interval semantics, decode status codes when resumed, review channel
units against vendor definitions and desktop examples, map additional deployed
families, retain full numerical golden data privately, review ambiguous/duplicate
workbook rows, resolve the 34 placement anomalies using the correct destination,
compare against a current snapshot and obtain named owner approval. The current
collector and matcher are discovery tools, not production integration adapters.
