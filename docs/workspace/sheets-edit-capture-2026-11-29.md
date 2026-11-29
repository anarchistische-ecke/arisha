# Google Sheets edit capture in staging

The edit trigger records observations in a copied workbook. PostgreSQL field
updates, projection, conflict resolution and reconciliation remain separate
delivery steps.

## Prepare the staging workbook

1. Copy the workbook into the approved staging location. Record the copy's
   spreadsheet ID and the numeric tab IDs from the URLs. Use reviewed UUID
   and version pairs on the edited rows. Write them as literal values. Protect
   these columns and the reference or computed columns from ordinary editors.
   For УУТЭ, use `BA` and `BB` with headings `_app_uute_id` and
   `_app_version`. For the `Issues` tab, use dedicated columns with headings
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

## Check staging behavior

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

Run the offline capture checks with
`node --test tools/sheets/test_capture.mjs`. These checks stub Google
services and verify RAW output, trigger and tab scope, both УУТЭ positions,
protected columns, batching, uncertain values and failure behavior. A copied
Google workbook exercise is required to verify permissions, trigger behavior,
actual API quotas and the project handoff.
