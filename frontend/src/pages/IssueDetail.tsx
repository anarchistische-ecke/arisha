import { useState } from 'react'
import type { HistoryPage, Issue, IssueCommentPage, IssueState, IssueTransitionPage, OperationalDictionaryEntry, Session, Uute } from '../api/client'
import { InventoryInspector } from './InventoryInspector'
import { InventoryNavigation } from './InventoryNavigation'
import { TimelineEvent } from './HistoryPage'
import { IssueEditor } from './IssueEditor'
import { IssueCommentForm, IssueTransitionForm } from './IssueActionForms'
import { issueFields, issueStateLabels, issueTime, issueValue } from './issueModel'
import { useInventoryDetail, useInventoryPage } from './useInventoryPage'
import { confirmIssueClose, useIssueDraftGuard } from './useIssueDraftGuard'

export function IssueDetail({ id, target, session, dictionaries, onClose, onSaved, onUute, onDevice }: {
  id: string; target?: IssueState; session: Session; dictionaries: OperationalDictionaryEntry[] | null; onClose: () => void; onSaved: () => void; onUute: (id: string) => void; onDevice: (id: string) => void;
}) {
  const detail = useInventoryDetail<Issue>('/issues', id)
  const [action, setAction] = useState<'edit' | 'transition' | 'comment' | null>(target ? 'transition' : null)
  const [dirty, setDirty] = useState(false)
  const [revision, setRevision] = useState(0)
  const [notice, setNotice] = useState('')
  useIssueDraftGuard(dirty)
  const issue = detail.data
  const canEdit = session.permissions.includes('issues.edit')
  function closeAction() { if (confirmIssueClose(dirty)) { setDirty(false); setAction(null); detail.retry() } }
  function saved() { setDirty(false); setAction(null); setNotice('Изменение сохранено.'); detail.retry(); setRevision(value => value + 1); onSaved() }
  return <InventoryInspector label="Карточка неисправности" onClose={() => { if (confirmIssueClose(dirty)) onClose() }}>
    <header className="inspector-header"><h2>{issue ? `INC-${issue.number}` : 'Неисправность'}</h2><button type="button" className="secondary" data-inspector-close onClick={() => { if (confirmIssueClose(dirty)) onClose() }}>Закрыть карточку</button></header>
    <div className="inspector-body issue-inspector-body">
    {detail.loading && <p role="status">Загрузка неисправности…</p>}
    {detail.error && <p role="alert">{detail.error} <button type="button" onClick={detail.retry}>Повторить загрузку неисправности</button></p>}
    {notice && <p role="status">{notice}</p>}
    {issue && <>
      <p><span className="state-pill">{issueStateLabels[issue.state]}</span> · {issueValue('priority', issue.fields.priority)} · Версия {issue.version}</p>
      <IssueRelations issue={issue} disabled={!!action} onUute={onUute} onDevice={onDevice} />
      <p className="muted">Google Sheets: синхронизация не подключена. Данные этой записи хранятся в приложении.</p>
      <dl className="issue-values">{issueFields.map(field => <div key={field.name}><dt>{field.label}</dt><dd>{issueValue(field.name, issue.fields[field.name], dictionaries ?? [])}</dd></div>)}
        <div><dt>Обнаружена · МСК</dt><dd>{issueTime(issue.detectedAt)}</dd></div><div><dt>Устранена · МСК</dt><dd>{issue.resolvedAt ? issueTime(issue.resolvedAt) : 'Не устранена'}</dd></div>
        <div><dt>Ответственный</dt><dd>{issue.assigneeName ?? 'Не назначен'}</dd></div>
        {issue.fields.resolutionSummary && <div><dt>Результат устранения</dt><dd>{issue.fields.resolutionSummary}</dd></div>}
        {issue.fields.verificationResult && <div><dt>Проверка результата</dt><dd>{issue.fields.verificationResult}</dd></div>}
      </dl>
      {!action && <div className="operational-actions">
        {canEdit && <><button className="secondary" disabled={issue.state === 'RESOLVED' || issue.state === 'CANCELLED' || !dictionaries} onClick={() => { setNotice(''); setAction('edit') }}>Редактировать неисправность</button><button className="secondary" disabled={!issue.allowedTransitions.length} onClick={() => { setNotice(''); setAction('transition') }}>Изменить состояние</button><button className="secondary" onClick={() => { setNotice(''); setAction('comment') }}>Добавить запись</button></>}
        <button className="secondary" onClick={() => { detail.retry(); setRevision(value => value + 1) }}>Обновить карточку</button>
      </div>}
      {action === 'edit' && canEdit && dictionaries && <IssueEditor issue={issue} session={session} dictionaries={dictionaries} onDirty={setDirty} onCancel={closeAction} onSaved={saved} />}
      {action === 'transition' && canEdit && <IssueTransitionForm issue={issue} target={target} onDirty={setDirty} onCancel={closeAction} onSaved={saved} />}
      {action === 'comment' && canEdit && <IssueCommentForm issue={issue} onDirty={setDirty} onCancel={closeAction} onSaved={saved} />}
      <IssueJournal key={`${id}:${revision}`} id={id} />
    </>}
    </div>
  </InventoryInspector>
}
function IssueRelations({ issue, disabled, onUute, onDevice }: { issue: Issue; disabled: boolean; onUute: (id: string) => void; onDevice: (id: string) => void }) {
  const detail = useInventoryDetail<Uute>('/uutes', issue.uuteId)
  const uute = detail.data
  const device = uute?.devices.find(item => item.id === issue.deviceId)
  return <div className="issue-relations"><p>УУТЭ: <button className="text-button" disabled={disabled} onClick={() => onUute(issue.uuteId)}>{uute ? `${uute.node.addressPath ?? 'Без адреса'} · ${uute.node.name}` : issue.uuteId}</button></p>
    {issue.deviceId ? <p>Прибор: <button className="text-button" disabled={disabled} onClick={() => onDevice(issue.deviceId!)}>{device ? `${device.name} · № ${device.serial ?? 'не указан'}` : issue.deviceId}</button></p> : <p>Связана с УУТЭ в целом.</p>}
    {detail.error && <p role="alert">{detail.error} <button onClick={detail.retry}>Повторить загрузку связи</button></p>}
  </div>
}
function IssueJournal({ id }: { id: string }) {
  const comments = useInventoryPage<IssueCommentPage>(`/issues/${id}/comments?limit=25`)
  const transitions = useInventoryPage<IssueTransitionPage>(`/issues/${id}/transitions?limit=25`)
  const history = useInventoryPage<HistoryPage>(`/issues/${id}/history?limit=25`)
  return <>
    <section aria-label="Журнал работ и комментарии"><h3>Журнал работ и комментарии</h3><button className="secondary" disabled={comments.loading} onClick={comments.reset}>Обновить журнал</button>
      {comments.loading && <p role="status">Загрузка журнала…</p>}
      {comments.data?.items.length === 0 && <p>Записей пока нет.</p>}
      {comments.data?.items.map(({ comment, authorName }) => <article className="history-event" key={comment.id}><h4>{comment.workLog ? 'Выполненная работа' : 'Комментарий'}</h4><p>{authorName ?? 'Автор неизвестен'} · {issueTime(comment.createdAt)} МСК · {comment.source === 'APPLICATION' ? 'Приложение' : comment.source}</p><p className="issue-prose">{comment.body}</p></article>)}
      <InventoryNavigation {...comments} hasNext={!!comments.data?.nextCursor} />
    </section>
    <section aria-label="История состояний"><h3>История состояний</h3><button className="secondary" disabled={transitions.loading} onClick={transitions.reset}>Обновить состояния</button>
      {transitions.loading && <p role="status">Загрузка состояний…</p>}
      {transitions.data?.items.length === 0 && <p>Переходов пока нет.</p>}
      {transitions.data?.items.map(entry => <article className="history-event" key={entry.id}><h4>{issueStateLabels[entry.fromState]} → {issueStateLabels[entry.toState]}</h4><p>{entry.actorName ?? 'Автор неизвестен'} · {issueTime(entry.createdAt)} МСК · {entry.source === 'APPLICATION' ? 'Приложение' : entry.source}</p><p className="issue-prose">{entry.reason}</p>{entry.resolutionSummary && <p className="issue-prose">Результат: {entry.resolutionSummary}</p>}{entry.verificationResult && <p className="issue-prose">Проверка: {entry.verificationResult}</p>}</article>)}
      <InventoryNavigation {...transitions} hasNext={!!transitions.data?.nextCursor} />
    </section>
    <section aria-label="История изменений неисправности"><h3>История изменений</h3><button className="secondary" disabled={history.loading} onClick={history.reset}>Обновить изменения</button>
      {history.loading && <p role="status">Загрузка изменений…</p>}
      {history.data?.items.length === 0 && <p>Изменений пока нет.</p>}
      {history.data?.items.map(event => <TimelineEvent key={event.id} event={event} compact />)}
      <InventoryNavigation {...history} hasNext={!!history.data?.nextCursor} />
    </section>
  </>
}
