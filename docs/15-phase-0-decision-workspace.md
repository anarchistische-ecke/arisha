# Phase 0 decision workspace

Prepared 23 September 2026. **This packet is historical. Phase 0 remains open.**
The [29 September current-source capture and regenerated review](discovery/current-source-2026-09-29.md)
supersede its inventory evidence. The counts and paths below describe the original
packet; no trusted numerical golden run or business acceptance is implied.

The project owner selected a fresh DBA export as the next current-source evidence
path, will review business bindings, and selected the local Java report-generator
project as the compatibility reference. Technical/DBA approvers remain to be named.

## Delivered work and remaining inputs

| Area | Delivered | Required next |
| --- | --- | --- |
| Decision register | Versioned [register](discovery/phase0/phase0-decision-register.json), retained-file hashes/capture dates and D01–D10 ownership/dependencies | Current evidence and explicit decisions; none automatically accepted |
| DBA export | [Read-only collection package](../tools/discovery/dba/README.md), fixed SQL, bounded samples and offline validator/drift comparator | DBA runs package and returns bundle plus installation/permission/consistency attestations |
| UUTE review | Private 25-row decision batches, full candidate evidence, input/row hashes and stale-decision validation | Owner reviews batches; current-source rerun before current binding acceptance |
| Readings | [Decision matrix](discovery/phase0/reading-report-decision-matrix.json) with all eleven archive mappings, channels, vendor units and report positions | Confirm interval meaning, applicability and numerical examples; quality decoding stays deferred |
| Reports | [Local source/build provenance](discovery/phase0/generator-local-reference.json) and [reference-run request](discovery/phase0/reference-run-request.md) | Raw golden outputs, matching inputs/configuration and deployed binary/build provenance |

The register's evidence hashes were computed from the retained files. These are
not a claim that an older capture was repeated against production. Later decisions
must name their evidence hashes, supported scope, reviewer and time. File-based
review records validate structure and evidence linkage; they do not authenticate
a person's identity or replace formal technical acceptance.

## Binding review prepared for the owner

The private review entry point is
`artifacts/discovery/phase0-review-20260923/review.html`.
It makes no network requests and performs no import or approval action.

| Batch category | Rows |
| --- | ---: |
| Provisional unique matches | 182 |
| Address aliases | 119 |
| Unmatched | 55 |
| Type differs only by hyphen | 32 |
| Type specificity | 10 |
| Duplicate workbook serials | 8 |
| Other ambiguity | 2 |
| Blank/helper exclusions | 652 |
| **Total** | **1,060** |

The 408 primary-content rows comprise 182 provisional matches and 226 unresolved
rows. The 652 exclusions are preserved as reviewable evidence, not additional
UUTEs. The backing source is still the August 18 backup and September 22 workbook;
the packet does not establish current production state.

Review the provisional batch first, then address aliases, type aliases, duplicates,
unmatched/other ambiguity and exclusions. Each row exposes its source coordinate,
all candidate IDs/attachments/schemes, raw workbook clues and required decision.
Multiple source attachments are never reduced to the first or largest ID.

Templates alongside the page are grouped into at most 25 rows. Copy a template to
a **new private decision file**, retain only rows actually reviewed, and populate:

- `decision`: `APPROVE_BINDING`, `EXCLUDE` or `DEFER`.
- `reviewer`, offset-bearing `decidedAtUtc`, and concrete `reason`.
- For a binding: `binding.kind` = `NODE`, `MEASURE_SCHEME` or `NODE_AND_SCHEME`,
  with explicit `nodeId`, `deviceId`, `attachmentId`, and `schemeId` (null for NODE).
- `duplicateResolution` when approving a duplicated workbook serial.

The packet and row hashes must remain unchanged. Approval may select only retained
candidate evidence; new identities require recollection/reconciliation. A scheme
must explicitly reference the chosen device attachment and have no recorded end
date. A review decision does not clean up other attachments or execute an import.

Validate a completed decision file against the original inputs:

```sh
python3 tools/discovery/binding_review.py validate \
  --packet artifacts/discovery/phase0-review-20260923/packet.json \
  --decisions /restricted/reviewed-batch.json \
  --report artifacts/discovery/workbook-20260923/reconciliation.json \
  --identity artifacts/discovery/mapping-20260923/identity.json \
  --workbook artifacts/discovery/workbook-20260922/source.xlsx \
  --output artifacts/discovery/decision-validation-NEW.json
```

This writes a separate verification record including the decision-file hash; it
does not rewrite the packet or reconciliation. Preserve earlier decisions and
verification records. A new input hash requires a new packet and fresh decisions;
no historical approval carries forward automatically.

## Intake of current evidence

1. Validate the returned DBA bundle using the package instructions. Review all
   integrity, relationship, metadata-visibility and capture-consistency findings.
2. Retain detailed source drift privately and add sanitized conclusions/evidence
   hashes to the register. Unknown visibility blocks absence/removal conclusions.
3. Reconcile the retained workbook against the accepted export's identity file,
   using a new output directory. The workbook's age remains visible even when
   source identities are fresh:

```sh
python3 tools/discovery/reconcile_workbook.py \
  artifacts/discovery/workbook-20260922/source.xlsx /restricted/current-export/identity.json \
  artifacts/discovery/current-review-NEW/reconciliation.json \
  --source-context 'Current DBA export: source ID, capture time and manifest SHA-256'
```

The reconciliation requires Python with `openpyxl`. Create the private destination
directory first. It retains formulas/raw cells and explicit source context; no
workbook recalculation or write is performed.

4. Build a new packet with `binding_review.py prepare` and the same input arguments,
   omitting `--packet`/`--decisions`, setting a **new directory** as `--output`, and
   supplying `--evidence-scope` with current source provenance and workbook age.
5. Review changed identities and unresolved rows, approve field ownership and
   wireframes explicitly, then assemble the named technical/product acceptance.

## Reading and reporting decisions

The machine-readable matrix retains channel names, SQL types, vendor unit evidence,
observed time offsets, interval uncertainty and per-report output positions.
All 18 reference type/scheme plans are listed: 16 supported and two unsupported
TSRV-024M combinations. Presence in current production is unknown until the DBA
export. Additional archive families are discovery candidates, not automatically
supported product mappings.

For each supported production combination, approve the channel/unit applicability
and timestamp interpretation using current samples and desktop/vendor evidence.
Do not substitute the synthetic API's exact-hour convention for observed
`:59:59` source timestamps. Interactive periods remain inclusive-start/exclusive-end;
the report reference's inclusive JDBC-date filtering is a separate contract.
Keep nulls, zeroes, missing rows and unknown quality distinct. Status decoding is
deferred by the owner's prior decision; any limited release scope needs an explicit
quality limitation rather than a fabricated “OK” flag.

The selected generator's commit is `22e9b4c80c78a8ccfb68062248d5013ed7f25823`.
All 13 catalogued Java source hashes match the prior pinned audit. Build-file and
wrapper hashes are now retained, but the generator was not built or run here.
SQL-procedure output differences are reference differences, not instructions to
replace the selected Java behavior.

On 29 November a clean export of that pinned commit built with Gradle 8.5 and
Java 21 and passed all nine reference unit tests. Its JAR SHA-256 is
`b75a9d509c0df04368d7aea3cbff70458cfbc9dda4bb4a054810b01814057757`.
All 23 class files match the existing local JAR with SHA-256
`2f1817a08ee402d175913a892bbb0a7ad7a390a17366ac03dc9babf874b40f8f`.
The build and class comparison used no database or report inputs. The installed
generator's provenance and configuration, trusted report outputs and parity
remain open. The local verification record is
`artifacts/verification/report-reference-20261129T193744Z/build-summary.json`.

## Verification

- Discovery suite: 84 tests passed at implementation verification,
  including export integrity, deterministic drift, missing metadata, relationships,
  bounded sample SQL, chunked ODBC JSON and explicit/stale binding decisions.
- All five static SQL files were executed read-only against the isolated restored
  SQL Server. Schema results retained the expected 10,304 column rows, 1,104
  index-column rows, 157 FK-column rows and 630 module rows.
- Bounded sample queries succeeded for all eleven fixed archives, 72 rows per
  selected fixture device. No production query, vendor procedure or update ran.
- The restored SQL Server container was stopped after verification. Its retained
  volume was not removed. The DBA host's real ODBC driver/authentication path still
  needs validation there; SQL verification is not that deployment check.
- Application code, runtime mappings and integration flags were not changed.

## Phase 0 closure

The closure record must resolve D01–D09, name technical/product approvers, retain
approved scope and exceptions, and link hashes for current schema, bindings,
readings, workbook ownership/wireframes, permissions, restore and golden evidence.
D10 records that overall decision. Tool success, a review-file edit, or matching
synthetic outputs cannot close this gate automatically.
