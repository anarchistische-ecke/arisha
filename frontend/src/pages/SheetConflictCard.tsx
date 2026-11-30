import { useEffect, useRef, useState } from 'react'
import { api, type OperationalDictionaryEntry } from '../api/client'
import type { components } from '../api/generated'
import { issueFields, issuePriorityLabels } from './issueModel'
import { operationalFields } from './operationalProfileModel'
import { SheetConflictEvidence } from './SheetConflictEvidence'
import { SheetConflictDecisionForm, type Choice, type Correction } from './SheetConflictDecisionForm'

type Conflict = components['schemas']['SheetShadowConflict']
type ConflictPage = components['schemas']['SheetShadowConflictPage']
type Resolution = components['schemas']['SheetShadowResolution']
type Request = components['schemas']['SheetShadowResolutionRequest']

const route = '/administration/sheets/shadow/conflicts'

export function SheetConflictCard({ conflict, canResolve }: { conflict: Conflict; canResolve: boolean }) {
  const [current, setCurrent] = useState(conflict)
  const [open, setOpen] = useState(false)
  const [busy, setBusy] = useState(false)
  const [refreshRequired, setRefreshRequired] = useState(false)
  const [problem, setProblem] = useState('')
  const task = useRef<AbortController | null>(null)
  useEffect(() => () => task.current?.abort(), [])

  const choices = canResolve && !current.resolution ? current.availableChoices ?? [] : []
  const correction = choices.includes('USE_CORRECTED') ? correctionFor(current) : null

  async function run(work: (signal: AbortSignal) => Promise<void>) {
    if (task.current) return
    const controller = new AbortController()
    task.current = controller
    const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(25000)])
    setBusy(true)
    setProblem('')
    try {
      await work(signal)
    } finally {
      task.current = null
      if (!controller.signal.aborted) setBusy(false)
    }
  }

  async function readCurrent(signal: AbortSignal) {
    const page = await api<ConflictPage>(`${route}?afterLogRow=${conflict.logRow - 1}&limit=1`, { signal })
    const item = page.items[0]
    if (!item || item.eventId !== conflict.eventId || item.logRow !== conflict.logRow) {
      throw new Error('Conflict identity changed')
    }
    if (signal.aborted) throw signal.reason
    setCurrent(item)
    setRefreshRequired(false)
  }

  function refresh() {
    void run(async signal => {
      try {
        await readCurrent(signal)
      } catch {
        if (!task.current?.signal.aborted) setProblem('Не удалось обновить сведения о конфликте.')
      }
    })
  }

  function decide(choice: Choice, reason: string, raw: string | null) {
    if (!choices.includes(choice) || current.currentApplication == null || refreshRequired) return
    const request: Request = { choice, reason, expectedVersion: current.currentApplication.version }
    if (choice === 'USE_CORRECTED') {
      if (!correction) return
      try {
        request.correctedValue = convertCorrection(correction.kind, raw)
      } catch (error) {
        setProblem((error as Error).message)
        return
      }
    }
    void run(async signal => {
      let receipt: Resolution
      try {
        receipt = await api<Resolution>(`${route}/${conflict.logRow}/resolution`, {
          method: 'POST', body: JSON.stringify(request), signal,
        })
      } catch (error) {
        if (task.current?.signal.aborted) return
        const code = typeof error === 'object' && error !== null && 'code' in error ? error.code : null
        if (code === 'SHEET_SHADOW_VERSION_CONFLICT' || code === 'SHEET_SHADOW_ALREADY_RESOLVED'
            || code === 'SHEET_SHADOW_NOT_RESOLVABLE' || code === 'SHEET_SHADOW_RESOLUTION_DISABLED') {
          setRefreshRequired(true)
          setProblem('Данные изменились. Обновите сведения и ещё раз сравните значения.')
        } else if (typeof error === 'object' && error !== null && 'status' in error && error.status === 422
            && 'detail' in error && typeof error.detail === 'string') {
          setProblem(error.detail)
        } else {
          setRefreshRequired(true)
          setProblem('Не удалось подтвердить сохранение. Обновите сведения о конфликте.')
        }
        return
      }
      if (task.current?.signal.aborted) return
      setCurrent(previous => ({ ...previous, resolution: receipt, availableChoices: [], currentApplication: null }))
      setRefreshRequired(true)
      try {
        await readCurrent(signal)
      } catch {
        if (!task.current?.signal.aborted) setProblem('Решение сохранено. Обновите текущее значение.')
      }
    })
  }

  return <SheetConflictEvidence conflict={current} currentUnavailable={refreshRequired}>
    {choices.length > 0 && !open && <button type="button" className="secondary"
      onClick={() => setOpen(true)}>Принять решение</button>}
    {choices.length > 0 && open && <DecisionEditor choices={choices} correction={correction}
      busy={busy} locked={refreshRequired} onDecision={decide} />}
    {problem && <p role="alert" className="alert error">{problem}</p>}
    {refreshRequired && <button type="button" className="secondary" disabled={busy}
      onClick={refresh}>Обновить сведения о конфликте</button>}
  </SheetConflictEvidence>
}

type DecisionCorrection = Correction & { dictionary?: string }

function DecisionEditor({ choices, correction, busy, locked, onDecision }: {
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

function correctionFor(conflict: Conflict): DecisionCorrection | null {
  if (conflict.targetKind === 'UUTE') {
    const field = operationalFields.find(field => field.name === conflict.fieldCode)
    if (!field) return null
    return {
      label: field.label, kind: field.kind === 'dictionary' ? 'options' : field.kind,
      maxLength: field.kind === 'number' ? 64 : field.maxLength,
      dictionary: field.kind === 'dictionary' ? field.name : undefined,
      canClear: true,
    }
  }
  const field = issueFields.find(field => field.name === conflict.fieldCode)
  if (!field) return null
  const base = { label: field.label, canClear: field.name !== 'description' && field.name !== 'priority' }
  if (field.kind === 'dictionary') return { ...base, kind: 'options', dictionary: field.dictionary }
  if (field.kind === 'priority') return { ...base, kind: 'options',
    options: Object.entries(issuePriorityLabels).map(([value, label]) => ({ value, label })) }
  if (field.kind === 'quantity') return { ...base, kind: 'number', maxLength: 64 }
  return { ...base, kind: field.kind, maxLength: 'limit' in field ? field.limit : undefined }
}

function convertCorrection(kind: Correction['kind'], raw: string | null) {
  if (raw == null) return null
  if (kind === 'dates') return raw.split('\n').map(value => value.trim()).filter(Boolean)
  if (kind !== 'number') return raw
  const decimal = raw.trim().replace('−', '-').replace(',', '.')
  const number = Number(decimal)
  if (!/^-?\d+(?:\.\d+)?$/.test(decimal) || !Number.isFinite(number)
      || decimalKey(decimal) !== decimalKey(String(number))) {
    throw new Error('Введите десятичное число, которое можно передать без округления.')
  }
  return number
}

function decimalKey(value: string) {
  const [mantissa, exponent = '0'] = value.toLowerCase().split('e')
  const [whole, fraction = ''] = mantissa.replace(/^-/, '').split('.')
  const digits = (whole + fraction).replace(/^0+/, '')
  if (!digits) return '0'
  const significant = digits.replace(/0+$/, '')
  return `${mantissa.startsWith('-') ? '-' : ''}${significant}e${Number(exponent) - fraction.length + digits.length - significant.length}`
}
