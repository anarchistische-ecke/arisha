import { useCallback, useEffect, useState } from 'react'
import { api } from '../api/client'

export function useInventoryPage<T extends { nextCursor?: string | null }>(path: string) {
  const [navigation, setNavigation] = useState({ path, cursors: [''] })
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<{ key: string; data?: T; error?: string } | null>(null)
  if (navigation.path !== path) {
    setNavigation({ path, cursors: [''] })
    setRevision(value => value + 1)
  }
  // Reset before rendering a changed filter; no request can combine new filters
  // with an old cursor, even for a single frame.
  const cursors = navigation.path === path ? navigation.cursors : ['']
  const cursor = cursors[cursors.length - 1]
  const url = `${path}${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ''}`
  const key = `${url}#${revision}`
  useEffect(() => {
    const controller = new AbortController()
    const timeout = setTimeout(() => controller.abort(), 15000)
    let active = true
    api<T>(url, { signal: controller.signal }).then(data => {
      if (active && !controller.signal.aborted) setResult({ key, data })
    }).catch(() => {
      if (active) setResult({ key, error: 'Не удалось загрузить страницу. Повторите запрос.' })
    }).finally(() => clearTimeout(timeout))
    return () => { active = false; clearTimeout(timeout); controller.abort() }
  }, [url, key])
  const retry = useCallback(() => setRevision(value => value + 1), [])
  const current = result?.key === key ? result : null
  return {
    data: current?.data ?? null, error: current?.error, loading: !current,
    page: cursors.length,
    next: () => { if (current?.data?.nextCursor) setNavigation({ path, cursors: [...cursors, current.data.nextCursor] }) },
    previous: () => { if (cursors.length > 1) setNavigation({ path, cursors: cursors.slice(0, -1) }) },
    retry,
    reset: () => { setNavigation({ path, cursors: [''] }); setRevision(value => value + 1) },
  }
}

export function useInventoryDetail<T>(resource: string, initialId?: string) {
  const [id, setId] = useState<string | null>(initialId ?? null)
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<{ key: string; data?: T; error?: string } | null>(null)
  const key = `${resource}/${id}#${revision}`
  useEffect(() => {
    if (!id) return
    let active = true
    const controller = new AbortController()
    const timeout = setTimeout(() => controller.abort(), 15000)
    api<T>(`${resource}/${encodeURIComponent(id)}`, { signal: controller.signal }).then(data => {
      if (active && !controller.signal.aborted) setResult({ key, data })
    }).catch(() => {
      if (active) setResult({ key, error: 'Не удалось загрузить карточку. Повторите запрос.' })
    }).finally(() => clearTimeout(timeout))
    return () => { active = false; clearTimeout(timeout); controller.abort() }
  }, [resource, id, key])
  const current = id && result?.key === key ? result : null
  return { id, data: current?.data ?? null, error: current?.error, loading: !!id && !current,
    select: (nextId: string) => { setId(nextId); setRevision(value => value + 1) },
    close: () => setId(null), retry: () => setRevision(value => value + 1) }
}
