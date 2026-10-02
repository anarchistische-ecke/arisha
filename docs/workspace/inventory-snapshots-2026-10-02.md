# Broader inventory snapshot foundation — 2 October 2026

This increment implements a complete, bounded topology projection, an explicitly
constructed SQL Server adapter, and a transactional PostgreSQL publisher tested
against synthetic fixtures. It does **not** activate broader production ingestion.
The existing historical SPT940 pilot remains the only running source pipeline.

## Source contract and consistency

`InventorySnapshot` contains addresses with parent identities, nodes with optional
address identity and hidden state, devices with type/modification identities and
names, attachments, and metering schemes with definition/optional attachment
identities, raw start/end values and exclusion state. Lists are immutable and
sorted by source ID. Each collection is limited to 10,000 rows. Invalid IDs,
duplicates, dangling relations, address cycles/depth/path overflow, duplicate
current device/node pairs, cross-node scheme attachments, unsafe text and invalid
capture windows prevent publication. A device can have zero, one or several
attachments; this does not create or choose a UUTE binding.

`MssqlInventoryGateway` uses five fixed, prepared SELECT projections over eight
allowlisted tables: Address, Node, Equip, EquipType, EquipTypeModification,
NodeEquip, MeasureScheme and Scheme. Catalog joins preserve missing references so
validation fails rather than dropping orphaned devices/schemes. Each scan requests
10,001 rows, rejects the overflow row, uses a five-second statement timeout and
bounded fetch size, and includes hidden/excluded records. No vendor DML, procedure
execution, archive reads, SQL Server configuration changes or free-text notes are
part of this adapter.

The adapter requires the database's **existing** `snapshot_isolation_state=1` and
uses one SNAPSHOT transaction for all five projections. Statement-scoped
READ_COMMITTED_SNAPSHOT cannot establish this capture's cross-query consistency.
An unavailable/transitioning isolation state stops before data capture. The
adapter never enables snapshot isolation or assumes the current production
database supports it. Changing that database setting requires a separate reviewed
DBA decision; native SQL Server 2012 execution and consistency evidence remain open.

Before scanning rows, all five TOP(0) projections verify column count/JDBC types
and compute a SHA-256 over mapping version, fixed queries, column labels, type
names, precision, scale and nullability. A missing or changed reviewed projection
fingerprint stops the capture. This new fingerprint is independent of the pilot's
archive fingerprint and is not an authorization token. JDBC contract fixtures
verify this behavior; they are not native SQL Server or live mapping acceptance.

Source-local verification/scheme timestamps are retained exactly as local values
in `source_payload`; no UTC conversion or exact source-change timestamp is inferred.
The current date columns use the local date part for fixture registry display.
Approving that production date projection and source timestamp semantics remains
work for the reviewed mapping. Node type/consumer/notes, seasonality, source edit
actor/time and reading channel semantics are outside this first topology contract.

## Atomic publication and observations

The fixture coordinator commits a short attempt record, captures outside a
PostgreSQL transaction, and publishes all five reference groups together with
source History, matching outbox rows, attachment intervals and the snapshot state
pointer. Stable UUIDs include installation, entity kind and source ID. Content
hashes use canonical JSON of sorted mapped values and exclude capture times;
raw local-time changes still alter the hash and appear in History.

Only the supplied installation is reconciled. Missing records become inactive and
remain queryable; absence is **no longer observed**, not proof of vendor deletion.
`last_seen_at` retains the last positive observation. Publication advances
`observed_at` for current records and newly absent records, but leaves already
inactive records' last observation intact. The address tree is loaded before its
parent links, so parent ordering does not affect the result. Unmapped fields and
reviewed UUTE bindings are not populated or rewritten.

A state-row lock and attempt token/generation prevent an earlier capture from
replacing a newer attempt or its failure status. Failures preserve the last
successful pointer and data, and persist a sanitized error code separately.
Source/driver values are omitted from error messages. An outbox failure rolls back
reference changes, History, intervals and the pointer in the same transaction.

Changed Address, Node, Device, NodeEquip and MeteringScheme projections emit the
four existing SOURCE observation events. Unchanged captures emit none. Device
observations additionally include every current attachment and its node/address
labels. Actors remain unknown, `precision=OBSERVATION_ONLY`, and observation
windows use the preceding successful capture. The existing device History reader
can read these device events; presentation/read permissions for the other new
entity types remain pending.

Attachment intervals preserve retired source IDs, including recreation of the
same device/node pair under a new ID. All obsolete intervals close before new
ones open. Their `valid_from` is null because the exact start is unknown;
`valid_to`, when set, is the disappearance/replacement observation boundary, not
an exact vendor edit time. `precision=POLLING_DETECTED`; opening/closing History
links carry the respective observation windows. Unchanged polls keep the same
open interval. No business binding is inferred.

V11 replaces the historical pair-wide attachment uniqueness constraint with
uniqueness for **active** pairs, adds exact source payloads and an independent
`inventory_snapshot_state`. It leaves pilot reading versions/fingerprints alone.
The previous application image can operate against this additive schema and
active-pair index; the prior pilot's own deactivate/upsert transaction still
satisfies that index.

## Activation boundary and remaining work

Publisher, attempt-state and coordinator beans exist only under
`verification & !production`. The coordinator requires `integrations.manage`,
a pre-existing installation labelled `SYNTHETIC_FIXTURE`, and no ambient
PostgreSQL transaction. It rejects unknown/real source installations before invoking capture. The
reserved pilot identity may be used only in a labelled disposable fixture after
explicit ownership handoff; see the [ownership contract](inventory-ownership-2026-10-02.md). There is no new HTTP route, scheduler or
production activation flag. The SQL adapter is not a Spring bean and is not wired
to any automatic caller. Enabling the existing read/pilot flags cannot enable this
pipeline; production plus verification profiles also cannot create its beans.

Next, in order:

1. Reference/date filters and available Sheet-compatible registry groups are
   implemented; operational groups still require their respective modules.
2. Obtain native SQL Server 2012 projection/type/isolation evidence and review the
   full topology mapping, timestamp/date semantics and exact capture scope.
3. The shared writer boundary and independent reading pointer are implemented
   and tested against fixtures. Review production handoff/rollback governance and
   audit before letting a broader writer target the live pilot installation.
4. Wire the approved source capture to durable production health/status, metrics,
   scheduled retries and permission-checked refresh. Measure five-minute detection
   through outages, failures and recovery; validate representative source scale.
5. Import the reviewed UUTE bindings only through the documented content/mapping
   gates. The 225 unresolved content rows and broader reading/reporting approvals
   remain separate work; Phase 1 is not accepted by this foundation.

## Verification

Unit tests cover immutable ordering, missing/duplicate identities, hierarchy and
attachment validity, collection/text limits, schema fingerprint/type/width drift,
missing approval, isolation refusal, overflow refusal and transaction rollback.
Real disposable PostgreSQL integration tests cover V11, complete publication,
stable identities/hashes, unchanged polls, source failure/recovery, outbox rollback,
stale attempts, recreation/reobservation/empty captures, multi-attachment state,
installation isolation, authorization, raw local timestamps and capture windows.
A production-profile context test proves the fixture beans remain absent even
when verification is also enabled. The full gate passed 201 backend tests, 104
frontend tests and 10 Chromium scenarios, plus role, discovery, operations,
security-builder, verification and contract checks. Final backend hardening then
passed 204 backend tests with no skips and the role boundary again; the frontend
and OpenAPI were unchanged. Evidence: `artifacts/verification/20261002T012029Z-bigwork-verify-5f509ac6c253`
and `artifacts/verification/20261002T012407Z-inventory-final-backend`. Production
release/recovery evidence is recorded separately in the deployment record.
