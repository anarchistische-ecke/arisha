# Availability refresh ownership — 6 November 2026

The public collector previously selected only the automatic pilot lane, allowing
a fresh pilot to conceal a failed FULL inventory refresh. FULL ownership fences
pilot topology publication, while allowlisted pilot reading refresh continues
independently. Both `.env.production` schedule switches and the already validated
local aggregate are now used to check both active lanes. This never performs
an additional Vzljot query or enables a scheduler/source/write capability.

FULL health checks every monitored installation, audited ownership/control,
snapshot validity, epoch and runtime evidence. Pauses or disabled native scheduling
remain degraded, missing snapshot/clock evidence unknown, known authority/source
failures unavailable. Missing/expired runtime evidence degrades native refresh.
The native boundary remains the canonical three minutes. Pilot readings retain
their independent five-minute check when scheduled. The combined component uses
the worst enabled-lane state, preserving unknown history gaps.

The fixed public payload still contains only component states/times and daily
counts. No source identity or failure text is added. Existing history is retained
as recorded; this does not rewrite earlier misclassified observations.

The first operator candidate (`55b3c77`) passed its complete gate and was installed
after the V20 application release. Its live audit found both lanes healthy, but
code inspection showed its FULL-only precedence could conceal reading failures.
The corrected composition now has 17 focused tests, including failures in either
direction, disabled historical reading evidence, pauses, invalid authority,
missing/clock/runtime evidence, multiple installations, stale boundaries, source
switch parsing and collection failure. A fresh complete gate and source-bound
replacement of that first operator candidate now pass on `c70950e…`:
437 backend tests without skips, 153 discovery, 362 operator, 157 frontend and
17 browser workflows; 652 source files and six static assets match. The operator
was installed from its verified source archive after confirming application,
frontend and static sources unchanged. Both live lanes and their combined status
are healthy. A 3,550-minute earlier-history prefix is hash-verified unchanged.
The fresh V20 standalone bundle uses this operator source; its actual archived
bootstrap passes in 532.25 seconds. External checks at 12:00 UTC show current
application/database/storage/refresh/export and overall states UP, with the
original monitoring start time retained. Whole-host replacement acceptance and
external Internet-path monitoring remain separate from this host-local history.

The staff integrations page separately still describes manual pilot refresh.
Updating that backend/API/UI view to report FULL ownership and automatic refresh
truthfully remains a follow-up; this public collector change does not fix it.
