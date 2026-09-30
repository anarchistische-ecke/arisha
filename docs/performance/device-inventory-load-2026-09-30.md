# Isolated device, address and node inventory load — 30 September 2026

This is a measured check of the Phase 1 two-second p95 target for **device,
address and node inventory/detail routes**. It does not cover UUTE routes,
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
  The 772 added nodes equal twice its 386-node count; total active nodes and
  addresses in the restored fixture were 773 and 774, respectively.
- Twenty-five distinct temporary VIEWER accounts logged in over trusted HTTPS.
  Each account warmed all six routes, verifying device/address counts and
  requested detail and node IDs. It then issued 10 requests per route. Device
  inventory requests mixed descending order, single-attachment filter and name
  search; address inventory mixed unfiltered and name search. Each request
  established its own TLS connection. Measured requests ran concurrently;
  login and warmup were excluded from timings.

## Result

| Route | Requests | p95 | Mean | Maximum | Target |
| --- | ---: | ---: | ---: | ---: | ---: |
| `GET /api/v1/devices` | 250 | 1,028.06 ms | 588.33 ms | 1,296.47 ms | ≤2,000 ms |
| `GET /api/v1/devices/{id}` | 250 | 841.94 ms | 460.83 ms | 1,335.95 ms | ≤2,000 ms |
| `GET /api/v1/addresses` | 250 | 855.27 ms | 466.31 ms | 1,144.32 ms | ≤2,000 ms |
| `GET /api/v1/addresses/{id}` | 250 | 706.46 ms | 396.62 ms | 878.58 ms | ≤2,000 ms |
| `GET /api/v1/addresses/{id}/nodes` | 250 | 770.71 ms | 439.90 ms | 963.06 ms | ≤2,000 ms |
| `GET /api/v1/nodes/{id}` | 250 | 764.85 ms | 431.50 ms | 1,766.66 ms | ≤2,000 ms |

All six measured routes passed. The 1,500 timed requests completed in 51.23
seconds. The encrypted restore plus load exercise took 115.16 seconds. The
private machine-readable report is
`~/vzljot-operations/backups/encrypted/restore-verification.json` on Linux;
no source data was copied to the Mac. Temporary credentials and decrypted
backup material were removed with the disposable containers and volumes.
Production readiness and the local monitor returned `UP` and `OK` afterward.

The fixture has simple one-link relationships and synthetic names and types.
This result does not establish p95 for the complete reviewed inventory,
complex attachment distributions, UUTE routes, 31-day readings, MSSQL
reads, or simultaneous background exports. Those checks and owner acceptance
remain open. Re-run with `run_encrypted_restore.py --https-workflow
--inventory-load` and the matching saved image after a fresh verified backup;
the flag seeds only the disposable restored database.

The current pilot snapshot schema limits a snapshot to seven days, so a
31-day pilot reading benchmark would not represent a supported source path.
That target remains open pending a reviewed longer-period readings adapter and
fixture.
