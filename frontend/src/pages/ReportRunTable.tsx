import type { components } from '../api/generated'
import { healthTime } from './integrationHealthModel'

type Run = components['schemas']['ReportRun']

interface Props {
  runs: Run[]
  pendingId: string | null
  checkedAt: number
  canDownload: boolean
  onCancel: (id: string) => void
  onDownload: (id: string) => void
  onOpen: (id: string) => void
}

const statusLabel: Record<Run['state'], string> = {
  QUEUED: 'В очереди',
  RUNNING: 'Выполняется',
  SUCCEEDED: 'Готово',
  PARTIAL: 'Готово частично',
  FAILED: 'Ошибка',
  CANCELLED: 'Отменено',
}

export function ReportRunTable({ runs, pendingId, checkedAt, canDownload, onCancel, onDownload, onOpen }: Props) {
  if (!runs.length) return <p>Сравнений пока нет.</p>

  return <div className="report-runs-scroll">
    <table className="report-run-table">
      <caption>Мои сравнения TGK01</caption>
      <thead><tr><th scope="col">Создано</th><th scope="col">Статус</th><th scope="col">Приборы</th><th scope="col">Действия</th></tr></thead>
      <tbody>{runs.map(run => {
        const active = run.state === 'QUEUED' || run.state === 'RUNNING'
        const retained = run.artifact && !run.artifact.expiredAt && Date.parse(run.artifact.retainUntil) > checkedAt
        const pending = pendingId !== null
        return <tr key={run.id}>
          <td><time dateTime={run.queuedAt}>{healthTime(run.queuedAt)}</time></td>
          <td>{statusLabel[run.state]}</td>
          <td>{run.totalItems}</td>
          <td><div className="report-run-actions">
            {active && <button type="button" className="secondary" disabled={pending} onClick={() => onCancel(run.id)}>Отменить</button>}
            {retained && canDownload && <>
              <button type="button" className="secondary" disabled={pending} onClick={() => onOpen(run.id)}>Итоги</button>
              <button type="button" className="secondary" disabled={pending} onClick={() => onDownload(run.id)}>Скачать ZIP</button>
            </>}
            {run.artifact && !retained && 'Срок хранения истёк'}
          </div></td>
        </tr>
      })}</tbody>
    </table>
  </div>
}
