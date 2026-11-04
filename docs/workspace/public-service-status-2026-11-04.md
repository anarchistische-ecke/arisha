# Public service status — 4 November 2026

Delivered on `homeserver-ts` at [the public status page](https://arisha.188-143-156-30.sslip.io/status/).
The login indicator now links to this page and retries readiness checks after
failures. Both views refresh automatically every 30 seconds, with an eight-second
request timeout. Independent host observations run once per minute and retain
90 UTC calendar days of overall and component history. The page offers 7/30/90-day
views and daily check counts. See the [implementation and recovery guide](../17-public-service-status.md).

History began at `2026-11-04T00:23:00Z` (03:23 Moscow on 4 November).
Earlier periods are unknown. Percentages use successful observations among known
observations, with coverage shown separately. The normal backup's brief service
stop can therefore appear as a failed observation. No past uptime was invented.
The collector uses the trusted LAN HTTPS gateway for application checks; Internet
reachability still needs an external observer. Static Caddy hosting keeps the
page available during application failures while the proxy and host are running.

## Verified release

- Source: `66d101678fe5f94c68a99061b29c73d849d41b66`; the main checkout and release worktree had the
  same committed source tree. User preview files and unrelated work were preserved.
- Image: `sha256:b6a5e078410cd05c74eac5c4d1d08177c266b1fe3fd9e2670ee2068995357f23`.
- Application JAR SHA-256: `476e286487de2b12a9903cdd1de1184a5b99fde611a01091d225f0829f5611af`.
- Schema: V17; no application migration was added.
- Full gate: `20261103T233556Z-bigwork-verify-62f1fa66d9fb`, PASS:
  364 backend tests with zero skips, 328 operations tests, 123 frontend tests,
  15 Chromium checks, plus role, discovery, contract, security and packaging checks.
- Candidate/fallback/candidate recovery: PASS, 1225.53 seconds.
- Fresh exact recovery: PASS, 261.3 seconds.
- Application switch: `DEPLOYED_VERIFIED`, 327.61 seconds.
- Actual archived recovery-bundle bootstrap: PASS,
  461.09 seconds. This was an isolated service
  restore, not the outstanding clean-host/reboot acceptance exercise.

The initial operator run stopped after the server's check through its public IP
timed out. Public HTTPS worked from the Mac, and strict certificate verification
with explicit LAN resolution passed on Linux. The resumed run revalidated source,
configuration and the existing application image before proceeding. Both operator
records remain on Linux; the failed attempt was not relabelled as successful.

The release and archived-bootstrap commands used the previously verified task-local
Compose 2.39.4 client; the system Docker installation was preserved.

## Live verification

The final Linux audit passed at `2026-11-04T00:33:43.038518+00:00`. All five components and
the aggregate were up, with 11 recorded minute observations.
All six application/status static files matched the full-gate hashes. Anonymous
status access, protected business APIs, no-store responses, the original public
certificate and internal CA, database container, volume mounts, source activation
settings and existing cron entries passed verification. One independent status
cron entry was added. Router forwarding rules were not changed.

The Mac independently verified the public hostname, TLS, all six static assets,
fresh status feed and authentication boundary. Browser checks followed the login
link, exercised period/day controls and observed the already-open page change
from unknown to operational without reloading.

Encrypted backup `20261104T003003.613938Z.tar.gz.age` was decrypted and inspected only on
Linux: its status-history snapshot contained 8 observations and
passed SQLite integrity checks. Production databases, runtime images, backups,
workbooks, certificates and keys stayed on Linux. Only code and sanitized
summaries were transferred.

## Retained evidence

Linux root: `/home/appserver/vzljot-operations`.

- `artifacts/releases/public-status-20261104/pipeline.json` (initial stopped run),
  `pipeline-resume.json`, `release-summary.json`, `verification.json`.
- Candidate: `artifacts/releases/public-status-candidate-20261104-r2`.
- Preparation: `artifacts/releases/public-status-preparation-20261104`.
- Application: `artifacts/releases/public-status-application-20261104`.
- Bundle: `backups/recovery-bundles/public-status-20261104`.
- Archived exercise: `artifacts/releases/public-status-bundle-exercise-20261104`.

Mac sanitized summaries, public browser evidence and local preview checks are
under `artifacts/deployment/public-status-20261103`. This feature does not close
the existing source/business, departmental, alert-recipient or full-host gates in
the [readiness plan](../16-readiness-and-completion-plan.md).
