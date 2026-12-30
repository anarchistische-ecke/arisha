import { useState } from 'react'
import type { components } from '../api/generated'
import { formatReadingTime } from './readingsModel'
import { retainedReport, statusLabel } from './reportRunModel'

type Run = components['schemas']['ReportRun']

export function ReportJobCard({ run, canDownload, busy, onCancel, onDownload }: {
  run: Run
  canDownload: boolean
  busy: boolean
  onCancel: () => void
  onDownload: () => void
}) {
  const inProgress = run.state === 'QUEUED' || run.state === 'RUNNING'
  const [checkedAt] = useState(Date.now)
  const retained = retainedReport(run, checkedAt)
  const downloadable = canDownload && retained && (run.state === 'SUCCEEDED' || run.state === 'PARTIAL')

  return <li>
    <div>
      <h3>Сравнение TGK01</h3>
      <strong>{statusLabel[run.state]}</strong>
      <p>Приборов: {run.totalItems}</p>
      <p>{run.scheduledFor ? `По расписанию: ${formatReadingTime(run.scheduledFor)} МСК` : 'Запуск вручную'}</p>
      <p>Создано: {formatReadingTime(run.queuedAt)} МСК</p>
      {run.state === 'PARTIAL' && <p>Для части приборов нет файла. Причины указаны в манифесте архива.</p>}
      {run.artifact && !retained && <p className="muted">Срок хранения файла истёк</p>}
    </div>
    <div className="export-actions">
      {inProgress && <button className="secondary" onClick={onCancel} disabled={busy}>Отменить</button>}
      {downloadable && <button className="secondary" onClick={onDownload} disabled={busy}>Скачать ZIP</button>}
    </div>
  </li>
}
