import { useEffect, useRef, useState, type SubmitEvent } from 'react'
import { api, downloadReportArchive, downloadReportItem, downloadReportManifest } from '../api/client'
import type { components } from '../api/generated'
import { ReportRunTable } from './ReportRunTable'

type Run = components['schemas']['ReportRun']
type Profile = components['schemas']['ReportProfile']
type Manifest = components['schemas']['ReportRunManifest']
type RunRequest = components['schemas']['ReportRunRequest']

const active = (run: Run) => run.state === 'QUEUED' || run.state === 'RUNNING'

function itemOutcome(item: Manifest['items'][number]) {
  if (!item.errorCode) return `Строк: ${item.rowCount ?? 0}`
  switch (item.errorCode) {
    case 'REPORT_ITEM_UNSUPPORTED_OR_INVALID': return 'Неподдерживаемый прибор или схема'
    case 'REPORT_FILE_LIMIT': return 'Превышен размер файла'
    case 'VZLJOT_READ_FAILED': return 'Ошибка чтения Взлёт'
    case 'VZLJOT_READ_BUSY': return 'Источник занят'
    default: return 'Не удалось сформировать файл'
  }
}

function detail(error: unknown, fallback: string) {
  return typeof error === 'object' && error !== null && 'detail' in error && typeof error.detail === 'string'
    ? error.detail : fallback
}

export function ReportRunWorkspace({ profile, canDownload }: { profile?: Profile; canDownload: boolean }) {
  const [available, setAvailable] = useState<boolean | null>(null)
  const [runs, setRuns] = useState<Run[] | null>(null)
  const [checkedAt, setCheckedAt] = useState(0)
  const [loadError, setLoadError] = useState('')
  const [problem, setProblem] = useState('')
  const [pending, setPending] = useState<string | null>(null)
  const [notice, setNotice] = useState('')
  const [manifest, setManifest] = useState<Manifest | null>(null)
  const [revision, setRevision] = useState(0)
  const requestKey = useRef<{ body: string; key: string } | null>(null)
  const action = useRef<AbortController | null>(null)

  useEffect(() => () => action.current?.abort(), [])

  useEffect(() => {
    if (pending) return
    const controller = new AbortController()
    let timer: ReturnType<typeof setTimeout> | undefined
    async function refresh() {
      try {
        const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(15000)])
        const [status, recent] = await Promise.all([
          api<{ comparisonEnabled: boolean }>('/report-runs/availability', { signal }),
          api<Run[]>('/report-runs', { signal }),
        ])
        if (controller.signal.aborted) return
        setAvailable(status.comparisonEnabled)
        setRuns(recent)
        setCheckedAt(Date.now())
        setLoadError('')
        if (recent.some(active)) timer = setTimeout(() => void refresh(), 3000)
      } catch (error) {
        if (!controller.signal.aborted) setLoadError(detail(error, 'Не удалось обновить список сравнений.'))
      }
    }
    void refresh()
    return () => {
      controller.abort()
      clearTimeout(timer)
    }
  }, [pending, revision])

  async function perform(id: string, operation: (signal: AbortSignal) => Promise<void>) {
    if (action.current) return
    const controller = new AbortController()
    action.current = controller
    setPending(id)
    setProblem('')
    setNotice('')
    try {
      await operation(AbortSignal.any([controller.signal, AbortSignal.timeout(45000)]))
    } catch (error) {
      if (!controller.signal.aborted) setProblem(detail(error, 'Не удалось выполнить действие. Повторите попытку.'))
    } finally {
      if (!controller.signal.aborted) setPending(null)
      action.current = null
    }
  }

  function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!profile || !available || pending) return
    const form = new FormData(event.currentTarget)
    const start = String(form.get('start'))
    const endInclusive = String(form.get('endInclusive'))
    if (start > endInclusive) {
      setProblem('Дата окончания должна быть не раньше даты начала.')
      return
    }
    const rawIds = String(form.get('deviceIds')).trim()
    const tokens = rawIds ? rawIds.split(/[\s,;]+/) : []
    const deviceIds = tokens.map(Number)
    if (tokens.length > 200 || tokens.some((token, i) => !/^\d+$/.test(token) || deviceIds[i] < 1 || deviceIds[i] > 2147483647)) {
      setProblem('Укажите до 200 числовых идентификаторов приборов.')
      return
    }
    const settings = Object.fromEntries(profile.definition.configurationKeys.flatMap(key => {
      const value = String(form.get(key) ?? '')
      return value ? [[key, value]] : []
    }))
    const payload: RunRequest = { profileId: profile.id, start, endInclusive, deviceIds, settings }
    const body = JSON.stringify(payload)
    if (requestKey.current?.body !== body) requestKey.current = { body, key: crypto.randomUUID() }
    const key = requestKey.current.key
    void perform('submit', async signal => {
      const saved = await api<Run>('/report-runs', {
        method: 'POST', body, signal, headers: { 'Idempotency-Key': key },
      })
      requestKey.current = null
      setRuns(previous => [saved, ...(previous ?? []).filter(run => run.id !== saved.id)].slice(0, 25))
      setNotice('Сравнение добавлено в очередь.')
    })
  }

  function cancel(id: string) {
    void perform(id, async signal => {
      const saved = await api<Run>(`/report-runs/${id}/cancel`, { method: 'POST', signal })
      setRuns(previous => previous?.map(run => run.id === saved.id ? saved : run) ?? [saved])
      setNotice('Сравнение отменено.')
    })
  }

  function open(id: string) {
    void perform(id, async signal => {
      const value = await api<Manifest>(`/report-runs/${id}/manifest`, { signal })
      setManifest(value)
    })
  }

  return <section className="panel health-panel report-run-workspace" aria-labelledby="report-run-heading">
    <h2 id="report-run-heading">Сравнительные отчёты TGK01</h2>
    {available === null && !loadError && <p role="status">Загружаем сравнения…</p>}
    {available === false && <p>На этом сервере запуск сравнений отключён.</p>}
    {available && profile && <form onSubmit={submit} aria-label="Новое сравнение TGK01">
      <p>Профиль {profile.displayName} · версия {profile.version}</p>
      <div className="report-run-inputs">
        <label>Начало периода<input name="start" type="date" required /></label>
        <label>Конец периода включительно<input name="endInclusive" type="date" required /></label>
        <label>Приборы по ID<input name="deviceIds" type="text" maxLength={2400} placeholder="Все приборы TGK01" /></label>
      </div>
      <details>
        <summary>Необязательные настройки формата</summary>
        <div className="report-run-inputs">
          {profile.definition.configurationKeys.map(key => <label key={key}>
            {key}<input name={key} type="text" maxLength={4096} spellCheck={false} />
          </label>)}
        </div>
      </details>
      <button type="submit" className="secondary" disabled={pending !== null}>Запустить сравнение</button>
    </form>}
    {available && !profile && <p>Для запуска нужен профиль TGK01.</p>}
    {loadError && <div role="alert"><p>{loadError}</p><button type="button" className="secondary"
      onClick={() => setRevision(value => value + 1)}>Повторить загрузку</button></div>}
    {problem && <p role="alert" className="alert error">{problem}</p>}
    {notice && <p role="status">{notice}</p>}
    {runs && <ReportRunTable runs={runs} pendingId={pending} checkedAt={checkedAt} canDownload={canDownload}
      onCancel={cancel} onOpen={open} onDownload={id => void perform(id, () => downloadReportArchive(id))} />}
    {canDownload && manifest && <div className="report-run-results" role="region" aria-label="Итоги сравнения TGK01">
      <h3>Итоги сравнения TGK01</h3>
      <p>{manifest.start} — {manifest.endInclusive}</p>
      <div className="report-run-actions">
        <button type="button" className="secondary" disabled={pending !== null}
          onClick={() => void perform(manifest.runId, () => downloadReportManifest(manifest.runId))}>Скачать манифест</button>
        <button type="button" className="secondary" onClick={() => setManifest(null)}>Закрыть итоги</button>
      </div>
      <div className="report-runs-scroll"><table className="report-run-table">
        <thead><tr><th scope="col">Прибор</th><th scope="col">Имя файла</th><th scope="col">Результат</th><th scope="col">Файл</th></tr></thead>
        <tbody>{manifest.items.map(item => <tr key={item.selectionId}>
          <td>{item.externalDeviceId}</td>
          <td>{item.referenceFilename}</td>
          <td title={item.errorCode}>{itemOutcome(item)}</td>
          <td>{item.archivePath && <button type="button" className="secondary" disabled={pending !== null}
            aria-label={`Скачать TXT прибора ${item.externalDeviceId}, строка ${item.selectionId}`}
            onClick={() => void perform(manifest.runId, () => downloadReportItem(manifest.runId, item.selectionId))}>Скачать TXT</button>}</td>
        </tr>)}</tbody>
      </table></div>
    </div>}
  </section>
}
