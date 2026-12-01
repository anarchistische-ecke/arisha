import { lazy, Suspense, useEffect, useRef, useState, type SubmitEvent } from 'react'
import { api, downloadVerificationSource } from '../api/client'
import type { components } from '../api/generated'
import { BulkVerificationRows } from './BulkVerificationRows'
import { healthTime } from './integrationHealthModel'

const BulkVerificationPlan = lazy(() => import('./BulkVerificationPlan'))

type Preview = components['schemas']['BulkVerificationPreview']
type Job = components['schemas']['BulkVerificationJob']
type Filter = 'all' | 'ready' | 'problems'
const pageSize = 25
const maxBytes = 1024 * 1024
const formats = {
  csv: 'text/csv',
  xlsx: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
}

export function BulkVerificationPreview() {
  const [file, setFile] = useState<File | null>(null)
  const [hasHeader, setHasHeader] = useState(false)
  const [separator, setSeparator] = useState('comma')
  const [preview, setPreview] = useState<Preview | null>(null)
  const [selectedJob, setSelectedJob] = useState<Job | null>(null)
  const [recent, setRecent] = useState<Job[]>([])
  const [choice, setChoice] = useState('')
  const [recentRevision, setRecentRevision] = useState(0)
  const [recentProblem, setRecentProblem] = useState(false)
  const [problem, setProblem] = useState('')
  const [busy, setBusy] = useState(false)
  const task = useRef<AbortController | null>(null)
  const requestKey = useRef<string | null>(null)
  useEffect(() => () => task.current?.abort(), [])
  useEffect(() => {
    const controller = new AbortController()
    api<Job[]>('/bulk-verification-jobs', {
      signal: AbortSignal.any([controller.signal, AbortSignal.timeout(15000)]),
    }).then(jobs => {
      if (!controller.signal.aborted) setRecent(current => mergeJobs(current, jobs))
    }).catch(() => {
      if (!controller.signal.aborted) setRecentProblem(true)
    })
    return () => controller.abort()
  }, [recentRevision])
  const extension = file?.name.split('.').at(-1)?.toLowerCase()
  const format = extension === 'csv' || extension === 'xlsx' ? extension : null

  function reset() {
    task.current?.abort()
    task.current = null
    setPreview(null)
    setSelectedJob(null)
    setProblem('')
    setBusy(false)
    requestKey.current = null
  }

  function select(next: File | null) {
    reset()
    const suffix = next?.name.slice(next.name.lastIndexOf('.')).toLowerCase()
    if (next && (next.size === 0 || next.size > maxBytes || (suffix !== '.csv' && suffix !== '.xlsx'))) {
      setProblem('Выберите непустой файл CSV или XLSX размером до 1 МБ.')
      setFile(null)
      return false
    }
    setFile(next)
    return true
  }

  async function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!file || !format || task.current) return
    const query = new URLSearchParams({ hasHeader: String(hasHeader) })
    if (format === 'csv') query.set('separator', separator)
    requestKey.current ??= crypto.randomUUID()
    const key = requestKey.current
    await load(async signal => {
      const job = await api<Job>(`/bulk-verification-jobs?${query}`, {
        method: 'POST', body: file, headers: { 'Content-Type': formats[format], 'Idempotency-Key': key }, signal,
      })
      if (!signal.aborted) {
        setRecent(current => mergeJobs(current, [job]))
        setChoice(job.id)
      }
      return job
    })
  }

  async function load(getJob: (signal: AbortSignal) => Promise<Job>) {
    if (task.current) return
    const controller = new AbortController()
    task.current = controller
    setBusy(true)
    setProblem('')
    setPreview(null)
    setSelectedJob(null)
    const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(35000)])
    try {
      const job = await getJob(signal)
      const result = await api<Preview>(`/bulk-verification-jobs/${job.id}/rows`, { signal })
      if (!controller.signal.aborted) {
        setSelectedJob(job)
        setPreview(result)
      }
    } catch (error) {
      if (!controller.signal.aborted) {
        setProblem(typeof error === 'object' && error !== null && 'detail' in error && typeof error.detail === 'string'
          ? error.detail : 'Не удалось проверить файл. Повторите попытку.')
      }
    } finally {
      if (task.current === controller) {
        task.current = null
        setBusy(false)
      }
    }
  }

  async function downloadSource(job: Job) {
    try {
      await downloadVerificationSource(job.id, job.format)
    } catch {
      setProblem('Не удалось скачать исходный файл.')
    }
  }

  const chosen = recent.find(job => job.id === choice)

  return <section className="panel health-panel bulk-preview" aria-labelledby="bulk-preview-heading">
    <h2 id="bulk-preview-heading">Массовая проверка дат поверки</h2>
    <p>Порядок столбцов — название прибора, серийный номер, дата следующей поверки.</p>
    <form onSubmit={submit}>
      <label>Файл поверок
        <input type="file" accept=".csv,.xlsx" onChange={event => {
          if (!select(event.currentTarget.files?.[0] ?? null)) event.currentTarget.value = ''
        }} />
      </label>
      {format === 'csv' && <label>Разделитель CSV
        <select value={separator} onChange={event => { reset(); setSeparator(event.target.value) }}>
          <option value="comma">Запятая</option>
          <option value="semicolon">Точка с запятой</option>
        </select>
      </label>}
      <label className="default-view-toggle">
        <input type="checkbox" checked={hasHeader} onChange={event => { reset(); setHasHeader(event.target.checked) }} />
        Первая строка содержит заголовки
      </label>
      <button className="secondary" type="submit" disabled={!file || busy}>Проверить файл</button>
    </form>
    {recent.length > 0 && <div className="bulk-preview-saved">
      <label>Мои сохранённые проверки
        <select value={choice} onChange={event => setChoice(event.target.value)}>
          <option value="">Выберите проверку</option>
          {recent.map(job => <option key={job.id} value={job.id}>
            {healthTime(job.createdAt)} · {job.format} · {job.totalRows} строк · {job.sourceSha256.slice(0, 8)}
          </option>)}
        </select>
      </label>
      <button className="secondary" type="button" disabled={!chosen || busy}
        onClick={() => { if (chosen) void load(async () => chosen) }}>Открыть проверку</button>
    </div>}
    {recentProblem && <p role="alert" className="alert error">Не удалось загрузить сохранённые проверки.
      <button className="secondary" type="button" onClick={() => {
        setRecentProblem(false); setRecentRevision(value => value + 1)
      }}>Повторить загрузку</button>
    </p>}
    {busy && <p role="status">Проверяем файл по реестру приборов…</p>}
    {problem && <p className="alert error" role="alert">{problem}</p>}
    {preview && selectedJob && <PreviewResults preview={preview} job={selectedJob}
      onDownloadSource={() => void downloadSource(selectedJob)} />}
  </section>
}

function mergeJobs(previous: Job[], incoming: Job[]) {
  const byId = new Map([...previous, ...incoming].map(job => [job.id, job]))
  return [...byId.values()].sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt)
    || b.id.localeCompare(a.id)).slice(0, 25)
}

function PreviewResults({ preview, job, onDownloadSource }: { preview: Preview; job: Job; onDownloadSource: () => void }) {
  const [filter, setFilter] = useState<Filter>('all')
  const [page, setPage] = useState(0)
  const problems = preview.rows.filter(row => row.state !== 'VALID')
  const ready = preview.rows.filter(row => row.reason === 'READY')
  const rows = filter === 'problems' ? problems : filter === 'ready' ? ready : preview.rows
  const pages = Math.max(1, Math.ceil(rows.length / pageSize))

  function downloadProblems() {
    const report = { sourceSha256: preview.sourceSha256, previewSha256: preview.previewSha256, rows: problems }
    const contents = new Blob([JSON.stringify(report, null, 2) + '\n'], { type: 'application/json' })
    const url = URL.createObjectURL(contents)
    const link = document.createElement('a')
    link.href = url
    link.download = 'verification-preview-issues.json'
    document.body.append(link)
    link.click()
    link.remove()
    setTimeout(() => URL.revokeObjectURL(url), 0)
  }

  return <div className="bulk-preview-result">
    <h3>Результат проверки</h3>
    <p role="status">Проверено строк — {preview.totalRows}.</p>
    <p>Проверка сохранена {healthTime(job.createdAt)}. Файл доступен до {healthTime(job.retainUntil)}.</p>
    <dl className="health-facts">
      <div><dt>Готово к изменению</dt><dd>{ready.length}</dd></div>
      <div><dt>Без изменений</dt><dd>{preview.counts.VALID - ready.length}</dd></div>
      <div><dt>Не найдено</dt><dd>{preview.counts.MISSING}</dd></div>
      <div><dt>Неоднозначно</dt><dd>{preview.counts.AMBIGUOUS}</dd></div>
      <div><dt>Ошибки</dt><dd>{preview.counts.INVALID}</dd></div>
    </dl>
    <div className="bulk-preview-actions" role="group" aria-label="Фильтр строк">
      {([['all', 'Все'], ['ready', 'К изменению'], ['problems', 'Проблемы']] as const).map(([value, label]) =>
        <button className="secondary" type="button" key={value} aria-pressed={filter === value}
          onClick={() => { setFilter(value); setPage(0) }}>{label}</button>)}
      <button className="secondary" type="button" disabled={problems.length === 0} onClick={downloadProblems}>
        Скачать проблемы
      </button>
      <button className="secondary" type="button" onClick={onDownloadSource}>Скачать исходный файл</button>
    </div>
    {rows.length ? <BulkVerificationRows rows={rows.slice(page * pageSize, (page + 1) * pageSize)} />
      : <p>Нет строк для выбранного фильтра.</p>}
    {pages > 1 && <nav className="reading-pagination" aria-label="Страницы проверки поверок">
      <button className="secondary" disabled={page === 0} onClick={() => setPage(value => value - 1)}>Предыдущая</button>
      <span>{page + 1} из {pages}</span>
      <button className="secondary" disabled={page + 1 === pages} onClick={() => setPage(value => value + 1)}>Следующая</button>
    </nav>}
    {ready.length > 0 && <Suspense fallback={<p>Загружаем план изменений…</p>}>
      <BulkVerificationPlan key={job.id} preview={preview} jobId={job.id} />
    </Suspense>}
    <details>
      <summary>Контрольные суммы</summary>
      <dl className="health-facts">
        <div><dt>SHA-256 файла</dt><dd><code>{preview.sourceSha256}</code></dd></div>
        <div><dt>SHA-256 результата</dt><dd><code>{preview.previewSha256}</code></dd></div>
      </dl>
    </details>
  </div>
}
