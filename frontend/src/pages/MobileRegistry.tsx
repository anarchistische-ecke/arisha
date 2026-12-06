import type { ReactNode } from 'react'
import type { InventorySelection, SelectedRecord } from './useInventorySelection'
import { PageSelection, RecordSelection } from './InventorySelection'

type MobileRegistryEntry = {
  record: SelectedRecord
  title: string
  displayTitle?: string
  detail: ReactNode
  rollup?: ReactNode
}

type Props = {
  label: string
  records: MobileRegistryEntry[]
  selection: InventorySelection
  loading: boolean
  empty: ReactNode
  onOpen: (id: string) => void
  openLabel: string
  error?: string
  onRetry?: () => void
}

export function MobileRegistry({ label, records, selection, loading, empty, onOpen, openLabel, error, onRetry }: Props) {
  const visibleRecords = records.map(entry => entry.record)
  const hasError = !loading && !!error
  const isEmpty = !loading && !hasError && records.length === 0
  return (
    <section className="mobile-registry" aria-label={label}>
      <h2 className="mobile-registry-head">{label}</h2>
      {!loading && !hasError && !isEmpty ? (
        <div className="mobile-registry-page-selection">
          <label>
            <PageSelection selection={selection} records={visibleRecords} loading={loading} />
            <span>Выбрать все на этой странице</span>
          </label>
        </div>
      ) : null}
      {loading ? <p className="mobile-registry-loading" role="status">Загрузка…</p> : null}
      {hasError ? (
        <div className="alert error mobile-registry-error" role="alert">
          {error}
          {onRetry ? <button type="button" className="secondary" onClick={onRetry}>Повторить</button> : null}
        </div>
      ) : null}
      {isEmpty ? <div className="mobile-registry-empty">{empty}</div> : null}
      {!loading && !hasError && records.length > 0 ? (
        <ul className="mobile-registry-list">
          {records.map(({ record, title, displayTitle, detail, rollup }) => (
            <li key={record.id} className="mobile-registry-row" data-selected={selection.items.has(record.id)}>
              <div className="mobile-registry-row-title">
                <button type="button" aria-label={`${openLabel} ${title}`} onClick={() => onOpen(record.id)}>{displayTitle ?? title}</button>
              </div>
              <div className="mobile-registry-row-selection">
                <label><RecordSelection selection={selection} record={record} /></label>
              </div>
              <div className="mobile-registry-row-detail">{detail}</div>
              {rollup ? <div className="mobile-registry-row-rollup">{rollup}</div> : null}
            </li>
          ))}
        </ul>
      ) : null}
    </section>
  )
}
