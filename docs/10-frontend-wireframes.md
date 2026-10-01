# Frontend module wireframes

## 1. Purpose and status

This document is the layout and interaction contract for the v1 frontend. It
turns the screen requirements in [API and user-interface design](05-api-and-ui.md)
into implementation-ready wireframes. The wireframes are structural, not
high-fidelity visual designs: labels, control placement, states, and workflows
are normative; exact spacing, typography, and illustration are not.
Names, counts, dates, and record values shown inside a wireframe are
illustrative examples, not current operational data.

The primary interface is Russian and optimized for the 1280-pixel office
desktop specified in the product requirements. Every screen must remain usable
with keyboard navigation, browser zoom, and narrower viewports.

The Address/UUTE registry is intentionally modeled on the current
[Текущее состояние УУТЭ workbook](https://docs.google.com/spreadsheets/d/1u7o77RbP0RnTpg5B09qO1Kj6iortMycmyMwCBlj0MjQ/edit?gid=0#gid=0).
The reviewed workbook uses a dense grid, frozen identity columns, filterable
headers, collapsible column groups, wrapped notes, and visually distinct state,
communication, required-action, and result areas. The web workspace preserves
those habits while adding controlled edits, stable identities, structured
issues, audit history, permissions, and synchronization safety.

## 2. Shared application shell

```text
┌──────────────────────────────────────────────────────────────────────────────┐
│ УУТЭ Operations   [ Поиск по адресу, УУТЭ, прибору…              ]  ⌕       │
│ Интеграции: ● актуальны          Задания: 2                           Иван ▾ │
├───────────────────┬──────────────────────────────────────────────────────────┤
│ Обзор             │ Хлебные крошки / Заголовок страницы        Действия     │
│ Адреса и УУТЭ     ├──────────────────────────────────────────────────────────┤
│ Приборы           │                                                          │
│ Неисправности     │                    Рабочая область                       │
│ Отчеты            │                                                          │
│ История           │                                                          │
│ Администрирование │                                                          │
│ (по разрешению)   │                                                          │
└───────────────────┴──────────────────────────────────────────────────────────┘
```

Shell behavior:

- Global search returns grouped matches for addresses, reviewed UUTEs and devices
  from the saved read model; selecting a result opens its canonical details.
  Issue matches join this search when the issue module is implemented.
- The integration indicator distinguishes healthy, stale, degraded, and
  unavailable sources with text and icon as well as color.
- The jobs control opens a non-modal tray containing report, import, export,
  and command progress. Completed work remains reachable from its module.
- Navigation items hidden by permission are not keyboard-focusable. Readable
  pages do not expose disabled mutation controls as a substitute for permission
  checks.
- A page-level banner appears below the breadcrumb for stale sources, partial
  data, write kill switches, or unresolved conflicts affecting the current
  record.

## 3. Overview module

```text
┌ Обзор ───────────────────────────────────────────────────────────────────────┐
│ Данные Взлет: 10:42  Google: 10:41   [Показать состояние интеграций]         │
├─────────────────────┬─────────────────────┬──────────────────────────────────┤
│ Состояние УУТЭ      │ Готовность          │ Требует внимания                 │
│ Исправен       318  │ Введено       286  │ Нет свежих данных          17   │
│ В работе        42  │ Готово         94  │ Критические/высокие         8   │
│ Неисправен      19  │ Не готово      20  │ Просроченные работы         6   │
│ [Открыть список]    │ [Открыть список]    │ [Открыть список]                 │
├───────────────────────────────────────────┬──────────────────────────────────┤
│ Ближайшая поверка                         │ Последние отчеты                 │
│ Прибор          УУТЭ          Дата        │ Профиль     Период    Состояние  │
│ …                                         │ …                                │
├───────────────────────────────────────────┴──────────────────────────────────┤
│ Конфликты синхронизации: 3                         [Открыть очередь]          │
└──────────────────────────────────────────────────────────────────────────────┘
```

Each count is a link to the Address/UUTE, Device, Issue, or Report list with the
corresponding server-side filter already applied. Counts and warnings are
informational; they never infer or change a controlled operational state.

## 4. Address and UUTE registry workspace

### 4.1 Default layout

```text
┌ Адреса и УУТЭ ─────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────┐
│ Представление: [Как в Google Таблице ▾]  Обновлено 10:41  ● синхронизировано      [Поиск…] [Фильтры 4] [Столбцы] [Плотность] [Экспорт ▾]                  │
│ ЖЭС: [Все ▾]  РСО: [Все ▾]  Состояние: [Все ▾]  Связь: [Все ▾] [Сбросить]       + Узел и схема  + Доступ и проект  + Синхронизация                   │
├───┬───┬────┬─────┬────────────────────────┬────────────╥────────────┬──────────┬──────────────────┬──────────────────────┬───────────┬──────────────────────┬────────────────────┤
│ □ │ № │ ЖЭС│ РСО │ Адрес                  │ УУТЭ       ║ № вычисл. │ Принцип  │ Состояние УУТЭ   │ Общие неисправности │ Связь     │ Требуется выполнить  │ Результат          │
│   │   │  ↕ │  ↕  │   ↕                    │   ↕        ║     ↕      │    ↕     │        ↕         │          ↕           │    ↕      │          ↕           │        ↕           │
╞═══╪═══╪════╪═════╪════════════════════════╪════════════╬════════════╪══════════╪══════════════════╪══════════════════════╪═══════════╪══════════════════════╪════════════════════╡
│ □ │ 1 │ 3  │ ГУП │ 1-й Рабфаковский      │ ЦО+ГВС     ║ 39117      │ ЦО+ГВС   │ Исправен         │ —                    │ Есть связь│ —                    │ —                  │
│   │   │    │ ТЭК │ пер., д. 9 к. 1       │            ║            │          │                  │                      │           │                      │                    │
├───┼───┼────┼─────┼────────────────────────┼────────────╫────────────┼──────────┼──────────────────┼──────────────────────┼───────────┼──────────────────────┼────────────────────┤
│ □ │ 2 │ 3  │ ГУП │ 1-й Рабфаковский      │ ЦО+ГВС     ║ 33271      │ ЦО+ГВС   │ В реконструкции │ Отказ G2             │ Нет связи │ Поставить исправный G2│ Ожидается          │
│   │   │    │ ТЭК │ пер., д. 11П          │            ║            │          │                  │                      │           │                      │                    │
├───┼───┼────┼─────┼────────────────────────┼────────────╫────────────┼──────────┼──────────────────┼──────────────────────┼───────────┼──────────────────────┼────────────────────┤
│ □ │ 3 │ 3  │ ГУП │ 1-й Рабфаковский      │ ЦО         ║ —          │ ЦО       │ В работе         │ Отсутствует модем    │ Нет связи │ Укомплектовать       │ Приборы перемещены │
│   │   │    │ ТЭК │ пер., д. 4А           │            ║            │          │                  │                      │           │                      │                    │
├───┴───┴────┴─────┴────────────────────────┴────────────╨────────────┴──────────┴──────────────────┴──────────────────────┴───────────┴──────────────────────┴────────────────────┤
│ Выбрано: 0   Показано: 1–50 из 400+              ← Предыдущая  Следующая →          Горизонтальная прокрутка относится только к столбцам справа от двойной линии │
└────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────┘
```

The double rule marks the frozen boundary. Selection, row number, ЖЭС, РСО,
canonical postal address, and UUTE label stay visible while the remaining
groups scroll horizontally. The header stays fixed while rows scroll
vertically.

The default saved view, **Как в Google Таблице**, follows the workbook's
recognizable left-to-right sequence:

1. organization and identity;
2. calculator and metering principle;
3. operational state;
4. fault/issue summary;
5. communication;
6. required action;
7. work and verification result.

Spreadsheet column letters are not identifiers and are not reproduced. Stable
field codes, record IDs, and versions remain protected implementation data.
The compatibility view and export follow the
[exact `Текущее состояние УУТЭ` field map](11-uute-sheet-field-map.md); data
from other existing workbook tabs is outside this workspace's mapping scope.

### 4.2 Column groups and ownership

| Group | Default fields | Interaction and ownership |
| --- | --- | --- |
| **Идентификация** | №, ЖЭС, РСО, адрес, УУТЭ, № вычислителя, принцип работы | Frozen core; application-projected and read-only except through reviewed source workflows |
| **Узел и схема** | узел Взлет, схема учета, состояние привязки, исходные ID | Collapsed by default; protected diagnostic fields visible only to authorized users |
| **Состояние** | эксплуатационное состояние, готовность, предупреждение о свежести данных | State/readiness are managed fields; critical changes open a form and require a reason where specified |
| **Связь** | состояние связи, сигнал, загрузка на портал, свежесть данных | Approved operational fields are two-way with Google; computed freshness is read-only |
| **Доступ и проект** | доступ/домофон, ключи, санитарное состояние/освещение, проект/допуск, заявки РСО на ввод/вывод, даты инспектора, комментарий о вводе | Approved operational fields are editable; long notes wrap and can be expanded |
| **Работы** | сводка неисправностей, требуемое действие, материалы/закупка, исполнитель, срок, результат/проверка | Issue summary is a read-only rollup; mutations open the structured Issue workflow |
| **Синхронизация** | свежесть источника, последняя синхронизация, версия, конфликт, ссылка на строку Google | Protected; collapsed by default; conflict opens the resolution record for Administrators |

Column-group controls use explicit labels such as **Развернуть «Связь»** in
addition to a plus/chevron icon. Users may resize and reorder columns within a
personal saved view. Ownership, validation, permissions, and frozen identity
rules cannot be changed by a view.

### 4.3 Grid behavior

- The header provides a filter and sort affordance for every supported field.
  Multi-sort order is visible and removable; all filtering and sorting are
  server-side.
- Dense row height is the default to match the workbook. Long notes wrap up to
  three lines; **Показать полностью** expands one row without changing other
  rows. Compact and comfortable density are personal preferences.
- Keyboard users can move between cells with arrow keys, page through rows,
  open a row with `Enter`, and select with `Space`. Focus remains visible.
- A single click selects a cell. `Enter` or double-click on an approved editable
  field opens an anchored form with **Сохранить** and **Отмена**. It does not
  silently commit spreadsheet-like free text.
- State/readiness forms use controlled values and show the current value,
  version, sync state, and required reason. Access/project notes use a bounded
  text form. Issue cells open or create a structured issue instead of rewriting
  a legacy rollup cell.
- Every row has a labelled **Открыть карточку УУТЭ** action; the full row is not
  the only click target. Bulk actions appear only after selection and only when
  safe for the selected resource type.
- Color is secondary. State cells always contain their Russian label;
  communication includes text/icon; stale/conflict cells include a visible
  explanation. Pastel domain coloring may echo the workbook but must meet
  contrast requirements and never be the sole signal.
- Pagination or cursor navigation is used instead of rendering all rows. The
  grid retains filter, sort, column, horizontal-scroll, and selected-row state
  when a user returns from detail.

### 4.4 Row inspector

Opening a row can show a side inspector without losing the current grid
context:

```text
┌ Registry grid (selection retained) ───────────────┬ УУТЭ: ЦО+ГВС ───────────┐
│ …                                                 │ 1-й Рабфаковский…, 9 к1 │
│ selected row                                      │ Исправен   ● есть связь │
│ …                                                 │                          │
│                                                   │ Приборы                 2 │
│                                                   │ Неисправности           0 │
│                                                   │ Данные             10:37 │
│                                                   │ Синхронизация      10:41 │
│                                                   │                          │
│                                                   │ [Открыть карточку]       │
│                                                   │ [Изменить состояние]     │
│                                                   │ [Создать неисправность]  │
└───────────────────────────────────────────────────┴──────────────────────────┘
```

The inspector is a quick preview, not a second editor for every field. The full
detail page is canonical for multi-step changes, history, readings, device
attachment, and issue work.

### 4.5 Sheet interoperability

The registry and workbook remain interoperable without pretending that they
are the same storage system:

- **Открыть строку в Google Таблице** is available only for a valid
  `sheet_binding`; it opens the exact bound row and tab.
- The toolbar exposes last successful Sheet synchronization and unresolved
  conflicts. It does not show “synchronized” when only Vzljot is fresh.
- Export uses the current filter and visible column order. A compatibility XLSX
  export preserves approved workbook labels and raw legacy values where the
  field map requires them.
- Imported or Sheet-edited values show their source and observed time in
  history. Unknown Google actors remain explicitly unknown.
- Protected projected fields never become editable because a personal view
  moved them. Stale edits produce a conflict; no last-write-wins behavior is
  permitted.
- Legacy fault/action/result columns remain visible as read-only rollups for
  continuity. New work is stored as structured issues and projected back into
  those rollups.

### 4.6 Required registry states

| State | Presentation |
| --- | --- |
| Loading | Header and column widths remain stable; rows show a short loading skeleton and `aria-busy` |
| Empty result | “По заданным фильтрам УУТЭ не найдены” with **Сбросить фильтры** |
| Partial/stale | Persistent banner names the unavailable source and timestamp; cached rows remain readable |
| Row conflict | Cell and row show **Конфликт** text/icon; safe fields remain readable; conflicting edit links to resolution |
| Permission denied | Mutation is absent; a direct forbidden route explains the required permission without exposing values the user cannot access |
| Load failure | Retain search/filter choices and show correlation ID plus **Повторить** |

## 5. UUTE detail workspace

```text
┌ Адреса и УУТЭ / УУТЭ ЦО+ГВС ────────────────────────────────────────────────┐
│ 1-й Рабфаковский пер., д. 9 к. 1       Исправен  ● связь  Данные: 10:37   │
│ ЖЭС 3 · ГУП ТЭК · Вычислитель №39117  [Строка в Google] [Действия ▾]       │
│ Узел Взлет: 1234 · Схема: 5678 · Привязка проверена                        │
├ Обзор ─┬─ Приборы (2) ─┬─ Неисправности (0) ─┬─ История ──────────────────┤
│                                                                          │
│ Состояние и готовность                 Связь и последние данные            │
│ Исправен · Введено                     Есть связь · сигнал …               │
│ [Изменить]                             Последнее измерение 10:37           │
│                                                                          │
│ Доступ и объект                        Проект и ввод                       │
│ Домофон / ключи / помещение …          Проект / допуск / заявки РСО …      │
│ [Редактировать]                        [Редактировать]                     │
│                                                                          │
│ Текущие работы                         Предупреждения                      │
│ Нет открытых неисправностей            Нет предупреждений                 │
│ [Создать неисправность]                                                    │
└────────────────────────────────────────────────────────────────────────────┘
```

- The identity block always distinguishes canonical address, reviewed UUTE
  binding, underlying Vzljot node, and optional metering scheme.
- Warnings do not overwrite state. They link to the affected reading, device,
  issue, mapping, or integration detail.
- The Devices tab shows all current `NodeEquip` attachments and does not imply
  that one UUTE can have only one device.
- Editing is divided into **Состояние и готовность**, **Связь**, **Доступ и
  объект**, and **Проект и ввод** forms. Each form shows source, version, last
  author, and synchronization consequence before saving.
- The History tab opens with this UUTE filter and preserves the full unified
  history controls described in section 9.

## 6. Device inventory and device detail

### 6.1 Device list

```text
┌ Приборы ─────────────────────────────────────────────────────────────────────┐
│ [Поиск по названию, серийному №, ID…] [Фильтры 3] [Столбцы] [Экспорт ▾]    │
│ Тип [Все ▾]  Поверка [90 дней ▾]  Привязка [Все ▾]  УУТЭ [Все ▾]          │
├───┬───────────────┬───────────┬────────────┬─────────────────┬──────────────┤
│ □ │ Прибор        │ Серийный №│ Тип/модель │ Текущее УУТЭ    │ След. поверка│
├───┼───────────────┼───────────┼────────────┼─────────────────┼──────────────┤
│ □ │ СПТ943 …      │ 123456    │ СПТ943.1   │ Рабфаковский…   │ 14.10.2026   │
└───┴───────────────┴───────────┴────────────┴─────────────────┴──────────────┘
```

Selection enables only safe, permission-checked bulk actions such as export.
Bulk verification uses its own preview workflow in section 11; reassignment is
performed one device command at a time.

### 6.2 Device detail

```text
┌ Приборы / СПТ943 №123456 ───────────────────────────────────────────────────┐
│ СПТ943.1 · Vzljot Equip 8182     Данные: 10:37        [Действия ▾]          │
├ Сводка ─┬─ Показания ─┬─ Привязки ─┬─ Неисправности ─┬─ История ─────────┤
│ Конфигурация                   Поверка                                      │
│ Имя / серийный / модель …      Последняя …  Следующая …   [Изменить]       │
│                                                                            │
│ Текущие привязки `NodeEquip`                                                │
│ Узел / УУТЭ / наблюдается с / схема                         [Переназначить] │
│                                                                            │
│ Отчетная совместимость                                                     │
│ TGK01: поддерживается · схема СИ-1                                          │
└────────────────────────────────────────────────────────────────────────────┘
```

The action menu exposes only fields and commands allowed by the discovered
Vzljot capability matrix. Unsupported archive presence is not presented as
supported readings or reporting.

### 6.3 Reassignment preview and command

```text
┌ Переназначение прибора ─────────────────────────────────────────────────────┐
│ Прибор: СПТ943 №123456 · текущие NodeEquip-привязки: 2                     │
│                                                                            │
│ 1. Назначение       [Поиск существующего УУТЭ по адресу/ID…]               │
│    Рабфаковский…, 9 к1 · узел 1234 · схема 5678 · привязка проверена       │
│ 2. Действует с      [17.08.2026 10:30]                                     │
│ 3. Причина          [_______________________________________________]       │
│                                                                            │
│ [Сформировать предварительный просмотр]                                    │
├ Предварительный просмотр ───────────────────────────────────────────────────┤
│ До: 2 привязки                         После: 2 привязки                    │
│ − узел 412 …                           + узел 1234 …                       │
│ Остальные связи сохранены              Путь: Vzljot API / MSSQL             │
│ Предупреждение: влияние на схему/имя файла отчета …                         │
│                                              [Отмена] [Подтвердить]         │
└────────────────────────────────────────────────────────────────────────────┘
```

The confirmation remains disabled until a current preview exists. A changed
device version or Vzljot fingerprint invalidates the preview and shows the new
current state; the UI never applies an optimistic attachment.

## 7. Readings module

```text
┌ Показания · СПТ943 №123456 ─────────────────────────────────────────────────┐
│ Период: [7 дней] [Месяц] [Произвольный]  10–17.08.2026  [Экспорт ▾]        │
│ Каналы: [✓ T1] [✓ T2] [✓ M1] [  P1]     Источник: свежий 10:37            │
├─────────────────────────────────────────────────────────────────────────────┤
│ График выбранных числовых каналов; разрывы не соединяются с нулевыми       │
│ значениями. Точка: точное время, значение, единица, флаг качества.          │
├ Время ───────────┬─ T1, °C ─┬─ T2, °C ─┬─ M1, т ─┬─ Качество ────────────┤
│ 17.08 10:00      │ 62.4     │ 48.1     │ —       │ нет значения           │
│ 17.08 09:00      │ 62.0     │ 47.9     │ 13.21   │ OK                     │
└──────────────────┴──────────┴──────────┴──────────┴─────────────────────────┘
```

The chart and table use one normalized response. Channel units remain visible;
missing, null, zero, and quality-flagged observations are distinct. Excessive
interactive ranges return an explanation and a prefilled background-export
action instead of an unbounded loading state.

## 8. Issues module

### 8.1 List and board

```text
┌ Неисправности ──────────────────────────────────────────────────────────────┐
│ [Поиск…] [Фильтры 5]  Вид: [Таблица] [Доска]           [Создать]            │
│ УУТЭ [Все] Приоритет [Высокий+] Исполнитель [Все] Срок [Просрочено]        │
├──────────────┬────────────────────────┬────────────────┬────────┬────────────┤
│ № / состояние│ УУТЭ / прибор          │ Описание       │ Ответств.│ Срок      │
├──────────────┼────────────────────────┼────────────────┼────────┼────────────┤
│ INC-204      │ Рабфаковский…, 11П     │ Отказ G2       │ Петров  │ 18.08     │
│ В работе     │ СПТ943 №…              │                │         │            │
└──────────────┴────────────────────────┴────────────────┴────────┴────────────┘
```

The board groups the same filtered result by issue state. It does not introduce
a second state model. Dragging between allowed columns opens the same transition
form as the issue detail and requests a reason or resolution fields when the
state machine requires them.

### 8.2 Issue detail

```text
┌ INC-204 · Отказ G2 ─────────────────────────────────────────────────────────┐
│ Высокий · В работе · Петров · срок 18.08.2026        [Изменить состояние]  │
│ УУТЭ: Рабфаковский…, 11П   Прибор: СПТ943 №…   Google: синхронизировано   │
├ Описание/действие ─────────────────┬ Материалы и закупка ───────────────────┤
│ Требуется поставить исправный G2  │ Требуется G2 · заказан …               │
├ Журнал работ и комментарии ────────┴────────────────────────────────────────┤
│ 17.08 Петров: …                                                        │
│ [Добавить запись…                                               ] [Отправить]│
├ История состояния ───────────────────────────────────────────────────────────┤
│ Открыта → Запланирована → В работе …                                       │
└──────────────────────────────────────────────────────────────────────────────┘
```

Comments, transitions, cancellation reasons, and prior resolutions cannot be
deleted. Resolution requires a summary and may include a verification result.

## 9. Unified history module

```text
┌ История ─────────────────────────────────────────────────────────────────────┐
│ [Поиск объекта…] Тип [Все] Источник [Все] Автор [Все] Даты [Этот месяц]    │
│ Поле [Все] Точность [Все]                                     [Экспорт]    │
├ 17.08.2026 ──────────────────────────────────────────────────────────────────┤
│ 10:42  Изменено состояние УУТЭ        Иванов · приложение · точное         │
│        В работе → Исправен · Причина: …                     [Подробнее ▾]   │
│ 10:35  Изменена дата поверки           Взлет desktop · обнаружено           │
│        Изменено между 10:30 и 10:35                         [Подробнее ▾]   │
│ 10:31  Изменено поле связи             Google · автор неизвестен            │
│        событие наблюдалось в 10:31                          [Подробнее ▾]   │
└──────────────────────────────────────────────────────────────────────────────┘
```

Expanded rows show before/after values, reason, effective time, observation
window, correlation/command/batch/report identifiers, and conflict link where
applicable. The UI never invents an exact time or actor for externally detected
events.

## 10. Reports module

```text
┌ Отчеты ──────────────────────────────────────────────────────────────────────┐
│ [Новый запуск] [Расписания] [Профили — администратор]                       │
├ Новый запуск ────────────────────────────────────────────────────────────────┤
│ Профиль [TGK01 ▾]  Период [Июль 2026 ▾]                                    │
│ Устройства: [Сохраненный фильтр ▾] [Проверить совместимость]                │
│ Совместимы 118 · не поддерживаются 2 · предупреждения 3                     │
│                                                     [Запустить отчет]       │
├ Запуски ─────────────────────────────────────────────────────────────────────┤
│ TGK01 · Июль 2026 · Выполнен частично · 118/120 · 17.08 10:12 [Открыть]   │
│ [ZIP] [Манифест] [Ошибки]    результат и версия профиля неизменяемы         │
└──────────────────────────────────────────────────────────────────────────────┘
```

Run detail includes immutable inputs, progress, per-device outcome, artifacts,
and cancellation only while supported by job state. The schedule editor
previews the next three run dates and reporting periods before save.

## 11. Bulk verification module

```text
┌ Массовое изменение поверки ─────────────────────────────────────────────────┐
│ 1 Загрузка  ──  2 Проверка  ──  3 Подтверждение  ──  4 Результат          │
├──────────────────────────────────────────────────────────────────────────────┤
│ Файл: verification.xlsx   SHA-256: …      [Загрузить другой]                │
│ Найдено 114 │ Не найдено 3 │ Неоднозначно 2 │ Ошибка 1                     │
│ [Все] [К изменению] [Проблемы]                     [Скачать проблемы]       │
├ Серийный ─┬ Прибор ──────┬ Текущая дата ─┬ Новая дата ─┬ Результат ───────┤
│ 123456    │ СПТ943 …     │ 12.09.2025    │ 12.09.2026  │ Готово           │
│ …         │              │               │             │                  │
├──────────────────────────────────────────────────────────────────────────────┤
│ Неоднозначные и ошибочные строки не будут изменены.                         │
│ [Назад]                       [Повторно подтвердить пароль и продолжить]     │
└──────────────────────────────────────────────────────────────────────────────┘
```

The source hash and preview hash are visible before confirmation. If either
changes, confirmation is invalidated. Execution shows per-row progress and
provides final missing, error, and log artifacts; ambiguous matches are never
silently chosen.

## 12. Administration module

```text
┌ Администрирование ───────────────────────────────────────────────────────────┐
│ Пользователи │ Справочники │ Интеграции │ Конфликты (3) │ Задания │ Backup│
├ Интеграции ──────────────────────────────────────────────────────────────────┤
│ Vzljot/MSSQL  ● актуально   схема проверена   Запись: включена [Подробнее]  │
│ Google Sheet  ! конфликт 3  синхр. 10:41                      [Открыть]     │
│ Артефакты     ● доступно    свободно …                         [Подробнее]  │
├ Защитные переключатели ──────────────────────────────────────────────────────┤
│ Запись во Vzljot: ВКЛ  [Изменить…]                                          │
│ Опасное действие открывает подтверждение, требует причину и показывает      │
│ затронутые возможности.                                                     │
└──────────────────────────────────────────────────────────────────────────────┘
```

The Sheet conflict queue uses a three-way comparison: base value/version,
current application value/version, and incoming Sheet value, with known actors
and timestamps. Resolution choices are **Значение приложения**, **Значение
Google**, or **Исправленное значение**; every choice is audited.

## 13. Authentication and account surfaces

Login is a focused form with username, password, error region, and service
availability notice. It does not display integration details before
authentication. The account menu contains session information, password
change, and logout. Reauthentication is a modal bound to the pending bulk or
sensitive command and does not silently repeat a command after expiry.

## 14. Responsive behavior

| Width | Behavior |
| --- | --- |
| 1280 px and wider | Persistent side navigation; registry uses frozen identity columns and horizontal scrolling after the frozen boundary |
| 1024–1279 px | Navigation can collapse to labelled icons; page actions wrap; UUTE inspector overlays or replaces the right third of the grid |
| 768–1023 px | Navigation becomes a drawer; two-column detail sections stack; data grids keep a contained horizontal scroll with identity columns first |
| Below 768 px | Readable support mode: summaries stack, filters open in a sheet/dialog, tables may switch to labelled record rows; complex bulk and reassignment flows remain usable but are not optimized for routine mobile work |

No viewport hides an error, warning, field label, or confirmation consequence.
Browser zoom to 200% must not force users to dismiss a warning in order to
reach the action it describes.

## 15. Cross-module interaction and accessibility rules

- Use one canonical URL per resource and preserve the list query in navigation
  state so **Назад к списку** restores the user's workspace.
- Buttons use verbs; links navigate; status indicators do neither unless they
  also have a visible link label.
- Forms show field-level validation and a summary at the top. Failed submission
  preserves entered values and focus moves to the summary.
- Destructive or high-impact actions name the target and consequence, require
  the documented reason or reauthentication, and never rely on color alone.
- Loading, empty, partial, stale, conflict, forbidden, and error states are
  designed for every server-backed module before implementation acceptance.
- Data tables expose semantic headers, announced sort direction, labelled
  selection controls, and a non-chart/table alternative for plotted readings.
- Dates display in the Russian locale and `Europe/Moscow`; precise timestamps
  can reveal the stored UTC value in details. Machine codes remain independent
  of labels.
- Notifications confirm completed actions and link to durable history, job, or
  artifact records. A transient toast is never the only evidence of a command.

## 16. Implementation acceptance checklist

- The Address/UUTE default view is recognizable to staff familiar with the
  referenced workbook in a moderated transition test.
- Frozen identity, grouped columns, filters, wrapped notes, saved views, and
  export work with the target production row/column volume.
- Protected fields, structured issues, optimistic versions, and Sheet
  conflicts cannot be bypassed through grid interactions.
- Address, Vzljot node, metering scheme, reviewed UUTE binding, device, and
  `NodeEquip` attachment remain visibly distinct where a user makes a decision.
- Every frontend module specified in `05-api-and-ui.md` has its loading, empty,
  success, partial/stale, permission, validation, conflict, and server-error
  behavior covered by UI tests as applicable.
- Keyboard-only and screen-reader acceptance covers global search, registry
  filtering/selection, row inspector, detail tabs, forms, dialogs, chart table,
  issue transitions, bulk confirmation, and conflict resolution.
