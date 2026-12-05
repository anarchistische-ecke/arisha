# Local preview with the restored SQL Server database

Open **http://127.0.0.1:8080**. Local login details are in
[`artifacts/local-preview/LOGIN.txt`](../../artifacts/local-preview/LOGIN.txt).
The generated admin password has already completed initial rotation. All
credentials, certificates, captured rows, logs and generated exports are private
under the Git-ignored `artifacts/local-preview` directory.

From the repository root:

```sh
python3 tools/local/preview.py status
python3 tools/local/preview.py start
python3 tools/local/preview.py stop
python3 tools/local/preview.py restart
python3 tools/local/preview.py refresh-data
```

`stop` stops this preview's Java process. It preserves both databases and their
volumes. Docker Desktop must be running; SQL Server must be available for source
probes and `refresh-data`. Cached browsing and previously generated exports use
PostgreSQL and local export storage. Restart the existing source container with
`docker start vzljot-sql-local-20261020` if it was stopped.

## What is running

| Component | Local configuration |
| --- | --- |
| Source SQL Server | Existing `vzljot-sql-local-20261020`, database `VzljotSp`, localhost:1433 |
| Application PostgreSQL | New `vzljot-preview-postgres-1`, database `vzljot_preview`, localhost:55432; persistent `vzljot-preview_preview-postgres` volume |
| Backend and ordinary export workers | Native Java process, `local-preview` profile, bound to 127.0.0.1:8080 |
| Frontend | Built React application served by the backend at the same URL |
| Export storage | `artifacts/local-preview/exports` |

The restored SQL Server copy contains source inventory/readings, not the web
application's accounts, sessions, UUTE business mappings, saved views, History or
job state. Those live in the application's PostgreSQL database. Export files need
their own writable persistent storage. Redis, a separate message broker, Google
Sheets credentials and the old Linux server are not needed for the implemented
local browsing/readings/export features.

To reproduce the former application state rather than start a fresh test instance,
you would additionally need its PostgreSQL backup and associated export files.
The local preview starts with its own admin and its own operation history.

## Data and things to try

The native adapter validates and reads the actual restored source using a
SELECT-only login, encrypted JDBC, certificate validation and a consistent
SNAPSHOT transaction. The local cache contains:

- 2,247 devices, 386 nodes and 40 addresses.
- 2,269 current attachments and 385 metering schemes.
- SPT940 devices **Equip 413, 460 and 453** with channels **t1/t2**.
- Reading window **17 May–17 June 2026, Moscow time**, end exclusive: 744 hourly
  positions per device. These are historical archive readings, not current data.

Open **Приборы** to browse/search/filter and inspect records. Search supports
names/serials; the device detail shows its `Equip` ID. Select an SPT940 device
listed above and open **Показания · график и таблица**. The default view selects
seven days inside the available historical window; **31 день** selects the full
configured month. Create CSV/XLSX reading exports or a filtered/selected inventory
XLSX, inspect **Фоновые задания**, save a personal view, and inspect **История**.
The private `last-refresh.json` and database can identify the configured pilot
records if you need their exact IDs.

The **УУТЭ** business registry is initially empty. A SQL `Node` or `MeasureScheme`
is not automatically a business UUTE. Reviewed workbook bindings/reference fields
or a previous application PostgreSQL backup are needed to populate it correctly;
this preview creates no invented approvals or guessed UUTE mappings. Channels and
reading adapters for other device families, issue workflows, two-way Sheets,
notifications and report orchestration remain outside the implemented increment.

`refresh-data` recaptures the full validated topology into the local PostgreSQL
cache and invokes the normal pilot refresh for the three configured devices.
Automatic source polling and native production registration remain disabled.
The cache initializer sets local FULL topology ownership so a pilot reading
refresh preserves the complete registry. This is a test-database initialization;
it creates no production permit, approval, activation-control or retirement record.
It is not a deployment or a live source handoff. All SQL source business reads
use the restricted login; all imported state is written to `vzljot_preview` only.

## First setup / rebuild

Prerequisites: Docker Desktop, the named restored SQL Server container, Java 21+
with `javac`/`keytool`, Maven, Node 22/npm, Python 3.9+ and OpenSSL.

```sh
npm --prefix frontend ci
npm --prefix frontend run build
(cd backend && mvn -B -DskipTests package)
python3 tools/local/preview.py setup
```

`setup` creates private local credentials and the isolated PostgreSQL project,
configures a localhost/IP-SAN certificate on the existing SQL Server container,
creates the dedicated SELECT-only `vzljot_preview_reader` login, starts the app,
completes the generated admin's initial password rotation, captures inventory and
refreshes readings. The one-time SQL Server certificate configuration restarts
that local container. No production server, real Linux key, image or backup is
used. Production application code and its source-write/activation gates are not
modified. The app does not run the `dev` profile or synthetic fixture migrations.

After rebuilding, use `restart`; `refresh-data` automatically extracts the updated
adapter when the backend JAR hash changes. Settings are in the private
`settings.json`; if you change the admin password through the UI, update its
`loginPassword` and your private login note before running authenticated CLI refresh
again. Do not delete the PostgreSQL volume to change a password.

## Verification for this setup

The local checks in `artifacts/local-preview/verification.json` confirm login,
API counts, all 744 hours over both reading pages for each configured device,
a complete 2,247-row inventory XLSX and 744-row reading XLSX, artifact hashes,
served frontend and persistence of data/completed jobs across an app restart.
The SQL source account's effective permissions verify SELECT allowed and
INSERT/UPDATE/DELETE and sysadmin denied. Native capture also exercises actual
TLS validation and source projection/type/reference/consistency checks.

This is a local functional setup, not a new release/full verification gate or
production readiness claim. Source business records are unchanged; only local
SQL login/permissions and TLS configuration are added for this preview.
