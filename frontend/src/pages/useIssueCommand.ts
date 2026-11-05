import { useEffect, useRef, useState } from 'react'
import { api, type Problem } from '../api/client'

/** A lost response must retry the identical command/key before the draft can change. */
export function useIssueCommand<T>(path: string, method: 'POST' | 'PATCH', saved: (result: T) => void) {
  const [busy, setBusy] = useState(false)
  const [uncertain, setUncertain] = useState(false)
  const [problem, setProblem] = useState<Partial<Problem> | null>(null)
  const attempt = useRef<{ body: string; key: string } | null>(null)
  const controller = useRef<AbortController | null>(null)
  useEffect(() => () => controller.current?.abort(), [])
  async function run(body: unknown) {
    if (controller.current) return
    const serialized = JSON.stringify(body)
    if (uncertain && attempt.current?.body !== serialized) { setProblem({ detail: 'Сначала повторите отправку исходной команды, чтобы узнать результат.' }); return }
    if (attempt.current?.body !== serialized) attempt.current = { body: serialized, key: crypto.randomUUID() }
    const request = new AbortController(); controller.current = request
    const timeout = setTimeout(() => request.abort(), 20000)
    setBusy(true); setProblem(null)
    try {
      const result = await api<T>(path, { method, body: attempt.current.body, headers: { 'Idempotency-Key': attempt.current.key }, signal: request.signal })
      setUncertain(false); attempt.current = null; saved(result)
    } catch (error) {
      const failure = error as Partial<Problem>
      const unknown = !failure.status || failure.status >= 500 || failure.status === 408
      setUncertain(unknown)
      setProblem(unknown ? { ...failure, detail: 'Ответ не получен. Команда могла сохраниться. Повторите отправку: используется тот же ключ, запись не будет создана повторно.' } : failure)
    } finally { clearTimeout(timeout); controller.current = null; setBusy(false) }
  }
  return { busy, uncertain, problem, run }
}
