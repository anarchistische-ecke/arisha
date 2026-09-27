# Channel value coverage — 23 September 2026

The read-only scan counts null, non-null and numeric zero entries for every
non-metadata column in the eleven device Present_Hour archives. It covers the
same 2,586,133 stored rows and 830 columns as the previous mapping pass. Row and
device counts must agree with that retained evidence before results are written.

## Results

| Family | Entirely null columns | Partly null columns | Columns without nulls | Null cells, % |
| --- | ---: | ---: | ---: | ---: |
| SPT940 | 0 | 31 | 0 | 97.95 |
| SPT941_11 | 0 | 12 | 0 | 12.34 |
| SPT941_20 | 2 | 39 | 0 | 10.90 |
| SPT943_Full | 0 | 36 | 0 | 32.75 |
| SPT944 | 8 | 62 | 0 | 17.48 |
| VKT_7 | 20 | 70 | 0 | 77.40 |
| TV7 | 26 | 41 | 0 | 46.65 |
| TV7M | 31 | 11 | 58 | 31.52 |
| TSRV_024M | 68 | 9 | 153 | 29.57 |
| TSRV_026M | 0 | 56 | 0 | 55.87 |
| TSRV_043 | 0 | 97 | 0 | 5.91 |
| **Total columns** | **155** | **464** | **211** | — |

These classifications cover whole tables, not just selected samples. Per-channel
counts also distinguish devices whose observed rows are entirely null, partly
null or never null. The null-cell percentage is weighted by stored rows and all
non-metadata columns in that table; it is not a measurement-quality score.

Of 179,594,943 stored channel cells, 121,372,065 are null. Numeric cells include
16,156,139 zeros and 41,760,023 non-zero entries. The remaining 306,716 non-null
entries belong to non-numeric columns. Numeric includes raw integer codes as well
as floating columns; no measurement or status meaning is assigned by SQL type.
The four date and three binary columns are counted for occupancy only; their
zero/non-zero counts are null, not zero. No implicit conversion is performed.

In particular, the earlier hourly continuity result for SPT940 coexists with
97.95% null channel cells. Stored timestamp rows cannot be treated as evidence of
complete measurements. Entirely null columns might be inapplicable, unconfigured,
uncollected or otherwise unavailable; these counts cannot select an explanation.
A zero is retained as a stored numeric value and is not converted into missing
or bad quality. Non-null values are not automatically valid readings.

## Implementation and verification

`tools/discovery/profile_values.py` uses the fixed archive table list and the
existing read-only database guard. SQL computes counts per device without
selecting measurement values. Identifier quoting preserves source column names;
one expression per line avoids long sqlcmd input lines in wide archives.
The reducer checks count bounds and prevents null, zero and non-zero categories
from overlapping. Empty archives do not classify every channel as entirely null.

Private device aggregates are retained under
`artifacts/discovery/values-20260923/`. The manifest hashes both output files,
the input catalogue/profiles and the backup manifest, and records capture time.
The [published summary](channel-value-summary.json) contains aggregate counts and
column names, with no original device IDs, serials, identity names or readings.
Mappings and channel semantics remain explicitly unapproved.

All 31 discovery tests pass. Five added tests cover count partitioning, weighted
per-device reduction, zero-only versus entirely-null columns, empty inputs,
invalid aggregates, identifier quoting, non-numeric handling, wide query lines,
and reconciliation of published counts with the mapping catalogue. The full scan
completed against the isolated restore. The database container was stopped and
its volume retained. Application runtime code and integration flags are unchanged;
application suites were not rerun for this discovery-only increment.

## Next work

Use channel applicability and numerical report examples to define reviewed
channel mappings. Numerical parity still needs trustworthy reference outputs;
occupancy counts cannot supply them. Interval meanings and pending workbook
bindings/aliases remain unapproved. Status decoding remains deferred at the
owner's request. The future adapter must preserve absent rows, null channel
values and numeric zeros as separate cases.
