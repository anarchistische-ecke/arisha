import { useEffect, useState } from 'react'
import { api, type OperationalDictionaryEntry } from '../api/client'
import { SheetConflictDecisionForm, type Choice } from './SheetConflictDecisionForm'
import type { DecisionCorrection } from './sheetConflictCorrections'

export function SheetConflictDecisionEditor({ choices, correction, busy, locked, onDecision }: {
  choices: readonly Choice[]
  correction: DecisionCorrection | null
  busy: boolean
  locked: boolean
  onDecision: (choice: Choice, reason: string, raw: string | null) => void
}) {
  const [entries, setEntries] = useState<OperationalDictionaryEntry[] | null>(null)
  const [failed, setFailed] = useState(false)
  const [revision, setRevision] = useState(0)
  const dictionary = correction?.dictionary
  useEffect(() => {
    if (!dictionary) return
    const controller = new AbortController()
    api<{ items: OperationalDictionaryEntry[] }>('/operational-dictionaries', {
      signal: AbortSignal.any([controller.signal, AbortSignal.timeout(15000)]),
    }).then(result => {
      if (!controller.signal.aborted) setEntries(result.items)
    }).catch(() => {
      if (!controller.signal.aborted) setFailed(true)
    })
    return () => controller.abort()
  }, [dictionary, revision])

  const ready = dictionary && correction
    ? entries && { ...correction, options: entries.filter(item => item.active && item.dictionary === dictionary)
      .map(item => ({ value: item.code, label: item.label })) }
    : correction
  return <>
    <SheetConflictDecisionForm choices={choices} correction={ready} busy={busy} locked={locked} onDecision={onDecision} />
    {dictionary && !entries && (failed
      ? <p role="alert">Справочник недоступен. <button type="button" className="secondary"
        onClick={() => { setFailed(false); setRevision(value => value + 1) }}>Повторить загрузку справочника</button></p>
      : <p role="status">Загружаем справочник…</p>)}
  </>
}
