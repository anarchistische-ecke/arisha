import { useEffect, useState } from 'react'
import type { Issue, IssueComment, IssueCommentRequest, IssueState, IssueTransitionRequest } from '../api/client'
import { currentIssue, issueStateLabels } from './issueModel'
import { useIssueCommand } from './useIssueCommand'

export function IssueTransitionForm({ issue, target, onSaved, onCancel, onDirty }: { issue: Issue; target?: IssueState; onSaved: () => void; onCancel: () => void; onDirty: (dirty: boolean) => void }) {
  const [base, setBase] = useState(issue)
  const [state, setState] = useState<IssueState | ''>(() => target && issue.allowedTransitions.includes(target) ? target : '')
  const [reason, setReason] = useState('')
  const [resolution, setResolution] = useState('')
  const [verification, setVerification] = useState('')
  const command = useIssueCommand<Issue>(`/issues/${issue.id}/transitions`, 'POST', onSaved)
  const current = currentIssue(command.problem?.currentResource, issue.id)
  const stale = current && current.version !== base.version ? current : null
  const dirty = !!state || !!reason || !!resolution || !!verification || command.busy || command.uncertain
  useEffect(() => { onDirty(dirty) }, [dirty, onDirty])
  function submit(event: React.SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!state) return
    const request: IssueTransitionRequest = { expectedVersion: base.version, state, reason, resolutionSummary: state === 'RESOLVED' ? resolution : null, verificationResult: state === 'RESOLVED' ? verification || null : null }
    void command.run(request)
  }
  return <form className="issue-action-form" onSubmit={submit} aria-label="Изменение состояния неисправности"><h3>Изменить состояние</h3>
    <p>Текущее состояние: {issueStateLabels[base.state]}.</p>
    {target && !base.allowedTransitions.includes(target) && <p role="alert">Переход в выбранную колонку недоступен. Выберите разрешённое состояние.</p>}
    <fieldset disabled={command.busy || command.uncertain || !!stale}>
      <label>Новое состояние *<select required value={state} onChange={event => setState(event.target.value as IssueState)}><option value="">Выберите состояние</option>{base.allowedTransitions.map(next => <option key={next} value={next}>{issueStateLabels[next]}</option>)}</select></label>
      <label>Причина перехода *<textarea required maxLength={2000} value={reason} onChange={event => setReason(event.target.value)} /></label>
      {state === 'RESOLVED' && <><label>Результат устранения *<textarea required maxLength={4000} value={resolution} onChange={event => setResolution(event.target.value)} /></label><label>Проверка результата<textarea maxLength={4000} value={verification} onChange={event => setVerification(event.target.value)} /></label></>}
    </fieldset>
    {stale && <section className="operational-conflict"><h4>Запись обновлена</h4><p>Актуальное состояние: {issueStateLabels[stale.state]}. Ваш текст сохранён. Проверьте актуальную запись перед повторным подтверждением.</p><button type="button" className="secondary" onClick={() => { setBase(stale); if (state && !stale.allowedTransitions.includes(state)) setState('') }}>Проверено, использовать актуальную версию</button></section>}
    {command.problem && <p role="alert">{command.problem.detail}</p>}
    <div className="operational-actions"><button type="submit" className="primary" disabled={command.busy || !!stale || !state || !base.allowedTransitions.includes(state)}>{command.busy ? 'Сохранение…' : command.uncertain ? 'Повторить отправку' : 'Подтвердить переход'}</button><button className="secondary" type="button" disabled={command.busy} onClick={onCancel}>Закрыть переход</button></div>
  </form>
}

export function IssueCommentForm({ issue, onSaved, onCancel, onDirty }: { issue: Issue; onSaved: () => void; onCancel: () => void; onDirty: (dirty: boolean) => void }) {
  const [version, setVersion] = useState(issue.version)
  const [body, setBody] = useState('')
  const [workLog, setWorkLog] = useState(false)
  const command = useIssueCommand<IssueComment>(`/issues/${issue.id}/comments`, 'POST', onSaved)
  const current = currentIssue(command.problem?.currentResource, issue.id)
  const stale = current && current.version !== version ? current : null
  const dirty = !!body || workLog || command.busy || command.uncertain
  useEffect(() => { onDirty(dirty) }, [dirty, onDirty])
  function submit(event: React.SubmitEvent<HTMLFormElement>) { event.preventDefault(); const request: IssueCommentRequest = { expectedVersion: version, body, workLog }; void command.run(request) }
  return <form className="issue-action-form" onSubmit={submit} aria-label="Новая запись журнала"><h3>Добавить запись</h3>
    <fieldset disabled={command.busy || command.uncertain || !!stale}><label>Текст записи *<textarea required maxLength={10000} rows={4} value={body} onChange={event => setBody(event.target.value)} /></label><label className="checkbox-label"><input type="checkbox" checked={workLog} onChange={event => setWorkLog(event.target.checked)} />Запись о выполненной работе</label></fieldset>
    <p className="muted">Записи сохраняются с автором и временем. Изменение и удаление недоступны.</p>
    {stale && <section className="operational-conflict"><h4>Запись обновлена</h4><p>Комментарий сохранён в черновике. Актуальное состояние: {issueStateLabels[stale.state]}. Проверьте журнал перед отправкой.</p><button type="button" className="secondary" onClick={() => setVersion(stale.version)}>Проверено, отправить с актуальной версией</button></section>}
    {command.problem && <p role="alert">{command.problem.detail}</p>}
    <div className="operational-actions"><button type="submit" className="primary" disabled={command.busy || !!stale || !body.trim()}>{command.busy ? 'Отправка…' : command.uncertain ? 'Повторить отправку' : 'Добавить запись в журнал'}</button><button type="button" className="secondary" disabled={command.busy} onClick={onCancel}>Закрыть запись</button></div>
  </form>
}
