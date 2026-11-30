import { useEffect, useRef, useState } from 'react'
import { api } from '../api/client'
import type { components } from '../api/generated'
import { SheetConflictDecisionEditor } from './SheetConflictDecisionEditor'
import type { Choice } from './SheetConflictDecisionForm'
import { ExactValue } from './SheetConflictEvidence'
import { convertCorrection, correctionFor } from './sheetConflictCorrections'
import { parseDetectedSample, type Sample } from './sheetDetectedSample'

type Comparison = components['schemas']['SheetShadowProjectionComparison']
type Request = components['schemas']['SheetShadowDetectedResolutionRequest']
type Receipt = components['schemas']['SheetShadowResolution']
type Finding = Omit<Request, 'decision'> & {
  key: string
  targetKind: Comparison['targetKind']
  version: number
  current: string | number | null
  choices: readonly Choice[]
}

const route = '/administration/sheets/shadow'
const maxFileBytes = 2 * 1024 * 1024
const changedCodes = new Set(['SHEET_SHADOW_VERSION_CONFLICT', 'SHEET_SHADOW_FINDING_CHANGED',
  'SHEET_SHADOW_ALREADY_RESOLVED', 'SHEET_SHADOW_NOT_RESOLVABLE', 'SHEET_SHADOW_RESOLUTION_DISABLED'])

export function SheetDetectedReview() {
  const [findings, setFindings] = useState<Finding[] | null>(null)
  const [selected, setSelected] = useState('')
  const [receipts, setReceipts] = useState<Record<string, Receipt>>({})
  const [busy, setBusy] = useState(false)
  const [savingDecision, setSavingDecision] = useState(false)
  const [problem, setProblem] = useState('')
  const task = useRef<AbortController | null>(null)
  useEffect(() => () => task.current?.abort(), [])

  async function load(file: File) {
    task.current?.abort()
    setFindings(null)
    setReceipts({})
    setSelected('')
    setProblem('')
    if (file.size === 0 || file.size > maxFileBytes) {
      setBusy(false)
      setProblem('Выберите JSON-файл выборки размером до 2 МБ.')
      return
    }
    const controller = new AbortController()
    task.current = controller
    setBusy(true)
    try {
      const sample = parseDetectedSample(await file.text())
      if (controller.signal.aborted) return
      const comparison = await api<Comparison>(route + '/projection/compare', {
        method: 'POST', body: JSON.stringify(sample),
        signal: AbortSignal.any([controller.signal, AbortSignal.timeout(25000)]),
      })
      if (controller.signal.aborted) return
      const result = findEdits(sample, comparison)
      setFindings(result)
      setSelected(result[0]?.key ?? '')
    } catch (error) {
      if (!controller.signal.aborted) setProblem(error instanceof Error && error.message.startsWith('Неверный файл')
        ? error.message : 'Не удалось сверить выборку Google Таблиц.')
    } finally {
      if (!controller.signal.aborted) setBusy(false)
    }
  }

  const current = findings?.find(item => item.key === selected)
  const stale = current && findings?.some(item => item.recordId === current.recordId && !!receipts[item.key]
    && receipts[item.key].versionAfter > current.version)

  return <section className="sheet-detected-review" aria-labelledby="sheet-detected-heading">
    <h3 id="sheet-detected-heading">Правки без события</h3>
    <p>Загрузите свежую JSON-выборку утверждённого диапазона стенда.</p>
    <label>Файл выборки Google Таблиц
      <input type="file" accept=".json,application/json" disabled={savingDecision} onChange={event => {
        const file = event.currentTarget.files?.[0]
        event.currentTarget.value = ''
        if (file) void load(file)
      }} />
    </label>
    {busy && <p role="status">Сверяем выборку…</p>}
    {problem && <p role="alert" className="alert error">{problem}</p>}
    {findings?.length === 0 && <p role="status">Правок без события в выборке нет.</p>}
    {current && <>
      <label>Расхождение
        <select value={selected} disabled={savingDecision} onChange={event => setSelected(event.target.value)}>
          {findings?.map(item => <option key={item.key} value={item.key}>
            Строка {item.row} · {correctionFor(item)?.label ?? item.fieldCode}{receipts[item.key] ? ' · решение сохранено' : ''}
          </option>)}
        </select>
      </label>
      <DetectedDecision key={current.key} finding={current} stale={!!stale && !receipts[current.key]}
        receipt={receipts[current.key]} onSaving={setSavingDecision}
        onReceipt={receipt => setReceipts(values => ({ ...values, [current.key]: receipt }))} />
    </>}
  </section>
}

function DetectedDecision({ finding, receipt, stale, onReceipt, onSaving }: {
  finding: Finding; receipt?: Receipt; stale: boolean; onReceipt: (receipt: Receipt) => void
  onSaving: (saving: boolean) => void
}) {
  const [busy, setBusy] = useState(false)
  const [changed, setChanged] = useState(false)
  const [problem, setProblem] = useState('')
  const [retry, setRetry] = useState<Request | null>(null)
  const task = useRef<AbortController | null>(null)
  useEffect(() => () => task.current?.abort(), [])
  const correction = correctionFor(finding)
  const locked = stale || changed

  async function submit(request: Request) {
    if (task.current || receipt || locked) return
    const controller = new AbortController()
    task.current = controller
    setBusy(true)
    onSaving(true)
    setProblem('')
    try {
      const result = await api<Receipt>(route + '/detected-resolution', {
        method: 'POST', body: JSON.stringify(request),
        signal: AbortSignal.any([controller.signal, AbortSignal.timeout(30000)]),
      })
      if (!controller.signal.aborted) onReceipt(result)
    } catch (error) {
      if (controller.signal.aborted) return
      if (isProblem(error) && (changedCodes.has(String(error.code)) || error.status === 409)) {
        setChanged(true)
        setRetry(null)
      } else if (isProblem(error) && error.status === 422 && typeof error.detail === 'string') {
        setRetry(null)
        setProblem(error.detail)
      } else {
        setRetry(request)
        setProblem('Сохранение не подтверждено. Можно повторить тот же запрос.')
      }
    } finally {
      if (!controller.signal.aborted) {
        setBusy(false)
        onSaving(false)
      }
      task.current = null
    }
  }

  function decide(choice: Choice, reason: string, raw: string | null) {
    const { workbookId, tabId, row, recordId, fieldCode, observed, version } = finding
    const decision: Request['decision'] = { choice, reason, expectedVersion: version }
    if (choice === 'USE_CORRECTED' && correction) {
      try {
        decision.correctedValue = convertCorrection(correction.kind, raw)
      } catch (error) {
        setProblem((error as Error).message)
        return
      }
    }
    void submit({ workbookId, tabId, row, recordId, fieldCode, observed, decision })
  }

  return <div>
    <dl className="health-facts">
      <div><dt>Запись</dt><dd>{finding.recordId}</dd></div>
      <div><dt>Ячейка</dt><dd>Лист {finding.tabId}, строка {finding.row} · {finding.fieldCode}</dd></div>
      <div><dt>Версия при сверке</dt><dd>{finding.version}</dd></div>
    </dl>
    <div className="sheet-conflict-values">
      <div><h3>В таблице</h3><ExactValue value={finding.observed?.stringValue ?? ''} /></div>
      <div><h3>В приложении при сверке</h3><ExactValue value={finding.current === null ? '' : String(finding.current)} /></div>
    </div>
    {receipt ? <p role="status">Решение сохранено. Запись истории <code>{receipt.historyEventId}</code></p>
      : finding.choices.length > 0
        ? <SheetConflictDecisionEditor choices={finding.choices} correction={correction}
          busy={busy} locked={locked || retry !== null} onDecision={decide} />
        : <p>Разрешение правок без события отключено.</p>}
    {locked && <p role="alert">Данные изменились. Загрузите свежую выборку и повторите сверку.</p>}
    {problem && !receipt && <p role="alert" className="alert error">{problem}</p>}
    {retry && !receipt && !locked && <button type="button" className="secondary" disabled={busy}
      onClick={() => void submit(retry)}>Повторить сохранение решения</button>}
  </div>
}

function isProblem(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null
}

function findEdits(sample: Sample, comparison: Comparison): Finding[] {
  const invalid = () => new Error('Неверный ответ сверки.')
  if (comparison.tabId !== sample.tabId || comparison.rows.length !== sample.rows.length
      || !['UUTE', 'ISSUE'].includes(comparison.targetKind)) throw invalid()
  const found: Finding[] = []
  for (const [index, compared] of comparison.rows.entries()) {
    const row = sample.rows[index]
    if (compared.row !== row.row || compared.recordId !== row.recordId || compared.sheetVersion !== row.version) throw invalid()
    if (compared.state !== 'VERSION_MATCH' || row.recordId === null || row.version === null) continue
    if (compared.applicationVersion !== row.version) throw invalid()
    for (const fieldCode of sample.fieldCodes) {
      const cell = compared.cells[fieldCode]
      if (cell?.editEvidence !== 'UNEXPLAINED_EDIT') continue
      const observed = row.cells[fieldCode]
      const same = observed === null ? cell.observed === null
        : 'stringValue' in observed && cell.observed !== null
          && 'stringValue' in cell.observed && observed.stringValue === cell.observed.stringValue
      if (!same || cell.state !== 'DIFFERENT' || observed !== null && !('stringValue' in observed)) throw invalid()
      found.push({ key: JSON.stringify([row.row, fieldCode]), workbookId: sample.workbookId, tabId: sample.tabId,
        targetKind: comparison.targetKind, row: row.row, recordId: row.recordId, fieldCode,
        observed, version: row.version, current: cell.expected, choices: cell.resolutionChoices ?? [] })
    }
  }
  return found
}
