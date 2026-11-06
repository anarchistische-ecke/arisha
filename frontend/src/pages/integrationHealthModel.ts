import { useEffect, useState } from 'react'
import { api, type IntegrationStatus } from '../api/client'

export function useIntegrationStatus() {
  const [health, setHealth] = useState<IntegrationStatus | null>(null)
  const [failed, setFailed] = useState(false)
  const [revision, setRevision] = useState(0)
  useEffect(() => {
    let active = true
    let poll: ReturnType<typeof setTimeout>
    let timeout: ReturnType<typeof setTimeout>
    let controller: AbortController
    async function load() {
      controller = new AbortController()
      timeout = setTimeout(() => controller.abort(), 10000)
      try {
        const result = await api<IntegrationStatus>('/integration-health', { signal: controller.signal })
        if (active && !controller.signal.aborted) { setHealth(result); setFailed(false) }
      } catch {
        if (active) setFailed(true)
      } finally {
        clearTimeout(timeout)
        if (active) poll = setTimeout(load, 30000)
      }
    }
    void load()
    return () => { active = false; clearTimeout(poll); clearTimeout(timeout); controller.abort() }
  }, [revision])
  return { health, failed, refresh: () => setRevision(value => value + 1) }
}

export type HealthView = ReturnType<typeof useIntegrationStatus>

export function statusLabel({ health, failed }: HealthView) {
  if (failed) return 'Статус неизвестен'
  if (!health) return 'Проверяем состояние…'
  return { HEALTHY: 'Обновления работают', PILOT: 'Есть данные с ручным обновлением', DEGRADED: 'Обновления требуют внимания', UNKNOWN: 'Состояние обновления неизвестно', DISABLED: 'Интеграции отключены', STALE: 'Данные устарели', UNAVAILABLE: 'Интеграции недоступны' }[health.state]
}

export function healthTime(value?: string | null) {
  return value ? new Intl.DateTimeFormat('ru-RU', { dateStyle: 'short', timeStyle: 'medium', timeZone: 'Europe/Moscow' }).format(new Date(value)) + ' МСК' : 'Нет подтверждённых данных'
}

export function healthTone(state?: IntegrationStatus['state'], failed = false) {
  return failed || !state || state === 'UNKNOWN' ? 'warning' : state === 'UNAVAILABLE' ? 'error' : state === 'HEALTHY' ? '' : 'warning'
}
