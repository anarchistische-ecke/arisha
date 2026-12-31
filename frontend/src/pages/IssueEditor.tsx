import { useEffect, useState } from 'react'
import type { Issue, IssueCreate, IssueEdit, OperationalDictionaryEntry, Session, Uute } from '../api/client'
import { IssueAssigneePicker, IssueFieldsForm, IssueUutePicker } from './IssueFieldsForm'
import { conflictingIssueFields, currentIssue, issueChanges, issueDraft, issueFieldLabels, issueValue, mergeIssueDraft, parseIssueDraft, type IssueDraft } from './issueModel'
import type { IssueScope } from './CreateIssue'
import { useInventoryDetail } from './useInventoryPage'
import { useIssueCommand } from './useIssueCommand'

export function IssueEditor({ issue, session, dictionaries, onSaved, onCancel, onDirty, scope, fixedUute }: {
  scope?: IssueScope; fixedUute?: boolean
  issue?: Issue; session: Session; dictionaries: OperationalDictionaryEntry[]; onSaved: (issue: Issue) => void; onCancel: () => void; onDirty: (value: boolean) => void;
}) {
  const [base, setBase] = useState(issue)
  const [draft, setDraft] = useState(() => issueDraft(issue))
  const [uuteId, setUute] = useState(scope?.uuteId ?? '')
  const [deviceId, setDevice] = useState(scope?.deviceId ?? '')
  const unit = useInventoryDetail<Uute>('/uutes', uuteId || undefined)
  const unitValid = unit.data?.id === uuteId && unit.data.reviewState === 'REVIEWED'
  const deviceValid = !deviceId || unit.data?.devices.some(device => device.id === deviceId)
  const targetValid = !!uuteId && unitValid && deviceValid
  const targetChanged = uuteId !== (scope?.uuteId ?? '') || deviceId !== (scope?.deviceId ?? '')
  const [reason, setReason] = useState('')
  const [validation, setValidation] = useState('')
  const [current, setCurrent] = useState<Issue | null>(null)
  const [choices, setChoices] = useState<Partial<Record<keyof IssueDraft, 'mine' | 'current'>>>({})
  const command = useIssueCommand<Issue>(issue ? `/issues/${issue.id}` : '/issues', issue ? 'PATCH' : 'POST', onSaved)
  const cannotCreate = !base && !targetValid && !command.uncertain
  const dirty = JSON.stringify(draft) !== JSON.stringify(issueDraft(base)) || !!reason || targetChanged || command.busy || command.uncertain
  useEffect(() => { onDirty(dirty) }, [dirty, onDirty])
  const overlaps = base && current ? conflictingIssueFields(base, draft, current) : []
  const terminal = base?.state === 'RESOLVED' || base?.state === 'CANCELLED'
  async function submit(event: React.SubmitEvent<HTMLFormElement>) {
    event.preventDefault(); setValidation('')
    if (cannotCreate) return
    try {
      const fields = parseIssueDraft(draft)
      if (base) {
        const changeAssignee = draft.assigneeId !== (base.assigneeId ?? '')
        const changes = issueChanges(base, draft)
        if (!Object.keys(changes).length && !changeAssignee) { setValidation('Нет изменений для сохранения.'); return }
        const request: IssueEdit = { expectedVersion: base.version, changes, changeAssignee, assigneeId: changeAssignee ? draft.assigneeId || null : null, reason }
        await command.run(request)
      } else {
        const request: IssueCreate = { uuteId, deviceId: deviceId || null, assigneeId: draft.assigneeId || null, fields, reason }
        await command.run(request)
      }
    } catch (error) { setValidation((error as Error).message) }
  }
  // Show a newer snapshot without replacing the draft or base used for comparison.
  const conflict = base && command.problem ? currentIssue(command.problem.currentResource, base.id) : null
  if (conflict && base && conflict.version > base.version && (!current || conflict.version > current.version)) { setCurrent(conflict); setChoices({}) }
  return <form className="issue-editor" onSubmit={submit} aria-label={issue ? 'Изменение неисправности' : 'Создание неисправности'}>
    {issue && <h3>Изменить неисправность</h3>}
    <fieldset disabled={command.busy || command.uncertain || !!current}>
      {!base && <>
        {!uuteId && deviceId && <p className="muted">Выберите проверенный УУТЭ, к которому привязан выбранный прибор.</p>}
        <IssueUutePicker detail={unit} fixedUute={fixedUute} fixedDevice={fixedUute && !!scope?.deviceId} value={uuteId} deviceId={deviceId}
          onChange={(id, device) => {
            setUute(id)
            setDevice(id !== uuteId && !scope?.uuteId ? scope?.deviceId ?? '' : device)
          }} />
        {unit.data && !targetValid && <p role="alert">{!unitValid
          ? 'Сопоставление УУТЭ не подтверждено. Проверьте карточку УУТЭ.'
          : 'Привязка прибора к этому УУТЭ не подтверждена. Проверьте текущее размещение.'}</p>}
      </>}
      <p className="muted issue-date-note">Календарные даты сохраняются без сдвига часового пояса.{!issue && ' Время обнаружения устанавливает сервер.'}</p>
      <IssueFieldsForm draft={draft} onChange={setDraft} dictionaries={dictionaries} />
      {session.permissions.includes('issues.assign') && <IssueAssigneePicker value={draft.assigneeId} onChange={assigneeId => setDraft({ ...draft, assigneeId })} />}
      <label>Причина {issue ? 'изменения' : 'создания'} *<textarea required maxLength={2000} value={reason} onChange={event => setReason(event.target.value)} /></label>
    </fieldset>
    {current && base && <section className="operational-conflict" aria-label="Сравнение изменений">
      <h4>Запись изменилась после открытия</h4><p>Черновик сохранён. Сравните поля; чужие изменения в остальных полях будут сохранены.</p>
      {overlaps.map(key => <fieldset key={key}><legend>{issueFieldLabels[key] ?? key}</legend>
        <label><input type="radio" name={`conflict-${key}`} checked={choices[key] === 'current'} onChange={() => setChoices({ ...choices, [key]: 'current' })} />Актуальное: {issueValue(key, issueDraft(current)[key], dictionaries)}</label>
        <label><input type="radio" name={`conflict-${key}`} checked={choices[key] === 'mine'} onChange={() => setChoices({ ...choices, [key]: 'mine' })} />Мой черновик: {issueValue(key, draft[key], dictionaries)}</label>
      </fieldset>)}
      {!overlaps.length && <p>Поля черновика не пересекаются с актуальными изменениями.</p>}
      <button className="secondary" type="button" disabled={overlaps.some(key => !choices[key])} onClick={() => {
        setDraft(mergeIssueDraft(base, draft, current, choices)); setBase(current); setCurrent(null); setValidation('Черновик обновлён. Проверьте значения и сохраните ещё раз.')
      }}>Обновить черновик для повторного сохранения</button>
    </section>}
    {terminal && <p role="alert">Для редактирования устранённой неисправности сначала возобновите работу. Отменённые записи сохраняются без изменений.</p>}
    {(validation || command.problem) && <p role="alert">{validation || command.problem?.detail}</p>}
    <div className="operational-actions"><button className="primary" type="submit" disabled={command.busy || !!current || terminal || cannotCreate}>{command.busy ? 'Сохранение…' : command.uncertain ? 'Повторить отправку' : 'Сохранить неисправность'}</button><button className="secondary" type="button" disabled={command.busy} onClick={onCancel}>Закрыть редактор</button></div>
  </form>
}
