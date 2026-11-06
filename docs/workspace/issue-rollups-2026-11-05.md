# Read-only issue summaries and linked registers — 5 November 2026

This work is merged into main. The [6 November release record](native-image-upgrade-2026-11-06.md)
contains the final candidate and supersedes the early remaining-release statements
below. Live production uses V20 after guarded populated recovery and deployment;
all 182 reviewed details and summaries reconcile. No retained workbook
operational/issue cell is promoted by these reads.

## Summary contract

`GET /api/v1/issues/rollups?entityType=UUTE|DEVICE&ids=<comma-separated UUIDs>`
requires `inventory.read` and accepts 1–100 distinct existing records. Unknown
records reject the entire batch. Three bounded bulk queries share a read-only,
repeatable snapshot; query count does not grow with the number of displayed rows.
The response preserves request order and reports exact total/open/resolved/
cancelled counts, overdue work, highest active priority and earliest active due date.
Overdue uses the Moscow calendar; resolved/cancelled work is excluded.

УУТЭ summaries include all its issues, including those linked to a specific device.
Device summaries include only issues explicitly linked to that device. General
УУТЭ work is not inferred onto every attached device, and historical issue links
are not silently moved when source attachments change.

Text previews cover at most five active issues, ordered by priority, due date,
creation time and UUID. Individual long values have visible ellipses; exact counts
and an explicit more-records flag remain available. The latest resolved result is
returned separately. The verification/work-result preview can include that result
with an explicit resolved/date prefix; it never becomes an active fault. Reopening
removes the current resolution projection while immutable History retains it.
Retired procurement codes retain their current labels.

The seven УУТЭ display fields correspond to the issue fields in W and AD:AI:
fault summary, required action, work/verification result, material requirement,
equipment/quantity, procurement and planned/actual work dates. Source calendar
dates are not reinterpreted; these previews use structured issue values. They do
not update an operational profile, source reference, Sheet cell or History row.

## SPA

Both registers show issue counts and links to a prefiltered issue list. УУТЭ has
a collapsible read-only issue column group; mandatory identity columns keep their
protected order/width. Personal views can retain the new column/group settings.
Both cards have a related-issues section with explicit scope, a bounded active
preview and the latest resolution. Card links warn before discarding an operational
draft. Register button clicks/keyboard activation do not open/select the parent row.

A single batch fetch covers each visible register page. Reordering columns does
not refetch summaries. Requests are bounded, cancelled on scope changes/unmount,
and late results cannot replace the current page. Invalid/failed data is shown as
unavailable, never as a fabricated zero; navigation remains available on failure.
The prefiltered issue list explains its scope and has an explicit reset action.

## Verification

The focused PostgreSQL suite passes 57 tests including six rollup scenarios:
counts across actual issue creation/transitions, bounded priority previews,
Moscow-date boundaries, retired labels, device/UUTE distinction, historical links,
resolution/reopening, whole-batch validation, order and HTTP/service permissions.
The personal-view settings checks also pass after adding the issue group.
All 157 frontend tests pass, including transport cancellation/timeout/invalid-data
handling, read-only registry fields and scoped navigation without row activation.

All 17 real-backend Chromium workflows pass in the fresh synthetic browser exercise
`artifacts/verification/issue-browser-7d71f53182/`. The extended issue flow creates
explicit-device and general УУТЭ work, verifies independent counts, follows a row
link by keyboard, checks filtering/reset and device-card scope, resolves/reopens
work and reconciles the resulting summaries. The related-card screenshot was
inspected after correcting the inherited dense label layout. Production is unchanged
and the exercise removes its owned resources. The final source
`422ad608f8e63c853d29d6da14625fdf4658b572` now passes full gate
`20261105T013550Z-bigwork-verify-ae04e78759bd`: **434 backend tests without skips**,
153 discovery, 338 operator, **157 frontend tests and all 17 browser workflows**,
with runtime roles, API generation, lint, package checks and source MATCH. The 608
source files and six static assets match the frozen evidence.

Linux candidate `artifacts/releases/issues-candidate-20261105/` is
BUILT_VERIFIED_NOT_DEPLOYED, image
`sha256:0b821be7a8fbb84a9d06d15911a8f99c17747e4cf833b61bdeab66df86b22a37`,
application JAR SHA-256
`40144bb28b62d6a2a61325d46994baa2f8b0ae4491e7ee14c3b81c634bb05da0`.
It was built, inspected and saved from the exact verified source envelope. The
live runtime remains the V19 `b63fb1da…` image; no production schema/data changed.

## Remaining delivery

Representative issue/read/write load, V20 image/native permit compatibility and
populated image fallback/recovery remain before release. Existing full-schema
export/report parity, reviewed baseline issue normalization, Sheets coexistence,
guarded source commands and full-host/business acceptance remain in the readiness
plan; this summary UI does not claim those deliverables are complete.
