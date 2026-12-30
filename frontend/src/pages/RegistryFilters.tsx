import { useState, type FormEvent } from 'react'

import { UuteWorkFilters } from './UuteWorkFilters'
import type { UuteReferenceFilters, DeviceReferenceFilters } from './registryFilterModel'

export function UuteFilters({ value, onChange, onApply, onReset, expanded }: { expanded: boolean; value: UuteReferenceFilters; onChange: (value: UuteReferenceFilters) => void; onApply: () => void; onReset: () => void }) {
  return <form className="registry-reference-filters" aria-label="Справочные фильтры УУТЭ" onSubmit={event => { event.preventDefault(); onApply() }}>
    <label>ЖЭС<input maxLength={300} value={value.zhes} placeholder="Точное значение" onChange={e => onChange({ ...value, zhes: e.target.value })} /></label>
    <label>РСО<input maxLength={300} value={value.rso} placeholder="Точное значение" onChange={e => onChange({ ...value, rso: e.target.value })} /></label>
    {expanded && <UuteWorkFilters value={value} onChange={onChange} />}
    <button className="secondary">Применить фильтры</button><button className="secondary" type="button" onClick={onReset}>Сбросить фильтры</button>
  </form>
}
export function DeviceFilters({ value, onChange, onApply, onReset }: { value: DeviceReferenceFilters; onChange: (value: DeviceReferenceFilters) => void; onApply: () => void; onReset: () => void }) {
  const [error, setError] = useState('')
  function submit(event: FormEvent) {
    event.preventDefault()
    if (value.verificationFrom && value.verificationTo && value.verificationFrom > value.verificationTo) {
      setError('Дата «от» не должна быть позже даты «до».'); return
    }
    setError(''); onApply()
  }
  return <form className="registry-reference-filters" aria-label="Справочные фильтры приборов" onSubmit={submit}>
    <label>Тип прибора<input maxLength={300} value={value.type} placeholder="Точное значение" onChange={e => onChange({ ...value, type: e.target.value })} /></label>
    <label>Дата следующей поверки<select value={value.verificationState} onChange={e => { setError(''); onChange({ ...value, verificationState: e.target.value as DeviceReferenceFilters['verificationState'], ...(e.target.value === 'MISSING' ? { verificationFrom: '', verificationTo: '' } : {}) }) }}>
      <option value="">Все даты</option><option value="DATED">Дата известна</option><option value="MISSING">Дата неизвестна</option>
    </select></label>
    <label>Поверка от<input type="date" min="0001-01-01" max="9999-12-31" disabled={value.verificationState === 'MISSING'} value={value.verificationFrom} onChange={e => { setError(''); onChange({ ...value, verificationFrom: e.target.value }) }} /></label>
    <label>Поверка до<input type="date" min="0001-01-01" max="9999-12-31" disabled={value.verificationState === 'MISSING'} value={value.verificationTo} onChange={e => { setError(''); onChange({ ...value, verificationTo: e.target.value }) }} /></label>
    <button className="secondary">Применить фильтры</button><button className="secondary" type="button" onClick={() => { setError(''); onReset() }}>Сбросить фильтры</button>
    <small>Границы включены. При диапазоне записи без даты не показываются.</small>
    {error && value.verificationFrom && value.verificationTo && value.verificationFrom > value.verificationTo && <p role="alert">{error}</p>}
  </form>
}
