# TV7 interval transitions and workbook exception review

Read-only follow-up, 22 September 2026. Source: the retained August backup and
September workbook snapshot. Moscow timezone remains owner-confirmed; status
code decoding remains deferred. No runtime mappings or approved bindings changed.

## TV7 findings

All eight devices with `Table_TV7_Present_Hour` rows have both timestamp regimes
within their own history. There are 30 switches, with 2–8 switches per device.
This is not simply a distinction between two groups of devices.

| Change | Transitions | SourceTime increment | Time increment |
| --- | ---: | ---: | ---: |
| Hour start to `:59:59` | 15 | 7,199 seconds | 3,600 seconds |
| `:59:59` to hour start | 15 | 1 second | 3,600 seconds |

At all these transitions the integer key increments by 3,600. Elsewhere, the
key can advance by 90,000 or 262,800 while both date columns advance by only
3,600 seconds. Therefore the integer key must not be treated as elapsed Unix
seconds. No duplicate `(EquipId, Time)` groups were found in this table.

The Natural table has `Time` but no `SourceTime` column. Joining Natural and
Present by `(EquipId, TimeStamp)` yields 155,194 rows:

- Natural `Time` equals Present `SourceTime` in every joined row.
- Present `Time` is 3,599 seconds later in 153,728 rows.
- The two `Time` values are equal in 1,466 rows.

There are 166,167 Present rows overall; the comparison does not establish the
origin of the 10,973 rows without a Natural counterpart. The data supports a
candidate interpretation of Present `Time` as a consistently aligned interval
end for TV7, but this remains an inference requiring vendor/desktop validation.
It does not authorize a global change to the other archive families.

Adapter requirements established by this evidence:

1. Preserve raw `TimeStamp`, `SourceTime` and `Time` separately in diagnostic data.
2. Select interval policy using reviewed evidence, not column naming or a fixed
   one-hour rounding rule.
3. Do not identify missing hours solely from SourceTime increments in TV7.
4. Do not assign an epoch to the opaque integer key based on its typical delta.
5. Retain regime-switch cases in adapter regression coverage before enabling it.

`backend/src/test/resources/discovery/tv7-transition-pairs.json` contains all 30
observed transitions with device aliases and dates shifted independently per pair.
Relative offsets are retained and `intervalApproved` is false. It is structural
evidence, not a numerical or chronological production fixture. Its tests verify
the two different SourceTime gaps, consistent Time gaps, preserved deltas and
removal of original device IDs.

## Workbook exceptions

The initial reconciliation classifications are unchanged. The private offline
review page at `artifacts/discovery/workbook-20260922/review.html` makes the 226
non-matched primary rows inspectable with category and text filters. It displays
source row/address aliases/calculator number/type beside actual candidate device,
node and scheme information. Filtering is local; there are no import, mutation or
approval controls. The original workbook and baseline JSON remain unchanged.

| Review group | Rows | Next review action |
| --- | ---: | --- |
| Address alias differences | 119 | Compare workbook F/G/H/K aliases with node/address labels; none resolves through punctuation-only normalization |
| Missing or absent exact serial | 55 | 40 rows lack calculator numbers; 15 have no exact serial match in the older backup |
| Type differs only by hyphen | 32 | Review explicit aliases; the hyphen test does not silently change matching rules |
| Type omits model/circuit detail | 10 | Seven use `вкт`; three use СПТ943 without ТВ1+ТВ2 specificity |
| Repeated workbook calculator number | 8 | Review all copies and decide whether rows are duplicates or represent distinct business UUTEs |
| Non-unique source device serial | 2 | Review candidate devices and relationships; never select the first match |

The 32 hyphen-only cases comprise СПТ-943 ТВ1+ТВ2 (11), ТВ-7 (8), СПТ-944 (7)
and СПТ-941.11 (6). These are evidence-backed review groups, not approved aliases.
Even accepting a type alias would not automatically resolve any other address,
scheme, attachment or snapshot-age concern on that row.

The review generator HTML-escapes source text. Tests cover escaping, distinctions
between hyphen variation and missing model detail, conservative punctuation keys,
and the invariant that an exception remains unapproved after enrichment.

## Verification and operation

All 18 discovery tests pass. SQL checks ran against the isolated read-only restore.
A first Natural/Present comparison failed because Natural has no SourceTime;
the query was corrected against captured metadata and then completed successfully.
The failed SELECT did not change source data. No production application code or
external integration flag changed, so application suites were not rerun.
The offline review page has automated content/escaping coverage; browser visual
review remains outstanding.

Private raw evidence: `artifacts/discovery/intervals-20260922/tv7-interval-evidence.json`.
Collection and fixture sanitization are reproducible with
`tools/discovery/investigate_intervals.py`; review generation uses
`tools/discovery/review_exceptions.py`. The SQL container is stopped after discovery
and its read-only database/volume retained.

Next: validate the TV7 interval-end interpretation against vendor/desktop evidence,
review the proposed type aliases and unresolved identities, then extend the
readings adapter using confirmed policies. Status decoding stays deferred.
