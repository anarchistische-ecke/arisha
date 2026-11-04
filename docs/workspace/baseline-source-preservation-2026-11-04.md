# Preserve original baseline evidence before production import

This operator step runs on Linux only. Real workbooks, discovery identities,
review packets, decisions and private import plans must remain on the server.
The application importer does not upload or preserve an entire source workbook.

`prepare_uute_import.py` now writes private `inputs.json` alongside its plan and
summary. It records all eleven original input paths and SHA-256 values plus the
exact private plan file hash. The manifest is provenance, not a new owner decision.

After the actual authenticated import preview returns `canApply: true`, retain
that response in a private file and run from the Linux project root:

```sh
python3 tools/operations/stage_uute_baseline.py \
  --prepared artifacts/discovery/ACTUAL_PREPARED_DIRECTORY \
  --preview artifacts/discovery/ACTUAL_PREVIEW_RESPONSE.json
```

Use the actual prepared directory and response; these uppercase names are
placeholders. The tool independently reproduces the plan through the original
hash/continuity/header validator, verifies that every preview row is READY, then
preserves the original inputs, entire workbook, plan, preview and input manifest
under `deploy/private-baselines/<API-plan-SHA-256>/`. Files are owner-only (0600),
directories 0700. The path is ignored by Git and covered by the existing backup's
complete `deploy` copy. A manifest records every preserved file hash. Repeating
the same operation verifies and reuses the existing bytes; differing or partial
evidence is rejected. Symlinks, unexpected field maps and inputs outside the
permitted server artifact directories are rejected.

The full original workbook is copied opaquely, including AS:AZ helper content.
No formula is evaluated and helper columns do not become domain records. The
preserved copy can reproduce its plan even if the original discovery directories
are unavailable after a host restore.

Before actual import, take and verify a fresh encrypted backup containing this
directory. The staging result deliberately reports `backupVerified: false`;
copying into a covered directory does not prove a successful backup. Re-preview
against the current publication and obtain the normal same-session fresh
reauthentication proof before the explicit import action. A preserved preview
does not authorize a stale plan or bypass the native ownership/business gates.

The restore drill checks each committed import receipt against its preserved
plan, preview, installation, generation/epoch, evidence hashes and row count.
Missing originals, changed bytes or a mismatched receipt fail recovery validation.
Older schemas without baseline import and current deployments with zero imports
remain recoverable without invented evidence. Recovery bundles require the
preservation verifier and plan builder in their verified source payload.

Synthetic tests cover whole-source retention, permissions, idempotent reuse,
verification after original discovery paths disappear, source and copy tampering,
plan reproduction, blocked previews, changed preview refusal, confinement,
symlinks, interrupted destination preservation and committed receipt mismatch.
No actual production baseline has been staged or imported by these tests.
