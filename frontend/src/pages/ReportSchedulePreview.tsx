import { useEffect, useRef, useState, type SubmitEvent } from 'react'
import { api } from '../api/client'
import type { components } from '../api/generated'
import { ReportFormatFields } from './ReportFormatFields'
import { reportDeviceIds, reportFormatSettings } from './reportForm'

type Preview = components['schemas']['ReportSchedulePreview']
type Rule = components['schemas']['ReportSchedulePreviewRequest']
type Schedule = components['schemas']['ReportSchedule']
type Profile = components['schemas']['ReportProfile']
type Input = components['schemas']['ReportScheduleInput']
type Catalog = { comparisonEnabled: boolean; schedules: Schedule[] }

const monthFormat = new Intl.DateTimeFormat('ru-RU', { month: 'long', year: 'numeric', timeZone: 'UTC' })
const runFormat = new Intl.DateTimeFormat('ru-RU', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'UTC' })

function message(error: unknown, fallback: string) {
  return typeof error === 'object' && error !== null && 'detail' in error && typeof error.detail === 'string'
    ? error.detail : fallback
}

function formatRun(value: string, zone: string) {
  try {
    return new Intl.DateTimeFormat('ru-RU', { dateStyle: 'medium', timeStyle: 'short', timeZone: zone }).format(new Date(value))
  } catch {
    return runFormat.format(new Date(value)) + ' UTC'
  }
}

export function ReportSchedulePreview({ profile }: { profile?: Profile }) {
  const [preview, setPreview] = useState<Preview | null>(null)
  const [problem, setProblem] = useState('')
  const [catalog, setCatalog] = useState<Catalog | null>(null)
  const [catalogProblem, setCatalogProblem] = useState('')
  const [loading, setLoading] = useState<'preview' | 'save' | 'toggle' | null>(null)
  const [editing, setEditing] = useState<Schedule | null>(null)
  const [revision, setRevision] = useState(0)
  const form = useRef<HTMLFormElement | null>(null)
  const request = useRef<AbortController | null>(null)

  useEffect(() => () => request.current?.abort(), [])

  useEffect(() => {
    const controller = new AbortController()
    api<Catalog>('/report-schedules', { signal: AbortSignal.any([controller.signal, AbortSignal.timeout(15000)]) })
      .then(value => {
        if (!controller.signal.aborted) {
          setCatalog(value)
          setCatalogProblem('')
        }
      })
      .catch(error => {
        if (!controller.signal.aborted) setCatalogProblem(message(error, 'Не удалось загрузить расписания.'))
      })
    return () => controller.abort()
  }, [revision])

  function clearPreview() {
    setPreview(null)
    setProblem('')
  }

  function edit(schedule: Schedule | null) {
    clearPreview()
    form.current?.reset()
    setEditing(schedule)
  }

  async function perform(kind: NonNullable<typeof loading>, operation: (signal: AbortSignal) => Promise<void>) {
    if (request.current) return
    const controller = new AbortController()
    request.current = controller
    setProblem('')
    setLoading(kind)
    try {
      await operation(AbortSignal.any([controller.signal, AbortSignal.timeout(15000)]))
    } catch (error) {
      if (!controller.signal.aborted) setProblem(message(error, 'Не удалось выполнить действие с расписанием.'))
    } finally {
      if (request.current === controller) {
        request.current = null
        if (!controller.signal.aborted) setLoading(null)
      }
    }
  }

  const profileId = editing?.profileId ?? profile?.id
  const settingKeys = [...new Set([...(profile?.id === profileId ? profile?.definition.configurationKeys ?? [] : []),
    ...Object.keys(editing?.settings ?? {})])]

  function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    const data = new FormData(event.currentTarget)
    const rule: Rule = { dayOfMonth: Number(data.get('dayOfMonth')), runTime: String(data.get('runTime')),
      timeZone: String(data.get('timeZone')).trim() }
    if (!(event.nativeEvent.submitter instanceof HTMLButtonElement) || event.nativeEvent.submitter.value !== 'save') {
      setPreview(null)
      void perform('preview', async signal => {
        setPreview(await api<Preview>('/report-schedules/preview-periods', { method: 'POST', body: JSON.stringify(rule), signal }))
      })
      return
    }
    if (!profileId || !preview) return
    const deviceIds = reportDeviceIds(data.get('deviceIds'))
    if (!deviceIds) {
      setProblem('Укажите до 200 числовых идентификаторов приборов.')
      return
    }
    const schedule: Input = { profileId, name: String(data.get('name')).trim(), rule, deviceIds,
      settings: reportFormatSettings(data, settingKeys) }
    void perform('save', async signal => {
      await api<Schedule>(editing ? `/report-schedules/${editing.id}` : '/report-schedules', {
        method: editing ? 'PUT' : 'POST', signal,
        body: JSON.stringify(editing ? { version: editing.version, schedule } : schedule),
      })
      edit(null)
      setRevision(value => value + 1)
    })
  }

  function toggle(schedule: Schedule) {
    void perform('toggle', async signal => {
      await api(`/report-schedules/${schedule.id}/${schedule.enabled ? 'disable' : 'enable'}`, {
        method: 'POST', signal, body: JSON.stringify({ version: schedule.version }),
      })
      if (editing?.id === schedule.id) edit(null)
      setRevision(value => value + 1)
    })
  }

  return <section className="panel health-panel report-schedule-preview" aria-labelledby="report-schedule-preview-heading">
    <h2 id="report-schedule-preview-heading">Предпросмотр расписания TGK01</h2>
    <p>Каждый запуск охватывает предыдущий календарный месяц. В коротком месяце используется его последний день.</p>
    <form key={editing ? `${editing.id}/${editing.version}` : 'new'} ref={form} onSubmit={submit}>
      <fieldset disabled={loading !== null}>
        {profileId && <>
          <label>Название расписания<input name="name" required maxLength={120} defaultValue={editing?.name} /></label>
          <label>Приборы по ID<input name="deviceIds" maxLength={2400} defaultValue={editing?.deviceIds.join(', ')}
            placeholder="Все приборы TGK01" /></label>
        </>}
        <label>День месяца<input name="dayOfMonth" type="number" required min={1} max={31} defaultValue={editing?.dayOfMonth ?? 1}
          onChange={clearPreview} /></label>
        <label>Время запуска<input name="runTime" type="time" required defaultValue={editing?.runTime ?? '09:00'} onChange={clearPreview} /></label>
        <label>Часовой пояс<input name="timeZone" required maxLength={100} defaultValue={editing?.timeZone ?? 'Europe/Moscow'}
          spellCheck={false} onChange={clearPreview} /></label>
        <button className="secondary" type="submit" value="preview" formNoValidate>Рассчитать даты запуска</button>
      </fieldset>
      {profileId && <fieldset disabled={loading !== null} className="report-schedule-save">
        <ReportFormatFields keys={settingKeys} settings={editing?.settings} />
        <div className="report-run-actions">
          <button className="secondary" type="submit" value="save" disabled={!preview}>Сохранить расписание</button>
          {editing && <button className="secondary" type="button" onClick={() => edit(null)}>Отменить правку</button>}
        </div>
      </fieldset>}
    </form>
    {loading === 'preview' && <p role="status">Рассчитываем расписание…</p>}
    {problem && <p className="alert error" role="alert">{problem}</p>}
    {preview && <table className="report-schedule-dates">
      <caption>Три ближайших запуска · {preview.timeZone}</caption>
      <thead><tr><th scope="col">Дата и время запуска</th><th scope="col">Отчётный месяц</th></tr></thead>
      <tbody>{preview.occurrences.map(run => <tr key={run.runAt}>
        <td><time dateTime={run.runAt}>{runFormat.format(new Date(run.runAt.slice(0, 19) + 'Z'))}</time></td>
        <td><time dateTime={run.periodStart.slice(0, 7)}>{monthFormat.format(new Date(run.periodStart + 'T00:00:00Z'))}</time></td>
      </tr>)}</tbody>
    </table>}
    <h3>Мои расписания TGK01</h3>
    {catalogProblem && <p role="alert">{catalogProblem}</p>}
    {catalog?.comparisonEnabled === false && <p>Автоматический запуск сравнений на этом сервере отключён.</p>}
    {catalog?.schedules.length === 0 && <p>Сохранённых расписаний пока нет.</p>}
    {catalog && catalog.schedules.length > 0 && <>
      <button className="secondary" type="button" onClick={() => setRevision(value => value + 1)}>Обновить расписания</button>
      <div className="report-runs-scroll"><table className="report-run-table" aria-label="Мои расписания TGK01">
        <thead><tr><th scope="col">Расписание</th><th scope="col">Состояние</th><th scope="col">Следующий запуск</th><th scope="col">Действия</th></tr></thead>
        <tbody>{catalog.schedules.map(schedule => <tr key={schedule.id}>
          <th scope="row">{schedule.name}</th>
          <td>{schedule.enabled ? 'Включено' : 'Выключено'}{schedule.errorCode && <small title={schedule.errorCode}>
            {schedule.retryAt ? 'Ожидается повторная попытка' : 'Требуется проверка настроек'}
          </small>}</td>
          <td>{schedule.next ? <time dateTime={schedule.next.runAt}>
            {formatRun(schedule.next.runAt, schedule.timeZone)} · {schedule.timeZone}
          </time> : '—'}</td>
          <td><div className="report-run-actions">
            <button className="secondary" type="button" disabled={loading !== null} onClick={() => edit(schedule)}>Изменить</button>
            <button className="secondary" type="button" disabled={loading !== null || !schedule.enabled && !catalog.comparisonEnabled}
              onClick={() => toggle(schedule)}>{schedule.enabled ? 'Выключить' : 'Включить'}</button>
          </div></td>
        </tr>)}</tbody>
      </table></div>
    </>}
  </section>
}
