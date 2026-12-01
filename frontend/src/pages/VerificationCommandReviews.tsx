import { useEffect, useId, useRef, useState, type FormEvent } from 'react'
import { api } from '../api/client'
import type { components } from '../api/generated'
import { healthTime } from './integrationHealthModel'
import { VerificationReviewTable, type PendingVerificationReview } from './VerificationReviewTable'

type Receipt = components['schemas']['VerificationCommandReviewReceipt']
type Disposition = Receipt['disposition']

const path = '/administration/verification-command-reviews'
const pageSize = 100
const dispositions: Record<Disposition, string> = {
  APPLIED: 'Изменение применено',
  NOT_APPLIED: 'Изменение не применено',
}

function detail(error: unknown, fallback: string) {
  return typeof error === 'object' && error !== null && 'detail' in error && typeof error.detail === 'string'
    ? error.detail : fallback
}

export default function VerificationCommandReviews() {
  const heading = useId()
  const [rows, setRows] = useState<PendingVerificationReview[]>([])
  const [cursors, setCursors] = useState<string[]>([])
  const afterId = cursors.at(-1)
  const [reload, setReload] = useState(0)
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState('')
  const [selected, setSelected] = useState<PendingVerificationReview | null>(null)
  const [disposition, setDisposition] = useState<Disposition | ''>('')
  const [reason, setReason] = useState('')
  const [password, setPassword] = useState('')
  const [saving, setSaving] = useState(false)
  const [reviewError, setReviewError] = useState('')
  const [receipt, setReceipt] = useState<Receipt | null>(null)
  const savingRequest = useRef<AbortController | null>(null)
  const decisionField = useRef<HTMLSelectElement>(null)

  useEffect(() => { if (selected) decisionField.current?.focus() }, [selected])

  useEffect(() => {
    const controller = new AbortController()
    const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(15000)])
    const query = afterId ? `?${new URLSearchParams({ afterId })}` : ''
    void api<PendingVerificationReview[]>(path + query, { signal })
      .then(result => { if (!controller.signal.aborted) setRows(result) })
      .catch(error => {
        if (!controller.signal.aborted) setLoadError(detail(error, 'Не удалось загрузить команды для проверки.'))
      })
      .finally(() => { if (!controller.signal.aborted) setLoading(false) })
    return () => controller.abort()
  }, [afterId, reload])

  useEffect(() => () => savingRequest.current?.abort(), [])

  function refresh() {
    setLoadError('')
    setLoading(true)
    setReload(value => value + 1)
  }

  function goTo(next: string[]) {
    setSelected(null)
    setPassword('')
    setRows([])
    setLoadError('')
    setLoading(true)
    setCursors(next)
  }

  function select(row: PendingVerificationReview) {
    if (selected?.id === row.id) return
    setSelected(row)
    setDisposition('')
    setReason('')
    setPassword('')
    setReviewError('')
    setReceipt(null)
  }

  async function resolve(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!selected || !disposition || !reason.trim() || !password || savingRequest.current) return

    const controller = new AbortController()
    savingRequest.current = controller
    const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(30000)])
    const id = selected.id
    setSaving(true)
    setReviewError('')
    setPassword('')
    try {
      const authentication = await api<{ proof: string }>('/session/reauthenticate', {
        method: 'POST', signal,
        body: JSON.stringify({ password, action: `verification.bulk.review:${id}` }),
      })
      signal.throwIfAborted()
      const result = await api<Receipt>(`${path}/${encodeURIComponent(id)}`, {
        method: 'POST', signal,
        body: JSON.stringify({ disposition, reason: reason.trim(), reauthenticationProof: authentication.proof }),
      })
      if (controller.signal.aborted) return
      setReceipt(result)
      setSelected(null)
      refresh()
    } catch (error) {
      if (!controller.signal.aborted) setReviewError(detail(error, 'Не удалось получить результат проверки. Повторите запрос с тем же решением.'))
    } finally {
      savingRequest.current = null
      if (!controller.signal.aborted) setSaving(false)
    }
  }

  return <section className="panel health-panel" aria-labelledby={heading}>
    <div className="panel-heading">
      <h2 id={heading}>Разбор изменений дат поверки</h2>
      <button type="button" className="secondary" onClick={refresh} disabled={loading || saving}>Обновить список</button>
    </div>
    {loading && <p role="status">Загружаем команды…</p>}
    {loadError && <p className="alert error" role="alert">{loadError}</p>}
    {!loading && !loadError && rows.length === 0 && <p>На этой странице нет команд для проверки.</p>}
    {rows.length > 0 && <VerificationReviewTable rows={rows} selectedId={selected?.id} disabled={loading || saving} onSelect={select} />}
    {(afterId || rows.length === pageSize) && <nav className="reading-pagination" aria-label="Страницы команд для проверки">
      <button type="button" className="secondary" disabled={!afterId || loading || saving}
        onClick={() => goTo(cursors.slice(0, -1))}>Предыдущая страница</button>
      <button type="button" className="secondary" disabled={rows.length < pageSize || loading || saving || !!loadError}
        onClick={() => goTo([...cursors, rows[rows.length - 1].id])}>Следующая страница</button>
    </nav>}
    {receipt && <section className="refresh-evidence" aria-label="Результат проверки команды">
      <p role="status">{dispositions[receipt.disposition]}. Решение записано {healthTime(receipt.reviewedAt)}.</p>
      <p>Команда <code>{receipt.commandId}</code></p>
      {receipt.changeEventId && <p>Событие истории <code>{receipt.changeEventId}</code></p>}
      <details><summary>Контрольная сумма подтверждающих данных</summary><code>{receipt.evidenceSha256}</code></details>
    </section>}
    {selected && <form className="refresh-evidence verification-review-form" onSubmit={event => void resolve(event)}>
      <fieldset disabled={saving}>
        <legend>Решение по команде</legend>
        <p>Строка {selected.row} · прибор <code>{selected.deviceId}</code></p>
        <p>Архив Взлёт должен подтвердить выбранный результат для этой попытки.</p>
        <label>Результат проверки
          <select ref={decisionField} required value={disposition} onChange={event => setDisposition(event.target.value as Disposition | '')}>
            <option value="">Выберите результат</option>
            <option value="APPLIED">{dispositions.APPLIED}</option>
            <option value="NOT_APPLIED">{dispositions.NOT_APPLIED}</option>
          </select>
        </label>
        <label>Обоснование решения
          <textarea required maxLength={500} value={reason} onChange={event => setReason(event.target.value)} />
        </label>
        <label>Текущий пароль
          <input type="password" autoComplete="current-password" required value={password}
            onChange={event => setPassword(event.target.value)} />
        </label>
        <div className="verification-review-actions">
          <button type="submit" className="primary" disabled={!disposition || !reason.trim() || !password}>Проверить и записать решение</button>
          <button type="button" className="secondary" onClick={() => { setSelected(null); setPassword('') }}>Отмена</button>
        </div>
      </fieldset>
      {saving && <p role="status">Проверяем подтверждающие данные…</p>}
      {reviewError && <p className="alert error" role="alert">{reviewError}</p>}
    </form>}
  </section>
}
