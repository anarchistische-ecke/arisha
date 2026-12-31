import { useState } from 'react'
import type { IssueAssignees, OperationalDictionaryEntry, Uute, UutePage } from '../api/client'
import { issueFields, issuePriorityLabels, type IssueDraft } from './issueModel'
import { useInventoryDetail, useInventoryPage } from './useInventoryPage'

export function IssueFieldsForm({ draft, onChange, dictionaries }: { draft: IssueDraft; onChange: (value: IssueDraft) => void; dictionaries: OperationalDictionaryEntry[] }) {
  return <div className="issue-fields">{issueFields.map(field => {
    const input = { value: draft[field.name], onChange: (event: React.ChangeEvent<HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement>) => onChange({ ...draft, [field.name]: event.target.value }) }
    return <label key={field.name}>{field.label}{field.name === 'description' || field.name === 'priority' ? ' *' : ''}
      {field.kind === 'notes' ? <textarea {...input} rows={3} maxLength={field.limit} required={field.name === 'description'} />
        : field.kind === 'priority' ? <select {...input}>{Object.entries(issuePriorityLabels).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select>
        : field.kind === 'dictionary' ? <select {...input}><option value="">Не указано</option>{dictionaries.filter(entry => entry.dictionary === field.dictionary && (entry.active || entry.code === draft[field.name])).map(entry => <option key={entry.code} value={entry.code} disabled={!entry.active}>{entry.label}{entry.active ? '' : ' · отключено'}</option>)}
          {draft[field.name] && !dictionaries.some(entry => entry.dictionary === field.dictionary && entry.code === draft[field.name]) && <option value={draft[field.name]} disabled>{draft[field.name]} · сохранённое значение</option>}</select>
          : <input {...input} type={field.kind === 'date' ? 'date' : 'text'} inputMode={field.kind === 'quantity' ? 'decimal' : undefined} maxLength={'limit' in field ? field.limit : undefined} min={field.kind === 'date' ? '0001-01-01' : undefined} max={field.kind === 'date' ? '9999-12-31' : undefined} />}
    </label>
  })}</div>
}

export function IssueAssigneePicker({ value, onChange, filter = false }: { value: string; onChange: (value: string) => void; filter?: boolean }) {
  const [query, setQuery] = useState('')
  const page = useInventoryPage<IssueAssignees & { nextCursor?: null }>(`/issues/assignees?${new URLSearchParams({ q: query })}`)
  return <div className="issue-assignee">
    <label>Поиск ответственного<input type="search" maxLength={200} value={query} onChange={event => setQuery(event.target.value)} /></label>
    <label>Ответственный<select value={value} onChange={event => onChange(event.target.value)}><option value="">{filter ? 'Все' : 'Не назначен'}</option>
      {value && !page.data?.items.some(item => item.id === value) && <option value={value}>Выбранный ответственный · {value}</option>}
      {page.data?.items.filter(item => filter || item.assignable || item.id === value).map(item => <option key={item.id} value={item.id} disabled={!filter && !item.assignable}>{item.displayName} ({item.username}){item.assignable ? '' : ' · недоступен для назначения'}</option>)}
    </select></label>
    {page.loading && <span role="status">Поиск ответственных…</span>}
    {page.error && <p role="alert">{page.error} <button type="button" onClick={page.retry}>Повторить поиск ответственных</button></p>}
    {page.data?.hasMore && <p className="muted">Показаны первые 100. Уточните поиск.</p>}
  </div>
}

type PickerProps = {
  value: string
  deviceId: string
  detail: ReturnType<typeof useInventoryDetail<Uute>>
  required?: boolean
  fixedUute?: boolean
  fixedDevice?: boolean
  onChange: (id: string, device: string) => void
}

export function IssueUutePicker(props: PickerProps) {
  const { value, deviceId, detail, fixedUute, onChange } = props
  const unit = detail.data?.id === value ? detail.data : null
  const label = unit ? [unit.node.addressPath, unit.node.name, unit.meteringScheme?.name].filter(Boolean).join(' · ') : 'Выбранный УУТЭ'
  return <section aria-label="Выбор УУТЭ и прибора">
    {fixedUute
      ? <label>УУТЭ *<select disabled value={value}><option value={value}>{label}</option></select></label>
      : <UnitSearch {...props} label={label} />}
    {value && <>
      <label>Прибор<select disabled={!unit || props.fixedDevice} value={deviceId} onChange={event => onChange(value, event.target.value)}>
        <option value="">Неисправность УУТЭ в целом</option>
        {deviceId && !unit?.devices.some(device => device.id === deviceId) &&
          <option disabled value={deviceId}>{detail.loading ? 'Проверяем привязку…' : 'Привязка не подтверждена'}</option>}
        {unit?.devices.map(device => <option key={device.id} value={device.id}>{device.name} · № {device.serial ?? 'не указан'}</option>)}
      </select></label>
      {detail.loading && <p role="status">Загрузка приборов УУТЭ…</p>}
      {detail.error && <p role="alert">{detail.error} <button type="button" onClick={detail.retry}>Повторить загрузку приборов</button></p>}
    </>}
  </section>
}

function UnitSearch({ value, detail, onChange, required = true, label }: PickerProps & { label: string }) {
  const [query, setQuery] = useState('')
  const [search, setSearch] = useState('')
  const page = useInventoryPage<UutePage>(`/uutes?${new URLSearchParams({ q: search, reviewState: 'REVIEWED', limit: '50' })}`)
  return <>
    <label>Найти УУТЭ по адресу или номеру<input type="search" value={query} onChange={event => setQuery(event.target.value)} /></label>
    <button type="button" className="secondary" onClick={() => { setSearch(query.trim()); page.reset() }}>Найти УУТЭ</button>
    {page.loading && <p role="status">Загрузка УУТЭ…</p>}
    {page.error && <p role="alert">{page.error} <button type="button" onClick={page.retry}>Повторить поиск УУТЭ</button></p>}
    {!value && page.data?.items.length === 0 && <p>Проверенных УУТЭ не найдено. Для создания неисправности нужен заполненный реестр и проверенное сопоставление.</p>}
    <label>УУТЭ{required ? ' *' : ''}<select required={required} value={value} onChange={event => { onChange(event.target.value, ''); detail.select(event.target.value) }}>
      <option value="">{required ? 'Выберите УУТЭ' : 'Все УУТЭ'}</option>
      {value && !page.data?.items.some(item => item.id === value) && <option value={value}>{label}</option>}
      {page.data?.items.map(item => <option key={item.id} value={item.id}>{item.address ?? 'Без адреса'} · {item.nodeName} · {item.schemeName ?? 'Без схемы'}</option>)}
    </select></label>
    {page.data?.nextCursor && <button type="button" onClick={page.next}>Следующие УУТЭ</button>}
    {page.page > 1 && <button type="button" onClick={page.previous}>Предыдущие УУТЭ</button>}
  </>
}
