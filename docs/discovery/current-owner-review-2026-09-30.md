# Current UUTE binding review handoff — 30 September 2026

The project owner will review the current-source UUTE bindings and reading
semantics. No decision has been recorded or applied. The private review stays on
`homeserver-ts` under
`/home/appserver/vzljot-operations/artifacts/discovery/review-20260929/bindings/`.
Open `review.html` there through the approved private access method. The page
contains source identities and workbook values; do not place it in Git or a
public web root. Its SHA-256 is
`241f5bd9eba192b5462030db57e3436c7e2eb194c91489f40fdba1a458dd27e3`.

The packet covers 1,060 workbook rows: 183 provisional matches, 225 unresolved
content rows and 652 explicit exclusions. Its SHA-256 is
`f9adaa6ac983b3089e3a6d9327eed50a31d8e01670f067231e30e78a3372bf39`.
The packet includes 48 decision templates. Start with the eight
`provisional_match-*.json` batches, then review address aliases, type variants,
duplicates, unmatched rows and exclusions. Multiple attachments must remain
explicit; neither the first attachment nor a matching name is an approval.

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
