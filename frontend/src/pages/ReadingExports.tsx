import { useEffect, useRef, useState } from 'react'
import { api, downloadArtifact, type Problem, type ReadingExportJob, type ReadingExportRequest, type ReadingQuery, type Session } from '../api/client'
import { formatReadingTime } from './readingsModel'

const stateLabels: Record<ReadingExportJob['state'], string> = {
  QUEUED: 'В очереди', RUNNING: 'Формируется', SUCCEEDED: 'Готов', FAILED: 'Ошибка', CANCELLED: 'Отменён',
}

export function ReadingExports({ query, deviceId, session }: { query: ReadingQuery | null; deviceId: string; session: Session }) {
  const [jobs, setJobs] = useState<ReadingExportJob[] | null>(null)
  const [refresh, setRefresh] = useState(0)
  const [listProblem, setListProblem] = useState<Problem | null>(null)
  const [actionProblem, setActionProblem] = useState<Problem | null>(null)
  const [format, setFormat] = useState<ReadingExportRequest['format']>('CSV')
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState('')
  const attempt = useRef<{ signature: string; key: string } | null>(null)
  const canExport = session.permissions.includes('readings.export')
  const canDownload = session.permissions.includes('reports.download')
  const canManage = session.permissions.includes('integrations.manage')

  useEffect(() => {
    const controller = new AbortController()
    let timer: ReturnType<typeof setTimeout>
    async function update() {
      try {
        const next = await api<ReadingExportJob[]>(`/devices/${deviceId}/reading-exports`, { signal: controller.signal })
        if (controller.signal.aborted) return
        setJobs(next); setListProblem(null)
        timer = setTimeout(update, next.some((job) => ['QUEUED', 'RUNNING'].includes(job.state)) ? 3000 : 15000)
      } catch (error) {
        if (!controller.signal.aborted) setListProblem(error as Problem)
      }
    }
    void update()
    return () => { controller.abort(); clearTimeout(timer) }
  }, [deviceId, refresh])

  async function create() {
    if (!query) return
    const body: ReadingExportRequest = { start: query.start, end: query.end, channels: [...query.channels].sort(), resolution: query.resolution, format }
    const signature = JSON.stringify({ deviceId: query.deviceId, ...body })
    if (attempt.current?.signature !== signature) attempt.current = { signature, key: crypto.randomUUID() }
    setBusy(true); setActionProblem(null); setNotice('')
    try {
      const job = await api<ReadingExportJob>(`/devices/${query.deviceId}/reading-exports`, {
        method: 'POST', headers: { 'Idempotency-Key': attempt.current.key }, body: JSON.stringify(body),
      })
      attempt.current = null
      setNotice('Экспорт зарегистрирован. Текущее состояние показано в списке заданий.')
      setJobs((current) => [job, ...(current ?? []).filter((existing) => existing.id !== job.id)].slice(0, 25))
      setRefresh((value) => value + 1)
    } catch (error) { setActionProblem(error as Problem) }
    finally { setBusy(false) }
  }

  async function cancel(id: string) {
    setBusy(true); setActionProblem(null)
    try {
      const job = await api<ReadingExportJob>(`/jobs/${id}/cancel`, { method: 'POST' })
      setJobs((current) => current?.map((item) => item.id === job.id ? job : item) ?? [job])
      setRefresh((value) => value + 1)
    } catch (error) { setActionProblem(error as Problem); setRefresh((value) => value + 1) }
    finally { setBusy(false) }
  }

  async function download(job: ReadingExportJob) {
    if (!job.artifact) return
    setBusy(true); setActionProblem(null)
    try { await downloadArtifact(job.artifact.id, job.artifact.filename) }
    catch (error) { setActionProblem(error as Problem) }
    finally { setBusy(false) }
  }

  return <section className="panel reading-exports" aria-label="Экспорт показаний">
    <div className="export-heading"><div><h2>Экспорт показаний</h2>
      {query ? <><p>Применённый период: {formatReadingTime(query.start)} — {formatReadingTime(query.end)} МСК (конец не включается).</p>
      <p>Каналы: {query.channels.join(', ')} · CSV / XLSX · до 366 дней · весь период, включая все страницы.</p></>
        : <p>Ранее созданные файлы доступны независимо от состояния источника.</p>}</div>
      {canExport && query && <div className="export-actions"><label>Формат экспорта <select aria-label="Формат экспорта" value={format} disabled={busy}
        onChange={(event) => setFormat(event.target.value as ReadingExportRequest['format'])}><option value="CSV">CSV</option><option value="XLSX">XLSX</option></select></label>
        <button className="secondary" disabled={busy} onClick={create}>{busy ? 'Выполняется…' : `Создать ${format}`}</button></div>}
    </div>
    {notice && <p className="export-notice" role="status">{notice}</p>}
    {actionProblem && <p className="reading-validation" role="alert">{actionProblem.detail || 'Не удалось выполнить действие. Повторите запрос.'}</p>}
    {listProblem && <div className="reading-validation" role="alert"><p>{listProblem.detail || 'Не удалось получить состояние экспортов.'}</p>
      <button className="text-button" onClick={() => setRefresh((value) => value + 1)}>Обновить задания</button></div>}
    {!jobs && !listProblem && <p role="status">Загружаем задания экспорта…</p>}
    {jobs?.length === 0 && <p className="muted">Для этого прибора экспортов пока нет.</p>}
    {!!jobs?.length && <><p className="export-list-note">Последние 25 заданий этого прибора. Состояние обновляется автоматически.</p>
      <ul className="export-jobs">{jobs.map((job) => <li key={job.id}>
        <div><strong>{stateLabels[job.state]} · {job.sourceSnapshot.source.kind === 'SYNTHETIC' ? 'Учебные данные' : 'Vzljot'}</strong>
          <p>{formatReadingTime(job.query.start)} — {formatReadingTime(job.query.end)} МСК · {job.format} · {job.query.channels.join(', ')}</p>
          <p>Создан: {formatReadingTime(job.queuedAt)} МСК · {job.progressCurrent} / {job.progressTotal} часовых отметок</p>
          {job.state === 'RUNNING' && <progress max={Math.max(1, job.progressTotal)} value={job.progressCurrent} aria-label="Готовность экспорта" />}
          {job.resultSummary && <p className={job.state === 'FAILED' ? 'reading-validation' : ''}>{job.resultSummary}</p>}
          {job.artifact && <details><summary>Сведения о файле</summary><p>{job.artifact.filename} · {job.artifact.sizeBytes} байт</p>
            <p>SHA-256: <code>{job.artifact.sha256}</code></p><p>Хранится до {formatReadingTime(job.artifact.retainUntil)} МСК</p></details>}
        </div>
        <div className="export-actions">
          {canExport && job.state === 'QUEUED' && (job.requestedBy === session.id || canManage)
            && <button className="secondary" disabled={busy} onClick={() => cancel(job.id)}>Отменить</button>}
          {job.artifact?.expired && <span className="muted">Срок хранения истёк</span>}
          {canDownload && job.state === 'SUCCEEDED' && job.artifact && !job.artifact.expired
            && <button className="secondary" disabled={busy} onClick={() => download(job)}>Скачать {job.format}</button>}
        </div>
      </li>)}</ul></>}
  </section>
}
