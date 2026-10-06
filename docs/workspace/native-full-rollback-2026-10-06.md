# Native FULL saved-image rollback — 6 October 2026

The actual four-phase Linux exercise passed in **176.70 seconds**, finishing at
2026-10-05 23:33:42 UTC. It used unmodified saved application images, a fresh V16
PostgreSQL database and synthetic retained topology. It proves technical native
FULL image compatibility; it does not approve source mapping or wider activation.

| Phase | Actual Docker image | Result |
| --- | --- | --- |
| before | `f3dba0b` operational V16 candidate | PASS |
| candidateRestart | `f3dba0b` | PASS |
| rollback | `bccda47` native runtime baseline | PASS |
| candidateReturn | `f3dba0b` | PASS |

The candidate was validated against saved release metadata, actual daemon ID
`sha256:f3dba0be4aa9de68272eaa6966bec052d6d4592e476a689535f31926437fd3c2`
and archive SHA-256
`c17fbad8535e671855a34a4bcbdd452a1b815e5179eaacc0c5f68eb86cce279c`.
The distinct baseline ID is
`sha256:bccda47cc88aa56b6eef829187e83336255c3d10c43d8660ab86247a13594930`,
archive SHA-256
`d7c2ff1cb09fd23a17c39c56e65904f320f6fb20c85497e4099297191edd2206`.
The obsolete `017ae67` image was refused by the actual host configuration guard.

## Native execution and retained state

Fresh migrations ran from the pinned candidate as `vzljot_migrator`; runtime
grants were reapplied. Each application used its original Java entrypoint as UID
10001 with the production profile and native registration enabled. Authenticated
HTTPS login, CSRF and password reauthentication created PILOT→FULL handoff and
ACTIVE→PAUSED control through the native API, producing actual application-actor
audit/outbox rows. No fixture activation controller or replacement application
jar was used.

The retained topology was then seeded into this disposable database: one address,
two nodes including a hidden node, two devices, two current and one inactive
attachment and one excluded scheme. Three attachment intervals include retained
closed history. Two source-device History events and the native ownership events
have retained outbox rows. The fixture also includes a published generation,
durable success/failure/expiry counters and an independent pilot reading pointer.
This exercise does not claim native source capture or publication reconciliation.

Every phase checked the actual image/network/artifact mount, FULL epoch two,
PAUSED native audit/control, complete topology including inactive rows, attachment
intervals, native/source History and their complete outbox rows, counters and
pilot reading values/pointer. New personal login/download activity is outside the
source/native History hash. Authenticated device list/detail and source History
were reconciled to fixed fixture values; selected XLSX reconciled all eleven
columns, unknown dates, multiple attachment count and literal formula-like text.
The scheduler was enabled for the three restart/rollback phases; PAUSED ticks
left the retained state unchanged.

All four canonical state-file byte hashes are:
`154c281480d9683c3814adb017c956c9c03fe07cb328cce9e0e7101f94fc4153`.
Host probes refused mismatched source identity, running image, obsolete image,
writable permit and symlinked permit. Changing the mounted permit bytes also
produced `INVENTORY_PRODUCTION_PERMIT_INVALID` from the actual running native API;
restoring the original bytes restored valid access.

The app/database network was internal and had no published ports. The synthetic
SQL hostname resolved to the application's own loopback; its synthetic database,
principal and trust bytes cannot bind the real production source. Only the HTTPS
proxy had a second bridge and a host-loopback port, with its own disposable CA.
No vendor call, production ownership change or real owner decision occurred.
The generated native-format permit and decision hashes are technical fixtures,
not independent approvals. The fixed synthetic projection fingerprint must not
be substituted into a real current-source review packet.

## Retained evidence and verification

Linux-only evidence is under
`/home/appserver/vzljot-operations/artifacts/releases/native-full-rollback-20261006-attempt4`:

- `compatibility.json`, version `inventory-full-image-compatibility-v1`, all twelve
  required checks true; SHA-256
  `bd45be66897ca606e2752c3050b309107bcc86b91fbd3185fbddac78f7ecf029`.
- `before.json`, `candidateRestart.json`, `rollback.json`, `candidateReturn.json`,
  distinct read-only state files with identical hashes and actual image IDs.
- `independent-verification.json`, revalidated saved archives/daemon IDs/state
  bytes, verified cleanup and healthy unchanged production; SHA-256
  `fe4c4225331b7cd23a3e05099f7ee8f28dafe2429d49ab7d99c6b11d6ecb6d27`.

All resources for `vzljot-restore-3a0259c3ca76` and temporary fixture files were
independently verified absent. Production remained healthy on `f3dba0b` with
168 current readings, zero FULL owners, activation controls and active UUTE
bindings. The actual disabled-registration production preflight passed and
the independent backup-hash monitor was OK with no deferred checks.

The tool/fixture source is committed at `7a93508`; five installed Linux file
hashes match the workspace. Prior tools, revisions and unsuccessful attempt logs
are retained under `artifacts/releases/native-full-tools-20261006`. The first
connection interrupted; a subsequent fresh-PG startup race required waiting for
the final TCP server rather than initdb's temporary Unix-socket server. A History
fixture precision label was corrected to OBSERVATION_ONLY; application checks
were retained. Each unsuccessful exercise removed its owned resources.

Final full gate `20261005T233032Z-bigwork-verify-79d3c675cd53` passed 331 backend
tests with zero skips, 119 frontend tests, 14 Chromium checks, 146 discovery and
92 operations tests, plus contract/lint/build/security/role checks. The tested
source comparison is MATCH. New operations checks cover changes to inactive
links/audit/outbox/readings, missing retained state and cleanup after a lost Docker
creation acknowledgement. The immediate workbook verifier keeps the durable
format's formula/archive/value checks without inventing a provenance sheet.

Enabled permit preparation/preflight against a complete technical packet is now
verified by the [Linux CLI exercise](native-cli-integration-2026-10-06.md). The actual
source-bound independent owner records are still required. Wider activation, representative failure/load,
host aggregate integration, bootstrap/release automation and external acceptance
remain in the [full execution ledger](remaining-engineering-goal-2026-10-05.md).


The repeatable tool now accepts canonical installation UUID and projection
fingerprint metadata. A second actual image-pair run used a different synthetic
binding and passed all four phases in 175.49 seconds; complete CLI preparation/
preflight against that proof then passed nineteen checks in 398.15 seconds.
The [explicit binding record](native-cli-integration-2026-10-06.md#explicit-installationfingerprint-binding)
retains hashes, independent cleanup/production verification and the final full
98-operations gate. This removes source-constant editing from the operator workflow
without inferring source approval from a supplied fingerprint.
