# Registry reference and verification filters — 2 October 2026

Address/UUTE now exposes ЖЭС and РСО; Device exposes type and next-verification
local-date bounds plus known/unknown date state. Reference fields match exact
case-insensitive values from the retained snapshot. They are bounded text inputs;
no unreviewed dictionary values or live source reads are inferred.

Enter reference/date values, then choose **Применить фильтры**. Editing a draft
leaves the current result alone until application. Applied filters combine with
search, placement/review state and ascending/descending sort. Changed filters
reset cursor paging and selected identities; changing sort retains selection.
**Сбросить фильтры** clears search/reference/date/placement/review filters and
selection and returns to page one, retaining personal layout and sort.

The date range is inclusive and applies to `next_verification_date`. An omitted
bound is open. A range excludes records with unknown dates; **Дата неизвестна**
selects null dates and clears/disables the date inputs. **Дата известна** selects
non-null dates and may combine with bounds. No date timezone conversion, inferred
expiry or zero-date placeholder is introduced.

Both `GET /devices` and filtered `GET /devices/export.xlsx` accept
`verificationFrom`, `verificationTo` (ISO dates, years 0001–9999), and
`verificationState=DATED|MISSING`. Invalid calendar dates, reversed ranges, unknown
states and MISSING combined with a bound return 422 / `INVALID_VERIFICATION_FILTER`
before inventory queries. List/count/cursor pages and XLSX use the same predicate;
the workbook includes every matching active record in one repeatable-read snapshot,
not only the visible page. Exact selected-ID exports keep their existing semantics.

Saved views store only applied ЖЭС/РСО or type/date filters, validate resource-specific
keys and calendar/range rules, and restore both controls and query state. Older
views omit these fields and restore empty filters. The OpenAPI contract/generated
frontend types include the new fields. No database migration or source permission
change is required; the broader inventory publisher remains fixture-only.

The full Sheet-compatible frozen №/ЖЭС/РСО/address/UUTE identity block and collapsible
column groups remain the next workspace increment. The list projection still needs
additional reviewed reference fields before that layout can be complete. Operational
state/communication/action/result groups depend on their respective modules;
this filter increment does not claim their implementation or Phase 1 acceptance.

## Verification

Real disposable PostgreSQL tests cover inclusive/open bounds, null-date partition,
type/reference intersections, counts and both cursor directions, HTTP validation
on list/export, and workbook row/date reconciliation. Frontend tests cover draft
application, selection/paging reset, export parameters, unknown-date controls and
restoration/clearing of saved filters. The browser exercises both registries and
a real saved-view/date-filtered download. Release evidence is recorded in the
current plan and deployment record.
