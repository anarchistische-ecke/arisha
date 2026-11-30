import { useEffect, useRef, useState } from 'react'
import { api } from '../api/client'
import type { components } from '../api/generated'
import { SheetConflictEvidence } from './SheetConflictEvidence'
import type { Choice } from './SheetConflictDecisionForm'
import { SheetConflictDecisionEditor } from './SheetConflictDecisionEditor'
import { convertCorrection, correctionFor } from './sheetConflictCorrections'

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
    {choices.length > 0 && open && <SheetConflictDecisionEditor choices={choices} correction={correction}
      busy={busy} locked={refreshRequired} onDecision={decide} />}
    {problem && <p role="alert" className="alert error">{problem}</p>}
    {refreshRequired && <button type="button" className="secondary" disabled={busy}
      onClick={refresh}>Обновить сведения о конфликте</button>}
  </SheetConflictEvidence>
}
