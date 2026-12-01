import { useEffect, useRef, useState, type FormEvent } from 'react'
import { api } from '../api/client'
import type { components } from '../api/generated'
import { verificationProblem, type VerificationReceipt } from './verificationResultModel'

type Plan = components['schemas']['BulkVerificationExecutionPlan']
type Props = {
  plan: Plan
  expired: boolean
  onConfirmed: (receipt: VerificationReceipt) => void
  onBusy: (busy: boolean) => void
  onReceiptCheck: () => void
}

export function VerificationConfirmationForm({ plan, expired, onConfirmed, onBusy, onReceiptCheck }: Props) {
  const [available, setAvailable] = useState<boolean | null>(null)
  const [availabilityProblem, setAvailabilityProblem] = useState('')
  const [revision, setRevision] = useState(0)
  const [reason, setReason] = useState('')
  const [password, setPassword] = useState('')
  const [intent, setIntent] = useState<{ key: string; reason: string } | null>(null)
  const [problem, setProblem] = useState('')
  const [busy, setBusy] = useState(false)
  const request = useRef<AbortController | null>(null)
  const root = `/bulk-verification-jobs/${encodeURIComponent(plan.previewId)}`
  const planId = encodeURIComponent(plan.id)

  useEffect(() => {
    const controller = new AbortController()
    const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(10000)])
    void api<{ available: boolean }>(`${root}/execution-plans/${planId}/confirmation-availability`, { signal })
      .then(result => { if (!controller.signal.aborted) setAvailable(result.available) })
      .catch(error => {
        if (!controller.signal.aborted) setAvailabilityProblem(verificationProblem(error,
          'Не удалось проверить возможность подтверждения.'))
      })
    return () => controller.abort()
  }, [root, planId, revision])

  useEffect(() => () => request.current?.abort(), [])

  async function confirm(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (request.current || !password || !reason.trim() || ((!available || expired) && !intent)) return

    const controller = new AbortController()
    request.current = controller
    const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(35000)])
    const current = intent ?? { key: crypto.randomUUID(), reason: reason.trim() }

    setBusy(true)
    onBusy(true)
    setProblem('')
    setPassword('')
    let sent = false
    try {
      const authentication = await api<{ proof: string }>('/session/reauthenticate', {
        method: 'POST', signal,
        body: JSON.stringify({ password, action: `verification.bulk.confirm:${plan.id}` }),
      })
      signal.throwIfAborted()
      const body = JSON.stringify({ planId: plan.id, planSha256: plan.planSha256, reason: current.reason,
        reauthenticationProof: authentication.proof })
      setIntent(current)
      sent = true
      const receipt = await api<VerificationReceipt>(`${root}/confirm`, {
        method: 'POST', signal, headers: { 'Idempotency-Key': current.key }, body,
      })
      if (!controller.signal.aborted) onConfirmed(receipt)
    } catch (error) {
      if (!controller.signal.aborted) {
        setProblem(verificationProblem(error, 'Не удалось получить подтверждение. Повторите тот же запрос.'))
        if (sent) onReceiptCheck()
      }
    } finally {
      request.current = null
      if (!controller.signal.aborted) {
        setBusy(false)
        onBusy(false)
      }
    }
  }

  return <>
    {!expired && available === null && !availabilityProblem && <p>Проверяем возможность подтверждения…</p>}
    {!expired && available === false && <p>Применение в Взлёт отключено.</p>}
    {!expired && availabilityProblem && <p className="alert error" role="alert">{availabilityProblem}{' '}
      <button type="button" className="secondary" onClick={() => {
        setAvailabilityProblem('')
        setRevision(value => value + 1)
      }}>Проверить доступность повторно</button>
    </p>}
    {((available && !expired) || intent) && <form className="verification-review-form" onSubmit={event => void confirm(event)}>
      <fieldset disabled={busy}>
        <legend>Подтверждение плана</legend>
        <p>Подтверждение ставит в очередь изменения для {plan.steps.length} приборов из этого плана.</p>
        <label>Причина изменения
          <input required maxLength={500} value={reason} readOnly={!!intent} onChange={event => setReason(event.target.value)} />
        </label>
        <label>Текущий пароль
          <input type="password" autoComplete="current-password" required value={password}
            onChange={event => setPassword(event.target.value)} />
        </label>
        <div className="verification-review-actions">
          <button type="submit" className="primary" disabled={!reason.trim() || !password}>
            {intent ? 'Повторить подтверждение' : 'Подтвердить изменения'}
          </button>
        </div>
      </fieldset>
      {busy && <p role="status">Отправляем подтверждение…</p>}
      {problem && <p className="alert error" role="alert">{problem}</p>}
    </form>}
  </>
}
