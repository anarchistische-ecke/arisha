# Device attachment replacement rehearsal

The rehearsal copies the stopped [Vzljot discovery restore](backup-restore-2026-09-22.md)
into an isolated Docker volume. It marks the disposable database, checks
the retained `NodeEquip` delete trigger, and exercises the transaction as a
principal with attachment insert and delete permission and no scheme mutation
rights. The original volume stays read-only during the copy.

```sh
python3 tools/discovery/run_attachment_rehearsal.py \\
  artifacts/verification/vzljot-attachment-new
```

The fixture exercises six cases.

| Case | Required result |
| --- | --- |
| Destination absent | Insert the existing destination node's attachment, remove both superseded links, verify the destination, and roll back to the original links. |
| Destination absent, commit | Insert the destination attachment, remove both superseded links, commit, and reread the inserted attachment identity. |
| Destination attachment exists | Reuse its identity, remove both superseded links, commit, and verify that it is the only remaining link. |
| Superseded links referenced only by a scheme | Refuse before changing attachments. |
| Superseded links referenced only by a scheme parameter | Refuse before changing attachments. |
| Attachment fingerprint changed | Refuse before changing attachments. |

The runner verifies other equipment attachments, all scheme and scheme
parameter rows, and all nodes before the transaction can commit. It checks
those same invariants after both commit and rollback. The evidence contains
scenario outcomes, dependency types, row counts and trigger and probe hashes.
The two dependency cases select separate devices from the retained rows.
Their evidence requires the expected reference type and the absence of the
other type across all superseded links.

Production reassignment requires reviewed destination bindings, an approved
adapter, repeats against the installed schema and grants, and integration
with command reconciliation, snapshot refresh and audit. The rehearsal
exercises SQL Server behavior on the disposable copy.
