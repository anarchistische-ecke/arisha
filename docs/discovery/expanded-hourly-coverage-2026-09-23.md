# Expanded hourly archive coverage — 23 September 2026

The discovery collector now covers all eleven device `Present_Hour` families
present in the restored schema. This extends the six-family pass; it does not
approve a live readings adapter. Moscow timezone remains owner-confirmed, while
interval semantics and quality decoding remain unapproved/deferred respectively.
The same August 18 backup is the source; this is not a newer production snapshot.

## Additional families

| Family | Archive rows | Devices with rows | Channel columns | Usable unit labels | SourceTime pattern | Time − SourceTime |
| --- | ---: | ---: | ---: | ---: | --- | --- |
| SPT940 | 158,567 | 17 | 31 | 28 | exact hour | −1 second |
| SPT941_20 | 474 | 2 | 41 | 38 | exact hour | −1 second |
| TV7M | 5,823 | 2 | 100 | 64 | exact hour | +3,599 seconds |
| TSRV_026M | 18,270 | 7 | 56 | 52 | `:59:59` | 0 seconds |
| TSRV_043 | 491 | 3 | 97 | 95 | `:59:59` | 0 seconds |

Counts, timestamp-pattern distributions and duplicate SourceTime checks use all
rows in each listed table, not only the fixture samples. No duplicate
`(EquipId, SourceTime)` groups were found in any of the eleven tables.
The latest source timestamps in several of these tables predate the backup
substantially; existence of a table or registered device does not imply recent
readings or complete coverage. TSRV-033/034 has Day/Month archives only in the
captured schema; it must not be routed to another device's hourly table.

## Candidate catalogue and fixture

`archive-mapping-candidates.json` now contains eleven candidates and 830
non-metadata channel columns. Of these, 691 have usable catalogue unit labels.
Labels come from the restored TableField/MeasureUnit relationship. Missing units
remain null/unresolved; no unit, quality interpretation or approval is inferred
from a column name. Full-table coverage counts/time bounds are retained per
candidate, separately from the sampled type labels.

`tools/discovery/publish_mapping.py` reproduces this metadata-only catalogue
from private collected evidence and the source backup manifest. It does not
publish sampled values, source device IDs, serials or names. It rejects duplicate
channel/unit joins, preserves missing unit/owner evidence and keeps all mappings
unapproved. Sampled device types are not a complete device compatibility allowlist.

The expanded sanitized structural fixture now contains 16 devices, 9 addresses,
14 nodes, 16 attachments, 14 schemes and 144 archive rows across eleven families.
It retains the single-/multiple-/no-attachment cases and both TV7 regimes. The
separate 30-pair TV7 transition fixture remains unchanged. Entity labels and
serials are replaced, dates shifted and floating measurements masked; these
fixtures are not numerical report goldens or runtime development seeds.

## Verification and remaining work

All 21 discovery tests pass, including three new publication checks for private
sample exclusion, explicit missing metadata, and duplicate catalogue joins.
The expanded read-only collection completed against the isolated restore. No
application runtime code or external integration flag changed, so application
suites were not rerun. The database container is stopped after collection; its
volume and private evidence under `artifacts/discovery/mapping-20260923/` are
retained with hashes.

Remaining: verify interval interpretation with vendor/desktop examples; perform
per-device coverage and gap analysis before defining support; collect numerical
goldens privately; review pending workbook identities/aliases; and map daily,
monthly and dynamic scheme readings if included in the approved v1 capability.
Status-code interpretation stays deferred as requested. The 226 unresolved
workbook rows and 182 provisional matches remain unchanged by this increment.
