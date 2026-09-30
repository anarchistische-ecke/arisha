import type { ReadingExportJob, Session } from '../api/client'
import { formatReadingTime } from './readingsModel'

const stateLabels: Record<ReadingExportJob['state'], string> = {
  QUEUED: 'В очереди', RUNNING: 'Формируется', SUCCEEDED: 'Готов', FAILED: 'Ошибка', CANCELLED: 'Отменён',
}

export function ExportJobCard({ job, session, busy, onCancel, onDownload, deviceName }: {
  job: ReadingExportJob; session: Session; busy: boolean; onCancel: () => void; onDownload: () => void; deviceName?: string
}) {
  const canExport = session.permissions.includes('readings.export')
  const canDownload = session.permissions.includes('reports.download')
  const canManage = session.permissions.includes('integrations.manage')
  return <li>
        <div>{deviceName && <h3>{deviceName}</h3>}<strong>{stateLabels[job.state]} · {job.sourceSnapshot.source.kind === 'SYNTHETIC' ? 'Учебные данные' : 'Vzljot'}</strong>
          <p>{formatReadingTime(job.query.start)} — {formatReadingTime(job.query.end)} МСК · {job.format} · {job.query.channels.join(', ')}</p>
          <p>Создан: {formatReadingTime(job.queuedAt)} МСК · {job.progressCurrent} / {job.progressTotal} часовых отметок</p>
          {job.state === 'RUNNING' && <progress max={Math.max(1, job.progressTotal)} value={job.progressCurrent} aria-label="Готовность экспорта" />}
          {job.resultSummary && <p className={job.state === 'FAILED' ? 'reading-validation' : ''}>{job.resultSummary}</p>}
          {job.artifact && <details><summary>Сведения о файле</summary><p>{job.artifact.filename} · {job.artifact.sizeBytes} байт</p>
            <p>SHA-256: <code>{job.artifact.sha256}</code></p><p>Хранится до {formatReadingTime(job.artifact.retainUntil)} МСК</p></details>}
        </div>
        <div className="export-actions">
          {canExport && job.state === 'QUEUED' && (job.requestedBy === session.id || canManage)
            && <button className="secondary" disabled={busy} onClick={onCancel}>Отменить</button>}
          {job.artifact?.expired && <span className="muted">Срок хранения истёк</span>}
          {canDownload && job.state === 'SUCCEEDED' && job.artifact && !job.artifact.expired
            && <button className="secondary" disabled={busy} onClick={onDownload}>Скачать {job.format}</button>}
        </div>
      </li>
}
