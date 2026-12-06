import { useRef, useState } from 'react'
import type { Issue, IssuePage, IssueState, OperationalDictionaryEntry, Session } from '../api/client'
import { InventoryInspector } from './InventoryInspector'
import { InventoryNavigation } from './InventoryNavigation'
import { IssueAssigneePicker, IssueUutePicker } from './IssueFieldsForm'
import { IssueDetail } from './IssueDetail'
import { IssueEditor } from './IssueEditor'
import { issuePriorityLabels, issueStateLabels } from './issueModel'
import { confirmIssueClose, useIssueDraftGuard } from './useIssueDraftGuard'
import { useInventoryPage } from './useInventoryPage'
import './issues.css'

export type IssueScope = { uuteId?: string; deviceId?: string }
const emptyFilters = { q: '', uuteId: '', deviceId: '', assigneeId: '', priority: '', state: '', category: '', zhes: '', rso: '', due: '', dueFrom: '', dueTo: '' }
export function IssuesPage({ session, onUute, onDevice, initialDetailId, initialScope }: { initialScope?: IssueScope; initialDetailId?: string; session: Session; onUute: (id: string) => void; onDevice: (id: string) => void }) {
  const [draft, setDraft] = useState(() => ({ ...emptyFilters, ...initialScope }))
  const [filters, setFilters] = useState(() => ({ ...emptyFilters, ...initialScope }))
  const [view, setView] = useState<'list' | 'board'>('list')
  const [selected, setSelected] = useState<{ id: string; target?: IssueState } | null>(initialDetailId ? { id: initialDetailId } : null)
  const [creating, setCreating] = useState(false)
  const [problem, setProblem] = useState('')
  const lastFocus = useRef<HTMLElement | null>(null)
  const heading = useRef<HTMLHeadingElement>(null)
  const query = new URLSearchParams({ limit: '50' })
  Object.entries(filters).forEach(([key, value]) => { if (value) query.set(key, value) })
  const page = useInventoryPage<IssuePage>(`/issues?${query}`)
  const dictionary = useInventoryPage<{ items: OperationalDictionaryEntry[]; nextCursor?: null }>('/operational-dictionaries')
  const dictionaries = dictionary.data?.items ?? null
  const canEdit = session.permissions.includes('issues.edit')
  function open(id: string, target?: IssueState) { lastFocus.current = document.activeElement as HTMLElement; setSelected({ id, target }) }
  function close() { setSelected(null); setCreating(false); requestAnimationFrame(() => { if (lastFocus.current?.isConnected) lastFocus.current.focus(); else heading.current?.focus() }) }
  function apply(event: React.SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (draft.dueFrom && draft.dueTo && draft.dueFrom > draft.dueTo) { setProblem('Начало срока должно быть не позже конца.'); return }
    if (draft.due === 'MISSING' && (draft.dueFrom || draft.dueTo)) { setProblem('Для записей без срока уберите границы дат.'); return }
    setProblem(''); setFilters({ ...draft }); page.reset()
  }
  function select(key: keyof typeof draft, label: string, options: Record<string, string>) {
    return <label>{label}<select value={draft[key]} onChange={event => setDraft({ ...draft, [key]: event.target.value })}><option value="">Все</option>{Object.entries(options).map(([value, text]) => <option key={value} value={value}>{text}</option>)}</select></label>
  }
  return <>
    <div className="page-heading issue-page-heading"><div><h1 ref={heading} tabIndex={-1}>Неисправности</h1><p>Работы, материалы, ответственные и история изменений.</p></div>
      {canEdit && <button className="primary" disabled={!dictionaries} onClick={() => { lastFocus.current = document.activeElement as HTMLElement; setCreating(true) }}>Создать неисправность</button>}
    </div>
    {(filters.uuteId || filters.deviceId) && <p className="issue-scope-note" role="status">Показаны неисправности{filters.uuteId ? ' выбранного УУТЭ' : ''}{filters.deviceId ? ' выбранного прибора' : ''}. Сбросьте фильтры, чтобы вернуться ко всем записям.</p>}
    <section className="panel issue-registry" aria-label="Реестр неисправностей">
      <form className="issue-filters" onSubmit={apply}>
        <label>Поиск неисправностей<input type="search" maxLength={200} placeholder="INC, адрес, описание, прибор…" value={draft.q} onChange={event => setDraft({ ...draft, q: event.target.value })} /></label>
        {select('state', 'Состояние', { ACTIVE: 'Все открытые', ...issueStateLabels })}
        {select('priority', 'Приоритет', { HIGH_OR_CRITICAL: 'Высокий и критический', ...issuePriorityLabels })}
        <details className="issue-extra-filters">
          <summary>Дополнительные фильтры</summary>
          <div className="issue-extra-fields">
          {select('category', 'Категория', Object.fromEntries((dictionaries ?? []).filter(entry => entry.dictionary === 'issueCategory').map(entry => [entry.code, `${entry.label}${entry.active ? '' : ' · отключено'}`])))}
          {select('due', 'Срок', { OVERDUE: 'Просрочено', MISSING: 'Без срока', DATED: 'Со сроком' })}
          <label>Срок от<input type="date" min="0001-01-01" max="9999-12-31" value={draft.dueFrom} onChange={event => setDraft({ ...draft, dueFrom: event.target.value })} /></label>
            <label>Срок до · включительно<input type="date" min="0001-01-01" max="9999-12-31" value={draft.dueTo} onChange={event => setDraft({ ...draft, dueTo: event.target.value })} /></label>
            <label>ЖЭС · точное значение<input value={draft.zhes} onChange={event => setDraft({ ...draft, zhes: event.target.value })} /></label>
            <label>РСО · точное значение<input value={draft.rso} onChange={event => setDraft({ ...draft, rso: event.target.value })} /></label>
            <details className="issue-relation-filter"><summary>УУТЭ, прибор и ответственный</summary><IssueUutePicker required={false} value={draft.uuteId} deviceId={draft.deviceId} onChange={(uuteId, deviceId) => setDraft({ ...draft, uuteId, deviceId })} /><IssueAssigneePicker filter value={draft.assigneeId} onChange={assigneeId => setDraft({ ...draft, assigneeId })} /></details>
          </div>
        </details>
        <div className="operational-actions"><button className="primary" type="submit">Применить фильтры</button><button className="secondary" type="button" onClick={() => { setDraft(emptyFilters); setFilters(emptyFilters); setProblem(''); page.reset() }}>Сбросить фильтры</button></div>
      </form>
      {problem && <p role="alert">{problem}</p>}
      {dictionary.error && <p role="alert">Не удалось загрузить справочники. Создание и редактирование временно недоступны. <button onClick={dictionary.retry}>Повторить загрузку справочников</button></p>}
      <div className="issue-toolbar"><div role="group" aria-label="Вид неисправностей"><button className="secondary" aria-pressed={view === 'list'} onClick={() => setView('list')}>Таблица</button><button className="secondary" aria-pressed={view === 'board'} onClick={() => setView('board')}>Доска</button></div><span>Найдено: {page.data?.totalEstimate ?? '—'}</span><button className="secondary" disabled={page.loading} onClick={page.reset}>Обновить неисправности</button></div>
      {page.loading && <p role="status">Загрузка неисправностей…</p>}
      {page.data?.items.length === 0 && <div className="table-empty"><strong>Неисправностей по выбранным условиям нет</strong><p>Новые записи создаются для УУТЭ с проверенным сопоставлением. Исторические ячейки таблицы автоматически не становятся неисправностями.</p></div>}
      {page.data && view === 'list' && page.data.items.length > 0 && <div className="issue-table-scroll"><table role="table"><caption className="sr-only">Неисправности</caption><thead role="rowgroup"><tr role="row"><th role="columnheader">Номер и состояние</th><th role="columnheader">УУТЭ и прибор</th><th role="columnheader">Описание и приоритет</th><th role="columnheader">Ответственный</th><th role="columnheader">Срок</th></tr></thead><tbody role="rowgroup">{page.data.items.map(item => <tr key={item.id} role="row">
        <td role="cell"><button className="text-button" onClick={() => open(item.id)}>INC-{item.number}</button><small>{issueStateLabels[item.state]}</small></td>
        <td role="cell">{item.address ?? 'Без адреса'}<small>{item.nodeName} · {item.schemeName ?? 'Без схемы'}</small>{item.deviceId && <small>{item.deviceName} · № {item.deviceSerial ?? 'не указан'}</small>}</td>
        <td role="cell"><p className="issue-prose">{item.description}</p><span className="issue-priority" data-priority={item.priority}>{issuePriorityLabels[item.priority]}</span>{item.categoryLabel && <small>{item.categoryLabel}</small>}</td><td role="cell"><span className="issue-mobile-label">Ответственный</span>{item.assigneeName ?? 'Не назначен'}</td><td role="cell"><span className="issue-mobile-label">Срок</span>{item.dueDate ?? 'Не задан'}{item.overdue && <strong className="issue-overdue">Просрочено · МСК</strong>}</td>
      </tr>)}</tbody></table></div>}
      {page.data && view === 'board' && <><p className="muted">Доска показывает текущую страницу: {page.data.items.length} из {page.data.totalEstimate}. Колонки группируют тот же результат, что и таблица. Перенос открывает форму подтверждения; изменение состояния доступно и в карточке.</p><div className="issue-board">{(Object.keys(issueStateLabels) as IssueState[]).map(state => <section className="issue-column" key={state} aria-label={`Колонка: ${issueStateLabels[state]}`}
        onDragOver={event => { if (canEdit && event.dataTransfer.types.includes('application/x-vzljot-issue')) event.preventDefault() }} onDrop={event => { event.preventDefault(); if (!canEdit) return; const id = event.dataTransfer.getData('application/x-vzljot-issue'); const item = page.data?.items.find(item => item.id === id); if (item && item.state !== state) open(id, state) }}>
        <h2>{issueStateLabels[state]} <span>{page.data!.items.filter(item => item.state === state).length}</span></h2>{page.data!.items.filter(item => item.state === state).map(item => <button key={item.id} className="issue-card" draggable={canEdit && item.state !== 'CANCELLED'} onDragStart={event => { event.dataTransfer.setData('application/x-vzljot-issue', item.id); event.dataTransfer.effectAllowed = 'move' }} onClick={() => open(item.id)}><strong>INC-{item.number} · {issuePriorityLabels[item.priority]}</strong><span>{item.description}</span><small>{item.address ?? item.nodeName ?? 'Без адреса'}</small><small>{item.assigneeName ?? 'Не назначен'} · {item.dueDate ?? 'Без срока'}</small>{item.overdue && <strong className="issue-overdue">Просрочено</strong>}</button>)}
      </section>)}</div></>}
      <InventoryNavigation {...page} hasNext={!!page.data?.nextCursor} />
    </section>
    {creating && dictionaries && <CreateIssue session={session} dictionaries={dictionaries} onClose={close} onSaved={issue => { setCreating(false); setSelected({ id: issue.id }); page.retry() }} />}
    {selected && <IssueDetail key={selected.id} id={selected.id} target={selected.target} session={session} dictionaries={dictionaries} onClose={close} onSaved={page.retry} onUute={onUute} onDevice={onDevice} />}
  </>
}
function CreateIssue({ session, dictionaries, onClose, onSaved }: { session: Session; dictionaries: OperationalDictionaryEntry[]; onClose: () => void; onSaved: (issue: Issue) => void }) {
  const [dirty, setDirty] = useState(false)
  useIssueDraftGuard(dirty)
  const close = () => { if (confirmIssueClose(dirty)) onClose() }
  return <InventoryInspector label="Новая неисправность" onClose={close}><header className="inspector-header"><h2>Создать неисправность</h2><button className="close-button" data-inspector-close aria-label="Закрыть карточку" onClick={close}>×</button></header><div className="inspector-body issue-inspector-body"><IssueEditor session={session} dictionaries={dictionaries} onSaved={onSaved} onCancel={close} onDirty={setDirty} /></div></InventoryInspector>
}
