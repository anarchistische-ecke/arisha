# Enabled native permit/preflight CLI — 6 October 2026

Actual Linux complete-packet preparation and enabled preflight passed **19 checks
in 417.67 seconds**, finishing at 2026-10-05 23:53:54 UTC. This closes the isolated
Linux CLI integration item in the [execution ledger](remaining-engineering-goal-2026-10-05.md).
The real-source scope/date decision, retirement and activation remain independent
requirements; no business approval or live ownership change was created.

## What actually ran

`native_release_guard_drill.py` created its own private source/configuration root
and generated Compose project `vzljot-restore-8998edc23617`. It copied the exact
CLI dependencies and audit SQL; subprocesses derived ROOT from those copies,
so they could not read the production environment or Compose project. Saved
candidate, baseline and obsolete image archives were reused through temporary
same-filesystem hard links, without writing/chmodding their bytes. Original
metadata and the previously verified FULL compatibility/state files were copied
and validated against actual Docker image IDs and archive hashes.

Synthetic packet-shaped captures, scope/date and retirement records bound the
actual candidate/rollback pair to a synthetic endpoint/principal/truststore and
the retained synthetic fingerprint. These records are explicitly technical
fixtures, not vendor capture evidence or actual owner/retirement decisions. The
private native-format permit cannot bind the real production source. Its root,
records, permit, configuration, trust bytes and temporary image links were removed.

The actual `inventory_production_release.py prepare-permit` CLI created a mode-0444
permit and canonical policy hash, without claiming activation or changing ownership.
The unmodified pinned V16 image migrated fresh PostgreSQL as `vzljot_migrator`;
runtime grants were reapplied. The actual production-profile candidate booted
as UID 10001 with its original entrypoint and synthetic loopback-confined source.
HTTPS login, CSRF and password reauthentication created native handoff and pause
audit/control/outbox records through the application API. The scheduler stayed
disabled during controlled ACTIVE transitions, so no source capture was attempted.

The database/application containers had the generated project/service labels and
actual rendered Compose service hashes. The real CLI used normal Docker Compose
`exec` and `config`, read the actual isolated PostgreSQL controls through its local
SELECT role, and validated the actual daemon image/archive identities, source
binding, permit bytes/mode and read-only mounts. No Docker/Compose/SQL substitute
or overridden `full_controls` output was used.

## Results

Six successful commands verified:

- complete-packet permit preparation;
- enabled candidate preflight against FULL PAUSED epoch two;
- candidate preflight after all invalid-input probes were restored;
- compatible rollback target preflight;
- candidate-return target preflight;
- enabled preflight after authenticated resume/pause advanced ownership to epoch four.

Thirteen expected refusals covered:

- ACTIVE initial and resumed controls;
- deferred scope/date decision;
- changed capture and compatibility-proof bytes;
- changed source identity and trust bytes;
- writable certificate mount and writable/symlinked permit;
- stale control epoch and invalid audit-event link;
- obsolete actual saved image.

The deferred decision produced no output permit. Every file probe restored its
original bound bytes/mode, and audit-link/epoch probes restored control values
without rewriting append-only History. Complete retained native/source state was
unchanged after the read-only CLI probes.

The actual baseline `bccda47` then booted against the same V16 database, followed
by actual candidate `f3dba0b` return. Each boot served authenticated paused native
status, fixed inventory/detail/source History and selected XLSX values through its
own trusted HTTPS proxy. The three complete state-file byte hashes are identical:
`abf908a500fb88214a84b085cd0f5a3f4f163bef8a24443fe65f27ba46df8b51`.
Authenticated resume advanced epoch two→three; preflight refused ACTIVE. A fresh
password proof paused three→four; actual enabled preflight passed again.

## Evidence and cleanup

Linux-only evidence remains at
`/home/appserver/vzljot-operations/artifacts/releases/native-cli-guard-20261006-attempt1`:

- `integration.json`, SHA-256
  `1261a8134a9224e4124acc1de1be0c509289f612284e035c700fd63620654de0`;
- all nineteen command logs with retained hashes, copied-command source hashes,
  and `before.json`, `rollback.json`, `candidateReturn.json`;
- `independent-verification.json`, SHA-256
  `8cca9a6f84a532a309f0a0df07b6b08723a9d5380617c299d0ec3cd88c1bab75`.

Independent verification rechecked command log hashes and six successful
enabled/prepare outputs, all retained state bytes, installed command sources,
unchanged saved image archives and the original four-phase FULL proof. The private
root, generated containers, networks and volumes were absent. Production was
independently healthy on V16 with 168 current readings and zero FULL owners,
activation controls and active UUTE bindings. Its actual disabled-registration
preflight passed; backup-hash monitor was OK with no deferred checks.

Source commit `5e62658` passed full gate
`20261005T234746Z-bigwork-verify-a9c05a3aa84a`: 331 backend tests with zero skips,
119 frontend tests, 14 Chromium checks, 146 discovery and 95 operations tests,
plus contract/lint/build/security/role checks. Tested source comparison is MATCH.
Three new unit checks cover the Linux boundary, original bound-byte restoration
after a failed probe and removal of private image links without modifying saved
archive/source bytes. First Linux execution passed without an application change.

This completes engineering CLI integration against a complete technical fixture.
Live activation still requires the real source-bound review/retirement records
and compatible proof fingerprint. Representative failures/load, host telemetry/
alert integration, bootstrap/release automation and external acceptance remain
in the full execution ledger. Excluded later-phase modules are unchanged.


## Explicit installation/fingerprint binding

A follow-up usability check found that fixed fixture constants could not generate
an image-compatibility report matching another reviewed packet. Source `5a7edcc`
now accepts validated `--installation-id` and `--projection-fingerprint` inputs
before image/resource access. Both flow through fixture installation/snapshot SQL,
native permit/controller requests, actual API fingerprint checks and retained
state/report metadata. The CLI integration takes the same inputs from its validated
compatibility report. Defaults preserve the original technical fixture; setting
metadata does not capture or approve source data.

The actual four-phase image exercise passed with a distinct synthetic UUID
`12345678-1234-4234-8234-123456789abc` and fingerprint `c` repeated 64 times in
175.49 seconds, finishing at 2026-10-06 00:07:46 UTC. Its four state hashes match
`2653335b1249f697d3656468870cbedfec4db708ae2546b5131b5e77509be7da`.
The complete real CLI pipeline then passed all nineteen checks in 398.15 seconds,
finishing at 00:14:41 UTC, with actual candidate/rollback/return and authenticated
resume/pause to epoch four. Its three retained state hashes match
`5bc445bb30761a8df205c705fbf8db167c705c30e8f5c27f282efc0ca4b58658`.

Linux-only evidence:

- `artifacts/releases/native-full-binding-20261006/compatibility.json`, SHA-256
  `f1db4aa8c2bcdd78d5807e01f68a37b6c2fec92da9454ad9294929034565d0e7`;
- `artifacts/releases/native-cli-binding-20261006/integration.json`, SHA-256
  `e84eea4ce16542db8a300b3944d4aefcc00363baf7dbe8792a90a97812869162`;
- its `independent-verification.json`, SHA-256
  `5c606f5de10e8b90e0a0b32f298efa8c4fd8b0d53eec9ec57f07359a7d815a1e`.

Independent verification revalidated the explicit metadata, saved archive/daemon
identities, full proof and all command-source/log/state bytes. Both exercises'
resources and private input roots were absent. Production remained healthy on
V16 with 168 readings, zero FULL/control/active UUTE rows, disabled registration
and an OK backup-hash monitor. Source revisions, prior tools and both run outputs
remain under `artifacts/releases/native-cli-tools-20261006/r2` on Linux.

Final gate `20261006T000440Z-bigwork-verify-86cface301bb` passes 331 backend tests
(zero skips), 119 frontend, 14 Chromium, 146 discovery and 98 operations checks,
plus all contract/lint/build/security/role stages, with source MATCH. Three new
checks refuse invalid/injected metadata before image access, check alternate
metadata propagation and reject retained controls for the wrong installation.
No live scope, actual owner decision or excluded later-phase implementation changed.
