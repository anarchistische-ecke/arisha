import { useEffect, useRef, useState, type FormEvent } from 'react'
import { api } from '../api/client'
import type { components } from '../api/generated'
import { healthTime } from './integrationHealthModel'

type Receipt = components['schemas']['DeviceReassignmentReceipt']
type Props = {
  preview: components['schemas']['DeviceReassignmentPreview']
  previewSha256: string
  onBusy: (busy: boolean) => void
  onConfirmed: () => void
}

const stateText: Record<Receipt['state'], string> = {
  PENDING: 'Команда поставлена в очередь.',
  EXECUTING: 'Команда выполняется.',
  SUCCEEDED: 'Переназначение проверено во Взлёт.',
  FAILED: 'Команда завершилась без переназначения. Сформируйте новый предпросмотр.',
  NEEDS_REVIEW: 'Результат требует проверки администратором.',
}

const publicationText: Record<NonNullable<Receipt['publication']>['state'], string> = {
  PENDING: 'Ожидается публикация привязки в реестре.',
  DIFFERENT: 'Свежий снимок реестра расходится с подтверждённой привязкой.',
  PUBLISHED: 'Подтверждённая привязка опубликована в реестре.',
}

function problemDetail(error: unknown, fallback: string) {
  return typeof error === 'object' && error !== null && 'detail' in error && typeof error.detail === 'string'
    ? error.detail : fallback
}

export default function DeviceReassignmentConfirmation({ preview, previewSha256, onBusy, onConfirmed }: Props) {
  const [password, setPassword] = useState('')
  const [problem, setProblem] = useState('')
  const [receipt, setReceipt] = useState<Receipt | null>(null)
  const [busy, setBusy] = useState(false)
  const key = useRef<string | null>(null)
  const [submitted, setSubmitted] = useState(false)
  const request = useRef<AbortController | null>(null)
  const root = '/devices/' + encodeURIComponent(preview.deviceId)

  useEffect(() => () => request.current?.abort(), [])

  async function loadReceipt(action: (signal: AbortSignal) => Promise<Receipt>, timeout: number, fallback: string,
    onSuccess?: () => void) {
    if (request.current) return
    const controller = new AbortController()
    request.current = controller
    setBusy(true)
    onBusy(true)
    setProblem('')
    const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(timeout)])
    try {
      const result = await action(signal)
      if (!controller.signal.aborted) {
        setReceipt(result)
        onSuccess?.()
      }
    } catch (error) {
      if (!controller.signal.aborted) setProblem(problemDetail(error, fallback))
    } finally {
      request.current = null
      if (!controller.signal.aborted) {
        setBusy(false)
        onBusy(false)
      }
    }
  }

  function confirm(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (request.current || !password) return
    setPassword('')
    void loadReceipt(async signal => {
      const authentication = await api<{ proof: string }>('/session/reauthenticate', {
        method: 'POST', signal, body: JSON.stringify({ password, action: `device.reassign:${previewSha256}` }),
      })
      signal.throwIfAborted()
      key.current ??= crypto.randomUUID()
      setSubmitted(true)
      return api<Receipt>(`${root}/reassignment-confirm`, {
        method: 'POST', signal, headers: { 'Idempotency-Key': key.current },
        body: JSON.stringify({ destinationId: preview.destination.id, effectiveAt: preview.effectiveAt,
          reason: preview.reason, previewSha256, reauthenticationProof: authentication.proof }),
      })
    }, 35000, 'Ответ на подтверждение не получен. Повторите отправку с тем же предпросмотром.', onConfirmed)
  }

  function refresh(id: string) {
    void loadReceipt(signal => api<Receipt>(`${root}/reassignment-commands/${encodeURIComponent(id)}`, { signal }),
      10000, 'Не удалось обновить состояние команды.')
  }

  return <>
    {receipt ? <>
      <ReassignmentReceiptDetails receipt={receipt} announce />
      {(receipt.state === 'PENDING' || receipt.state === 'EXECUTING' || receipt.state === 'NEEDS_REVIEW' ||
        (receipt.publication && receipt.publication.state !== 'PUBLISHED')) &&
        <button type="button" className="secondary" disabled={busy} onClick={() => refresh(receipt.id)}>
          Обновить статус
        </button>}
    </> : <form onSubmit={confirm}>
      <fieldset disabled={busy}>
        <legend>Подтверждение переназначения</legend>
        <p>Причина: {preview.reason}</p>
        <label>Текущий пароль
          <input type="password" autoComplete="current-password" required value={password}
            onChange={event => setPassword(event.target.value)} />
        </label>
        <button type="submit" className="primary" disabled={!password}>
          {submitted ? 'Повторить подтверждение' : 'Подтвердить и поставить в очередь'}
        </button>
      </fieldset>
    </form>}
    {busy && <p role="status">Получаем состояние команды…</p>}
    {problem && <p role="alert" className="alert error">{problem}</p>}
  </>
}

export function ReassignmentReceiptDetails({ receipt, announce = false }: { receipt: Receipt; announce?: boolean }) {
  return <>
    <p role={announce ? 'status' : undefined}>{stateText[receipt.state]}</p>
    {receipt.publication && <p role={announce ? 'status' : undefined}>
      {publicationText[receipt.publication.state]}
      {receipt.publication.observedAt && <> {healthTime(receipt.publication.observedAt)}.</>}
    </p>}
    <dl>
      <div><dt>Команда</dt><dd>{receipt.id}</dd></div>
      <div><dt>Подтверждено</dt><dd>{healthTime(receipt.confirmedAt)}</dd></div>
      {receipt.finishedAt && <div><dt>Завершено</dt><dd>{healthTime(receipt.finishedAt)}</dd></div>}
      {receipt.reviewedAt && <div><dt>Проверено администратором</dt><dd>{healthTime(receipt.reviewedAt)}</dd></div>}
      {receipt.changeEventId && <div><dt>Событие в истории</dt><dd>{receipt.changeEventId}</dd></div>}
    </dl>
  </>
}
