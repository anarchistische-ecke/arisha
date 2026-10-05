# Read-only SPT940 vertical slice

The device registry can download a bounded XLSX of the **current local snapshot**.
During this pilot that means the allowlisted pilot device, not the full Vzljot
inventory or an approved UUTE mapping. The file includes source timestamps and
active attachment counts; it does not choose one attachment when several are
present. The download is audited and requires an authenticated viewer.
The registry also offers **Скачать выбранные XLSX** after selecting 1–500
devices across pages. A stale selection fails as a whole, so refresh the list
and select again; it never silently omits a device.

Scope: 1–3 explicitly chosen SPT940 devices; a fixed, hour-aligned period of at
most seven days; raw t1/t2 temperatures. The path is Windows SQL → explicit
administrator refresh → atomic PostgreSQL snapshot → device/location inspector
→ chart/table → durable CSV job → authenticated download.

## Windows prerequisite

Run [pilot-read-grants.sql](sql/pilot-read-grants.sql) in SSMS on the VZLJOT
instance as a database administrator. This grants SELECT on named columns only
for the dedicated user. It does not grant vendor DML, procedures, table creation,
or broad db_datareader membership. Capture is limited by selected device IDs,
row caps and timeouts; no dirty reads or vendor stored procedures are used.

The underlying named tables must exist with the expected columns. The script
runs its grants in a transaction and stops on failure. If an object differs,
return the error and investigate the current schema; do not modify vendor tables.

## Choose the test scope

Sign in to the application as administrator, then open **Состояние интеграций**.
The **Пилот: СПТ940** panel's **Найти приборы СПТ940** button lists the first 25
matching equipment IDs, names and serials. Select a familiar device with archive
rows and keep a Vzljot reference for the same completed period. A truncated
candidate list is not a complete inventory.

Connect with `ssh homeserver-ts`. Edit `~/vzljot-operations/.env.production`:

```dotenv
VZLJOT_PILOT_ENABLED=true
VZLJOT_PILOT_DEVICE_IDS=ACTUAL_EQUIP_ID
VZLJOT_PILOT_START=2026-09-20T00:00:00+03:00
VZLJOT_PILOT_END=2026-09-27T00:00:00+03:00
```

Dates above are examples only: choose a period with known records. End is
exclusive. Up to three IDs may be separated by commas. Keep SQL credentials
private and `VZLJOT_SQL_ENABLED=true`. Do not enable the `dev` profile.

```sh
cd ~/vzljot-operations
docker compose --env-file .env.production -f compose.prod.yml \
  -f deploy/compose.homeserver.yml up -d --no-deps --wait --wait-timeout 180 app
```

Click **Обновить пилотный снимок**. No automatic background refresh runs. Failure
leaves the previous data intact and updates the integration status. A successful
capture does not prove numerical acceptance or present connectivity forever.

## Operator acceptance

1. Open **Приборы**, search for the selected serial, and verify the Vzljot ID,
   serial, name and every displayed location. Multiple NodeEquip attachments
   remain visible; the importer does not select a preferred one.
2. Open its readings. Verify period and Moscow timestamps against Vzljot.
3. Compare t1/t2 across the period, including any zeros, null values or missing
   hours. Numeric rows are labelled UNKNOWN because vendor quality flags are
   not decoded. Do not interpret UNKNOWN as OK.
4. Create CSV, wait for completion, download and compare its timestamps, units,
   values and quality fields to the UI and source reference.
5. Refresh again: device IDs, counts and attachments must remain stable.
6. Restart only the app container: the snapshot and exports must persist.
7. To test outage handling without touching Windows, temporarily set the SQL
   host to an unreachable test target or disable SQL in the app configuration,
   recreate only the app, and attempt refresh. The old snapshot must remain
   browseable; status must report failure. Restore the configuration and refresh
   successfully. Never stop production SQL Server for this test.

Record selected source IDs, exact period, reference provenance and mismatches.
Passing synthetic/integration tests does not replace a live Vzljot comparison.

## Deliberate limitations

- Devices and their node/address paths are imported. No business UUTE binding,
  metering-scheme approval or Google Sheets mapping is invented. The UUTE
  registry may remain empty; this pilot is tested through the device registry.
- SourceTime is displayed as stored, interpreted in the previously confirmed
  Europe/Moscow zone. It is not shifted to infer interval-start or interval-end
  meaning. Off-hour/duplicate source timestamps and empty device archives abort
  capture. Units must match the current t1/t2 catalogue labels `°C`.
- Cross-query source capture is not a transactionally consistent snapshot of
  Windows SQL Server. PostgreSQL publication is atomic. Capture in a quiet
  window and investigate source identity changes before accepting a comparison.
- Readings are an explicit snapshot, not live polling. Old observations stay
  labelled as such. A changed snapshot invalidates existing reading cursors and
  fails exports whose source version has changed instead of mixing versions.
- Historical pilot snapshots are retained to preserve reading-version identity.
  Storage is bounded per capture, not by lifetime; add retention before scaling.
- No device writes, reassignment, vendor report execution, billing interpretation,
  full-installation synchronization, or production acceptance is provided here.
- Queries use SQL Server 2012-compatible result sets; JSON is produced by Java.
  Older general discovery scripts using FOR JSON have not been made compatible
  as part of this narrow pilot and should not be run unchanged on SQL Server 2012.

### Refresh metrics

The application Micrometer registry contains `vzljot.pilot.refresh` (counter)
and `vzljot.pilot.refresh.duration` (timer), both tagged with `outcome=success`
or `outcome=failure`. `vzljot.pilot.refresh.consecutive.failures` is a gauge;
`vzljot.pilot.refresh.snapshot.age` reports seconds since the last successful
publication in this process. Age is NaN before the first successful refresh;
it is not the age of the historical readings. Failures leave the last success
time intact. All these metrics reset at application restart. Disabled-pilot
requests and busy/interrupted admission refusals do not count as source attempts.
Administrators with `integrations.manage` can inspect the metric list at
`GET /actuator/metrics` and a single metric at
`GET /actuator/metrics/vzljot.pilot.refresh.snapshot.age` using their application
session. Anonymous users, viewers and accounts requiring a password change are
denied. Health probes remain public and independent of session authentication.
A bounded Linux-local collector and its monitor watchdog are installed; remote
alert delivery remains open. The metrics endpoint is an
Actuator diagnostic endpoint, outside the versioned application OpenAPI contract.
The isolated restore runner's `--https-workflow --metrics` checks anonymous and
viewer denial, administrator reads and logout over CA-validated HTTPS.

### Durable reading XLSX

Select CSV or XLSX in the reading export panel. Both formats use retained jobs
and SHA-256-verified downloads. The pilot retains its seven-day period limit;
other reviewed providers may support the job's 366-day bound. XLSX stores UTC
and Moscow timestamps as explicit text, uses separate quality columns, and
keeps decimals that would lose Excel precision as exact text.

Migration V6 is required before starting this release. Previous jobs default
to CSV. For rollback, use the verified pre-V6 database/artifact/image recovery point
and account for all changes since that backup. Retain the postdeployment backup
before restoring the earlier state. The old binary cannot serve new XLSX paths;
switching only the image does not undo V6 or convert XLSX artifacts.
`run_encrypted_restore.py --https-workflow --metrics --reading-xlsx` creates
a workbook from the restored pilot snapshot and reconciles it to the local API.
It enables only the isolated snapshot reader: SQL Server and automatic refresh
remain disabled, and no production account or source data is changed.
