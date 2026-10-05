import { useEffect, useRef, useState } from 'react'
import { api, downloadArtifact, downloadInventoryArtifact, type InventoryExportJob, type Problem, type ReadingExportJob, type Session } from '../api/client'
import { InventoryExportJobCard } from './InventoryExportJobCard'
import { ExportJobCard } from './ExportJobCard'
import { useJobEvents } from './useJobEvents'
import { useInventoryPage } from './useInventoryPage'

export function JobsTray({ session, onClose }: { session: Session; onClose: () => void }) {
  const [kind, setKind] = useState<'readings' | 'inventory'>('readings')
  const retryKeys = useRef(new Map<string, string>())
  const [scope, setScope] = useState('mine')
  const [state, setState] = useState('')
  const [busy, setBusy] = useState(false)
  const [problem, setProblem] = useState<Problem | null>(null)
  const closeButton = useRef<HTMLButtonElement>(null)
  const page = useInventoryPage<{ items: { job: ReadingExportJob | InventoryExportJob; deviceName?: string }[]; nextCursor: string | null; activeCount: number }>(`/${kind === 'inventory' ? 'inventory-export-jobs' : 'jobs'}?scope=${scope}${state ? `&state=${state}` : ''}&limit=25`)
  const connected = useJobEvents(scope, page.retry, kind === 'readings')
  useEffect(() => { closeButton.current?.focus() }, [])
  useEffect(() => {
    const escape = (event: KeyboardEvent) => { if (event.key === 'Escape') onClose() }
    window.addEventListener('keydown', escape)
    return () => window.removeEventListener('keydown', escape)
  }, [onClose])
  useEffect(() => {
    if (page.loading) return
    const timer = setTimeout(page.retry, connected ? 30000 : page.data?.activeCount ? 3000 : 15000)
    return () => clearTimeout(timer)
  }, [page.loading, page.data, page.error, page.retry, connected])

  async function cancel(job: ReadingExportJob | InventoryExportJob) {
    setBusy(true); setProblem(null)
    try { await api(`/${job.type === 'INVENTORY_EXPORT' ? 'inventory-export-jobs' : 'jobs'}/${job.id}/cancel`, { method: 'POST' }) }
    catch (error) { setProblem(error as Problem) }
    finally { setBusy(false); page.retry() }
  }
  async function download(job: ReadingExportJob | InventoryExportJob) {
    if (!job.artifact) return
    setBusy(true); setProblem(null)
    try { await (job.type === 'INVENTORY_EXPORT' ? downloadInventoryArtifact : downloadArtifact)(job.artifact.id, job.artifact.filename) }
    catch (error) { setProblem(error as Problem) }
    finally { setBusy(false) }
  }
  async function retry(job: InventoryExportJob) {
    setBusy(true); setProblem(null)
    const key = retryKeys.current.get(job.id) ?? crypto.randomUUID()
    retryKeys.current.set(job.id, key)
    try { await api(`/inventory-export-jobs/${job.id}/retry`, { method: 'POST', headers: { 'Idempotency-Key': key } }); retryKeys.current.delete(job.id) }
    catch (error) { setProblem(error as Problem) }
    finally { setBusy(false); page.retry() }
  }
  return <aside id="jobs-tray" className="jobs-tray panel" role="region" aria-label="Фоновые задания">
    <div className="export-heading"><div><h2>Фоновые задания</h2><p>Экспорты показаний и реестра приборов</p></div>
      <button ref={closeButton} className="secondary" onClick={onClose} aria-label="Закрыть задания">Закрыть</button></div>
    <p className="muted">{kind === 'inventory' ? 'Состояние экспорта реестра обновляется автоматически запросами.' : connected ? 'События подключены. Состояние обновляется автоматически.' : 'Состояние обновляется запросами. События подключаются при доступности.'} Можно продолжать работу на открытой странице.</p>
    <div className="jobs-filters"><label>Тип задания<select value={kind} onChange={event => { setKind(event.target.value as 'readings' | 'inventory'); setScope('mine'); setProblem(null) }}>
      <option value="readings">Показания</option><option value="inventory">Реестр приборов</option></select></label><label>Чьи задания<select value={scope} onChange={event => setScope(event.target.value)}>
      <option value="mine">Мои</option><option value="all" disabled={kind === 'inventory' && !session.permissions.includes('integrations.manage')}>Все сотрудники</option></select></label>
      <label>Состояние задания<select value={state} onChange={event => setState(event.target.value)}>
        <option value="">Все состояния</option><option value="ACTIVE">В очереди и формируются</option>
        <option value="QUEUED">В очереди</option><option value="RUNNING">Формируются</option><option value="SUCCEEDED">Готовы</option>
        <option value="FAILED">Ошибки</option><option value="CANCELLED">Отменённые</option></select></label>
      <button className="secondary" onClick={page.reset} disabled={page.loading}>Обновить список</button></div>
    {problem && <p className="reading-validation" role="alert">{problem.detail || 'Не удалось выполнить действие. Повторите запрос.'}</p>}
    {page.error && <div role="alert"><p>{page.error}</p><button className="secondary" onClick={page.retry}>Повторить</button></div>}
    {page.loading && <p role="status">Загружаем задания…</p>}
    {page.data && <><p role="status">Активных заданий: {page.data.activeCount}</p>
      {!page.data.items.length && <p className="muted">Заданий по выбранным условиям нет.</p>}
      <ul className="export-jobs">{page.data.items.map(item => item.job.type === 'INVENTORY_EXPORT'
        ? <InventoryExportJobCard key={item.job.id} job={item.job} session={session} busy={busy} onCancel={() => cancel(item.job)} onRetry={() => retry(item.job as InventoryExportJob)} onDownload={() => download(item.job)} />
        : <ExportJobCard key={item.job.id} job={item.job} deviceName={item.deviceName} session={session} busy={busy} onCancel={() => cancel(item.job)} onDownload={() => download(item.job)} />)}</ul></>}
    <nav className="jobs-pagination" aria-label="Страницы заданий">
      <button className="secondary" disabled={page.loading || page.page === 1} onClick={page.previous}>Назад</button>
      <span>Страница {page.page}</span><button className="secondary" disabled={page.loading || !page.data?.nextCursor} onClick={page.next}>Далее</button>
    </nav>
  </aside>
}
