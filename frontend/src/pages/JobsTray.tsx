import { useEffect, useRef, useState } from 'react'
import { api, downloadArtifact, downloadInventoryArtifact, downloadReportArchive, type InventoryExportJob, type Problem, type ReadingExportJob, type Session } from '../api/client'
import type { components } from '../api/generated'
import { ReportJobCard } from './ReportJobCard'
import { jobKinds } from './jobKinds'
import { InventoryExportJobCard } from './InventoryExportJobCard'
import { ExportJobCard } from './ExportJobCard'
import { useJobEvents } from './useJobEvents'
import { useInventoryPage } from './useInventoryPage'

type Props = { session: Session; onClose: () => void }
type ExportPage = { items: { job: ReadingExportJob | InventoryExportJob; deviceName?: string }[]; nextCursor: string | null; activeCount: number }

export function JobsTray(props: Props) {
  const kinds = jobKinds(props.session)
  return kinds.length ? <JobList key={props.session.id} {...props} kinds={kinds} /> : null
}

function JobList({ session, onClose, kinds }: Props & { kinds: ReturnType<typeof jobKinds> }) {
  const [selected, setSelected] = useState<string>(kinds[0].key)
  const current = kinds.find(option => option.key === selected) ?? kinds[0]
  const kind = current.key
  const retryKeys = useRef(new Map<string, string>())
  const [scope, setScope] = useState('mine')
  const [state, setState] = useState('')
  const [busy, setBusy] = useState(false)
  const [problem, setProblem] = useState<Problem | null>(null)
  const closeButton = useRef<HTMLButtonElement>(null)
  const allowAll = kind === 'readings' || (kind === 'inventory' && session.permissions.includes('integrations.manage'))
  const owner = allowAll ? scope : 'mine'
  const filter = state === 'PARTIAL' && kind !== 'reports' ? '' : state
  const page = useInventoryPage<ExportPage | components['schemas']['ReportJobPage']>(
    `${current.path}?scope=${owner}${filter ? `&state=${filter}` : ''}&limit=25`)
  const connected = useJobEvents(owner, page.retry, kind === 'readings')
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

  async function cancel(id: string) {
    setBusy(true); setProblem(null)
    const resource = kind === 'reports' ? '/report-runs' : current.path
    try { await api(`${resource}/${id}/cancel`, { method: 'POST' }) }
    catch (error) { setProblem(error as Problem) }
    finally { setBusy(false); page.retry() }
  }
  async function downloadReport(id: string) {
    setBusy(true); setProblem(null)
    try { await downloadReportArchive(id) }
    catch (error) { setProblem(error as Problem) }
    finally { setBusy(false) }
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
    <div className="export-heading"><div><h2>Фоновые задания</h2><p>{kind === 'reports' ? 'Мои сравнения TGK01' : 'Экспорты показаний и реестра приборов'}</p></div>
      <button ref={closeButton} className="secondary" onClick={onClose} aria-label="Закрыть задания">Закрыть</button></div>
    <p className="muted">{kind === 'reports' ? 'Список обновляется автоматически.' : kind === 'inventory' ? 'Состояние экспорта реестра обновляется автоматически запросами.' : connected ? 'События подключены. Состояние обновляется автоматически.' : 'Состояние обновляется запросами. События подключаются при доступности.'} Можно продолжать работу на открытой странице.</p>
    <div className="jobs-filters">
      <label>Тип задания<select value={kind} disabled={busy} onChange={event => {
        setSelected(event.target.value); setScope('mine'); setState(''); setProblem(null)
      }}>
        {kinds.map(option => <option key={option.key} value={option.key}>{option.label}</option>)}
      </select></label>
      {kind !== 'reports' && <label>Чьи задания<select value={owner} onChange={event => setScope(event.target.value)}>
        <option value="mine">Мои</option><option value="all" disabled={!allowAll}>Все сотрудники</option>
      </select></label>}
      <label>Состояние задания<select value={filter} onChange={event => setState(event.target.value)}>
        <option value="">Все состояния</option><option value="ACTIVE">В очереди и формируются</option>
        <option value="QUEUED">В очереди</option><option value="RUNNING">Формируются</option><option value="SUCCEEDED">Готовы</option>
        {kind === 'reports' && <option value="PARTIAL">Готовы частично</option>}
        <option value="FAILED">Ошибки</option><option value="CANCELLED">Отменённые</option></select></label>
      <button className="secondary" onClick={page.reset} disabled={page.loading}>Обновить список</button></div>
    {problem && <p className="reading-validation" role="alert">{problem.detail || 'Не удалось выполнить действие. Повторите запрос.'}</p>}
    {page.error && <div role="alert"><p>{page.error}</p><button className="secondary" onClick={page.retry}>Повторить</button></div>}
    {page.loading && <p role="status">Загружаем задания…</p>}
    {page.data && <><p role="status">Активных заданий: {page.data.activeCount}</p>
      {!page.data.items.length && <p className="muted">Заданий по выбранным условиям нет.</p>}
      <ul className="export-jobs">{page.data.items.map(item => !('job' in item)
        ? <ReportJobCard key={item.id} run={item} busy={busy} canDownload={session.permissions.includes('reports.download')}
            onCancel={() => cancel(item.id)} onDownload={() => downloadReport(item.id)} />
        : item.job.type === 'INVENTORY_EXPORT'
        ? <InventoryExportJobCard key={item.job.id} job={item.job} session={session} busy={busy} onCancel={() => cancel(item.job.id)} onRetry={() => retry(item.job as InventoryExportJob)} onDownload={() => download(item.job)} />
        : <ExportJobCard key={item.job.id} job={item.job} deviceName={item.deviceName} session={session} busy={busy} onCancel={() => cancel(item.job.id)} onDownload={() => download(item.job)} />)}</ul></>}
    <nav className="jobs-pagination" aria-label="Страницы заданий">
      <button className="secondary" disabled={page.loading || page.page === 1} onClick={page.previous}>Назад</button>
      <span>Страница {page.page}</span><button className="secondary" disabled={page.loading || !page.data?.nextCursor} onClick={page.next}>Далее</button>
    </nav>
  </aside>
}
