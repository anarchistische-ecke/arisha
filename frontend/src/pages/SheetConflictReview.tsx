import { useEffect, useState } from 'react'
import { api } from '../api/client'
import type { components } from '../api/generated'
import { SheetConflictCard } from './SheetConflictCard'
import { SheetDetectedReview } from './SheetDetectedReview'

type ConflictPage = components['schemas']['SheetShadowConflictPage']
type Result = { key: string; page: ConflictPage } | { key: string; error: string }

export function SheetConflictReview({ canResolve = false }: { canResolve?: boolean }) {
  const [open, setOpen] = useState(false)
  return <section className="panel health-panel sheet-conflict-review" aria-labelledby="sheet-conflict-heading">
    <div className="sheet-conflict-heading">
      <h2 id="sheet-conflict-heading">Конфликты Google Таблиц</h2>
      <button className="secondary" aria-expanded={open} aria-controls="sheet-conflict-journal"
        onClick={() => setOpen(value => !value)}>
        {open ? 'Закрыть журнал' : 'Открыть журнал'}
      </button>
    </div>
    <div id="sheet-conflict-journal" hidden={!open}>
      {open && <>
        <ConflictJournal canResolve={canResolve} />
        {canResolve && <SheetDetectedReview />}
      </>}
    </div>
  </section>
}

function ConflictJournal({ canResolve }: { canResolve: boolean }) {
  const [cursors, setCursors] = useState([1])
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<Result | null>(null)
  const cursor = cursors[cursors.length - 1]
  const key = `${cursor}:${revision}`
  useEffect(() => {
    const controller = new AbortController()
    const failed = 'Не удалось загрузить журнал конфликтов.'
    const timeout = setTimeout(() => {
      setResult({ key, error: failed })
      controller.abort()
    }, 15000)
    api<ConflictPage>(`/administration/sheets/shadow/conflicts?afterLogRow=${cursor}`, { signal: controller.signal })
      .then(page => {
        if (!controller.signal.aborted) setResult({ key, page })
      })
      .catch((problem: unknown) => {
        if (controller.signal.aborted) return
        const disabled = typeof problem === 'object' && problem !== null
          && 'code' in problem && problem.code === 'SHEET_SHADOW_DISABLED'
        setResult({ key, error: disabled ? 'Стенд Google Таблиц отключён.' : failed })
      })
      .finally(() => clearTimeout(timeout))
    return () => { clearTimeout(timeout); controller.abort() }
  }, [cursor, key])

  const current = result?.key === key ? result : null
  const page = current && 'page' in current ? current.page : null
  const next = page?.nextAfterLogRow ?? null
  return <>
    {!current && <p role="status">Загружаем журнал конфликтов…</p>}
    {current && 'error' in current && <p className="alert error" role="alert">{current.error}</p>}
    {page?.items.length === 0 && <p role="status">Конфликты не обнаружены.</p>}
    {page?.items.map(conflict => <SheetConflictCard key={conflict.eventId} conflict={conflict} canResolve={canResolve} />)}
    <nav className="reading-pagination" aria-label="Страницы журнала конфликтов">
      <button className="secondary" disabled={cursors.length === 1}
        onClick={() => setCursors(values => values.slice(0, -1))}>Предыдущая</button>
      <span>Страница {cursors.length}</span>
      <button className="secondary" disabled={next === null}
        onClick={() => { if (next !== null) setCursors(values => [...values, next]) }}>Следующая</button>
      <button className="secondary" disabled={!current}
        onClick={() => setRevision(value => value + 1)}>Обновить журнал</button>
    </nav>
  </>
}
