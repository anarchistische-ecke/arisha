import { useState } from 'react'
import type { Issue, OperationalDictionaryEntry, Session } from '../api/client'
import { InventoryInspector } from './InventoryInspector'
import { IssueEditor } from './IssueEditor'
import { confirmIssueClose, useIssueDraftGuard } from './useIssueDraftGuard'
import { useInventoryPage } from './useInventoryPage'
import './issues.css'

export type IssueScope = { uuteId?: string; deviceId?: string }

type CreateProps = {
  session: Session
  onClose: () => void
  onSaved: (issue: Issue) => void
  scope?: IssueScope
  fixedUute?: boolean
}

export function CreateIssue({ session, dictionaries, onClose, onSaved, scope, fixedUute, retry }: CreateProps & {
  dictionaries?: OperationalDictionaryEntry[]
  retry?: () => void
}) {
  const [dirty, setDirty] = useState(false)
  useIssueDraftGuard(dirty)
  const close = () => { if (confirmIssueClose(dirty)) onClose() }
  return <InventoryInspector label="Новая неисправность" onClose={close}>
    <header className="inspector-header">
      <h2>Создать неисправность</h2>
      <button className="close-button" data-inspector-close aria-label="Закрыть карточку" onClick={close}>×</button>
    </header>
    <div className="inspector-body issue-inspector-body">
      {dictionaries ? <IssueEditor session={session} dictionaries={dictionaries} onSaved={onSaved}
        onCancel={close} onDirty={setDirty} scope={scope} fixedUute={fixedUute} />
        : retry ? <div role="alert">Не удалось загрузить справочники. <button className="secondary" onClick={retry}>Повторить</button></div>
        : <p role="status">Загрузка справочников…</p>}
    </div>
  </InventoryInspector>
}

export function InventoryCreateIssue(props: CreateProps) {
  const dictionary = useInventoryPage<{ items: OperationalDictionaryEntry[]; nextCursor?: null }>('/operational-dictionaries')
  return <CreateIssue {...props} fixedUute dictionaries={dictionary.data?.items} retry={dictionary.error ? dictionary.retry : undefined} />
}
