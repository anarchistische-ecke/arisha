import { useState, type SubmitEvent } from 'react'
import type { components } from '../api/generated'

export type Choice = components['schemas']['SheetShadowResolutionChoice']
export type Correction = {
  label: string
  kind: 'text' | 'notes' | 'date' | 'dates' | 'number' | 'options'
  maxLength?: number
  options?: readonly { value: string; label: string }[]
  canClear: boolean
}

const labels: Record<Choice, string> = {
  KEEP_APPLICATION: 'Сохранить значение приложения',
  USE_SHEET: 'Принять значение таблицы',
  USE_CORRECTED: 'Ввести уточнённое значение',
}

export function SheetConflictDecisionForm({ choices, correction, busy, locked, onDecision }: {
  choices: readonly Choice[]
  correction: Correction | null
  busy: boolean
  locked: boolean
  onDecision: (choice: Choice, reason: string, raw: string | null) => void
}) {
  const [choice, setChoice] = useState<Choice | ''>('')
  const [reason, setReason] = useState('')
  const [draft, setDraft] = useState('')
  const [cleared, setCleared] = useState(false)
  const [confirmed, setConfirmed] = useState(false)
  const offered = choices.filter(candidate => candidate !== 'USE_CORRECTED' || correction !== null)
  const clearValue = cleared && correction?.canClear
  const canSubmit = !busy && !locked && choice !== '' && offered.includes(choice)
    && !!reason.trim() && confirmed && (choice !== 'USE_CORRECTED' || clearValue || !!draft.trim())

  function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!canSubmit) return
    setConfirmed(false)
    onDecision(choice, reason.trim(), choice === 'USE_CORRECTED' && !clearValue ? draft : null)
  }

  const input = {
    value: draft,
    disabled: !!clearValue,
    onChange: (event: React.ChangeEvent<HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement>) => {
      setDraft(event.target.value)
      setConfirmed(false)
    },
  }

  return <form className="sheet-conflict-decision" onSubmit={submit}>
    <fieldset disabled={busy || locked}>
      <legend>Решение по конфликту</legend>
      <label>Решение
        <select value={choice} onChange={event => { setChoice(event.target.value as Choice | ''); setConfirmed(false) }}>
          <option value="">Выберите решение</option>
          {offered.map(item => <option key={item} value={item}>{labels[item]}</option>)}
        </select>
      </label>
      {choice === 'USE_CORRECTED' && correction && <>
        <label>{correction.label}
          {correction.kind === 'options' ? <select {...input}>
            <option value="">Выберите значение</option>
            {correction.options?.map(({ value, label }) => <option key={value} value={value}>{label}</option>)}
          </select> : correction.kind === 'notes' || correction.kind === 'dates' ? <textarea {...input}
            maxLength={correction.maxLength} rows={4} />
            : <input {...input} type={correction.kind === 'date' ? 'date' : 'text'}
              inputMode={correction.kind === 'number' ? 'decimal' : undefined} maxLength={correction.maxLength} />}
        </label>
        {correction.kind === 'dates' && <small>Одна дата в формате ГГГГ-ММ-ДД на строку</small>}
        {correction.canClear && <label className="sheet-decision-check">
          <input type="checkbox" checked={!!clearValue} onChange={event => {
            setCleared(event.target.checked)
            setConfirmed(false)
          }} /> Очистить значение
        </label>}
      </>}
      <label>Причина решения
        <textarea value={reason} maxLength={2000} rows={3}
          onChange={event => { setReason(event.target.value); setConfirmed(false) }} />
      </label>
      <label className="sheet-decision-check">
        <input type="checkbox" checked={confirmed} onChange={event => setConfirmed(event.target.checked)} />
        Я сверил значения перед сохранением
      </label>
      <button className="secondary" type="submit" disabled={!canSubmit}>
        {busy ? 'Сохранение…' : 'Сохранить решение'}
      </button>
    </fieldset>
  </form>
}
