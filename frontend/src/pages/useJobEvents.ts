import { useEffect, useMemo, useState } from 'react'
import { sessionChangedEvent, type JobEventHint } from '../api/client'

/** Events invalidate API reads; reconnect always resyncs, with polling retained by callers. */
export function useJobEvents(scope: string, invalidate: () => void, enabled = true) {
  const key = useMemo(() => Symbol(`${scope}:${enabled}`), [scope, enabled])
  const [connection, setConnection] = useState<{ key: symbol; connected: boolean } | null>(null)
  useEffect(() => {
    if (!enabled || typeof EventSource === 'undefined') return
    let active = true
    let source: EventSource | null = null
    let retry: ReturnType<typeof setTimeout> | undefined
    let refresh: ReturnType<typeof setTimeout> | undefined
    let delay = 2000
    let stopped = false
    function reconnect() {
      if (!active || stopped) return
      source = new EventSource(`/api/v1/events?scope=${encodeURIComponent(scope)}`)
      const current = source
      current.onopen = () => {
        if (!active || source !== current) return
        delay = 2000; setConnection({ key, connected: true })
      }
      current.addEventListener('jobs-changed', event => {
        if (!active || source !== current) return
        try {
          const hint = JSON.parse((event as MessageEvent).data) as JobEventHint
          if (hint.type !== 'READING_EXPORT' || hint.scope !== scope || typeof hint.revision !== 'string' || !/^[0-9]+$/.test(hint.revision)) return
          // Coalesce redundant hints without allowing a continuous burst to postpone refresh.
          if (!refresh) refresh = setTimeout(() => { refresh = undefined; if (active) invalidate() }, 100)
        } catch { /* Ignore malformed hints; periodic API refresh remains authoritative. */ }
      })
      current.addEventListener('access-revoked', () => {
        if (!active || source !== current) return
        stopped = true; current.close(); source = null; setConnection({ key, connected: false })
        if (refresh) { clearTimeout(refresh); refresh = undefined }
        invalidate()
        window.dispatchEvent(new Event(sessionChangedEvent))
      })
      current.onerror = () => {
        if (!active || source !== current || stopped) return
        current.close(); source = null; setConnection({ key, connected: false })
        retry = setTimeout(reconnect, delay); delay = Math.min(30000, delay * 2)
      }
    }
    reconnect()
    return () => { active = false; source?.close(); clearTimeout(retry); clearTimeout(refresh) }
  }, [scope, key, invalidate, enabled])
  return enabled && connection?.key === key && connection.connected
}
