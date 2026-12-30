# Google Sheets edit capture in staging

The edit trigger records observations in a copied workbook. The staging intake
keeps the event-log checkpoint and classifies each observation against the
application's current version. An administrator can review flagged observations
and the current application field values. A separate staging switch enables
audited decisions through the journal and API. A read-only sample comparison
reports differences between managed Sheet cells and application values.

## Inspect a trial copy

Before capture is configured, inspect the tab list and the four application
columns. The command accepts the approved copy and the numeric ID of
`Текущее состояние УУТЭ`. Supply a short-lived read-only token on standard
input. No Google write is performed.

```sh
python3 tools/sheets/inspect_staging_copy.py \
  --staging-workbook-id STAGING_WORKBOOK_ID \
  --uute-tab-id NUMERIC_TAB_ID \
  --output /private/staging-inspection.json < /private/staging-google-access-token
```

The scanner checks the entire grid in batches of at most 500 rows, up to
100,000 rows. If the grid ends before BA, it reads metadata only. The
private report contains dimensions, tab and header status, and counts of
valid bindings, malformed rows and repeated IDs. Empty lines do not count
as bindings. Formulas cannot supply an ID or a version.

Exit code 2 means `REVIEW_REQUIRED`. Check the headings, missing tabs,
duplicate IDs and invalid rows before continuing. An empty copy with no
bindings also needs review. Exit code 1 indicates a failed inspection.
Exit code 0 means `STRUCTURE_PRESENT`. A protection audit, reviewed row
identities and an ordinary-editor exercise are still required.

## Prepare the staging workbook

1. Copy the workbook into the approved staging location. Record the copy's
   spreadsheet ID and the numeric tab IDs from the URLs. Use reviewed UUID
   and version pairs on the edited rows. Write them as literal values. Protect
   these columns and the reference or computed columns from ordinary editors.
   For УУТЭ, hide and protect `BA:BD`. Set the four headings to
   `_app_uute_id`, `_app_version`, `_app_sync_status` and `_app_projected_at`.
   Preserve the existing columns through AZ. For the `Issues` tab, use dedicated columns with headings
   `_app_issue_id` and `_app_version`.
2. Add a new `_sync_events` tab in the copy. Add the headings from
   `SHEET_EDIT_EVENT_HEADERS` in `tools/sheets/edit_events.js` across
   `A1:Q1`. Hide the tab and protect the whole tab without unprotected
   ranges. Limit editors of this tab to the designated trigger owner and
   authorized support accounts.
3. In the staging workbook's bound Apps Script project, add
   `edit_events.js` and `capture.js` as script files and apply the
   `tools/sheets/appsscript.json` manifest. The trigger uses the Advanced
   Sheets service to append literal values with `RAW` input. This preserves
   blank strings, leading zeroes and formula text.
4. Set the script property `ARISHA_SHEET_CAPTURE_CONFIG` to a JSON object
   with the staging workbook ID, event tab ID and approved editable columns.
   Use the actual staging headers. The trigger validates stable-column
   headings and the selected fields before reading a changed row.
5. Run `installArishaSheetCapture` under the designated workbook owner
   account and authorize the project. The script records the installed trigger
   ID. Subsequent edits must match that ID and the configured workbook and
   tab. Disable capture by deleting the installed trigger or clearing the
   `ARISHA_SHEET_CAPTURE_TRIGGER` script property.

The following staging configuration captures only column T. Replace the
example identifiers and review the managed columns before installation.

```json
{
  "mode": "STAGING",
  "workbookId": "replace-with-staging-workbook-id",
  "eventTabId": 12345,
  "captureActorEmail": false,
  "tabs": [
    {
      "id": 0,
      "kind": "UUTE",
      "layout": "uute-sheet-google-2026-11-v2",
      "recordIdColumn": 53,
      "versionColumn": 54,
      "fields": {
        "20": { "code": "accessNotes", "header": "Домофон/доступ" }
      }
    }
  ]
}
```

Select `uute-sheet-baseline-v1` for the original 44-column layout. The
November layout accounts for the inserted column X. If column Q is included,
set its configured header to `NUMERIC_TALLY` and the trigger will verify a
numeric count in the workbook. An `ISSUE` entry may select existing editable
issue fields. It uses its own tab ID, stable ID/version columns and exact
headings. Actor email collection defaults to the example's disabled setting.
Enable it only for an authorized identity mapping.

### December trial layout

For the 46-column trial grid use `uute-sheet-google-2026-12-v3` explicitly.
Never reuse the example's column T for access notes on this layout. It now
holds lighting notes. Verify the actual headings before selecting fields.

| December columns | Staging use |
| --- | --- |
| F, G, H | Work principle, heat supply source, operational state |
| N, O, P | Access notes, team keys and on-site keys |
| S, T | Sanitary and lighting notes |
| U, V, W | Signal label, signal value and communication state |
| AD through AK | Readiness, project state and commissioning fields |
| X through AC | Protected issue summaries |
| A through E, I through M, Q through R, AL through AT | Protected references, formulas, separators and fields awaiting clarification |

The short label in B, separate fault notes in I and J, numeric heading in K,
and the values in R do not establish the old field meanings. Keep them
protected. Leave AL formulas intact. This layout is for staging capture and
comparison only. The baseline import versions and identity evidence are
unchanged. A row needs its approved UUID and current version before any
observation can be considered for an application change.

## Check staging behavior

Run the protection audit on the copied workbook before the ordinary-editor
exercise. Give the audit a short-lived `spreadsheets.readonly` token for the
workbook owner or another authorized editor who can inspect protection
editors. Put the reviewed `users` and `groups` address arrays in an
owner-only JSON file. This is the allowlist for the protected areas.

```sh
python3 tools/sheets/audit_staging_protections.py \
  --staging-workbook-id STAGING_WORKBOOK_ID \
  --capture-config /private/staging-capture-config.json \
  --approved-editors /private/staging-protection-editors.json \
  --output /private/staging-protection-report.json \
  < /private/staging-google-access-token
```

The audit reads protection metadata for the copied workbook. It checks
the current grid of each configured tab for hard protection of managed
headers, stable identity and version columns, and UUTE reference and
rollup columns, including `BA:BD`. List other reviewed read-only columns
as one-based numbers in `additionalProtectedColumns` on the relevant
configuration entry. The audit also flags hard ranges covering editable
data rows and requires a hidden, fully protected event tab. A warning-only
range supplies no hard coverage. If Google withholds the editor list,
the audit reports it as unverified. The report contains coordinates and
issue codes and omits editor addresses. Exit status 2 indicates findings
that require review. Verify allowed group membership separately and use
an ordinary editor for the edit exercise.
[Google Sheets protection metadata](https://developers.google.com/workspace/sheets/api/reference/rest/v4/spreadsheets/sheets#ProtectedRange)

Use a single-cell edit, a clear and a paste that crosses editable and reference
columns. Verify separate event IDs, one batch ID for the paste and the same
stable UUID and base version after moving a complete row. A row with missing
or invalid identity data records an `UNBOUND` observation. A formula is
recorded as text tagged `CELL_FORMULA`. Both require review before any
future application step. When Google omits the old value or actor, the event
records that uncertainty. API-driven projections do not invoke installable
edit triggers. [Google Apps Script edit-event fields](https://developers.google.com/apps-script/guides/triggers/events#edit) ·
[Installable trigger behavior](https://developers.google.com/apps-script/guides/triggers/installable#restrictions)

Header drift, event-tab protection changes, edits overwriting binding
metadata and oversized pastes stop capture for the affected edit.
After an ambiguous append result, inspect the protected event log before
handling the edit through reconciliation. A script lock serializes append
operations. It cannot serialize human edits to the original workbook cells.

## Import observations on the application staging instance

Apply the current schema on an isolated application instance and set
`SHEET_SHADOW_ENABLED=true`. Set `SHEET_SHADOW_WORKBOOK_ID`,
`SHEET_SHADOW_EVENT_TAB_ID` and the applicable `SHEET_SHADOW_UUTE_TAB_ID` and
`SHEET_SHADOW_ISSUE_TAB_ID` to the same staging IDs. The application defaults
to disabled. Leave `SHEET_SHADOW_ALLOW_ACTOR_EMAIL` disabled unless the test
scope authorizes collection and the trigger's capture setting matches.

An authenticated application administrator can read the checkpoint at
`GET /api/v1/administration/sheets/shadow`. Read consecutive `A:Q` rows from
`_sync_events` as `UNFORMATTED_VALUE` using a staging-only Google Sheets read
grant. Submit the event rows as the JSON array body to the same endpoint with
`POST`, the normal session CSRF header and the query parameter `firstLogRow`.
The number is the first physical row in the event log. The first event
normally starts at row 2. Keep exported raw events in restricted storage.
[Sheets API value rendering](https://developers.google.com/workspace/sheets/api/reference/rest/v4/spreadsheets.values/get)

The read-only exporter reads by numeric tab ID, checks the hidden log's
headings and saves a private JSON request body. Supply a short-lived staging
Google OAuth token with the `spreadsheets.readonly` scope on standard input.
The token file and output belong in the restricted staging environment.

```sh
python3 tools/sheets/read_staging_events.py \
  --staging-workbook-id STAGING_WORKBOOK_ID --event-tab-id EVENT_TAB_ID \
  --first-log-row 2 --limit 100 --output /private/staging-events.json \
  < /private/staging-google-access-token
```

The endpoint accepts up to 500 rows and 2 MiB per request. Each response
contains the new checkpoint and counts by classification. A matching
version describes the observed application state. The intake performs no
profile or issue edits. It classifies stale or ahead versions, missing
targets, ineligible targets, formulas and unbound cells. Replay the last
known row with the next page to detect changes at the previous checkpoint.
An exact replay or duplicate event ID with the same content is safe. A gap
or changed event fails the entire request and leaves the checkpoint intact.
Each staging log retains up to 100,000 observations and 64 MiB of normalized
payload. Keep the workbook intact for reconciliation.

## Poll the staging event log each minute

Give the staging runner the approved read-only Google service-account JSON.
Generate a separate application intake credential from 32 random bytes
encoded as 43 unpadded base64url characters. Store it as the `bearer`
property in an owner-only JSON file and configure the lowercase SHA-256
digest of that exact text as `SHEET_SHADOW_INTAKE_TOKEN_SHA256` on the
staging instance. Intake and reconciliation use separate application
credentials. The application also requires the configured workbook and
event tab on both intake requests.

```sh
python3 tools/sheets/poll_staging_intake.py \
  --staging-workbook-id STAGING_WORKBOOK_ID --event-tab-id EVENT_TAB_ID \
  --staging-origin https://stage.example.test \
  --intake-token /var/lib/arisha-sheet-stage/intake-token.json \
  --google-service-account /var/lib/arisha-sheet-stage/google-service-account.json \
  --limit 100
```

The command reads the current PostgreSQL checkpoint and fetches one page
through the Google Sheets read API. It resubmits the last retained row
to verify its hash before appending new events. A changed or missing
anchor requires operator review. A run that loses the submission
response can restart from the application checkpoint. The runner
records machine attribution in the observation ledger and prints only
the checkpoint and counts. Profile and issue changes still use the
existing staging conflict workflow.

Run the command as the staging scheduler account on the approved copy.
Install it in that account's crontab with a one-minute interval and a
deadline shorter than one minute. For a single job script with the above
command, the entry can use a private lock file and the local journal.

```cron
* * * * * /bin/bash -o pipefail -c '/usr/bin/flock -n /var/lib/arisha-sheet-stage/intake.lock /usr/bin/timeout --verbose -k 5s 50s /var/lib/arisha-sheet-stage/poll-events.sh 2>&1 | /usr/bin/logger -t arisha-sheet-stage-intake'
```

Verify the observed edit-to-ledger delay, checkpoint position and journal
output after cron runs. Measure page size against the time budget and
allowed rate of staging edits. A late or growing backlog requires review.

The Sheets read and Google token exchange retry temporary failures with
exponential backoff and jitter. Each request allows up to three attempts.
New attempts must start within 20 seconds, with shortened socket timeouts
as the window closes. For a valid `Retry-After` up to five seconds,
the next attempt waits at least that long. A longer hint ends the request.
Authentication, certificate validation and response-format failures are
reported immediately. If the application submission response is lost, the
next poll reads the ledger checkpoint again. [Sheets API retry guidance](https://developers.google.com/workspace/sheets/api/limits)

## Review flagged observations

In the staging application, sign in as an administrator and go to
**Администрирование → Конфликты Google Таблиц → Открыть журнал**. Expand an
observation to compare the prior cell, incoming edit and current application
value. Use the page controls to navigate and **Обновить журнал** to refresh.
The section appears only when Sheet staging is configured.

The same information is available at
`GET /api/v1/administration/sheets/shadow/conflicts`. The endpoint returns up
to 10 observations by default and accepts `limit` from 1 to 25. Continue
with `afterLogRow` set to the returned `nextAfterLogRow`. A null continuation
indicates the end of the current results.

Each entry identifies the source cell, record and field. It shows the event's
base version, prior Sheet cell value when captured, incoming value and the
application version recorded at intake when available. The current application
field value, version and available record update metadata come from one
database snapshot for each page. Sheet actor details appear only when actor
email collection is enabled. Matching and duplicate observations are omitted.
Keep responses in restricted staging storage.

## Record a staging decision

Enable `SHEET_SHADOW_RESOLUTION_ENABLED=true` on the isolated staging app
alongside the existing staging intake settings. The resolution switch
defaults to off. In the journal, expand an observation and choose
**Принять решение**. Select an offered decision, enter the reason, compare
the values, and confirm before saving. If the application has changed,
choose **Обновить сведения о конфликте**. The form retains the draft and
requires confirmation again after the updated value is visible.

For API access, use an administrator session and its CSRF header to post
to `/api/v1/administration/sheets/shadow/conflicts/{logRow}/resolution`.
Include the `expectedVersion` from the current application evidence and
the administrator's `reason`. Supply one `choice`.

- `KEEP_APPLICATION` records the decision and keeps the field as it stands.
- `USE_SHEET` applies a directly captured, nonblank plain-text edit to an
  editable text field. A formula, display-only value or typed field requires
  a corrected value or a decision to keep the application value.
- `USE_CORRECTED` takes a typed `correctedValue` and uses the normal profile
  or issue validator. Send explicit JSON `null` to clear an optional field.

A stale application version rejects the decision. Reload the journal and
review the changed value before trying again. An exact retry by the same
administrator returns the existing receipt. The journal shows the receipt
and History shows the decision and its reason. The command does not write
to Google Sheets.

## Compare the staged Sheet projection

Use the reviewed capture configuration, copied workbook ID, numeric tab
ID and a short-lived Google token with the `spreadsheets.readonly` scope.
Select a range within the tab's grid.

```sh
python3 tools/sheets/read_staging_projection.py \
  --staging-workbook-id STAGING_WORKBOOK_ID --tab-id STAGING_TAB_ID \
  --capture-config /private/staging-capture-config.json --first-row 2 --limit 100 \
  --output /private/staging-projection-sample.json < /private/staging-google-access-token
```

The reader checks the workbook, tab, stable ID and version headings, and
the configured field columns. It preserves the entered cell type for
configured managed and protected reference fields. Formulas stay
distinguishable from literal text.
[Google Sheets read API](https://developers.google.com/workspace/sheets/api/reference/rest/v4/spreadsheets/get)

Submit the sample as JSON to
`POST /api/v1/administration/sheets/shadow/projection/compare` using the
staging administrator session and CSRF header. Keep the sample and response
in restricted storage. Each response compares the submitted rows with one
PostgreSQL snapshot. It reports missing or unbound records, duplicate
bindings within the sample, version drift, and the expected literal value
for each comparable field. Dates are compared against ISO text and lists
of dates against newline-separated ISO text. The comparison leaves business
records, the event checkpoint and Google Sheets untouched. Compare every
approved range before judging workbook coverage.

For a UUTE reference comparison, add a `projectionReferenceFields` object
to the UUTE tab in the capture configuration. Use the same column-to-field
shape as `fields` and supply each copied workbook heading exactly. Use an
empty header for column A when its heading is blank. Leave these columns
out of the editable `fields` object.

| Column | Comparison code |
| --- | --- |
| A | `referenceLegacyOrdinal` |
| B | `referenceContractNumber` |
| C | `referenceSettlementCenter` |
| D | `referenceZhes` |
| E | `referenceRso` |
| F | `referenceCanonicalAddress` |
| G | `referenceGupTekAddress` |
| H | `referenceTwoKAddress` |
| I | `referenceTwoKHeatCenterType` |
| K | `referenceEircErpAddress` |
| L | `referenceCalculatorNumber` |
| R | `referenceSiCode` |
| S | `referenceCalculatorType` |

These coordinates are the same in both UUTE layouts. Column F uses the
active canonical address. An unavailable canonical address is reported as
unprojectable. Columns L and S compare the retained source aliases.
Reconciliation can report drift in these fields. The edit intake continues
to accept only editable field codes.

For the legacy issue summaries, add a separate `projectionRollupFields`
object with the exact copied workbook headings. It uses the same
column-to-field shape. The expected values come from the application's
structured issue rollups, including its bounded active-issue summaries
and the latest resolved issue evidence where applicable.

| Original column | November column | Comparison code |
| --- | --- | --- |
| W | W | `rollupFaultSummary` |
| AD | AE | `rollupRequiredAction` |
| AE | AF | `rollupVerificationResult` |
| AF | AG | `rollupMaterialNeed` |
| AG | AH | `rollupRequiredEquipment` |
| AH | AI | `rollupProcurementStatus` |
| AI | AJ | `rollupWorkDateSummary` |

Keep rollup columns protected and outside the editable `fields` object.

For the derived application-date result, configure
`calcApplicationDateComparison` under `projectionCalculatedFields` at
`AR` in the original layout or `AS` in the November layout. The expected
literal is the application's existing code `UNKNOWN`, `SAME_DATE`,
`INPUT_AFTER_OUTPUT` or `OUTPUT_AFTER_INPUT`.

For reading freshness, configure `calcReadingFreshness` under
`projectionCalculatedFields` at `X` in the original layout or `Y` in
the November layout. The comparison uses only the published pilot snapshot
matching the configured window. The staging rule requires numeric t1 and t2
timestamps within two hours for every active attached device before it can
report `RECENT_PILOT_TIMESTAMPS`. Numeric zero counts. This rule measures
timestamps and leaves reading quality for separate verification.

| Expected code | Meaning |
| --- | --- |
| `NO_ACTIVE_DEVICES` | No active device is attached to the UUTE's node. |
| `PILOT_DISABLED` | The reading pilot is disabled. |
| `OUTSIDE_PILOT` or `PARTIAL_PILOT_COVERAGE` | The pilot covers none or only some of the active devices. |
| `NO_PUBLISHED_PILOT` | The current published window for the configured pilot is unavailable. |
| `PILOT_TIME_UNVERIFIED` | A timestamp falls outside the verified publication bounds. |
| `HISTORICAL_PILOT_WINDOW` | The published period ends at or before the two-hour cutoff. |
| `NO_NUMERIC_PILOT_READINGS` | At least one required device channel has no numeric reading in the published window. |
| `STALE_PILOT_TIMESTAMPS` | At least one latest numeric reading is older than two hours. |
| `RECENT_PILOT_TIMESTAMPS` | All covered device channels meet the staging timestamp rule. |

For the current device comparison, configure `inventoryDevices` under
`projectionDeviceFields` in one approved protected column after `BD`.
The reader checks the configured exact header. The expected literal is
compact JSON text with one object per distinct active device attached to
the reviewed UUTE's node. Each object contains `id`, `vzljotDeviceId`,
`type` and `serial`. Devices are ordered by Vzljot ID and application ID.
A reviewed UUTE with no active attached devices has a blank expected cell.
Keep the date and device columns out of editable `fields`.

## Reconcile an approved interval

Use the same capture configuration and a fresh read-only Google token.
Store the staging administrator's active session in a private JSON file
with `session` and `csrf` string properties. Use the values of the
`VZLJOT_SESSION` and `XSRF-TOKEN` cookies for the staging origin. The
tool requires an owner-only file and sends the credentials only to the
staging comparison endpoint. Use trusted HTTPS or HTTP on a numeric
loopback address for an isolated local rehearsal.

```sh
python3 tools/sheets/reconcile_staging_projection.py \
  --staging-workbook-id STAGING_WORKBOOK_ID --tab-id STAGING_TAB_ID \
  --capture-config /private/staging-capture-config.json \
  --staging-origin STAGING_ORIGIN --staging-session /private/staging-session.json \
  --first-row 2 --last-row LAST_APPROVED_ROW --output /private/staging-reconciliation.json \
  < /private/staging-google-access-token
```

The interval is inclusive and limited to 5,000 rows and 100 pages. The
command scans the interval before calling the comparison endpoint and
flags every occurrence of a duplicate literal binding, including a
duplicate with a malformed version. A missing grid range or mismatched
comparison response fails the run. The report includes the covered
interval, counts, and discrepancy codes by row and field. It omits
application record IDs and cell values. Each compared page uses its own
application snapshot. The command runs once per invocation.

For an editable literal text or blank difference on a version-matched
row, the report includes an `editEvidence` code and adds it to the
`editEvidenceStates` totals. `RECORDED_EVENT` means the staging ledger
has the same exact text in its latest distinct observation for the stable
record, field and base version in the configured workbook and event tab.
`UNEXPLAINED_EDIT` means that observation is absent or differs. Allow the
next intake run to finish, then compare again before treating the
difference as a missed trigger event.

Formula cells, numbers, booleans, protected columns and mismatched
versions retain their ordinary discrepancy codes. Reconciliation reports
the findings for review and leaves the ledger and business fields intact.

### Resolve a reviewed unexplained edit

Run intake and reconcile the approved interval again. Confirm the row's
stable ID is unique, the version matches, and the same literal difference
is still unexplained. Read the exact staging literal and keep the sample
in private staging storage. The administrator attests to this workbook
evidence. The application rechecks the version and ledger against the
submitted sample.

In the staging application, open **Администрирование → Конфликты Google
Таблиц → Открыть журнал → Правки без события**. Choose the JSON file saved
by the projection reader. The browser sends the sample to the staging
application for comparison and lists the unexplained editable differences.
Select a row and field, compare the two displayed values, choose an
available decision, enter the reason and confirm the comparison.

If the record or ledger has changed, export a fresh sample from the
copied workbook and compare it again. If the connection drops during
submission, **Повторить сохранение решения** sends the exact previous
request and displays the receipt when the server confirms it.

With the staging resolution switch enabled, send the finding to
`POST /api/v1/administration/sheets/shadow/detected-resolution` using the
administrator session and its normal CSRF token. Use the tab and physical
source row from the verified sample. The request has this shape.

```json
{
  "workbookId": "STAGING_WORKBOOK_ID",
  "tabId": 0,
  "row": 12,
  "recordId": "00000000-0000-4000-8000-000000000001",
  "fieldCode": "accessNotes",
  "observed": { "stringValue": "Verified staging text" },
  "decision": {
    "choice": "USE_SHEET",
    "expectedVersion": 4,
    "reason": "Confirmed the unexplained staging edit after intake."
  }
}
```

Use `observed: null` for a blank. The existing resolution choices apply.
`USE_SHEET` adopts eligible literal text. Use `USE_CORRECTED` with
`correctedValue` for a typed edit, including an explicit null when the
domain field can be cleared. `KEEP_APPLICATION` records the decision
without changing the field. A concurrent application edit or a newly
retained matching observation requires a fresh review.

The decision records the reviewed literal in the separate private
receipt and links to History with the evidence source
`RECONCILIATION_REVIEW`. An identical submission by the same
administrator returns that receipt. The physical event log and its
position stay intact.

For a staging runner, configure a dedicated reconciliation credential.
Generate 32 random bytes and encode them as 43 unpadded base64url
characters. Store the plaintext only in an owner-only runner JSON file
with a single `bearer` property. Set
`SHEET_SHADOW_RECONCILIATION_TOKEN_SHA256` on the staging application to
the lowercase SHA-256 digest of that exact text. The runner endpoint also
requires the existing staging workbook configuration. Rotate the
credential by updating the digest and restarting the staging app, then
replacing the runner credential file.

Use `--staging-token /private/staging-runner-token.json` in place of
`--staging-session`. The tool sends the bearer credential to
`POST /api/v1/sheet-reconciliation/compare` on the specified origin.
The runner credential only authorizes read-only comparison for the
configured staging workbook and source tabs. Administrator operations
continue to use the browser session.

For an unattended staging run, share the approved workbook copy with a
dedicated Google service account as a Viewer. Keep its Google-issued
service-account JSON in an owner-only file with mode `0600`. Use
`--google-service-account /private/staging-google-service-account.json`
and omit the standard input redirection. OpenSSL must be available on
the runner. The runner exchanges a five-minute signed assertion for a
Google access token scoped to `spreadsheets.readonly`, caches the token
in memory and renews it before expiration. The Google credentials and
the application's staging bearer credential belong in separate files.
Manual runs may continue reading a short-lived token from standard input.
[Google service account exchange](https://developers.google.com/identity/protocols/oauth2/service-account) ·
[Sheets API scopes](https://developers.google.com/workspace/sheets/api/scopes)

The service account flow has been tested with a synthetic key and token
responses. The staging share, Google-issued credentials and schedule
still need a live exercise on the approved copy.

## Repair protected application outputs on the staging copy

Use the explicit repair command on an approved copy during an exclusive
editing window. Google applies a batch atomically, but its cell update
does not lock out collaborators between the verification read and write.
Keep other people and automations from editing the copy during this
operation. [Google Sheets batch update](https://developers.google.com/workspace/sheets/api/reference/rest/v4/spreadsheets/batchUpdate)

The plan covers configured issue rollups, calculated status fields and
device output on unique version-matched UUTE rows. It preserves formulas,
editable fields, legacy references and the stable ID and version columns.
Scan the approved interval that covers the reviewed bindings. The command
checks for duplicate IDs across pages. Review up to 100 proposed cells at a
time, including their coordinates and exact before and after values.

```bash
scope=(
  --staging-workbook-id STAGING_WORKBOOK_ID --tab-id STAGING_TAB_ID
  --capture-config /private/staging-capture-config.json
  --staging-origin https://stage.example.test
  --staging-token /private/staging-runner-token.json
  --first-row 2 --last-row LAST_APPROVED_ROW
  --plan-file /private/staging-repair-plan.json
)
python3 tools/sheets/repair_staging_projection.py plan "${scope[@]}" \
  < /private/staging-google-read-token
```

Review the private plan and save the printed SHA-256 digest for approval.
For the apply, use the existing workbook protection editor allowlist and
a short-lived Google token authorized to edit the copied workbook.

```bash
python3 tools/sheets/repair_staging_projection.py apply "${scope[@]}" \
  --approve-sha256 APPROVED_SHA256 \
  --approved-editors /private/staging-approved-editors.json \
  --exclusive-copy < /private/staging-google-copy-edit-token
```

The application comparison and protected-range audit must still agree
with the plan. After rebuilding it, the command rechecks the protections
and event log before sending one batch limited to `userEnteredValue`.
It then reads back the binding, version and written values and checks
the protections and event-ID sequence again. A lost write acknowledgement is handled
by readback. If the outcome remains uncertain, inspect and replan from the
copied workbook before another apply. Keep the repair manual until live
copy verification, including a trigger-cycle check, passes.
[Google Sheets field masks](https://developers.google.com/workspace/sheets/api/guides/field-masks) ·
[Apps Script installable trigger behavior](https://developers.google.com/apps-script/guides/triggers/installable)

## Project one reviewed decision back to the staging copy

Take the History event ID from an audited trigger conflict or a reviewed
unexplained edit. Use an administrator staging session and an exclusive
editing window for the copied workbook. Coordinate edits to the target
application record during the same window.

```bash
scope=(
  --staging-workbook-id STAGING_WORKBOOK_ID --tab-id STAGING_TAB_ID
  --history-event-id HISTORY_EVENT_ID
  --capture-config /private/staging-capture-config.json
  --staging-origin https://stage.example.test
  --staging-session /private/staging-session.json
  --first-row 2 --last-row LAST_APPROVED_ROW
  --plan-file /private/staging-decision-projection.json
)
python3 tools/sheets/project_staging_decision.py plan "${scope[@]}" \
  < /private/staging-google-read-token
```

Scan the approved interval so the stable binding can be located and
duplicate IDs detected. Review the private plan, including the exact
value and version changes. Before applying, make sure intake has reached
the current copied event log. Apply verifies its row count and tail event
ID against the application checkpoint. A newer retained edit to the
field supersedes the receipt. Any other configured editable difference
on the target row requires review before advancing its version.

```bash
python3 tools/sheets/project_staging_decision.py apply "${scope[@]}" \
  --approve-sha256 APPROVED_SHA256 \
  --approved-editors /private/staging-approved-editors.json \
  --exclusive-copy < /private/staging-google-copy-edit-token
```

The command rechecks the application receipt, workbook protections and
event log after rebuilding the plan. It sends the resolved field and row
version in one atomic batch, then verifies the row, the current application
comparison, the protections and the event-ID sequence. The readback can confirm a batch whose acknowledgement was
lost. An already-projected decision yields an empty plan. Keep this as
an explicit staging operation until the copied-workbook trigger, lag and
concurrency exercises pass.

## Schedule staging reconciliation

Use a dedicated Linux staging account and an existing local directory
owned by that account with mode `0700`. Assign one directory to each
approved workbook, tab and row interval. In scheduled mode, the runner
requires both dedicated credentials and refuses overlapping invocations
for that directory before reading Google Sheets. It publishes
`latest.json` with mode `0600` after the complete comparison. Failures
before publication leave the previous successful report available. After
an interruption, the next run clears any unfinished `pending.json`.
Use a local filesystem that supports directory locks and atomic rename.

Save an owner-only script for the approved job and replace the example
paths and target values. This example uses a four-minute deadline before the next five-minute
comparison. Measure the approved interval on staging before enabling it.

```sh
#!/bin/sh
set -eu
umask 077
exec /usr/bin/timeout --verbose -k 10s 4m /usr/bin/python3 \
  /opt/arisha/tools/sheets/reconcile_staging_projection.py \
  --staging-workbook-id STAGING_WORKBOOK_ID --tab-id STAGING_TAB_ID \
  --capture-config /var/lib/arisha-sheet-stage/capture.json \
  --staging-origin https://stage.example.test \
  --staging-token /var/lib/arisha-sheet-stage/app-token.json \
  --google-service-account /var/lib/arisha-sheet-stage/google-service-account.json \
  --first-row 2 --last-row LAST_APPROVED_ROW \
  --scheduled-output-directory /var/lib/arisha-sheet-stage/uute-report \
  </dev/null
```

Run the script once as the scheduler account. Verify the report's
`completedAt`, tab, interval, and discrepancy counts. Then add the
five-minute comparison from the [integration plan](../04-integrations.md#65-backend-synchronization)
to that account's crontab and record the result in the local system journal.

```cron
PATH=/usr/local/bin:/usr/bin:/bin
MAILTO=""
*/5 * * * * /bin/bash -o pipefail -c '/var/lib/arisha-sheet-stage/reconcile-uute.sh 2>&1 | /usr/bin/logger -t arisha-sheet-stage-uute'
```

Confirm that a cron invocation advances `latest.json`, and review
`journalctl -t arisha-sheet-stage-uute` when a report is overdue. A
previous successful file can remain available after a failed invocation,
so use `completedAt` to assess its freshness. Remove the cron entry to
pause the job. Keep the last report for review.

Run the offline capture checks with
`node --test tools/sheets/test_capture.mjs`. These checks stub Google
services and verify RAW output, trigger and tab scope, both УУТЭ positions,
protected columns, batching, uncertain values and failure behavior. A copied
Google workbook exercise is required to verify permissions, trigger behavior,
actual API quotas and the project handoff. The full application gate also
exercises the intake using PostgreSQL, a test administrator session and the
real HTTP authorization and CSRF filters.
