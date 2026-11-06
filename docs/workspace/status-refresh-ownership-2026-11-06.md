# Availability refresh ownership — 6 November 2026

The public collector previously selected only the automatic pilot lane. FULL
ownership fences pilot publication, so a healthy native inventory could appear
degraded because of old pilot evidence; a fresh pilot could also conceal a failed
native lane. Both `.env.production` switches and the already validated local
aggregate are now used to select the actual governed lane. This never performs
an additional Vzljot query or enables a scheduler/source/write capability.

FULL health checks every monitored installation, audited ownership/control,
snapshot validity, epoch and runtime evidence. Pauses or disabled native scheduling
remain degraded, missing/clock evidence unknown, known authority/source failures
unavailable. The native boundary remains the canonical three minutes. Only when
native scheduling and governed inventory are absent can pilot evidence determine
refresh health. Existing five-minute pilot behavior and unknown history gaps stay.

The fixed public payload still contains only component states/times and daily
counts. No source identity or failure text is added. Existing history is retained
as recorded; this does not rewrite earlier misclassified observations.

This operator change is isolated from the in-progress V20 app preparation and is
not installed on Linux. Focused tests cover handoff precedence, failed/paused or
disabled FULL refresh, invalid ownership, missing/clock/runtime evidence, multiple
installations, exact stale boundaries, source switch parsing and collection
failure. A complete gate and source-bound operator deployment remain required.

The staff integrations page separately still describes manual pilot refresh.
Updating that backend/API/UI view to report FULL ownership and automatic refresh
truthfully remains a follow-up; this public collector change does not fix it.
