# `Текущее состояние УУТЭ` field map

## 1. Scope and authority

This is the exact baseline field catalogue for the existing
[`Текущее состояние УУТЭ` tab](https://docs.google.com/spreadsheets/d/1u7o77RbP0RnTpg5B09qO1Kj6iortMycmyMwCBlj0MjQ/edit?gid=0#gid=0)
with `gid=0`, inspected on 18 August 2026.

Only data from this existing tab is in baseline mapping scope. No other
existing workbook tab is imported, matched, synchronized, or treated as a
source for the Address/UUTE workspace. Application-created `Issues`,
`_sync_events`, and `_sync_config` tabs support future operation but are not
additional baseline data sources.

This catalogue is authoritative for:

- the baseline importer;
- protected versus editable Sheet ownership;
- the default **Как в Google Таблице** registry view;
- compatibility export order and headers;
- test fixtures for Sheet synchronization.

Workbook letters and row numbers diagnose a source snapshot; they are not
stable application identifiers. The importer retains every original value and
the source coordinate before normalization.

## 2. Physical layout

The inspected tab has 52 used/configured columns, `A:AZ`:

- `A:AR` is the primary row-oriented UUTE matrix;
- `J` is an empty separator inside that matrix;
- `AS:AZ` is an unheaded helper area containing summary formulas and duplicate
  comparison extracts;
- application-managed hidden synchronization columns are appended at `BA:BD`
  and never overwrite `AS:AZ`.

The primary header is row 1. A candidate source record is a row below the
header with at least one primary identity value in `F`, `G`, `H`, `K`, or `L`.
Blank visual rows and the `AS:AZ` helper area are not source records.

## 3. Ownership codes

| Code | Meaning |
| --- | --- |
| `REF` | Protected reference projection. Imported raw for matching/history, then supplied by the application. |
| `OPS` | Application-owned operational field synchronized in both directions with validation and optimistic version checks. |
| `ISSUE` | Baseline input to structured issues; protected read-only rollup after migration. |
| `CALC` | Protected value calculated from authoritative data. The source value is retained only for reconciliation/history. |
| `NONE` | Layout/helper content; retained in the source artifact but not mapped to an entity field. |

## 4. Primary matrix mapping (`A:AR`)

Headers below preserve the source spelling. Canonical targets use API-style
names; storage uses the corresponding snake-case field or structured JSON key.

| Col. | Exact source header | Canonical target and type | Owner | Mapping rule |
| --- | --- | --- | --- | --- |
| A | *(blank)* | `uuteReference.legacyOrdinal: string` | `REF` | Display/order aid only; never an ID and never used alone for matching. |
| B | `№ договора` | `uuteReference.contractNumber: string` | `REF` | Preserve leading zeroes and punctuation. |
| C | `расчетный центр` | `uuteReference.settlementCenter: string` | `REF` | Preserve raw label; normalized label may support filter/search. |
| D | `ЖЭС` | `uuteReference.zhes: string` | `REF` | Preserve raw text; use normalized dictionary value for filtering. |
| E | `РСО` | `uuteReference.rso: string` | `REF` | Preserve raw text; use normalized dictionary value for filtering. |
| F | `адрес` | `uute.canonicalAddress` plus `uuteReference.addressRaw` | `REF` | Primary display/matching input. After review, display the canonical Vzljot path and retain the original Sheet text. |
| G | `Для сверки с ГУП ТЭК` | `uuteReference.gupTekComparisonRaw: string` | `REF` | Matching alias only; never silently replaces the canonical address. |
| H | `Адрес по 2К` | `uuteReference.address2kRaw: string` | `REF` | Matching/reference alias. |
| I | `Тип ТЦ по 2К` | `uuteReference.heatCenterType2kRaw: string` | `REF` | Reference text; no type inference from the label alone. |
| J | *(blank)* | none | `NONE` | Empty separator; excluded from import, API, view configuration, and export. |
| K | `Адрес в ЕИРЦ/ERP` | `uuteReference.eircErpAddressRaw: string` | `REF` | Matching/reference alias. |
| L | `№ Вычислителя на УУТЭ` | `uuteReference.calculatorNumberRaw: string` | `REF` | Matching input. Preserve as string; do not infer a unique device or attachment without reviewed Vzljot matching. |
| M | `Принцип работы узла учета: Общий, ЦО, ГВС, ЦО+ГВС` | `operationalProfile.workPrinciple: string` | `OPS` | Preserve raw value and map approved variants to a controlled dictionary. |
| N | `Источник теплоснабжения` | `operationalProfile.heatSupplySource: string` | `OPS` | Managed text/dictionary value; do not derive it from address text. |
| O | `Наличие акта первичного допуска` | `operationalProfile.primaryAdmissionActDate: date?` plus raw | `OPS` | Existing cells can contain dates despite the yes/no wording. Parse only unambiguous dates; otherwise retain raw text and flag review. |
| P | `Состояние УУТЭ на 10.08.2026` | `operationalProfile.operationalState: enum` | `OPS` | The date in the header is presentation text, not part of the field identity. Normalize with section 6. |
| Q | `Загружен на портал` | `operationalProfile.portalLoaded: YES/NO/UNKNOWN` | `OPS` | `1` → `YES`, `0` → `NO`, blank → `UNKNOWN`; preserve raw. |
| R | `СИ` | `uuteReference.siCodeRaw: string` | `REF` | Values resemble report scheme numbers. Keep protected until reconciled to a confirmed report-scheme mapping. |
| S | `Тип тепловычислителя` | `uuteReference.calculatorTypeRaw: string` | `REF` | Match to Vzljot type/modification where possible; retain raw and show ambiguity rather than guessing. |
| T | `Домофон/доступ` | `operationalProfile.accessNotes: string` | `OPS` | Two-way bounded text. |
| U | `Ключи у нас` | `operationalProfile.keysWithTeamNotes: string` | `OPS` | Two-way bounded text/state. |
| V | `Ключи на участке` | `operationalProfile.keysOnSiteNotes: string` | `OPS` | Two-way bounded text/state. |
| W | `общие неисправности` | `issueRollup.faultSummary: string` | `ISSUE` | Create/reconcile baseline issues; afterwards project a read-only structured-issue summary. |
| X | `наличие данных` | `dataFreshness.summary: string` | `CALC` | Recompute from current reading freshness. Never use this cell to set operational state. |
| Y | `Сан.сост` | `operationalProfile.sanitaryNotes: string` | `OPS` | Two-way bounded text. |
| Z | `освещение` | `operationalProfile.lightingNotes: string` | `OPS` | Two-way bounded text. |
| AA | `Качество связи МТС В идеале в Дб.` | `operationalProfile.signalQualityLabelRaw: string` | `OPS` | Existing values are qualitative labels such as `хорошая` or `удвл.`; do not parse them as dB. |
| AB | `Качество связи МТС, В Дб.` | `operationalProfile.signalValue: decimal?`, unit `dB` | `OPS` | Parse locale-aware numeric values; preserve nonnumeric raw text and flag review. |
| AC | `Состояние связи` | `operationalProfile.communicationState: string/enum` | `OPS` | Controlled dictionary with original raw value retained. |
| AD | `Требуется выполнить для восстановления работы` | `issueRollup.requiredAction: string` | `ISSUE` | Baseline issue input, then read-only rollup. New edits use the structured issue workflow. |
| AE | `результаты проверки (удаленной и/или по месту)` | `issueRollup.verificationResult: string` | `ISSUE` | Baseline issue/work-log input, then read-only rollup. |
| AF | `потребность в ТМЦ или ДВ на него` | `issueRollup.materialNeed: string` | `ISSUE` | Baseline issue material input, then read-only rollup. |
| AG | `марка требуемого оборудования и количество` | `issueRollup.requiredEquipment: string` | `ISSUE` | Baseline equipment/quantity input, then read-only rollup. |
| AH | `статус закупки` | `issueRollup.procurementStatus: string` | `ISSUE` | Map approved values to the issue procurement dictionary; retain raw. |
| AI | `дата выполнеия работ по графику/факт` | `issueRollup.workDateSummary: string` | `ISSUE` | Header typo is retained for compatibility export. Parse planned/actual dates only when unambiguous; otherwise retain raw. |
| AJ | `Готовность к вводу (введен, готов, не готов с указанием причины неготовности)` | `operationalProfile.readiness: enum` plus `readinessReason` | `OPS` | Normalize with section 6. Text beyond the status token becomes the reason. |
| AK | `наличие проекта` | `operationalProfile.projectState: string/enum` | `OPS` | Preserve raw; map only approved dictionary values. |
| AL | `входящий номер заявки на вывод (при наличии)` | `operationalProfile.rsoOutputApplicationNumber: string` | `OPS` | Preserve punctuation/leading zeroes. |
| AM | `дата заявки на вывод из печати (при наличии)` | `operationalProfile.rsoOutputApplicationDate: date?` plus raw | `OPS` | Parse only unambiguous dates. |
| AN | `входящий номер заявки на ввод (при наличии)` | `operationalProfile.rsoInputApplicationNumber: string` | `OPS` | Preserve punctuation/leading zeroes. |
| AO | `дата заявки на ввод из печати (при наличии)` | `operationalProfile.rsoInputApplicationDate: date?` plus raw | `OPS` | Parse only unambiguous dates. |
| AP | `Даты выхода на УУТЭ инспектором от РСО` | `operationalProfile.rsoInspectionDates: date[]` plus raw | `OPS` | Parse a list only with approved delimiters; otherwise retain raw for review. |
| AQ | `Коментарий к вводу/выводу` | `operationalProfile.commissioningComment: string` | `OPS` | Source misspelling is retained only in compatibility headers; UI label is corrected. |
| AR | `сравнение дате заявок на ввод/вывод` | `operationalProfile.applicationDateComparison: string` | `CALC` | Recompute from `AM` and `AO`; source formula/result is reconciliation evidence, not domain truth. |

## 5. Helper area (`AS:AZ`)

`AS:AZ` has blank row-1 headers but is not empty. The inspected content
includes:

- status/readiness counts and percentages in `AV:AX` near the top;
- formula errors such as `#ДЕЛ/0!` and `#ССЫЛКА!`;
- an unheaded comparison extract using `AS`, `AT`, `AU`, `AV`, `AX`, and `AZ`
  for address-like, calculator-like, work-principle-like, heat-source-like,
  state-like, and readiness-like values.

This area is `NONE` for entity import and synchronization. It is preserved in
the hashed source artifact for audit, but:

- it does not create additional UUTE rows;
- it does not override any `A:AR` value;
- formula errors do not become import errors for an otherwise valid UUTE row;
- counts and percentages are recomputed from canonical application data;
- compatibility export does not reproduce this helper block unless an explicit
  archival full-sheet export is requested.

## 6. Controlled normalization

### 6.1 Operational state (`P`)

The following variants were present in the inspected tab and map as follows:

| Raw value | Canonical code |
| --- | --- |
| `исправен` | `OPERATIONAL` |
| `В поверке`, `в поверке` | `IN_VERIFICATION` |
| `в реконструкцию` | `RECONSTRUCTION` |
| `не исправен` | `FAULTY` |
| `в работе` | `WORK_IN_PROGRESS` |
| `ВЫШЕЛ ИЗ УПРАВЛЕНИЯ`, `вышел из управления` | `OUT_OF_MANAGEMENT` |
| `технологический учет` | `TECH_ACCOUNTING` |

Comparison is trimmed and case-insensitive, but raw spelling/case is retained.
Any other nonblank value is `UNMAPPED`, blocks automatic application, and
appears in the baseline review report.

### 6.2 Readiness (`AJ`)

| Raw leading token | Canonical code |
| --- | --- |
| `введен` | `COMMISSIONED` |
| `готов` | `READY` |
| `не готов` | `NOT_READY` |

Comparison is trimmed and case-insensitive. Remaining text is retained as
`readinessReason`; an unknown token is `UNMAPPED`.

### 6.3 Portal flag (`Q`)

Only `1`, `0`, and blank are automatically normalized. Boolean words or other
values remain raw and require review rather than being guessed.

## 7. Application-managed hidden columns

The baseline migration appends and protects these columns after the existing
`A:AZ` area:

| Col. | Managed code | Meaning |
| --- | --- | --- |
| BA | `_app_uute_id` | Stable application UUTE UUID |
| BB | `_app_version` | Base aggregate version used for conflict detection |
| BC | `_app_sync_status` | Projection/conflict state visible to support tooling |
| BD | `_app_projected_at` | RFC 3339 timestamp of the last successful projection |

They are not source fields, are excluded from ordinary compatibility export,
and may be written only by the Sheet bridge service account/script.

## 8. Import and synchronization acceptance

- A dry run reports every primary row as matched, ambiguous, unmatched,
  duplicate, or explicitly excluded.
- Matching uses the combined evidence from `F`, `G`, `H`, `K`, `L`, and
  reviewed Vzljot identities; no one text field is a stable identifier.
- Every populated `A:AR` cell is either mapped above or explicitly `NONE`.
- `AS:AZ` never creates or mutates an entity.
- Every `OPS` edit goes through the same validation, version, history, and
  conflict rules as the SPA.
- Every `REF`, `ISSUE`, and `CALC` cell is protected after baseline approval.
- Compatibility exports preserve the original `A:AR` order and exact header
  spelling, excluding `J` unless an exact physical-layout export is requested.
