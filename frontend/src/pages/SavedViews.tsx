import { useEffect, useRef, useState } from 'react'
import { api, type SavedView, type SavedViewSettings } from '../api/client'

export function SavedViews({ resourceType, configuration, onApply, canApplyDefault }: {
  resourceType: 'UUTES' | 'DEVICES'; configuration: SavedViewSettings; onApply: (settings: SavedViewSettings) => void;
  canApplyDefault?: () => boolean;
}) {
  const [views, setViews] = useState<SavedView[]>([])
  const [selectedId, setSelectedId] = useState('')
  const [name, setName] = useState('')
  const [isDefault, setIsDefault] = useState(false)
  const [loading, setLoading] = useState(true)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [notice, setNotice] = useState('')
  const [revision, setRevision] = useState(0)
  const active = useRef(false)
  const defaultAttempted = useRef(false)
  const handlers = useRef({ onApply, canApplyDefault, selectedId })
  useEffect(() => { handlers.current = { onApply, canApplyDefault, selectedId } }, [onApply, canApplyDefault, selectedId])
  const selected = views.find(view => view.id === selectedId)
  useEffect(() => {
    active.current = true
    return () => { active.current = false }
  }, [])
  useEffect(() => {
    const controller = new AbortController()
    let current = true
    const timeout = setTimeout(() => controller.abort(), 15000)
    api<SavedView[]>(`/saved-views?resourceType=${resourceType}`, { signal: controller.signal })
      .then(data => {
        if (!current || controller.signal.aborted) return
        setViews(data)
        const selected = data.find(view => view.id === handlers.current.selectedId)
        if (selected) setIsDefault(selected.isDefault)
        if (!defaultAttempted.current) {
          defaultAttempted.current = true
          const initial = data.find(view => view.isDefault)
          if (initial && handlers.current.canApplyDefault?.()) {
            setSelectedId(initial.id); setName(initial.name); setIsDefault(true)
            handlers.current.onApply(initial.configuration)
            setNotice('Применено представление по умолчанию.')
          }
        }
      })
      .catch(() => { if (current) setError('Не удалось загрузить представления. Обновите список.') })
      .finally(() => { clearTimeout(timeout); if (current) setLoading(false) })
    return () => { current = false; clearTimeout(timeout); controller.abort() }
  }, [resourceType, revision])

  function refresh() { defaultAttempted.current = true; setLoading(true); setError(null); setRevision(value => value + 1) }
  async function mutate(action: 'create' | 'update' | 'delete') {
    if (action !== 'create' && !selected) return
    setBusy(true); setError(null); setNotice('')
    const controller = new AbortController()
    const timeout = setTimeout(() => controller.abort(), 15000)
    try {
      if (action === 'delete') {
        await api(`/saved-views/${selected!.id}?version=${selected!.version}`, { method: 'DELETE', signal: controller.signal })
        if (active.current) { setViews(items => items.filter(item => item.id !== selected!.id)); setSelectedId(''); setName(''); setIsDefault(false); setNotice('Представление удалено.') }
      } else {
        const saved = await api<SavedView>(action === 'create' ? '/saved-views' : `/saved-views/${selected!.id}`, {
          method: action === 'create' ? 'POST' : 'PUT', signal: controller.signal,
          body: JSON.stringify({ name: name.trim(), resourceType, configuration, isDefault, ...(action === 'update' ? { version: selected!.version } : {}) }),
        })
        if (active.current) {
          setViews(items => [...items.filter(item => item.id !== saved.id), saved].sort((a, b) => a.name.localeCompare(b.name, 'ru')))
          setSelectedId(saved.id); setName(saved.name); setIsDefault(saved.isDefault); setNotice('Представление сохранено.')
          if (saved.isDefault) refresh() // Also reload versions of any displaced default.
        }
      }
    } catch (problem) {
      if (active.current) setError(problem && typeof problem === 'object' && 'detail' in problem && typeof problem.detail === 'string'
        ? problem.detail : 'Результат запроса неизвестен. Обновите список перед повторной попыткой.')
    } finally { clearTimeout(timeout); if (active.current) setBusy(false) }
  }

  return <section className="saved-views" aria-label="Личные представления">
    <div className="saved-view-controls">
      <label className="compact-label">Личное представление<select disabled={loading || busy} value={selectedId} onChange={event => {
        const id = event.target.value; const view = views.find(view => view.id === id)
        setSelectedId(id); setName(view?.name ?? ''); setIsDefault(view?.isDefault ?? false); setNotice('')
      }}><option value="">Новое представление</option>{views.map(view => <option key={view.id} value={view.id}>{view.name}{view.isDefault ? ' · По умолчанию' : ''}</option>)}</select></label>
      <button className="secondary" disabled={!selected || loading || busy} onClick={() => { onApply(selected!.configuration); setNotice('Поиск, фильтры и вид таблицы применены.') }}>Применить</button>
      <button className="secondary" disabled={busy} onClick={refresh}>Обновить список</button>
    </div>
    <div className="saved-view-controls">
      <label className="compact-label">Название представления<input value={name} maxLength={200} disabled={busy} onChange={event => { defaultAttempted.current = true; setName(event.target.value) }} /></label>
      <label className="default-view-toggle"><input type="checkbox" checked={isDefault} disabled={loading || busy} onChange={event => setIsDefault(event.target.checked)} />По умолчанию для этого реестра</label>
      <button className="secondary" disabled={loading || busy || !name.trim()} onClick={() => void mutate('create')}>Сохранить как новое</button>
      <button className="secondary" disabled={loading || busy || !selected || !name.trim()} onClick={() => void mutate('update')}>Обновить выбранное</button>
      <button className="text-button" disabled={loading || busy || !selected} onClick={() => void mutate('delete')}>Удалить выбранное</button>
    </div>
    <p className="muted">Сохраняются применённый поиск, фильтры и вид таблицы. Представления видны только вам. По умолчанию — применять при открытии реестра.</p>
    {(loading || busy || notice) && <p role="status">{loading ? 'Загружаем представления…' : busy ? 'Сохраняем изменения…' : notice}</p>}
    {error && <div className="alert error" role="alert">{error}</div>}
  </section>
}
