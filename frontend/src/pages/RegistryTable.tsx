import { useImperativeHandle, useLayoutEffect, useRef, type CSSProperties, type KeyboardEvent, type ReactNode, type Ref, type RefObject } from 'react'

export type RegistryTableHandle = { capture: () => void; restore: (options?: { afterDialog?: boolean }) => void }
type Position = { id: string; column: string; index: number }
export type RegistryReturnContext = { position: Position | null; opener: HTMLElement | null; left: number; top: number; x: number; y: number }

// Keep native table semantics and native controls; only plain cells use the
// spreadsheet keys. Tab still reaches every checkbox and explicit open action.
export function RegistryTable({ children, label, style, density, className = '', onOpen, onToggle, ref, returnContextRef }: {
  children: ReactNode; label: string; style: CSSProperties; density: string; className?: string
  onOpen: (id: string) => void; onToggle: (id: string) => void; ref: Ref<RegistryTableHandle>
  returnContextRef?: RefObject<RegistryReturnContext | null>
}) {
  const viewport = useRef<HTMLDivElement>(null)
  const active = useRef<Position | null>(null)
  const fallbackReturnContext = useRef<RegistryReturnContext | null>(null)
  const returnContext = returnContextRef ?? fallbackReturnContext
  const restorePending = useRef<'layout' | 'after-dialog' | null>(null)
  function cells() { return Array.from(viewport.current?.querySelectorAll<HTMLTableCellElement>('tbody tr[data-record-id] td') ?? []) }
  function position(cell: HTMLTableCellElement): Position {
    return { id: cell.parentElement!.dataset.recordId!, column: cell.dataset.column ?? String(cell.cellIndex), index: cell.cellIndex }
  }
  function find(value: Position | null) {
    const row = Array.from(viewport.current?.querySelectorAll<HTMLTableRowElement>('tbody tr[data-record-id]') ?? []).find(row => row.dataset.recordId === value?.id)
    return row ? Array.from(row.cells).find(cell => (cell.dataset.column ?? String(cell.cellIndex)) === value?.column) ?? row.cells[Math.min(value!.index, row.cells.length - 1)] : null
  }
  function remember(cell: HTMLTableCellElement) {
    active.current = position(cell)
    cells().forEach(item => { item.tabIndex = item === cell ? 0 : -1 })
  }
  function focus(cell: HTMLTableCellElement) {
    remember(cell)
    cell.focus({ preventScroll: true })
    const container = viewport.current!
    const bounds = container.getBoundingClientRect()
    const rect = cell.getBoundingClientRect()
    const frozen = Array.from(container.querySelectorAll<HTMLTableCellElement>('tbody tr[data-record-id]:first-child td')).filter(item => getComputedStyle(item).position === 'sticky')
    const identity = Math.max(bounds.left, ...frozen.map(item => item.getBoundingClientRect().right)) - bounds.left
    // Horizontal scrolling must account for the frozen identity column.
    if (getComputedStyle(cell).position !== 'sticky') {
      if (rect.left < bounds.left + identity) container.scrollLeft -= bounds.left + identity - rect.left
      else if (rect.right > bounds.right) container.scrollLeft += rect.right - bounds.right
    }
    const header = container.querySelector('thead')?.getBoundingClientRect().height ?? 0
    if (rect.top < bounds.top + header) container.scrollTop -= bounds.top + header - rect.top
    else if (rect.bottom > bounds.bottom) container.scrollTop += rect.bottom - bounds.bottom
  }
  useImperativeHandle(ref, () => ({
    capture() {
      const opener = document.activeElement instanceof HTMLElement ? document.activeElement : null
      const cell = opener?.closest<HTMLTableCellElement>('td')
      returnContext.current = { position: cell && viewport.current?.contains(cell) ? position(cell) : null,
        opener, left: viewport.current?.scrollLeft ?? 0, top: viewport.current?.scrollTop ?? 0, x: window.scrollX, y: window.scrollY }
    },
    restore(options) { restorePending.current = options?.afterDialog ? 'after-dialog' : 'layout' },
  }))
  useLayoutEffect(() => {
    const all = cells()
    const current = find(active.current) ?? all.find(cell => cell.dataset.column === 'identity') ?? all[0]
    if (current) remember(current)
    const restoreMode = restorePending.current
    if (!restoreMode) return
    restorePending.current = null
    const container = viewport.current
    const context = returnContext.current
    if (!context || !container) return
    function restorePosition() {
      if (!container || !context || viewport.current !== container || returnContext.current !== context) return
      container.scrollLeft = context.left
      container.scrollTop = context.top
      const target = find(context.position) ?? (context.opener?.isConnected ? context.opener : container)
      if (target instanceof HTMLTableCellElement) remember(target)
      target.focus({ preventScroll: true })
      // Reading details temporarily hide the table; restore the document position
      // after it is visible again. Dialogs already preserve the document scroll.
      if (window.scrollX !== context.x || window.scrollY !== context.y) window.scrollTo(context.x, context.y)
    }
    // A native modal can still be closing while its siblings run layout effects.
    if (restoreMode === 'after-dialog') requestAnimationFrame(restorePosition)
    else restorePosition()
  })
  function keyboard(event: KeyboardEvent<HTMLTableElement>) {
    if (!(event.target instanceof HTMLTableCellElement) || event.altKey || event.metaKey || event.shiftKey) return
    const cell = event.target
    const row = cell.parentElement as HTMLTableRowElement
    if (!row.dataset.recordId) return
    const rows = Array.from(viewport.current!.querySelectorAll<HTMLTableRowElement>('tbody tr[data-record-id]'))
    let rowIndex = rows.indexOf(row)
    let column = cell.cellIndex
    const pageSize = Math.max(1, Math.floor((viewport.current!.clientHeight - (viewport.current!.querySelector('thead')?.clientHeight ?? 0)) / Math.max(1, row.getBoundingClientRect().height)))
    switch (event.key) {
      case 'ArrowUp': rowIndex--; break
      case 'ArrowDown': rowIndex++; break
      case 'ArrowLeft': column--; break
      case 'ArrowRight': column++; break
      case 'PageUp': rowIndex -= pageSize; break
      case 'PageDown': rowIndex += pageSize; break
      case 'Home': column = 0; if (event.ctrlKey) rowIndex = 0; break
      case 'End': column = row.cells.length - 1; if (event.ctrlKey) rowIndex = rows.length - 1; break
      case 'Enter': event.preventDefault(); if (!event.repeat && !event.ctrlKey) onOpen(row.dataset.recordId); return
      case ' ': event.preventDefault(); if (!event.repeat && !event.ctrlKey) onToggle(row.dataset.recordId); return
      default: return
    }
    event.preventDefault()
    const nextRow = rows[Math.max(0, Math.min(rows.length - 1, rowIndex))]
    focus(nextRow.cells[Math.max(0, Math.min(nextRow.cells.length - 1, column))])
  }
  return <div ref={viewport} className="table-scroll registry-viewport" tabIndex={-1}>
    <table className={`registry-table ${className}`} aria-label={label} aria-description="Стрелки — переход между ячейками; Page Up и Page Down — по видимой области текущей страницы; Enter — карточка; пробел — выбор строки. Для смены страницы используйте кнопки под таблицей."
      data-density={density} style={style} onKeyDown={keyboard}
      onFocusCapture={event => { const cell = (event.target as HTMLElement).closest<HTMLTableCellElement>('td'); if (cell?.parentElement?.dataset.recordId) remember(cell) }}
      onClickCapture={event => { const cell = (event.target as HTMLElement).closest<HTMLTableCellElement>('td'); if (cell?.parentElement?.dataset.recordId && !(event.target as HTMLElement).closest('button,input,a,select,textarea')) focus(cell) }}>
      {children}
    </table>
  </div>
}
