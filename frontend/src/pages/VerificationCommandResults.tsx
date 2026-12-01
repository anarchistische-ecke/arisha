import { useEffect, useState } from 'react'
import { api } from '../api/client'
import { healthTime } from './integrationHealthModel'
import { VerificationCommandTable, type VerificationCommand } from './VerificationCommandTable'
import { verificationProblem, type VerificationReceipt } from './verificationResultModel'

type Props = {
  jobId: string
  confirmed: VerificationReceipt | null
  revision: number
  names: ReadonlyMap<number, string | undefined>
}

const pageSize = 25

export function VerificationCommandResults({ jobId, confirmed, revision, names }: Props) {
  const root = `/bulk-verification-jobs/${encodeURIComponent(jobId)}/confirmations`
  const [receipts, setReceipts] = useState<VerificationReceipt[]>(confirmed ? [confirmed] : [])
  const [choice, setChoice] = useState('')
  const [problem, setProblem] = useState('')
  const [reload, setReload] = useState(0)
  const current = receipts.find(receipt => receipt.id === choice) ?? receipts[0]

  useEffect(() => {
    const controller = new AbortController()
    void api<VerificationReceipt[]>(root, { signal: AbortSignal.any([controller.signal, AbortSignal.timeout(12000)]) })
      .then(result => {
        if (controller.signal.aborted) return
        setReceipts(confirmed && !result.some(receipt => receipt.id === confirmed.id) ? [confirmed, ...result] : result)
        setProblem('')
      })
      .catch(error => {
        if (!controller.signal.aborted) setProblem(verificationProblem(error, 'Не удалось загрузить подтверждения.'))
      })
    return () => controller.abort()
  }, [root, confirmed, revision, reload])

  return <>
    {problem && <p className="alert error" role="alert">{problem}{' '}
      <button type="button" className="secondary" onClick={() => setReload(value => value + 1)}>Обновить подтверждения</button>
    </p>}
    {current && <div className="report-run-results verification-results">
      <h4>Подтверждения и результаты изменений</h4>
      <label>Сохранённое подтверждение
        <select value={current.id} onChange={event => setChoice(event.target.value)}>
          {receipts.map(receipt => <option key={receipt.id} value={receipt.id}>{healthTime(receipt.confirmedAt)} · {receipt.id}</option>)}
        </select>
      </label>
      <CommandProgress key={current.id} receipt={current} root={root} names={names} />
    </div>}
  </>
}

function CommandProgress({ receipt, root, names }: {
  receipt: VerificationReceipt
  root: string
  names: ReadonlyMap<number, string | undefined>
}) {
  const [commands, setCommands] = useState<VerificationCommand[] | null>(null)
  const [problem, setProblem] = useState('')
  const [reload, setReload] = useState(0)
  const [page, setPage] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    let timer: ReturnType<typeof setTimeout> | undefined
    async function refresh() {
      try {
        const result = await api<VerificationCommand[]>(`${root}/${encodeURIComponent(receipt.id)}/commands`, {
          signal: AbortSignal.any([controller.signal, AbortSignal.timeout(12000)]),
        })
        if (controller.signal.aborted) return
        setCommands(result)
        setProblem('')
        if (result.some(command => ['PENDING', 'EXECUTING', 'NEEDS_REVIEW'].includes(command.state))) {
          timer = setTimeout(() => void refresh(), 5000)
        }
      } catch (error) {
        if (!controller.signal.aborted) setProblem(verificationProblem(error, 'Не удалось обновить результаты изменений.'))
      }
    }
    void refresh()
    return () => { controller.abort(); clearTimeout(timer) }
  }, [root, receipt.id, reload])

  function download() {
    const contents = new Blob([JSON.stringify({ receipt, commands }, null, 2) + '\n'], { type: 'application/json' })
    const url = URL.createObjectURL(contents)
    const link = document.createElement('a')
    link.href = url
    link.download = `verification-results-${receipt.id}.json`
    document.body.append(link)
    link.click()
    link.remove()
    setTimeout(() => URL.revokeObjectURL(url), 0)
  }

  const pages = commands ? Math.ceil(commands.length / pageSize) : 0
  const complete = !!commands?.length && commands.every(command => command.state === 'SUCCEEDED' || command.state === 'FAILED')

  return <>
    <p>Подтверждено {healthTime(receipt.confirmedAt)} · <code>{receipt.id}</code></p>
    <button type="button" className="secondary" onClick={() => setReload(value => value + 1)}>Обновить результаты</button>
    {complete ? <button type="button" className="secondary" onClick={download}>Скачать результаты изменений</button> : null}
    {problem && <p className="alert error" role="alert">{problem}</p>}
    {!commands && !problem && <p role="status">Загружаем результаты…</p>}
    {commands?.length === 0 && <p>С этим подтверждением не связаны команды.</p>}
    {commands && commands.length > 0 && <>
      <VerificationCommandTable commands={commands.slice(page * pageSize, (page + 1) * pageSize)} names={names} />
      {pages > 1 && <nav className="reading-pagination" aria-label="Страницы результатов изменений">
        <button type="button" className="secondary" disabled={page === 0} onClick={() => setPage(value => value - 1)}>Предыдущая</button>
        <span>{page + 1} из {pages}</span>
        <button type="button" className="secondary" disabled={page + 1 >= pages} onClick={() => setPage(value => value + 1)}>Следующая</button>
      </nav>}
    </>}
  </>
}
