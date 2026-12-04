# Public service status

The login indicator checks `/actuator/health/readiness` on opening and 30 seconds
following each completed check. An eight-second timeout marks the service
unavailable; polling continues and permits login again after recovery. The
indicator links to `/status/`.

The status page is a static, anonymous page. Production Caddy serves its HTML,
CSS, JavaScript and `/status/summary.json` from a dedicated directory in its
persistent data volume. It remains available when the Java application or
PostgreSQL stops, provided Caddy and the host/network remain reachable. It uses
no authentication, external scripts, customer identities or operational details.
The application also serves the static shell for local previews; without the
independent host collector it correctly displays unknown status and no history.

`tools/operations/public_status.py` runs independently once per minute. It records:

- Application: the anonymous liveness probe through the actual LAN HTTPS gateway,
  with the existing internal CA and an explicit host/IP resolution. A stopped
  Caddy therefore records a service failure, even when Java is still running.
  The public Internet path remains outside this host-local measurement.
- Database: a successful read of local aggregate metrics, or a separate `SELECT 1`
  when those metrics cannot be read.
- Report storage: the status-only storage health group, which actually checks
  writes, reads, atomic publication and minimum free space.
- Scheduled Vzljot refresh: the local audited FULL inventory metrics and the
  independently scheduled pilot readings are evaluated together. FULL ownership
  fences pilot topology publication, while pilot reading refresh continues.
  Every enabled lane must be healthy; neither can conceal the other's failure.
  Every monitored FULL installation must have valid ownership/control, a current
  epoch, fresh snapshot and healthy runtime evidence. A paused FULL lane or
  disabled native scheduler is degraded; invalid authority, snapshot or a recorded
  failure is unavailable. Clock or missing evidence is unknown. Native freshness
  uses the canonical three-minute diagnostics boundary. Without FULL evidence,
  configured native scheduling remains unknown rather than trusting a fresh
  pilot. The pilot independently retains its five-minute freshness rule and is
  excluded only when its automatic refresh is disabled. No additional source queries
  are generated. Earlier observations remain as recorded; this change does not
  retrospectively correct pilot-only observations after handoff.
- Report generation: telemetry less than three minutes old and no running jobs
  past their worker lease or queued jobs older than five minutes. This observes
  queues, rather than proving every possible report can be generated.

Core application/database/storage failures make the aggregate unavailable.
Refresh/report queue failures make it degraded. An unknown required observation
prevents a healthy aggregate. Disabled components are excluded. Storage and queues
become unknown when they cannot be observed through the failed application,
rather than inventing independent failures. A successful direct storage check
is retained when only the HTTPS gateway is unavailable.

Minute observations are retained for 90 UTC calendar days in a private SQLite
history under `artifacts/operations/public-status`, capped at 64 MiB. The public
feed contains only fixed component IDs, states, timestamps and daily counts.
Missing minutes and pre-monitoring days are unknown. Uptime is the share of
successful observations among known observations; degraded observations reduce
it. Coverage separately shows known observations as a share of the selected
calendar period. Neither gaps nor disabled components count as successes.
Repeated observations within a minute retain the worst recorded state.

The page refreshes every 30 seconds, has an eight-second request timeout, and
marks current observations unknown after three minutes or after a failed fetch.
Last received historical counts remain visible. Day buttons show counts and
7/30/90-day controls select the period. Whole-server or network downtime requires
an external monitor to distinguish downtime from missing measurements.

## Host installation and recovery

Keep existing cron entries and router rules. For first installation, run
`python3 tools/operations/public_status.py --install-assets` in the verified
Linux source root. The command installs the three fixed public assets and an
atomically replaced summary under `/data/caddy/service-status`. On later guarded
releases that change the installed assets, the release operator publishes the
verified target files before checking trusted HTTPS. A verified fallback
restores the previous assets before its own HTTPS check. The collector's
summary and history are independent of these asset changes. Import the
`service_status` Caddy snippet in both the LAN site and any persistent public
site; validate and gracefully reload Caddy. The normal reverse proxy must retain
its `header_up -Forwarded` guard.

Add one minute schedule for `tools/operations/public_status.py`, tagged
`vzljot-public-status`, with private output in `artifacts/operations/public-status-run.log`.
The collector uses its own nonblocking lock and does not change existing
monitoring, backup, SQL ownership or source activation.

Encrypted backups include a consistent SQLite snapshot under application
artifacts `public-status/history.sqlite3`, along with Caddy's public assets/feed.
On a replacement host, the collector imports this optional restored snapshot
before writing new observations. Existing history on the host takes precedence.
The recovery installer schedules the status job and installs public assets from
its verified source. It does not enable source access. A failure to publish
leaves the prior summary intact; its timestamp becomes stale on the page.

## Verified deployment

The [4 November execution record](workspace/public-service-status-2026-11-04.md)
contains the deployed source/image, full-gate and recovery evidence, live public
checks and the initial monitoring timestamp.
