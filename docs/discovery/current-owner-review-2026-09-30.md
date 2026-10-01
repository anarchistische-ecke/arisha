# Current UUTE binding review handoff — 30 September 2026

Follow-up, 2 October: all 183 original decisions were revalidated unchanged
against fresh inventory. Use the current private page at
`artifacts/discovery/review-20261002-revalidation/bindings/review.html` for
remaining decisions. The [continuity record](current-samples-and-binding-continuity-2026-10-02.md)
pins the refreshed packet. Original approval files and the historical commands
below remain intact; new decisions require the current packet/input hashes.

The project owner bulk-approved the 183 unambiguous current-source UUTE matches
on 30 September. The 225 unresolved content rows and reading semantics remain
pending. The private review stays on
`homeserver-ts` under
`/home/appserver/vzljot-operations/artifacts/discovery/review-20260929/bindings/`.
Open `review.html` there through the approved private access method. The page
contains source identities and workbook values; do not place it in Git or a
public web root. Its SHA-256 is
`241f5bd9eba192b5462030db57e3436c7e2eb194c91489f40fdba1a458dd27e3`.

The packet covers 1,060 workbook rows: 183 provisional matches, 225 unresolved
content rows and 652 explicit exclusions. Its SHA-256 is
`f9adaa6ac983b3089e3a6d9327eed50a31d8e01670f067231e30e78a3372bf39`.
The packet includes 48 decision templates. All eight
`provisional_match-*.json` batches are covered by the approval below. Continue
with address aliases, type variants, duplicates, unmatched rows and exclusions.
Multiple attachments must remain
explicit; neither the first attachment nor a matching name is an approval.

## Recorded bulk approval — 30 September 2026

At `2026-09-30T19:30:00.417353+00:00`, the owner's explicit instruction
“approve the unambiguous matches” was recorded under reviewer
`Project owner (this task)`, consistent with the existing decision register.
This is bulk owner authorization; individual manual inspection of every row and
independent reviewer authentication are not asserted.

Each approved row has an exact normalized serial/type/address match, one device,
one attachment, one node and one active scheme explicitly linked to that
attachment. The decisions retain both node and scheme IDs as `NODE_AND_SCHEME`.
No ambiguous candidate or duplicate was selected. The original packet, workbook,
HTML and templates remain unchanged.

The new private mode-0700 directory on `homeserver-ts` is:

```text
/home/appserver/vzljot-operations/artifacts/discovery/review-20260929/decisions/owner-unambiguous-20260930T193000417353Z/
```

Its mode-0600 files are:

| File | SHA-256 |
| --- | --- |
| `approved-bindings.json` | `eae8001200dab1b383534a10fdcc2143291b63f91cd5d797e6cae82eacbda74b` |
| `approved-bindings.validation.json` | `947a58c7b108c234d48b448d4e106d4c69b9a867c916bf9e81a4ec990239e633` |
| `approval-summary.json` | `760d081f15b6985c1f25a9d334a08ebf56f9bb1af9e7ae001513076c021c726c` |

The repository validator passed against the retained reconciliation, identity,
workbook and field-map hashes, checking all 183 decisions together. It reports
183 `APPROVE_BINDING` decisions and 877 unreviewed rows: 225 unresolved content
rows plus 652 excluded evidence rows. The remaining content categories are
119 address aliases, 54 unmatched rows, 32 type-hyphen variants, 10 type-specificity
variants, eight duplicate rows and two multiple-device ambiguities.

The excluded evidence rows retain their original classification without a new
owner exclusion decision. `automaticImportAllowed` and `capabilityApproved`
remain false. No application import, workbook update or Vzljot write was performed.
The approval is tied to the September 22 workbook and September 29 source
identities; later input changes require revalidation and review of changed rows.
Reading semantics, the global UUTE definition and overall phase acceptance remain
separate decisions.

## Further review

For each reviewed batch, copy the template into the private mode-0700
`review-20260929/decisions/` directory. Retain only rows actually decided.
Each decision needs `APPROVE_BINDING`, `EXCLUDE` or `DEFER`, a named reviewer,
offset-bearing decision time and specific reason. Approval also needs the exact
retained candidate IDs and any duplicate resolution. Do not edit packet or row
hashes and do not import decisions directly into the application.

Validate a completed decision file on Linux:

```sh
cd ~/vzljot-operations
python3 tools/discovery/binding_review.py validate \
  --packet artifacts/discovery/review-20260929/bindings/packet.json \
  --decisions artifacts/discovery/review-20260929/decisions/REVIEWED-BATCH.json \
  --report artifacts/discovery/review-20260929/reconciliation.json \
  --identity artifacts/discovery/current-20260929-discovery-account-v3/identity.json \
  --workbook artifacts/discovery/baselines-20260929/source.xlsx \
  --output artifacts/discovery/review-20260929/decisions/REVIEWED-BATCH.validation.json
```

Use a new output filename for every review. A passing validator proves only
structure and evidence linkage, not the reviewer's identity or business
acceptance. The current workbook is from 22 September and source identities
from 29 September; keep that time difference visible when deciding.

The [reading/report decision matrix](phase0/reading-report-decision-matrix.json)
is a historical starting point, not a current approval. The reading-semantics
decision is separate: current archive samples,
desktop/vendor examples, units, timestamp and interval interpretation and an
explicit limited-quality scope remain outstanding. The SPT940 pilot's historical
temperature match cannot approve other device families. The owner can record a
defer decision without enabling a capability.

## Shared History reader — 30 September 2026

The deployed History workspace now lists existing pilot device observations and
the current user's saved-view/export events with filters and before/after values.
Personal operations remain owner-only, including for administrators. External
events return no exact source change time; the previous successful publication
is an observation reference, not a guaranteed mutation-time bound. The browser
and encrypted trusted-HTTPS restore verified the reader, pagination and logout
revocation. This exposes existing application events; the file-based binding
approvals above have not been imported. Wider inventory and additional workflow
history remain open. See the [current plan](../16-readiness-and-completion-plan.md).
