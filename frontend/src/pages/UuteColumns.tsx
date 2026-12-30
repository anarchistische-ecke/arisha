import type { ReactNode } from 'react'
import type { IssueRollup, UutePage } from '../api/client'
import { IssueRollupBadge } from './IssueRollup'
import { frozenUuteColumns } from './inventoryLayoutModel'

type Row = UutePage['items'][number]
const positions = frozenUuteColumns.map((_, index) => 44 + frozenUuteColumns.slice(0, index).reduce((sum, [, , width]) => sum + width, 0))
export function UuteIdentityHeaders() {
  return <>{frozenUuteColumns.map(([id, label], index) => <th key={id} className={`frozen-column ${id === 'identity' ? 'identity-column' : ''}`}
    data-frozen-end={index === frozenUuteColumns.length - 1 || undefined} style={{ left: positions[index] }}>{label}</th>)}</>
}
export function UuteIdentityCells({ row, onOpen, issueRollup, issuesLoading, onOpenIssues }: { row: Row; onOpen: () => void; issueRollup?: IssueRollup; issuesLoading?: boolean; onOpenIssues?: () => void }) {
  const values: Record<string, ReactNode> = { ordinal: row.legacyOrdinal ?? '—', zhes: row.zhes ?? '—', rso: row.rso ?? '—',
    identity: <><button className="registry-open" onClick={event => { event.stopPropagation(); onOpen() }} aria-label={`Открыть карточку УУТЭ: ${row.address ?? 'Адрес не указан'}`}>
      {row.address?.replace(/^Санкт-Петербург\s*\/\s*/, '') ?? 'Адрес не указан'}</button><small title={row.id}>ID УУТЭ · …{row.id.slice(-8)}</small><IssueRollupBadge rollup={issueRollup} loading={!!issuesLoading} onOpen={onOpenIssues} /></>,
    uute: row.schemeName ?? row.nodeName }
  return <>{frozenUuteColumns.map(([id], index) => <td key={id} data-column={id} className={`frozen-column ${id === 'identity' ? 'identity-column' : ''}`}
    data-frozen-end={index === frozenUuteColumns.length - 1 || undefined} style={{ left: positions[index] }}>{values[id]}</td>)}</>
}
export function UuteReferenceCell({ row, column, issueRollup, issuesLoading }: { row: Row; column: string; issueRollup?: IssueRollup; issuesLoading?: boolean }) {
  const reference = row.reference
  const values: Record<string, ReactNode> = {
    operationalState: row.operationalStateLabel, readiness: row.readinessLabel, communicationState: row.communicationStateLabel,
    calculatorNumber: reference?.rawCalculatorNumber, calculatorType: reference?.calculatorTypeText, siCode: reference?.siCode,
    contractNumber: reference?.contractNumber, settlementCenter: reference?.settlementCenter,
    rawSheetAddress: reference?.rawSheetAddress, gupTekAddress: reference?.gupTekAddress, twoKAddress: reference?.twoKAddress,
    twoKHeatCenterType: reference?.twoKHeatCenterType, eircErpAddress: reference?.eircErpAddress,
    node: <><strong>{row.nodeName}</strong><small>Node {row.vzljotNodeId}</small></>,
    scheme: row.schemeName ? <><strong>{row.schemeName}</strong><small>MeasureScheme {row.vzljotMeasureSchemeId}</small></> : null,
    deviceCount: <span className="number-chip">{row.deviceCount}</span>,
    reviewState: <span className={`review-badge ${row.reviewState === 'REVIEWED' ? 'reviewed' : 'ambiguous'}`}>
      {row.reviewState === 'REVIEWED' ? '✓ Проверено' : '? Неоднозначно'}</span>,
    mappingSource: row.mappingSource, reviewedAt: dateTime(row.reviewedAt), sourceUpdatedAt: dateTime(row.sourceUpdatedAt),
    sheetSource: reference?.sourceSheetName ? <>{reference.sourceSheetName}<small>Строка {reference.sourceRowNumber ?? '—'}</small></> : null,
    version: row.version,
    issueFaultSummary: issueRollup?.faultSummary, issueRequiredAction: issueRollup?.requiredAction,
    issueVerificationResult: issueRollup?.verificationResult, issueMaterialNeed: issueRollup?.materialNeed,
    issueRequiredEquipment: issueRollup?.requiredEquipment, issueProcurementStatus: issueRollup?.procurementStatus,
    issueWorkDateSummary: issueRollup?.workDateSummary,
  }
  return <td data-column={column} className={column.startsWith('issue') ? 'issue-rollup-text' : undefined} title={column.startsWith('issue') ? 'Предпросмотр до пяти открытых неисправностей; результаты также включают последнюю устранённую. Полные сведения — в карточках неисправностей.' : undefined}>{column.startsWith('issue') && !issueRollup ? issuesLoading ? 'Загрузка…' : 'Недоступно' : values[column] ?? '—'}</td>
}
function dateTime(value?: string | null) { return value ? new Intl.DateTimeFormat('ru-RU', { dateStyle: 'short', timeStyle: 'short' }).format(new Date(value)) : null }
