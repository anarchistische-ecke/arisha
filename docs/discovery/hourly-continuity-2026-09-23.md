# Per-device hourly continuity — 23 September 2026

The read-only scan covers all 2,586,133 rows in eleven device Present_Hour tables
from the retained August 18 backup. There are 296 device/table histories and
2,585,837 adjacent pairs, ordered by each device's opaque TimeStamp key. This
ordering does not interpret the key as epoch seconds. Timezone is Europe/Moscow,
as confirmed by the owner. Interval meaning remains unapproved.

## Findings

| Family | Histories with rows | Registered devices of observed types without rows | Candidate gap pairs | Candidate missing hourly slots |
| --- | ---: | ---: | ---: | ---: |
| SPT940 | 17 | 1 | 0 | 0 |
| SPT941_11 | 18 | 1 | 0 | 0 |
| SPT941_20 | 2 | 3 | 0 | 0 |
| SPT943_Full | 43 | 12 | 0 | 0 |
| SPT944 | 8 | 1 | 0 | 0 |
| VKT_7 | 186 | 58 | 0 | 0 |
| TV7 | 8 | 1 | 0 | 0 |
| TV7M | 2 | 1 | 0 | 0 |
| TSRV_024M | 2 | 2 | 0 | 0 |
| TSRV_026M | 7 | 8 | 5 | 27,815 |
| TSRV_043 | 3 | 2 | 1 | 3,748 |

Five TSRV-026M discontinuities affect three devices; one TSRV-043 discontinuity
affects one device. The missing-slot totals assume that Time represents consecutive
hourly observations. They are evidence for review, not a finding of verified data
loss. No slots are inferred before a device's first row or after its last row.

Thirty TV7 pairs have SourceTime deltas of 1 or 7,199 seconds while Time advances
by exactly 3,600 seconds. These remain separate source-convention discontinuities,
not missing hourly slots. All other pairs in the scan have hourly Time increments
apart from the six candidate gaps above. No null SourceTime/Time values,
non-increasing Time pairs, non-whole-hour Time increments, or missing Equip owners
were found. Continuous timestamp rows do **not** establish non-null channel values,
valid measurements, or acceptable quality; status decoding remains deferred.

Ninety registered devices of the types observed in these archives have no rows in
the corresponding table. The comparison uses full-table owner/type relationships,
not the previous bounded sample. It does not prove that these devices should have
readings, were commissioned during the observed period, or are supported by a
future adapter. Registration and archives describe the older backup, not current
production. Type labels are evidence, not a routing allowlist.

## Implementation and retained evidence

`tools/discovery/profile_coverage.py` enforces the existing restored-database
read-only guard and uses the fixed eleven-table list. It stores per-device bounds,
row/null counts, grouped Time/SourceTime deltas and up to 100 discontinuity examples
per table in ignored private artifacts. Every row after the first per device must
be accounted for by the pair histogram. Millisecond differences preserve fractional
seconds; unknown, backwards and non-hourly cases cannot become missing-slot counts.

The published [aggregate JSON](hourly-continuity-summary.json) excludes source
identities and includes the backup SHA-256. The sanitized fixture at
`backend/src/test/resources/discovery/hourly-continuity-pairs.json` retains all
36 observed discontinuity pairs (30 TV7, six TSRV), replaces device IDs with
per-table tokens and shifts dates per pair. It retains relative deltas, not
cross-device dates or identities. Neither artifact approves interval mappings.

Private files and their hashes are retained in
`artifacts/discovery/coverage-20260923/`; the manifest also hashes the identity
snapshot and source-backup manifest used. The local SQL Server container is
stopped after collection and its restored volume retained.

All 26 discovery tests pass. Five new checks cover timestamp switches, fractional
and backwards time, nulls, empty histories, inventory comparison, pair accounting,
and reconciliation of the 36 sanitized pairs with full-scan totals. Application
code and integration flags were not changed; application suites were not rerun.

Next: channel-level null/value coverage and numerical reconciliation evidence;
verify interval meaning with vendor/desktop examples before activating a readings
adapter. Pending workbook bindings/aliases still require review. Status-code
interpretation stays deferred at the owner's request.
