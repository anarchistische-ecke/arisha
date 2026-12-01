# Verification-date write rehearsal

The rehearsal copies the stopped, network-isolated
[Vzljot discovery restore](backup-restore-2026-09-22.md) into a temporary
Docker volume. Both the copy operation and the SQL Server use
`--network none`. Only the disposable copy is renamed and made writable.
The original volume is mounted read-only during the copy. The runner
requires the original container to be stopped and removes the disposable
server and volume on exit.

```sh
python3 tools/discovery/run_verification_rehearsal.py \
  artifacts/verification/vzljot-verification-restore-new
```

The SQL probe requires the exact disposable database name and marker.
It reads one eligible equipment row with a principal allowed to select
the verification fields and edit metadata. The principal can update the
two verification date columns. The probe checks that updates to the name
and row version and reads of the device password are outside its grants.

| Check | Observed on the retained restore |
| --- | --- |
| Stale row version | Zero affected rows |
| Stale next-verification date with the current version | Zero affected rows |
| Matching locked preconditions | One affected row |
| Bulk date rule | Existing next value became last and the proposed date became next |
| Vendor event marker | The equipment's latest marker changed with operation 1 and the rehearsal session |
| Rollback | The original dates and marker were restored |
| Commit | The new dates and marker remained visible on reread |
| Vendor edit metadata | `RowVersion`, `TimeLastEditUtc` and `UserIdLastEdit` stayed unchanged |

The evidence stores the trigger digest, probe digests and outcomes.
The trigger digest matches the retained discovery catalog. Vendor marker behavior establishes a latest-event notification for the
tested SQL Server restore. The original source backup and its restore
provenance are recorded separately.

## Installed-client evidence

Use the [read-only observation query](../../tools/discovery/dba/verification_edit_observation.sql)
for one DBA-approved equipment ID. Capture the row immediately before
and after one controlled edit through the supported desktop client or
vendor API. Retain both observations privately with the installed build,
edit mode, operator and timestamps. Capture the three edit metadata
fields and the event marker alongside the two dates. Compare whether the
client increments the version, writes a UTC edit time and records the
operator, and check how it handles the previous next date.

Approval of the exact adapter contract still requires those observations,
review of the installed schema and grants, and a rehearsal under the
approved runtime identity. Arisha's source-write capability remains
disabled.
