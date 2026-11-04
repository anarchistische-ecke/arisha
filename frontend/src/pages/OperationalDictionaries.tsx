import { useEffect, useRef, useState } from 'react'
import { api, type OperationalDictionaryEntry as Entry, type Problem } from '../api/client'
import { operationalFieldLabels } from './operationalProfileModel'
import { issueDictionaryLabels } from './issueModel'
const dictionaryLabels: Record<string, string> = { ...operationalFieldLabels, ...issueDictionaryLabels }
import { useInventoryPage } from './useInventoryPage'

type Dictionary = Entry['dictionary']
const kinds: Dictionary[] = ['workPrinciple', 'operationalState', 'readiness', 'portalLoaded', 'communicationState', 'projectState', 'issueCategory', 'issueProcurement']
export function OperationalDictionaries() {
  const page = useInventoryPage<{ items: Entry[]; nextCursor?: null }>('/operational-dictionaries')
  const [dictionary, setDictionary] = useState<Dictionary>('workPrinciple')
  const [editing, setEditing] = useState<{ dictionary: Dictionary; entry?: Entry } | null>(null)
  const [notice, setNotice] = useState('')
  return <section className="panel health-panel operational-dictionaries" aria-label="Операционные справочники">
    <div className="panel-heading"><h2>Операционные справочники</h2><button className="secondary" disabled={dictionary === 'portalLoaded' || !!editing} onClick={() => { setEditing({ dictionary }); setNotice('') }}>Добавить значение</button></div>
    <p className="muted">Отключённые значения сохраняются в существующих профилях. Для новых изменений доступны активные значения.</p>
    <label>Справочник<select disabled={!!editing} value={dictionary} onChange={event => setDictionary(event.target.value as Dictionary)}>{kinds.map(kind => <option key={kind} value={kind}>{dictionaryLabels[kind]}</option>)}</select></label>
    {notice && <p role="status">{notice}</p>}
    {page.loading && <p role="status">Загрузка справочников…</p>}
    {page.error && <div role="alert">{page.error} <button onClick={page.retry}>Повторить загрузку справочников</button></div>}
    {page.data && <table><thead><tr><th>Название</th><th>Выбор в новых профилях</th><th>Действие</th></tr></thead><tbody>
      {page.data.items.filter(entry => entry.dictionary === dictionary).map(entry => <tr key={entry.code}><td>{entry.label}</td><td>{entry.active ? 'Доступно' : 'Отключено'}</td><td><button className="secondary" disabled={!!editing} onClick={() => { setEditing({ dictionary, entry }); setNotice('') }} aria-label={`Изменить значение: ${entry.label}`}>Изменить</button></td></tr>)}
      {!page.data.items.some(entry => entry.dictionary === dictionary) && <tr><td colSpan={3}>Значений пока нет. Добавьте согласованные с командой названия.</td></tr>}
    </tbody></table>}
    {editing && <DictionaryEditor key={`${editing.dictionary}:${editing.entry?.code ?? 'new'}`} dictionary={editing.dictionary} entry={editing.entry}
      onCancel={() => setEditing(null)} onSaved={() => { setEditing(null); setNotice('Справочник сохранён. Изменение записано в историю.'); page.retry() }} />}
  </section>
}

function DictionaryEditor({ dictionary, entry, onSaved, onCancel }: { dictionary: Dictionary; entry?: Entry; onSaved: () => void; onCancel: () => void }) {
  const [code] = useState(() => entry?.code ?? `TEAM_${crypto.randomUUID().replaceAll('-', '').slice(0, 16).toUpperCase()}`)
  const [version, setVersion] = useState<number | null>(entry?.version ?? null)
  const [label, setLabel] = useState(entry?.label ?? '')
  const [active, setActive] = useState(entry?.active ?? true)
  const [reason, setReason] = useState('')
  const [problem, setProblem] = useState('')
  const [busy, setBusy] = useState(false)
  const [conflict, setConflict] = useState<Entry | null>(null)
  const request = useRef<AbortController | null>(null)
  useEffect(() => () => request.current?.abort(), [])
  async function save(event: React.SubmitEvent<HTMLFormElement>) {
    event.preventDefault(); setBusy(true); setProblem('')
    const controller = new AbortController(); request.current = controller
    const timeout = setTimeout(() => controller.abort(), 20000)
    try {
      await api<Entry>(`/operational-dictionaries/${encodeURIComponent(dictionary)}/${encodeURIComponent(code)}`, { method: 'PUT', signal: controller.signal, body: JSON.stringify({ expectedVersion: version, label: label.trim(), active, reason: reason.trim() }) })
      onSaved()
    } catch (error) {
      const failure = error as Partial<Problem>
      const current = failure.currentResource
      if (failure.code === 'DICTIONARY_VERSION_CONFLICT' && current && typeof current === 'object' && 'version' in current && 'label' in current && 'active' in current) setConflict(current as Entry)
      else setProblem(failure.detail ?? 'Не удалось сохранить справочник. Проверьте соединение и повторите запрос.')
    } finally { clearTimeout(timeout); setBusy(false) }
  }
  return <form className="dictionary-editor" onSubmit={save} aria-label="Изменение справочника">
    <h3>{entry ? 'Изменить значение' : 'Новое значение'} · {operationalFieldLabels[dictionary]}</h3>
    <fieldset disabled={busy || !!conflict}>
      <label>Название значения<input required maxLength={300} value={label} onChange={event => setLabel(event.target.value)} /></label>
      <label className="checkbox-label"><input type="checkbox" checked={active} onChange={event => setActive(event.target.checked)} />Можно выбирать в новых профилях</label>
      <label>Причина изменения справочника<textarea required maxLength={2000} rows={2} value={reason} onChange={event => setReason(event.target.value)} /></label>
    </fieldset>
    {conflict && <div role="alert" className="operational-conflict"><h4>Значение изменилось после открытия</h4>
      <p>Сейчас: {conflict.label} · {conflict.active ? 'Доступно' : 'Отключено'}. Ваш черновик: {label} · {active ? 'Доступно' : 'Отключено'}.</p>
      <button type="button" className="secondary" onClick={() => { setVersion(conflict.version); setLabel(conflict.label); setActive(conflict.active); setConflict(null) }}>Принять актуальные значения</button>
      <button type="button" className="secondary" onClick={() => { setVersion(conflict.version); setConflict(null); setProblem('Ваш вариант оставлен в черновике. Проверьте его и сохраните ещё раз.') }}>Оставить мой вариант в черновике</button>
    </div>}
    {problem && <p role="alert">{problem}</p>}
    <div className="operational-actions"><button className="primary" disabled={busy || !!conflict || !label.trim() || !reason.trim()} type="submit">{busy ? 'Сохранение…' : 'Сохранить значение'}</button><button className="secondary" disabled={busy} type="button" onClick={onCancel}>Отменить</button></div>
  </form>
}
