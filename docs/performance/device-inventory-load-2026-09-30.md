# Isolated device inventory load — 30 September 2026

This is a measured check of the Phase 1 two-second p95 target for the **device
inventory and device detail APIs only**. It does not cover UUTE/address routes,
31-day readings, reports, or a representative source distribution.

## Setup

- Host: `homeserver-ts` (2 CPU cores, 3.8 GiB RAM).
- Application: saved production image
  `vzljot-operations:selected-xlsx-20260930` at
  `sha256:db73da9be895c9e3cac334e260234f4de67177650e3a23752f2111b1c289a75e`.
- Recovery point: verified Linux encrypted backup
  `20260930T153513.830204Z.tar.gz.age`. The drill verified its archive,
  PostgreSQL tables, three active artifacts, runtime role limits, application
  startup and CA-validated HTTPS login/logout before load. It did not change the
  production database.
- The restored application contained one active pilot device. The drill added
  4,491 synthetic devices, 772 synthetic nodes and addresses, and one active
  NodeEquip link per synthetic device in the disposable database. The resulting
  4,492 active devices equal twice the 2,246-device 29 September source capture.
  The 772 synthetic nodes equal twice its 386-node count.
- Twenty-five distinct temporary VIEWER accounts logged in over trusted HTTPS.
  Each account warmed the inventory and one detail route, verifying the full
  device count and requested ID. It then issued 10 inventory and 10 detail
  requests. Inventory requests mixed descending order, single-attachment filter,
  and name search. Each request established its own TLS connection. Measured
  requests ran concurrently; login and warmup were excluded from timings.

## Result

| Route | Requests | p95 | Mean | Maximum | Target |
| --- | ---: | ---: | ---: | ---: | ---: |
| `GET /api/v1/devices` | 250 | 1,265.61 ms | 774.57 ms | 1,735.70 ms | ≤2,000 ms |
| `GET /api/v1/devices/{id}` | 250 | 1,103.58 ms | 633.53 ms | 1,581.04 ms | ≤2,000 ms |

Both measured device routes passed. The 500 timed requests completed in 19.94
seconds. The encrypted restore plus load exercise took 84.39 seconds. The
private machine-readable report is
`~/vzljot-operations/backups/encrypted/restore-verification.json` on Linux;
no source data was copied to the Mac. Temporary credentials and decrypted
backup material were removed with the disposable containers and volumes.
Production readiness and the local monitor returned `UP` and `OK` afterward.

The fixture has simple one-link relationships and synthetic names and types.
This result does not establish p95 for the complete reviewed inventory,
complex attachment distributions, UUTE/address routes, 31-day readings, MSSQL
reads, or simultaneous background exports. Those checks and owner acceptance
remain open. Re-run with `run_encrypted_restore.py --https-workflow
--inventory-load` and the matching saved image after a fresh verified backup;
the flag seeds only the disposable restored database.
