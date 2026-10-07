# Offline month-sized export workload — 7 October 2026

## Scope

The server is unavailable. This rehearsal runs a freshly source-compiled Java
JAR on the Mac with the production application profile, a disposable public
PostgreSQL dependency and synthetic data. No application image is transferred,
loaded or run. No SSH, SQL Server, retained capture, source row, real key or
production connection is used. The synthetic TLS key/certificate and session
files exist only in the owned temporary directory and are removed.

This is local application correctness/load evidence. TLS is terminated by the
standalone Java server using a generated, explicitly trusted certificate; every
request establishes a new validated TLS connection. The Linux acceptance harness
uses the saved application image and public Caddy proxy on the actual server.
Its image, JVM/container/resource limits, hardware and TLS topology remain
unverified by this local rehearsal. Local latency cannot close Linux performance,
recovery timing, source compatibility, deployment or owner acceptance.

Application code at `95e43292878dfc6c04dbfcc7abb278ac01521be4` exactly matches the
non-document source hashes in full gate
`20261007T105154Z-bigwork-verify-b24f6c709261` (364 backend tests, zero skips,
314 operations, 119 frontend, 14 Chromium and all remaining checks). The local
compile skips duplicate unit execution; it is not presented as a new full gate.
The new backend-only JAR independently reconciles all 26 runtime resource hashes
and 128 top-level source classes; SHA-256:
`64794aa72445033983a26955ef65e7ed6d4edea8b24c58f5aeede83c54b33ac5`.
All 531 current source names/hashes remain unchanged throughout the rehearsal.

## Workload and verified results

The shared representative fixture uses the published aggregate counts recorded
in the [Linux load record](representative-load-2026-10-06.md), entered explicitly
as a synthetic template. No fresh capture validation or source measurement is
claimed here. It generates 4,494 devices, 772 nodes, 80 addresses, 770 schemes,
816 UUTE rows and 5,561 adverse active attachments, including hidden/excluded,
unattached, dense, multiple and absent-address cases. The 31-day snapshot has
744 hourly positions per allowlisted device, including missing timestamps,
null values, zeros and UNKNOWN quality. Every reading position reconciles across
21 complete cursor pages; period/API/export/database refusals also pass.

Twenty-five separate REPORT_MANAGER accounts concurrently admit 25 full filtered
inventory XLSX and 25 month-sized reading XLSX jobs with workers disabled.
The application restarts with ordinary workers enabled. Its separate PostgreSQL
runtime role, secure sessions, normal scheduling/polling, ten-connection pool and
original sixty-second inventory processing deadline are retained. No row, job,
account, request count, deadline or latency target is reduced.

All 2,500 interactive responses match the shared fixture oracle. Five inventory
and five reading jobs have database start/finish intervals overlapping the
interactive run. All fifty jobs succeed and all fifty downloads match their
stored artifact hashes. Every inventory value in eleven columns, formula refusal
and frozen provenance, and every reading value, quality, UTC/Moscow timestamp
and source provenance are reconciled. Totals are 112,350 inventory rows and
18,600 reading rows. An independent audit reopens all fifty retained archives and
rechecks every cell against generated expected values, artifact sizes/hashes,
provenance, distinct requesters/jobs/artifacts and generation/overlap intervals.

Maximum individual inventory generation is 2.292106 seconds; reading generation
is 0.970067 seconds. Queue-to-finish maximum is 64.436449 seconds, which includes
admission, restart and waiting behind earlier jobs; it is not a processing-deadline
violation. The 98 independently audited queue samples observe at most ten runtime
connections and satisfy both worker concurrency caps. Startup XLSX initialization
is 843 ms in the generation process. No connection-timeout or export-deadline
exception appears in the retained application logs.

The interactive run takes 16.06 seconds; these p95 values describe this Mac,
standalone-Java TLS topology and synthetic workload only:

| Route | Requests | Local p95 ms | Existing target ms |
| --- | ---: | ---: | ---: |
| devices | 250 | 292.01 | 2000 |
| deviceDetail | 250 | 221.27 | 2000 |
| addresses | 250 | 203.21 | 2000 |
| addressDetail | 250 | 153.81 | 2000 |
| addressNodes | 250 | 199.17 | 2000 |
| nodeDetail | 250 | 202.82 | 2000 |
| uutes | 250 | 229.07 | 2000 |
| uuteDetail | 250 | 217.76 | 2000 |
| uuteDevices | 250 | 218.33 | 2000 |
| readings31Days | 250 | 269.38 | 5000 |

## Retained evidence and cleanup

The terminal runner completes in 92.76 seconds. Independent audit confirms the
owned PostgreSQL container and all three owned migration/admission/generation
Java processes are absent, with normal graceful-shutdown/pool-close log evidence.
The first setup attempt missed the synthetic installation registration and
failed on its actual foreign-key constraint before admission/load. It is retained
under `attempt-1`; its owned database/process cleanup is independently confirmed.
The corrected run uses the same shared installation fixture as the Linux harness.
This setup correction changes no application source or acceptance condition.

Local evidence directory:
`artifacts/deployment/offline-export-workload-20261007`.
It retains `run-workload.py`, `audit-workload.py`, both complete source/hash maps,
compile/application/database logs, all fifty synthetic workbooks, job records,
queue samples, terminal report and independent audit. Its exact principal hashes:

- Terminal report: `f58f4fedceb908e6ae1ec73dc5c62494117896576689af4e4031513778ac5d82`.
- Independent audit: `3891268d5a15c7211d3bc9d9dedafa7d8736752b8ced224d38c34b5ea2966a82`.
- Verified job records: `47e944a41fc94350951e38190efdb3c621cd1e5c8ebf305140610fd802dccbb6`.
- Queue samples: `6876ef2b618ea1945612694ed7349c148cca0398ae756a7110ff83f98baf9f68`.
- Runner: `3815a39cefcee10265979a073effb7d8f1fd495f54d67e2cd46267ab96732a86`.

This closes the offline source-JAR fifty-workbook rehearsal. The actual Linux
month-sized saved-image workload remains the required next failure/load check
when the server returns. Linux image/release/recovery/source-cadence integration
and external review/host/remote requirements remain open in the
[full execution ledger](remaining-engineering-goal-2026-10-05.md). The complete
objective remains active; no excluded later-phase implementation is introduced.
