import { useEffect, useRef, useState } from 'react'
import { api, type OperationalDictionaryEntry, type Problem, type UuteOperationalProfile as Profile, type UuteOperationalValues } from '../api/client'
import { changedValues, dateComparisonLabels, displayField, draftOf, fieldText, operationalFields, operationalGroups, parseDraft, sameValue, type OperationalField } from './operationalProfileModel'

function isProfile(value: unknown): value is Profile {
  return !!value && typeof value === 'object' && 'uuteId' in value && typeof value.uuteId === 'string'
    && 'version' in value && typeof value.version === 'number' && Number.isInteger(value.version) && 'fields' in value && !!value.fields && typeof value.fields === 'object' && !Array.isArray(value.fields)
}

export function UuteOperationalProfile({ uuteId, canEdit, onSaved, onDirtyChange }: {
  uuteId: string; canEdit: boolean; onSaved: () => void; onDirtyChange: (value: boolean) => void
}) {
  const [revision, setRevision] = useState(0)
  const key = `${uuteId}:${revision}`
  const [result, setResult] = useState<{ key: string; profile?: Profile; dictionaries?: OperationalDictionaryEntry[]; error?: string } | null>(null)
  const [editing, setEditing] = useState(false)
  const [notice, setNotice] = useState('')
  useEffect(() => {
    const controller = new AbortController()
    const timeout = setTimeout(() => controller.abort(), 15000)
    let active = true
    Promise.all([
      api<Profile>(`/uutes/${encodeURIComponent(uuteId)}/operational-profile`, { signal: controller.signal }),
      api<{ items: OperationalDictionaryEntry[] }>('/operational-dictionaries', { signal: controller.signal }),
    ]).then(([profile, dictionaries]) => {
      if (!isProfile(profile) || !Array.isArray(dictionaries.items)) throw new Error('Invalid profile response')
      if (active && !controller.signal.aborted) setResult({ key, profile, dictionaries: dictionaries.items })
    }).catch(() => { if (active) setResult({ key, error: 'Не удалось загрузить операционный профиль.' }) })
      .finally(() => clearTimeout(timeout))
    return () => { active = false; clearTimeout(timeout); controller.abort() }
  }, [uuteId, key])
  const current = result?.key === key ? result : null
  const profile = current?.profile
  return <section className="operational-profile" aria-label="Операционный профиль">
    <div className="panel-heading"><h3>Операционный профиль</h3>{profile && canEdit && profile.editable && !editing && <button className="secondary" onClick={() => { setEditing(true); setNotice('') }}>Изменить профиль</button>}</div>
    {!current && <p role="status">Загрузка операционного профиля…</p>}
    {current?.error && <div role="alert">{current.error} <button onClick={() => setRevision(value => value + 1)}>Повторить загрузку профиля</button></div>}
    {notice && <p role="status">{notice}</p>}
    {profile && !editing && <>
      {!profile.initialized && <p className="muted">Профиль ещё не заполнен. Исторические значения исходной таблицы не считаются подтверждённым текущим состоянием.</p>}
      {!profile.editable && <p className="muted">Для редактирования требуется действующий УУТЭ с проверенным сопоставлением.</p>}
      {operationalGroups.map((group, index) => <details key={group} open={index === 0}><summary>{group}</summary><dl>
        {operationalFields.filter(field => field.group === group).map(field => <div key={field.name}><dt>{field.label}</dt><dd className="operational-value">{displayField(field.name, profile.fields[field.name], current.dictionaries ?? [])}</dd></div>)}
      </dl></details>)}
      <p className="muted">{dateComparisonLabels[profile.applicationDateComparison]}</p>
      {profile.updatedAt && <small>Обновлено: {new Intl.DateTimeFormat('ru-RU', { dateStyle: 'short', timeStyle: 'short', timeZone: 'Europe/Moscow' }).format(new Date(profile.updatedAt))} · МСК</small>}
    </>}
    {profile && editing && <ProfileEditor key={profile.version} profile={profile} dictionaries={current.dictionaries ?? []} onDirtyChange={onDirtyChange}
      onCancel={() => { setEditing(false); onDirtyChange(false) }}
      onSaved={() => { setEditing(false); onDirtyChange(false); setNotice('Профиль сохранён. Изменения записаны в историю.'); setRevision(value => value + 1); onSaved() }} />}
  </section>
}

function ProfileEditor({ profile, dictionaries, onCancel, onSaved, onDirtyChange }: {
  profile: Profile; dictionaries: OperationalDictionaryEntry[]; onCancel: () => void; onSaved: () => void; onDirtyChange: (value: boolean) => void
}) {
  const [base, setBase] = useState(profile)
  const [draft, setDraft] = useState(() => draftOf(profile.fields))
  const [reason, setReason] = useState('')
  const [problem, setProblem] = useState('')
  const [busy, setBusy] = useState(false)
  const [conflict, setConflict] = useState<Profile | null>(null)
  const [choices, setChoices] = useState<Partial<Record<OperationalField, 'mine' | 'current'>>>({})
  const pending = useRef<{ body: string; key: string } | null>(null)
  const request = useRef<AbortController | null>(null)
  const form = useRef<HTMLFormElement | null>(null)
  const initial = draftOf(base.fields)
  const dirty = operationalFields.some(field => draft[field.name] !== initial[field.name])
  useEffect(() => {
    if (!dirty) return
    const warn = (event: BeforeUnloadEvent) => { event.preventDefault(); event.returnValue = '' }
    window.addEventListener('beforeunload', warn)
    return () => window.removeEventListener('beforeunload', warn)
  }, [dirty])
  useEffect(() => () => request.current?.abort(), [])
  useEffect(() => { form.current?.querySelector<HTMLElement>('select, input, textarea')?.focus() }, [])
  function change(name: OperationalField, value: string) {
    if (name === 'portalLoaded' && !value) value = 'UNKNOWN'
    const next = { ...draft, [name]: value }
    setDraft(next); setProblem('')
    onDirtyChange(operationalFields.some(field => next[field.name] !== initial[field.name]))
  }
  async function save(event: React.SubmitEvent<HTMLFormElement>) {
    event.preventDefault(); setProblem('')
    let changes: UuteOperationalValues
    try { changes = changedValues(base.fields, parseDraft(draft)) } catch (error) { setProblem(error instanceof Error ? error.message : 'Проверьте значения.'); return }
    if (!Object.keys(changes).length) { setProblem('Значения не изменились.'); return }
    if (!reason.trim()) { setProblem('Укажите причину изменения.'); return }
    const body = JSON.stringify({ expectedVersion: base.version, changes, reason: reason.trim() })
    if (pending.current?.body !== body) pending.current = { body, key: `operational-${crypto.randomUUID()}` }
    const controller = new AbortController(); request.current = controller
    const timeout = setTimeout(() => controller.abort(), 20000)
    setBusy(true)
    try {
      await api<Profile>(`/uutes/${encodeURIComponent(base.uuteId)}/operational-profile`, { method: 'PATCH', headers: { 'Idempotency-Key': pending.current.key }, body, signal: controller.signal })
      pending.current = null; onSaved()
    } catch (error) {
      const failure = error as Partial<Problem>
      if (failure.code === 'OPERATIONAL_VERSION_CONFLICT' && isProfile(failure.currentResource)) {
        setConflict(failure.currentResource); setChoices({}); pending.current = null
      } else setProblem(failure.detail ?? 'Не удалось подтвердить сохранение. Повторите запрос: повторное нажатие не создаст дубликат изменения.')
    } finally { clearTimeout(timeout); setBusy(false) }
  }
  const proposed = parseDraftSafely(draft)
  const changed = proposed ? operationalFields.filter(field => !sameValue(base.fields[field.name], proposed[field.name])) : []
  const overlaps = conflict && proposed ? changed.filter(field => !sameValue(base.fields[field.name], conflict.fields[field.name]) && !sameValue(proposed[field.name], conflict.fields[field.name])) : []
  function rebase() {
    if (!conflict || !proposed || overlaps.some(field => !choices[field.name])) return
    const merged = draftOf(conflict.fields)
    for (const field of changed) if (!overlaps.includes(field) || choices[field.name] === 'mine') merged[field.name] = draft[field.name]
    setBase(conflict); setDraft(merged); setConflict(null); setProblem('Черновик обновлён. Проверьте значения и нажмите «Сохранить профиль».')
    onDirtyChange(operationalFields.some(field => merged[field.name] !== fieldText(conflict.fields[field.name])))
  }
  return <form ref={form} className="operational-editor" onSubmit={save} aria-label="Редактирование операционного профиля">
    <p className="muted">Изменяются операционные поля. Договор, адрес, идентификаторы приборов и исходные ячейки сохраняются отдельно.</p>
    <fieldset disabled={busy || !!conflict}>
      {operationalGroups.map(group => <details key={group} open><summary>{group}</summary><div className="operational-fields">
        {operationalFields.filter(field => field.group === group).map(field => <label key={field.name}>{field.label}
          {field.kind === 'dictionary' ? <select value={draft[field.name]} onChange={event => change(field.name, event.target.value)}>
            <option value="">Не указано</option>
            {dictionaries.filter(entry => entry.dictionary === field.name).map(entry => <option key={entry.code} value={entry.code} disabled={!entry.active && draft[field.name] !== entry.code}>{entry.label}{entry.active ? '' : ' · отключено'}</option>)}
          </select> : field.kind === 'notes' || field.kind === 'dates' ? <textarea value={draft[field.name]} maxLength={field.maxLength ?? 1200} rows={field.kind === 'dates' ? 3 : 2} onChange={event => change(field.name, event.target.value)} placeholder={field.kind === 'dates' ? 'ГГГГ-ММ-ДД, каждая дата с новой строки' : undefined} />
            : <input type={field.kind === 'date' ? 'date' : 'text'} inputMode={field.kind === 'number' ? 'decimal' : undefined} maxLength={field.maxLength ?? 64} value={draft[field.name]} onChange={event => change(field.name, event.target.value)} />}
        </label>)}
      </div></details>)}
      <label>Причина изменения<textarea required maxLength={2000} rows={2} value={reason} onChange={event => setReason(event.target.value)} /></label>
    </fieldset>
    {conflict && <section className="operational-conflict" role="alert" aria-label="Конфликт изменений">
      <h4>Профиль изменился после открытия</h4><p>Ваш черновик сохранён. Сравните значения и выберите вариант для каждого пересекающегося изменения.</p>
      <div className="operational-conflict-list">
        {changed.map(field => <div className="operational-conflict-field" key={field.name}>
          <h5>{field.label}</h5><dl>
            <div><dt>При открытии</dt><dd>{displayField(field.name, base.fields[field.name], dictionaries)}</dd></div>
            <div><dt>Сейчас</dt><dd>{displayField(field.name, conflict.fields[field.name], dictionaries)}</dd></div>
            <div><dt>Мой черновик</dt><dd>{displayField(field.name, proposed?.[field.name], dictionaries)}</dd></div>
          </dl>
          {overlaps.includes(field) ? <label>Решение<select aria-label={`Выбор: ${field.label}`} value={choices[field.name] ?? ''} onChange={event => setChoices({ ...choices, [field.name]: event.target.value as 'mine' | 'current' })}><option value="">Выберите</option><option value="mine">Оставить мой вариант</option><option value="current">Принять актуальное</option></select></label> : <p className="muted">Нет пересечения</p>}
        </div>)}
      </div>
      <button className="secondary" type="button" disabled={overlaps.some(field => !choices[field.name])} onClick={rebase}>Обновить черновик выбранными значениями</button>
    </section>}
    {problem && <p role={conflict ? 'status' : 'alert'}>{problem}</p>}
    <div className="operational-actions"><button className="primary" type="submit" disabled={busy || !dirty || !!conflict}>{busy ? 'Сохранение…' : 'Сохранить профиль'}</button><button className="secondary" type="button" disabled={busy} onClick={onCancel}>Отменить</button></div>
  </form>
}
function parseDraftSafely(draft: Record<OperationalField, string>) { try { return parseDraft(draft) } catch { return null } }
