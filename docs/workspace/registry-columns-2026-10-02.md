# Sheet-style registry reference columns — 2 October 2026

The UUTE registry now keeps selection, №, ЖЭС, РСО, canonical address and the
reviewed binding label in a fixed order. The label uses the retained scheme name,
or the node name when no scheme is bound; it does not infer a metering principle.
The legacy ordinal is a display aid, never a stable ID. Missing canonical
addresses show «Адрес не указан» and never fall back to a Sheet matching alias.

At office desktop widths the complete identity block remains frozen during
horizontal scrolling and all headers remain sticky during vertical scrolling.
For a registry pane narrower than 760 pixels (including browser zoom), only
selection remains horizontally frozen so every other field stays reachable;
identity columns remain present in their fixed order. Keyboard scrolling measures
the actual frozen boundary rather than assuming a single address column.

Four read-only groups are available:

- **Вычислитель**: original calculator number, calculator type text and СИ.
- **Справочные данные**: contract, settlement center and original address aliases/
  heat-center reference text from the approved field catalogue.
- **Узел и схема**: separate Vzljot node/scheme identities and current device count.
- **Источники и сопоставление**: mapping review state/source/time, Vzljot observation,
  original Sheet/tab row coordinate and binding version.

The default «Как в Google Таблице» reference layout expands the calculator group
and collapses the other three. Explicit expand/collapse labels and aria-expanded
communicate state. Group order is fixed; optional columns may be hidden, resized
between 80–600 pixels and reordered within their group. Group changes preserve
filters, cursor, sort, selection and the underlying page without a data request.
The preset reset changes layout only. The filter reset retains layout/sort.

Saved views persist collapsedGroups (UUTES only). Omission uses the default;
an empty array expands every available group. A partial UUTE columnOrder is a
preference order: missing fields follow defaults within their fixed groups.
DEVICES retains its complete five-column order requirement. Legacy UUTE view
settings for optional ordinal/zhes/rso are accepted and ignored: these identity
fields can no longer be hidden, reordered or resized. Existing database records
are normalized when applied in the UI and when saved again; no migration rewrites
personal settings or their audit history. Unknown/duplicate group/column IDs and
cross-resource settings are rejected by the server.

GET /uutes now projects the same retained ReferenceProfile as the inspector,
plus mappingSource/reviewedAt, in its existing bounded paginated query. It adds
no per-row detail requests or live vendor reads. Leading zeroes, ambiguous
calculator strings and original matching aliases stay raw and distinct from
canonical identities. No calculator-to-device match is inferred. Missing
reference profiles return a profile of null values. Source timestamps describe
Vzljot observations, not Google synchronization; a Sheet coordinate is not a
verified live binding or synchronization indicator.

This completes the identity and available reference groups, not the entire
workbook or a compatibility XLSX export. Operational state/readiness,
communication, access/project and issue/work/result groups require their
respective modules and reviewed data. No operational edits, Sheet synchronization,
UUTE import, source write or broader inventory activation is introduced. The
existing device XLSX contract is unchanged; its fields are independent of the
UUTE layout. Phase 1 remains unaccepted.

Verification covers stored-reference/list/detail equality and null addresses,
legacy/group settings, layout changes without fetch/selection loss, column order/
width, and browser saved-view persistence. A browser-only synthetic 50-row page
checks the complete frozen boundary, horizontal/vertical keyboard scrolling,
selection and detail return; a narrow pane checks every field remains reachable.
Final gate and deployment/recovery evidence are recorded in the current plan.
