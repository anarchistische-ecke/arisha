import { useEffect, useState } from 'react'
import { api, type OperationalDictionaryEntry } from '../api/client'
import type { UuteReferenceFilters } from './registryFilterModel'
import { issueStateLabels } from './issueModel'

const dictionaryFields = [
  ['operationalState', 'Состояние УУТЭ'],
  ['readiness', 'Готовность к вводу'],
  ['communicationState', 'Состояние связи'],
] as const

export function UuteWorkFilters({ value, onChange }: {
  value: UuteReferenceFilters
  onChange: (value: UuteReferenceFilters) => void
}) {
  const [entries, setEntries] = useState<OperationalDictionaryEntry[] | null>(null)
  const [error, setError] = useState(false)
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    let active = true
    const timeout = setTimeout(() => controller.abort(), 15000)
    api<{ items: OperationalDictionaryEntry[] }>('/operational-dictionaries', { signal: controller.signal })
      .then(response => { if (active) setEntries(response.items) })
      .catch(() => { if (active) setError(true) })
      .finally(() => clearTimeout(timeout))
    return () => { active = false; clearTimeout(timeout); controller.abort() }
  }, [attempt])

  return <>
    {dictionaryFields.map(([field, label]) => {
      const options = entries?.filter(entry => entry.dictionary === field) ?? []
      const selected = value[field]
      const unknown = selected && selected !== '__UNSET__' && !options.some(entry => entry.code === selected)
      return <label key={field}>{label}
        <select value={selected} onChange={event => onChange({ ...value, [field]: event.target.value })}>
          <option value="">Все</option>
          <option value="__UNSET__">Не указано</option>
          {options.map(entry => <option key={entry.code} value={entry.code}>
            {entry.label}{entry.active ? '' : ' · отключено'}
          </option>)}
          {unknown && <option value={selected}>{selected}</option>}
        </select>
      </label>
    })}
    <label>Неисправности
      <select value={value.issueState} onChange={event => onChange({ ...value, issueState: event.target.value as UuteReferenceFilters['issueState'] })}>
        <option value="">Все</option>
        <option value="ACTIVE">Есть открытые</option>
        <option value="NO_ACTIVE">Нет открытых</option>
        {Object.entries(issueStateLabels).map(([code, label]) => <option key={code} value={code}>{label}</option>)}
      </select>
    </label>
    {error ? <p role="alert">Не удалось загрузить справочники. <button type="button" className="secondary"
      onClick={() => { setError(false); setAttempt(count => count + 1) }}>Повторить</button></p>
      : !entries && <p role="status">Загружаем справочники…</p>}
  </>
}
