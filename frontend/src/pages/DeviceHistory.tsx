import { useState } from 'react'
import type { DeviceHistoryPage, ObservedDeviceState } from '../api/client'
import { useInventoryPage } from './useInventoryPage'

const labels = {
  SOURCE_FIRST_OBSERVED: 'Первое наблюдение', SOURCE_CHANGED: 'Обнаружено изменение',
  SOURCE_NO_LONGER_OBSERVED: 'Больше не наблюдается в пилотной выборке', SOURCE_REOBSERVED: 'Снова наблюдается',
}
const fields = { name: 'Название', serial: 'Серийный номер', externalTypeId: 'ID типа', typeName: 'Тип', active: 'В текущей выборке', attachments: 'Привязки' } as const
const time = (value: string) => new Intl.DateTimeFormat('ru-RU', { dateStyle: 'short', timeStyle: 'medium', timeZone: 'Europe/Moscow' }).format(new Date(value))

export function DeviceHistory({ deviceId }: { deviceId: string }) {
  const [open, setOpen] = useState(false)
  return <section aria-label="История прибора"><h3>История изменений</h3>
    <button className="secondary" aria-expanded={open} onClick={() => setOpen(!open)}>{open ? 'Скрыть историю' : 'Показать историю'}</button>
    {open && <HistoryEntries key={deviceId} deviceId={deviceId} />}
  </section>
}

function HistoryEntries({ deviceId }: { deviceId: string }) {
  const { data, loading, error, retry } = useInventoryPage<DeviceHistoryPage & { nextCursor?: null }>(`/devices/${encodeURIComponent(deviceId)}/history`)
  return <div>
    <p className="muted">Изменения фиксируются при обновлении пилотной выборки. Время — момент обнаружения, МСК. Точное время изменения и автор в Vzljot неизвестны. Показания в эту историю не входят.</p>
    <button className="secondary" disabled={loading} onClick={retry}>Обновить историю</button>
    {loading && <p role="status">Загрузка истории…</p>}
    {error && <p role="alert">Не удалось загрузить историю. Повторите запрос.</p>}
    {data?.items.length === 0 && <p>Наблюдений об изменениях пока нет.</p>}
    {data?.hasMore && <p>Показаны последние 50 событий.</p>}
    {data?.items.map(event => <article className="location-card" key={event.id}>
      <strong>{labels[event.eventType]}</strong><span>Обнаружено: {time(event.observedAt)} МСК</span>
      {event.metadata.previousObservedAt && <small>Предыдущее наблюдение: {time(event.metadata.previousObservedAt)} МСК</small>}
      {event.eventType === 'SOURCE_NO_LONGER_OBSERVED' && <p>Отсутствие в выборке не подтверждает удаление в Vzljot.</p>}
      <dl>{(Object.keys(fields) as (keyof typeof fields)[]).filter(field => !event.beforeValues || JSON.stringify(event.beforeValues[field]) !== JSON.stringify(event.afterValues[field])).map(field =>
        <div key={field}><dt>{fields[field]}</dt><dd>{event.beforeValues && <><span>Было: {display(event.beforeValues, field)}</span><br /></>}Стало: {display(event.afterValues, field)}</dd></div>)}</dl>
    </article>)}
  </div>
}

function display(state: ObservedDeviceState, field: keyof typeof fields): string {
  const value = state[field]
  if (field === 'attachments') return state.attachments.length ? state.attachments.map(a => `NodeEquip ${a.externalAttachmentId}: Node ${a.externalNodeId}, ${a.nodeName}, ${a.addressPath ?? 'адрес не указан'}`).join('; ') : 'Нет'
  if (typeof value === 'boolean') return value ? 'Да' : 'Нет'
  return value === null ? 'Не указано' : String(value)
}
