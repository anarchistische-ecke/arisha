import type { HistoryPage } from '../api/client'
import { TimelineEvent } from './HistoryPage'
import { useInventoryPage } from './useInventoryPage'
import { InventoryNavigation } from './InventoryNavigation'

export function UuteHistory({ uuteId }: { uuteId: string }) {
  const page = useInventoryPage<HistoryPage>(`/history?${new URLSearchParams({ entityType: 'UUTE', entityId: uuteId, limit: '25' })}`)
  const valid = page.data?.items.every(event => Array.isArray(event.changedFields) && event.details && typeof event.observedAt === 'string')
  return <section aria-label="История операций УУТЭ">
    <div className="panel-heading"><h3>История операций УУТЭ</h3><button className="secondary" disabled={page.loading} onClick={page.reset}>Обновить операции</button></div>
    {page.loading && <p role="status">Загрузка операций…</p>}
    {(page.error || page.data && !valid) && <div role="alert">Не удалось загрузить операции УУТЭ. <button onClick={page.retry}>Повторить загрузку операций</button></div>}
    {page.data && valid && <>
      {!page.data.items.length && <p className="muted">Операций УУТЭ пока нет.</p>}
      {page.data.items.map(event => <TimelineEvent key={event.id} event={event} compact />)}
      <InventoryNavigation {...page} hasNext={!!page.data.nextCursor} />
    </>}
  </section>
}
