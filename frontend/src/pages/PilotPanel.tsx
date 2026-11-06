import { useEffect, useState } from 'react'
import { api, type Problem } from '../api/client'
import type { components } from '../api/generated'
import { healthTime } from './integrationHealthModel'

type Settings = components['schemas']['PilotSettings']
type Candidate = components['schemas']['PilotCandidate']
type Result = components['schemas']['PilotRefreshResult']

export function PilotPanel({ onRefresh }: { onRefresh: () => void }) {
  const [settings, setSettings] = useState<Settings | null>(null)
  const [candidates, setCandidates] = useState<Candidate[] | null>(null)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [problem, setProblem] = useState('')
  useEffect(() => {
    const controller = new AbortController()
    api<Settings>('/administration/pilot', { signal: controller.signal })
      .then(value => { if (!controller.signal.aborted) setSettings(value) })
      .catch(error => { if (!controller.signal.aborted) setProblem((error as Problem).detail || 'Не удалось получить настройки пилота.') })
    return () => controller.abort()
  }, [])
  async function run(refresh: boolean) {
    setBusy(true); setProblem(''); setMessage('')
    try {
      if (refresh) {
        const result = await api<Result>('/administration/pilot/refresh', { method: 'POST' })
        setMessage(`Пилотные показания обновлены: ${result.devices} приборов, ${result.readings} архивных строк. ${healthTime(result.observedAt)}`)
      } else {
        setCandidates(await api<Candidate[]>('/administration/pilot/candidates'))
      }
    } catch (error) { setProblem((error as Problem).detail || 'Не удалось выполнить действие. Последний снимок сохранён.') }
    finally { setBusy(false); onRefresh() }
  }
  return <section className="panel health-panel" aria-label="Пилот Vzljot">
    <h2>Пилотные показания: СПТ940</h2>
    <p>До трёх приборов, до 31 дня, температуры t1/t2. Архив сохраняется локально; запись в Vzljot не выполняется.</p>
    {settings && <p>{settings.enabled ? `Приборы: ${settings.deviceIds.join(', ')}. ${healthTime(settings.start)} — ${healthTime(settings.end)}.`
      : 'Пилот отключён. Для настройки выберите прибор и период вместе с администратором сервера.'}</p>}
    <button className="secondary" disabled={busy} onClick={() => void run(false)}>Найти приборы СПТ940</button>{' '}
    <button className="secondary" disabled={busy || !settings?.enabled} onClick={() => void run(true)}>{busy ? 'Запрос выполняется…' : 'Обновить пилотные показания'}</button>
    {problem && <p className="alert error" role="alert">{problem}</p>}
    {message && <p role="status">{message}</p>}
    {candidates && <><p>Первые 25 подходящих приборов; автоматический выбор не выполняется.</p>
      {candidates.length ? <ul>{candidates.map(item => <li key={item.id}>Equip {item.id} · {item.name} · № {item.serial ?? 'не указан'}</li>)}</ul> : <p>Подходящие приборы не найдены.</p>}</>}
  </section>
}
