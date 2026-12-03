# Native inventory scope/date review preflight — 5 October 2026

`tools/discovery/inventory_handoff_review.py` prepares a concrete owner-review
packet from retained native SQL Server evidence and the saved deployed image.
It runs on Linux, reads local files only and writes a new private review directory.
It does not connect to a database, publish inventory or authorize a runtime driver.

## Evidence binding

Preparation requires two complete native captures with the same explicit
candidate projection fingerprint, five matched type contracts, available SNAPSHOT
isolation, successful consistent topology capture and no date-conversion failure.
Evidence and private snapshot hashes must match the retained public summaries.
Each capture must still report capabilityApproved, mappingReviewed and published
as false. The tool checks positive unique projection identities, attachment
references, exact bounded group counts and explicit hidden/excluded flags before
calculating aggregate scope facts. This is a review of captured evidence; the
native adapter remains responsible for its complete topology validation.

The current capture image must match a `DEPLOYED_VERIFIED` release manifest.
The actual saved image archive is streamed and hash-checked. This binds a proposed
review to the observed image and retained bytes; it does not authenticate a
manifest or prove that the image supports a future production FULL driver.
The packet explicitly labels existing image recovery as
`PILOT_ONLY_FULL_COMPATIBILITY_UNPROVEN`.

The packet binds the exact evidence/snapshot/summary bytes for both captures,
release manifest and image archive. It contains fixed topology-v1 policy, the
10,000-row limit, projection fingerprint and application image identity. Before
writing, preparation recomputes the packet against those inputs. Revalidation
rehashes every input and reconstructs all policy, aggregate and open-gate fields;
changed input or edited packet content is rejected. Updating a release manifest,
image, capture or policy therefore requires a new packet and decision.

## Concrete review facts

The packet compares rows by external source identity and reports only per-group
added, changed and no-longer-observed counts. Capture timestamps do not count as
content changes. Absence remains no longer observed, without inferring deletion.
Aggregate scope includes unattached and multiply attached devices, hidden nodes
and excluded schemes. Private names, serials, source IDs, rows, queries and
credentials are never forwarded to standard output.

Date facts require zero JDBC/native local-value mismatches, complete null/matched
counts and bounded non-midnight counts for all four Equip/MeasureScheme fields.
These date checks were captured in a separate transaction from topology; matching
counts do not establish cross-transaction consistency. The proposed policy retains
native local timestamps in payload and projects their local date without zone
conversion. Midnight observations do not approve timezone, vendor quality or
business verification semantics.

## Explicit review record

The new directory contains `packet.json` and `decision-template.json`, mode 0600
inside a 0700 directory. Preparation never overwrites evidence or an existing
review. The template starts at DEFER with blank reviewer, reason and timestamp.
A review record must bind packet and policy hashes, use DEFER or
APPROVE_SCOPE_AND_DATE_PROJECTION, and include reviewer, reason and an offset time
that is not in the future.

Validation checks record structure and current evidence binding. It does not
authenticate the reviewer or substitute for direct owner authorization. Its
public output retains capabilityApproved=false and runtimeActivationAllowed=false,
even for a structurally valid scope/date approval. This record is separate from
the verification-only fixture handoff descriptor; supplying it cannot instantiate
any production writer, scheduler, endpoint or activation control.

Production driver implementation, source/installation binding, measured FULL
image rollback, legacy-process retirement, live outage/reconciliation/load and
operator authorization remain explicit open gates. A scope/date decision cannot
close them or accept Phase 1.

## Linux commands

From the retained Linux project root, after a fresh native capture and saved-image
verification:

```sh
python3 tools/discovery/inventory_handoff_review.py prepare \
  --current artifacts/discovery/native-inventory-20261005-handoff-v1 \
  --previous artifacts/discovery/native-inventory-20261003-capture-v2 \
  --release artifacts/releases/activation-diagnostics-20261005 \
  --fingerprint 711dcedd8a3335a58af86e7075c7a77f5463f83cf5c61b2c8f75773419dd3906 \
  --output artifacts/discovery/native-handoff-review-20261005-v1

python3 tools/discovery/inventory_handoff_review.py validate-review \
  --packet artifacts/discovery/native-handoff-review-20261005-v1/packet.json \
  --decision artifacts/discovery/native-handoff-review-20261005-v1/decision.json
```

If the saved release manifest records `BUILT_VERIFIED_NOT_DEPLOYED` and a
separate guarded application receipt records the deployment, include
`--deployment-receipt artifacts/releases/<application>/execution.json` when
preparing the packet. The completed receipt must bind the release directory,
source commit, release manifest and image archive hashes, and the same final
and runtime image observed by the current capture. Review validation rechecks
those bindings and the exact receipt bytes. Keep the saved manifest and
receipt as recorded by their respective commands.

The owner-reviewed decision is a separate new file; the retained template and
packet stay unchanged. CLI failures expose a fixed message without paths, source
values or exception text. Absolute/escaping input paths, symlinked files or parent
directories, duplicate JSON keys, nonfinite values and oversized JSON are refused.
Raw captures, image archives, decision records and source credentials stay on
Linux. This tool introduces no schema migration or application-image change.

Verification and actual Linux evidence are recorded in the readiness plan and
[deployment record](../../deploy/homeserver.md).


## Linux execution and verification

The 5 October capture used the exact deployed activation-diagnostics image, the
existing reviewed SELECT scope and unchanged SNAPSHOT settings. Capture completed
at 13:20:28 UTC (16:20:28 Moscow) in about 0.346 seconds. Its projection fingerprint
is unchanged from 3 October. Counts are 40 addresses, 386 nodes, 2,247 devices,
2,269 attachments and 385 schemes, including 12 unattached devices and 34 with
multiple attachments. No projected row was added, changed or ceased to be observed.
No native/local date mismatch or non-midnight value was observed; the contract
continues to preserve future non-midnight values without inferring timezone.

The private packet is `artifacts/discovery/native-handoff-review-20261005-v1/packet.json`
on `homeserver-ts`, SHA-256
`b198444b52178e0d2fdac155b72896d4afbcb8e1861ee5a769b70f78fee28aef`.
Policy SHA-256 is
`d73cf71b45aa3ee3e496417129647db7ca6ae6ad733e4c3a6454e19e68fecba6`.
The deferred template awaits a direct owner decision. Live revalidation passed;
raw captures, source credentials and saved images remain on Linux.

The full gate passed 279 backend tests without skips, 110 frontend tests,
12 Chromium scenarios, 145 discovery and 42 operations tests. Fifteen additional
review regressions passed. Evidence:
`artifacts/verification/20261005T132130Z-bigwork-verify-3313df2cf5e0`.
No application image, schema, ownership or source-writing capability changed.
