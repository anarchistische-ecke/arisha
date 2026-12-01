import { useEffect, useRef, useState, type SubmitEvent } from 'react'
import { api } from '../api/client'
import type { components } from '../api/generated'

type Preview = components['schemas']['ReportSchedulePreview']
type Input = components['schemas']['ReportSchedulePreviewRequest']

const monthFormat = new Intl.DateTimeFormat('ru-RU', { month: 'long', year: 'numeric', timeZone: 'UTC' })
const runFormat = new Intl.DateTimeFormat('ru-RU', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'UTC' })

export function ReportSchedulePreview() {
  const [preview, setPreview] = useState<Preview | null>(null)
  const [problem, setProblem] = useState('')
  const [loading, setLoading] = useState(false)
  const request = useRef<AbortController | null>(null)

  useEffect(() => () => request.current?.abort(), [])

  function clear() {
    request.current?.abort()
    request.current = null
    setLoading(false)
    setPreview(null)
    setProblem('')
  }

  async function calculate(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const data: Input = {
      dayOfMonth: Number(form.get('dayOfMonth')),
      runTime: String(form.get('runTime')),
      timeZone: String(form.get('timeZone')).trim(),
    }
    clear()
    const controller = new AbortController()
    request.current = controller
    setLoading(true)
    try {
      const result = await api<Preview>('/report-schedules/preview-periods', {
        method: 'POST', body: JSON.stringify(data),
        signal: AbortSignal.any([controller.signal, AbortSignal.timeout(15000)]),
      })
      if (!controller.signal.aborted) setPreview(result)
    } catch (error) {
      if (!controller.signal.aborted) setProblem(typeof error === 'object' && error !== null
        && 'detail' in error && typeof error.detail === 'string' ? error.detail : 'Не удалось рассчитать расписание.')
    } finally {
      if (request.current === controller) {
        request.current = null
        setLoading(false)
      }
    }
  }

  return <section className="panel health-panel report-schedule-preview" aria-labelledby="report-schedule-preview-heading">
    <h2 id="report-schedule-preview-heading">Предпросмотр расписания TGK01</h2>
    <p>Каждый запуск охватывает предыдущий календарный месяц. В коротком месяце используется его последний день.</p>
    <form onSubmit={calculate} onChange={clear}>
      <label>День месяца
        <input name="dayOfMonth" type="number" required min={1} max={31} defaultValue={1} />
      </label>
      <label>Время запуска
        <input name="runTime" type="time" required defaultValue="09:00" />
      </label>
      <label>Часовой пояс
        <input name="timeZone" required maxLength={100} defaultValue="Europe/Moscow" spellCheck={false} />
      </label>
      <button className="secondary" type="submit" disabled={loading}>Рассчитать даты запуска</button>
    </form>
    {loading && <p role="status">Рассчитываем расписание…</p>}
    {problem && <p className="alert error" role="alert">{problem}</p>}
    {preview && <table className="report-schedule-dates">
      <caption>Три ближайших запуска · {preview.timeZone}</caption>
      <thead><tr><th scope="col">Дата и время запуска</th><th scope="col">Отчётный месяц</th></tr></thead>
      <tbody>{preview.occurrences.map(run => <tr key={run.runAt}>
        <td><time dateTime={run.runAt}>{runFormat.format(new Date(run.runAt.slice(0, 19) + 'Z'))}</time></td>
        <td><time dateTime={run.periodStart.slice(0, 7)}>{monthFormat.format(new Date(run.periodStart + 'T00:00:00Z'))}</time></td>
      </tr>)}</tbody>
    </table>}
  </section>
}
