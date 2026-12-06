import { useEffect, useRef, useState } from 'react'
import { api, type InventorySearchResults } from '../api/client'
import { WorkspaceIcon } from '../components/WorkspaceIcon'
import { healthTime } from './integrationHealthModel'

export type SearchTarget = { kind: 'ADDRESS' | 'UUTE' | 'DEVICE' | 'ISSUE'; id: string }
const labels = { ADDRESS: 'Адреса', UUTE: 'Проверенные УУТЭ', DEVICE: 'Приборы', ISSUE: 'Неисправности' }

export function GlobalSearch({ onOpen }: { onOpen: (target: SearchTarget) => void }) {
  const input = useRef<HTMLInputElement>(null)
  const root = useRef<HTMLDivElement>(null)
  const [query, setQuery] = useState('')
  const [open, setOpen] = useState(false)
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<{ key: string; data?: InventorySearchResults; error?: string } | null>(null)
  const q = query.trim()
  const key = `${q}#${revision}`
  const valid = q.length > 0 && q.length <= 120
  const current = result?.key === key ? result : null

  useEffect(() => {
    const keyboard = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault(); input.current?.focus(); setOpen(true)
      }
    }
    const outside = (event: PointerEvent) => {
      if (!root.current?.contains(event.target as Node)) setOpen(false)
    }
    window.addEventListener('keydown', keyboard)
    document.addEventListener('pointerdown', outside)
    return () => { window.removeEventListener('keydown', keyboard); document.removeEventListener('pointerdown', outside) }
  }, [])

  useEffect(() => {
    if (!open || !valid) return
    const controller = new AbortController()
    let active = true
    let timeout: ReturnType<typeof setTimeout> | undefined
    const debounce = setTimeout(() => {
      timeout = setTimeout(() => controller.abort(), 10000)
      api<InventorySearchResults>(`/search?${new URLSearchParams({ q, limit: '5' })}`, { signal: controller.signal })
        .then(data => { if (active && !controller.signal.aborted) setResult({ key, data }) })
        .catch(() => { if (active) setResult({ key, error: 'Поиск недоступен. Повторите запрос.' }) })
        .finally(() => clearTimeout(timeout))
    }, 250)
    return () => { active = false; clearTimeout(debounce); clearTimeout(timeout); controller.abort() }
  }, [q, key, open, valid])

  function close() { input.current?.focus(); setOpen(false) }
  return <div className="global-search-container" ref={root} onKeyDown={event => {
    if (event.key === 'Escape' && open) { event.preventDefault(); event.stopPropagation(); close() }
  }}>
    <form className="global-search" role="search" onSubmit={event => { event.preventDefault(); setOpen(true); setRevision(value => value + 1) }}>
      <span aria-hidden="true"><WorkspaceIcon name="search" /></span>
      <label className="sr-only" htmlFor="global-search-input">Глобальный поиск</label>
      <input id="global-search-input" ref={input} value={query} maxLength={120} autoComplete="off"
        aria-controls={open ? 'global-search-results' : undefined}
        onFocus={() => setOpen(true)} onChange={event => { setQuery(event.target.value); setOpen(true) }}
        placeholder="Адрес, прибор или INC" />
      <kbd title="Ctrl+K / ⌘K">Ctrl / ⌘ K</kbd>
    </form>
    {open && <section id="global-search-results" className="global-search-results panel" aria-label="Результаты глобального поиска">
      <div className="panel-heading"><strong>Поиск в сохранённом реестре</strong><button className="close-button" onClick={close} aria-label="Закрыть поиск">×</button></div>
      {!valid ? <p role="status">Введите название, серийный номер, INC или ID.</p>
        : !current ? <p role="status">Ищем…</p>
        : current.error ? <p role="alert">{current.error} <button className="secondary" onClick={() => setRevision(value => value + 1)}>Повторить поиск</button></p>
        : current.data && <>
          <p role="status">Найдено в показанных группах: {current.data.groups.reduce((count, group) => count + group.items.length, 0)}</p>
          {current.data.groups.every(group => group.items.length === 0) && <p className="muted">Совпадений нет.</p>}
          {current.data.groups.filter(group => group.items.length > 0).map(group => <section key={group.kind} aria-label={labels[group.kind]}>
            <h2>{labels[group.kind]}</h2>
            <ul>{group.items.map(item => <li key={item.id}>
              <button className="global-search-match" onClick={() => { setOpen(false); onOpen({ kind: group.kind, id: item.id }) }}>
                <strong>{item.title}</strong><span>{item.subtitle}</span>
                <small>{item.synthetic && 'Учебные данные · '}{group.kind === 'ISSUE' ? 'Изменено' : 'Наблюдение'}: {healthTime(item.observedAt)}</small>
              </button>
            </li>)}</ul>
            {group.hasMore && <p className="muted">Показаны первые 5 совпадений. Уточните запрос.</p>}
          </section>)}
        </>}
    </section>}
  </div>
}
