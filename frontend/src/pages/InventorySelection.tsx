import { useEffect, useRef } from 'react'
import { MAX_INVENTORY_SELECTION, type InventorySelection, type SelectedRecord } from './useInventorySelection'

export function PageSelection({ selection, records, loading }: { selection: InventorySelection; records: SelectedRecord[]; loading: boolean }) {
  const checkbox = useRef<HTMLInputElement>(null)
  const count = records.filter(record => selection.items.has(record.id)).length
  const all = records.length > 0 && count === records.length
  const mixed = count > 0 && !all
  const exceedsLimit = selection.items.size + records.length - count > MAX_INVENTORY_SELECTION
  useEffect(() => { if (checkbox.current) checkbox.current.indeterminate = mixed }, [mixed])
  return <input ref={checkbox} type="checkbox" checked={all} aria-label="Выбрать все на этой странице"
    disabled={loading || records.length === 0 || (!all && exceedsLimit)}
    title={exceedsLimit ? `Не более ${MAX_INVENTORY_SELECTION} записей; выбирайте оставшиеся по одной` : 'Только записи текущей страницы'}
    onChange={() => selection.togglePage(records)} />
}

export function RecordSelection({ selection, record }: { selection: InventorySelection; record: SelectedRecord }) {
  const checked = selection.items.has(record.id)
  return <input type="checkbox" checked={checked} aria-label={`Выбрать: ${record.label}`}
    disabled={!checked && selection.items.size >= MAX_INVENTORY_SELECTION}
    onClick={event => event.stopPropagation()} onChange={() => selection.toggle(record)} />
}

export function SelectionReview({ selection, visibleIds, onOpen }: { selection: InventorySelection; visibleIds: string[]; onOpen: (id: string) => void }) {
  if (selection.items.size === 0) return <p className="selection-hint" role="status">Ничего не выбрано. Выбор сохраняется между страницами · до {MAX_INVENTORY_SELECTION} записей.</p>
  const onPage = visibleIds.filter(id => selection.items.has(id)).length
  return <section className="selection-review" aria-label="Выбранные записи">
    <div className="selection-actions">
      <span role="status">Выбрано: {selection.items.size} из {MAX_INVENTORY_SELECTION} · На текущей странице: {onPage}</span>
      <button className="secondary" onClick={selection.clear}>Снять весь выбор</button>
    </div>
    <details><summary>Просмотреть выбранные записи ({selection.items.size})</summary>
      <p className="muted">Названия сохранены при выборе. Откройте карточку для актуальных сведений.</p>
      <ul>{Array.from(selection.items.values()).map(record => <li key={record.id}>
        <button className="registry-open" onClick={() => onOpen(record.id)} aria-label={`Открыть выбранную запись: ${record.label}`}>{record.label}</button>
        <button className="text-button" onClick={() => selection.toggle(record)} aria-label={`Снять выбор: ${record.label}`}>Снять выбор</button>
      </li>)}</ul>
    </details>
  </section>
}
