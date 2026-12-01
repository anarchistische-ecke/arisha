import { useEffect, useRef, useState } from 'react'
import { api } from '../api/client'
import type { components } from '../api/generated'
import { healthTime } from './integrationHealthModel'
import { VerificationConfirmationForm } from './VerificationConfirmationForm'
import type { VerificationReceipt } from './verificationResultModel'
import { VerificationCommandResults } from './VerificationCommandResults'

type Plan = components['schemas']['BulkVerificationExecutionPlan']
type Preview = components['schemas']['BulkVerificationPreview']

const pageSize = 25
const date = (value: string | null) => value?.split('-').reverse().join('.') ?? '—'

export default function BulkVerificationPlan({ preview, jobId }: { preview: Preview; jobId: string }) {
  const [confirmed, setConfirmed] = useState<VerificationReceipt | null>(null)
  const [confirmationBusy, setConfirmationBusy] = useState(false)
  const [receiptRevision, setReceiptRevision] = useState(0)
  const [plan, setPlan] = useState<Plan | null>(null)
  const [expired, setExpired] = useState(false)
  const [busy, setBusy] = useState(false)
  const [problem, setProblem] = useState('')
  const [page, setPage] = useState(0)
  const key = useRef<string | null>(null)
  const request = useRef<AbortController | null>(null)

  useEffect(() => () => request.current?.abort(), [])

  useEffect(() => {
    if (!plan) return
    const timeout = setTimeout(() => setExpired(true), Math.max(0, Date.parse(plan.expiresAt) - Date.now()))
    return () => clearTimeout(timeout)
  }, [plan])

  async function prepare() {
    if (request.current || confirmationBusy) return
    const controller = new AbortController()
    request.current = controller
    key.current ??= crypto.randomUUID()
    setBusy(true)
    setProblem('')
    try {
      const saved = await api<Plan>(`/bulk-verification-jobs/${jobId}/execution-plans`, {
        method: 'POST',
        headers: { 'Idempotency-Key': key.current },
        body: JSON.stringify({ previewSha256: preview.previewSha256 }),
        signal: AbortSignal.any([controller.signal, AbortSignal.timeout(35000)]),
      })
      if (controller.signal.aborted) return
      setPlan(saved)
      setPage(0)
      setExpired(false)
      key.current = null
    } catch (error) {
      if (!controller.signal.aborted) {
        if (typeof error === 'object' && error !== null && 'status' in error && error.status === 410) key.current = null
        setProblem(typeof error === 'object' && error !== null && 'detail' in error && typeof error.detail === 'string'
          ? error.detail : 'Не удалось подготовить план изменений.')
      }
    } finally {
      request.current = null
      if (!controller.signal.aborted) setBusy(false)
    }
  }

  const names = new Map(preview.rows.map(row => [row.row, row.device?.name]))
  const pages = plan ? Math.ceil(plan.steps.length / pageSize) : 0

  return <section className="report-run-results" aria-labelledby="bulk-verification-plan-heading">
    <h4 id="bulk-verification-plan-heading">План изменений</h4>
    <p>План сверяется с текущим снимком реестра и действует 10 минут.</p>
    <button className="secondary" type="button" disabled={busy || confirmationBusy}
      onClick={() => void prepare()}>{plan ? 'Пересчитать план' : 'Подготовить план изменений'}</button>
    {busy && <p role="status">Сверяем сохранённую проверку с реестром…</p>}
    {problem && <p className="alert error" role="alert">{problem}</p>}
    {plan && expired && <p role="status">Срок действия плана истёк.</p>}
    {plan && !expired && <>
      <p role="status">Строк в плане — {plan.steps.length}. План действует до {healthTime(plan.expiresAt)}.</p>
      <div className="report-runs-scroll"><table className="report-run-table" aria-label="Даты поверки в плане">
        <thead><tr><th scope="col">Строка</th><th scope="col">Прибор</th>
          <th scope="col">Последняя сейчас</th><th scope="col">Следующая сейчас</th>
          <th scope="col">Последняя по плану</th><th scope="col">Следующая по плану</th></tr></thead>
        <tbody>{plan.steps.slice(page * pageSize, (page + 1) * pageSize).map(step => <tr key={step.row}>
          <th scope="row">{step.row}</th><td>{names.get(step.row) ?? step.deviceId}</td>
          <td>{date(step.beforeLast)}</td><td>{date(step.beforeNext)}</td>
          <td>{date(step.afterLast)}</td><td>{date(step.afterNext)}</td>
        </tr>)}</tbody>
      </table></div>
      {pages > 1 && <nav className="reading-pagination" aria-label="Страницы плана поверок">
        <button type="button" className="secondary" disabled={page === 0} onClick={() => setPage(page - 1)}>Предыдущая</button>
        <span>{page + 1} из {pages}</span>
        <button type="button" className="secondary" disabled={page + 1 === pages} onClick={() => setPage(page + 1)}>Следующая</button>
      </nav>}
      <details><summary>Контрольная сумма плана</summary><code>{plan.planSha256}</code></details>
    </>}
    {plan && confirmed?.planId !== plan.id &&
      <VerificationConfirmationForm key={plan.id} plan={plan} expired={expired} onConfirmed={setConfirmed}
        onBusy={setConfirmationBusy} onReceiptCheck={() => setReceiptRevision(value => value + 1)} />}
    <VerificationCommandResults key={confirmed?.id ?? jobId} jobId={jobId} confirmed={confirmed}
      names={names} revision={receiptRevision} />
  </section>
}
