import { useState } from 'react'
import type { HistoryEvent, HistoryPage as HistoryResult } from '../api/client'
import { useInventoryPage } from './useInventoryPage'
import { operationalFieldLabels } from './operationalProfileModel'
import { issueDictionaryLabels, issueFieldLabels, issueValue } from './issueModel'

const eventLabels: Record<string, string> = {
  ISSUE_CREATED: 'Неисправность создана', ISSUE_UPDATED: 'Неисправность изменена', ISSUE_STATE_CHANGED: 'Состояние неисправности изменено', ISSUE_COMMENT_ADDED: 'Добавлена запись в журнал неисправности',
  UUTE_OPERATIONAL_PROFILE_CHANGED: 'Операционный профиль УУТЭ изменён', OPERATIONAL_DICTIONARY_CHANGED: 'Операционный справочник изменён',
  UUTE_BASELINE_IMPORTED: 'УУТЭ добавлен из проверенного реестра',
  SHEET_SHADOW_CONFLICT_RESOLVED: 'Принято решение по конфликту Google Таблиц',
  SOURCE_FIRST_OBSERVED: 'Первое наблюдение прибора', SOURCE_CHANGED: 'Обнаружено изменение прибора',
  DEVICE_REASSIGNED: 'Переназначение прибора подтверждено',
  SOURCE_NO_LONGER_OBSERVED: 'Прибор больше не наблюдается', SOURCE_REOBSERVED: 'Прибор снова наблюдается',
  SAVED_VIEW_CREATED: 'Представление сохранено', SAVED_VIEW_UPDATED: 'Представление изменено',
  SAVED_VIEW_DELETED: 'Представление удалено', SAVED_VIEW_DEFAULT_CLEARED: 'Снят выбор по умолчанию',
  INVENTORY_EXPORT_REQUESTED: 'Экспорт реестра запрошен', INVENTORY_EXPORT_SUCCEEDED: 'Экспорт реестра готов',
  INVENTORY_EXPORT_FAILED: 'Экспорт реестра завершился ошибкой', INVENTORY_EXPORT_CANCELLED: 'Экспорт реестра отменён',
  INVENTORY_EXPORT_DOWNLOAD_REQUESTED: 'Скачивание реестра запрошено',
  READING_EXPORT_REQUESTED: 'Экспорт показаний запрошен', READING_EXPORT_SUCCEEDED: 'Экспорт показаний готов',
  READING_EXPORT_FAILED: 'Экспорт показаний завершился ошибкой', READING_EXPORT_CANCELLED: 'Экспорт показаний отменён',
  READING_EXPORT_DOWNLOAD_REQUESTED: 'Скачивание показаний запрошено', DEVICE_LIST_EXPORT_DOWNLOADED: 'Реестр приборов выгружен',
}
const fieldLabels: Record<string, string> = {
  ...operationalFieldLabels, ...issueFieldLabels,
  dictionary: 'Справочник', label: 'Название значения', reason: 'Причина изменения', commandId: 'Идентификатор изменения',
  externalDeviceId: 'Номер прибора в источнике', name: 'Название', serial: 'Серийный номер', externalTypeId: 'Тип в источнике',
  typeName: 'Тип прибора', active: 'Наблюдается в выборке', attachments: 'Размещение', resourceType: 'Реестр',
  configuration: 'Настройки представления', version: 'Версия', isDefault: 'По умолчанию',
  nodeId: 'Узел', sourceRow: 'Строка исходного реестра', reviewState: 'Состояние сопоставления', importId: 'Идентификатор импорта',
  snapshotSha256: 'Контрольная сумма снимка', rows: 'Количество строк', sha256: 'Контрольная сумма файла', format: 'Формат', code: 'Код', state: 'Состояние', artifactId: 'Идентификатор файла',
}
const entityLabels = { DEVICE: 'Приборы', UUTE: 'УУТЭ', ISSUE: 'Неисправности', OPERATIONAL_DICTIONARY: 'Операционные справочники', SAVED_VIEW: 'Мои представления', READING_EXPORT: 'Мои экспорты показаний', DEVICE_LIST_EXPORT: 'Мои выгрузки реестра', INVENTORY_EXPORT: 'Мои фоновые выгрузки реестра' }
const time = (value: string) => new Intl.DateTimeFormat('ru-RU', { dateStyle: 'short', timeStyle: 'medium', timeZone: 'Europe/Moscow' }).format(new Date(value))
type Filters = { entityType: string; source: string; eventType: string; actor: string; precision: string; changedField: string; from: string; to: string }
const empty: Filters = { entityType: '', source: '', eventType: '', actor: '', precision: '', changedField: '', from: '', to: '' }

export function HistoryPage() {
  const [draft, setDraft] = useState(empty)
  const [filters, setFilters] = useState(empty)
  const [problem, setProblem] = useState('')
  const query = new URLSearchParams({ limit: '50' })
  for (const [key, value] of Object.entries(filters)) if (value) query.set(key, key === 'from' || key === 'to' ? `${value}${value.length === 16 ? ':00' : ''}+03:00` : value)
  const history = useInventoryPage<HistoryResult>(`/history?${query}`)
  function apply(event: React.SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (draft.from && draft.to && draft.from >= draft.to) { setProblem('Начало периода должно быть раньше конца.'); return }
    setProblem(''); setFilters({ ...draft }); history.reset()
  }
  function select(key: keyof Filters, label: string, options: Record<string, string>) {
    return <label>{label}<select value={draft[key]} onChange={event => setDraft({ ...draft, [key]: event.target.value })}>
      <option value="">Все</option>{Object.entries(options).map(([value, text]) => <option key={value} value={value}>{text}</option>)}
    </select></label>
  }
  return <>
    <div className="page-heading"><div><p className="breadcrumbs">Главная / История</p><h1>История</h1><p>Наблюдения за приборами, импорт УУТЭ и ваши операции в приложении.</p></div></div>
    <section className="panel history-panel" aria-label="Журнал изменений">
      <p className="muted">Доступны сохранённые наблюдения источника и события импорта УУТЭ. Представления и экспорты видны только их владельцу. Время указано по Москве.</p>
      <form className="history-filters" onSubmit={apply}>
        {select('entityType', 'Объект', entityLabels)}
        {select('changedField', 'Изменённое поле', Object.fromEntries(Object.entries(fieldLabels).filter(([key]) => !['rows', 'sha256', 'format', 'reason', 'commandId', 'artifactId', 'snapshotSha256', 'importId'].includes(key))))}
        <details className="history-extra-filters">
          <summary>Дополнительные фильтры</summary>
          <div className="history-extra-fields">
            {select('source', 'Источник', { VZLJOT_EXTERNAL: 'Vzljot · наблюдение', APPLICATION: 'Приложение' })}
            {select('eventType', 'Событие', eventLabels)}
            {select('actor', 'Автор', { ME: 'Я', UNKNOWN: 'Неизвестен' })}
            {select('precision', 'Точность времени', { EXACT: 'Точное время операции', OBSERVATION_ONLY: 'Момент обнаружения' })}
            <label>От · МСК<input type="datetime-local" value={draft.from} onChange={event => setDraft({ ...draft, from: event.target.value })} /></label>
            <label>До · МСК, не включая<input type="datetime-local" value={draft.to} onChange={event => setDraft({ ...draft, to: event.target.value })} /></label>
          </div>
        </details>
        <div className="history-actions"><button className="primary" type="submit">Применить</button><button className="secondary" type="button" onClick={() => { setDraft(empty); setFilters(empty); setProblem(''); history.reset() }}>Сбросить</button></div>
      </form>
      {problem && <p role="alert">{problem}</p>}
      <button className="secondary" disabled={history.loading} onClick={history.reset}>Обновить историю</button>
      {history.loading && <p role="status">Загрузка истории…</p>}
      {history.error && <div className="alert error" role="alert">{history.error} <button onClick={history.retry}>Повторить</button></div>}
      {history.data?.items.length === 0 && <p className="empty-row">Событий по выбранным условиям нет.</p>}
      <div className="history-timeline">{history.data?.items.map(event => <TimelineEvent key={event.id} event={event} />)}</div>
      <nav className="inventory-pagination" aria-label="Страницы истории">
        <button className="secondary" disabled={history.page === 1 || history.loading} onClick={history.previous}>Предыдущая</button>
        <span>Страница {history.page}</span>
        <button className="secondary" disabled={!history.data?.nextCursor || history.loading} onClick={history.next}>Следующая</button>
      </nav>
    </section>
  </>
}

export function TimelineEvent({ event, compact = false }: { event: HistoryEvent; compact?: boolean }) {
  const observed = event.precision === 'OBSERVATION_ONLY'
  const reviewed = observed && event.eventType === 'DEVICE_REASSIGNED'
  const name = event.afterValues?.name ?? event.beforeValues?.name
  return <article className="history-event">
    <div className="history-event-heading">{compact ? <h4>{eventLabels[event.eventType] ?? event.eventType}</h4> : <h2>{eventLabels[event.eventType] ?? event.eventType}</h2>}<span className="state-pill">{reviewed ? 'Проверено' : observed ? 'Обнаружено' : 'Точное время'}</span></div>
    {typeof name === 'string' && <strong>{name}</strong>}
    <p>{observed && !reviewed ? 'Vzljot · автор неизвестен' : `Приложение · ${event.actorName ?? 'Автор неизвестен'}`}</p>
    <p>{reviewed ? 'Проверено' : observed ? 'Обнаружено' : 'Операция'}: {time(observed ? event.observedAt : event.occurredAt ?? event.observedAt)} МСК</p>
    {reviewed && <p className="muted">Переназначение подтверждено при проверке. Точное время изменения во Взлёт неизвестно.</p>}
    {observed && !reviewed && <p className="muted">{event.observedAfter && <>Предыдущее наблюдение: {time(event.observedAfter)} МСК. </>}Точное время изменения в источнике неизвестно. Интервал наблюдений не гарантирует время изменения.</p>}
    {event.eventType === 'SOURCE_NO_LONGER_OBSERVED' && <p>Отсутствие в выборке не подтверждает удаление в Vzljot.</p>}
    {event.changedFields.length > 0 && <p>Изменены: {event.changedFields.map(field => eventFieldLabel(event, field)).join(', ')}.</p>}
    <details><summary>Подробнее</summary>
      {event.changedFields.length > 0 && <div className="history-comparison"><table><caption>Изменённые значения</caption><thead><tr><th>Поле</th><th>Было</th><th>Стало</th></tr></thead>
        <tbody>{event.changedFields.map(field => <tr key={field}><th scope="row">{eventFieldLabel(event, field)}</th><td>{eventValue(event, 'before', field)}</td><td>{eventValue(event, 'after', field)}</td></tr>)}</tbody>
      </table></div>}
      {Object.keys(event.details).length > 0 && <dl className="history-details">{Object.entries(event.details).filter(([field]) => field !== 'valueLabels').map(([field, value]) => <div key={field}><dt>{fieldLabels[field] ?? field}</dt><dd>{display(value)}</dd></div>)}</dl>}
      <small>Событие: {event.id}</small>
    </details>
  </article>
}

function eventFieldLabel(event: HistoryEvent, field: string) {
  return event.entityType === 'OPERATIONAL_DICTIONARY' && field === 'active' ? 'Доступно для новых профилей' : fieldLabels[field] ?? field
}
function eventValue(event: HistoryEvent, side: 'before' | 'after', field: string): string {
  const value = side === 'before' ? event.beforeValues?.[field] : event.afterValues?.[field]
  const labels = event.details.valueLabels
  if (labels && typeof labels === 'object' && side in labels) {
    const entries = (labels as Record<string, unknown>)[side]
    if (entries && typeof entries === 'object' && field in entries) {
      const label = (entries as Record<string, unknown>)[field]
      if (typeof label === 'string') return label
    }
  }
  if (field === 'dictionary' && typeof value === 'string') return ({ ...operationalFieldLabels, ...issueDictionaryLabels } as Record<string, string>)[value] ?? value
  if (event.entityType === 'ISSUE' && ['state', 'priority'].includes(field)) return issueValue(field, value)
  return display(value)
}

function display(value: unknown): string {
  if (value === null || value === undefined) return 'Не указано'
  if (typeof value === 'boolean') return value ? 'Да' : 'Нет'
  if (typeof value === 'object') return JSON.stringify(value, null, 2)
  return String(value)
}
