import { useEffect, useState } from 'react'

/** A fresh readiness observation, retried even after a timeout or outage. */
export function useServiceAvailability() {
  const [available, setAvailable] = useState<boolean | null>(null)
  useEffect(() => {
    let disposed = false
    let next: ReturnType<typeof setTimeout>
    let controller: AbortController
    const check = async () => {
      controller = new AbortController()
      const timeout = setTimeout(() => { controller.abort(); if (!disposed) setAvailable(false) }, 8000)
      try {
        const response = await fetch('/actuator/health/readiness', { signal: controller.signal, cache: 'no-store' })
        const health = await response.json()
        if (!disposed && !controller.signal.aborted) setAvailable(response.ok && health.status === 'UP')
      } catch {
        if (!disposed) setAvailable(false)
      } finally {
        clearTimeout(timeout)
        if (!disposed) next = setTimeout(check, 30000)
      }
    }
    void check()
    return () => { disposed = true; clearTimeout(next); controller.abort() }
  }, [])
  return available
}
