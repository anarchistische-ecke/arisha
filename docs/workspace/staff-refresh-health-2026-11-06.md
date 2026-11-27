# Staff integration refresh health — 6 November 2026

The shared staff health endpoint previously inspected only the pilot receipt and
always described a manually captured pilot snapshot. A healthy pilot could hide
a failed FULL inventory publication, and the administration read-switch row could
say disabled even while the independently configured native publisher worked.

The candidate adds separate, sanitized FULL inventory and pilot-reading evidence
to `/api/v1/integration-health`. It uses the existing canonical inventory
diagnostics aggregate, including audited authority, ownership epochs, publication
validity and runtime/lease evidence. That repository's visibility changes; its SQL
and classification do not. The service reads local PostgreSQL at a read-only,
repeatable-read snapshot with a five-second transaction limit. No vendor query,
new scheduler, refresh, control transition or persistent write is performed.

FULL health covers every monitored installation; one broken installation cannot
be masked by another fresh one. It uses the existing three-minute publication
boundary. Pilot readings have their independent five-minute boundary. The maximum
successful publication age is reported separately from active registry rows'
existing ten-minute observation-age summary. Attempts do not renew success age.
Reading freshness describes retrieval, not the dates inside the historical archive.

The response distinguishes automatic, manual and disabled refresh, with fixed
reason codes for failures, pauses, missing/future/obsolete evidence, expired
leases and disabled source access. Automatic FULL operation requires both native
switches and the production profile; pilot automatic mode uses its own switch.
Configured-off SQL reads cannot look healthy. Optional disabled write/Sheet
connectors do not degrade healthy read refreshes; writes remain locked.

The page, sidebar, register banner and administration connectors share the result.
The worst enabled refresh state determines the read connector; neither a healthy
pilot nor healthy FULL publication conceals the other's failure. The page shows
the two modes, ages and thresholds, continues its thirty-second polling and
labels failed requests unknown while retaining the last response as old evidence.
Only fixed states, counts and times are exposed to inventory viewers; installation
identities, fingerprints, source payload and raw errors remain excluded.

Targeted backend verification passes 43 tests without skips. It includes actual
PostgreSQL publication/control evidence, live HTTP authentication and demotion
to Viewer, independent failures in both directions, fixed-code privacy and no
source calls or History changes from health reads. The pilot regression fixtures
now explicitly enable their mocked read source rather than implying that a
configured-off source is operational. Frontend lint/build and all 159 frontend
tests pass. The additional browser scenario uses real disposable authentication
and a clearly identified synthetic health presentation response for independent
FULL/readings, failure, unknown/recovery, desktop and mobile views; it does not
claim a live source or exercise production mutations.

All 23 protected source-capture and authority files matched V20 runtime source
`d9350202bdb16b3af8d0e2972927f8ec6fb2710e` at the first checkpoint. The technical
upgrade chain now carries the original scope and date approval through successive
verified image and fallback pairs.

## Production attempt on 27 November

Source `9122080` passed the full gate with 458 backend tests, 375 operator tests
and 18 Chromium workflows. Candidate image `8deaae0a…` passed an exact populated
restart, V20 fallback and return in 1,622.79 seconds. The separate fresh backup
restored the original image `424ff5b7…` in 378.21 seconds. The original import,
database roles and durable workbook checks passed in both exercises.

The host's Docker Compose 2.26.1 rejected `run --pull` before creating the
migration container. The exact schema, Postgres role boundary and original
release override were verified before restarting the existing V20 app and proxy.
Public HTTPS returned ready and served all six V20 assets byte for byte.
Authenticated recovery restored the original FULL permit at active epoch 13.
Both scheduled refreshes cleared all monitor alerts by 00:49 Moscow time. Hashes
for the 182 reviewed bindings and original import rows matched the pre-attempt
baseline, and preserved source inputs verified again.

The release-tool fix in `d8a091d` uses the pinned local image and Compose service
pull policy. Full verification passes with 458 backend tests, zero skips,
375 operator tests and 18 Chromium workflows. Rebuilt image `f295291c…` passed
the corrected migration command on this host using a disposable PostgreSQL
database. The actual migration ran under the limited migration role, produced
the same V20 schema contract and left no test containers, volumes or networks.
Native compatibility passed in 212.87 seconds. The populated encrypted backup
exercise passed in 1,680.20 seconds with candidate restart, V20 fallback and
candidate return. It verified the original import and removed the temporary
resources while the previous V20 image served production.

The corrected image `f295291c…` was deployed on 27 November at 02:19 Moscow time.
The authenticated run repeated the populated round trip on a fresh backup
(1,653.89 seconds) and restored exact V20 from a second fresh backup (358.77
seconds). The guarded apply verified migration, role boundaries, HTTPS and six
static files. FULL ownership resumed at epoch 17 with the original source scope.
Inventory and pilot readings both reported healthy automatic refresh, and the
original import verified. On 27 November a separate public HTTPS check matched
all six deployed static files and confirmed healthy readiness and status.

The automatic 03:30 Moscow encrypted backup booted the exact deployed image in
isolation in 410.47 seconds. It verified the original import and its inputs,
the database role boundary and two durable workbook workflows. It removed its
temporary resources and verified the live service container identities.
