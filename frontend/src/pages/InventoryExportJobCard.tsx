import type { InventoryExportJob, Session } from '../api/client'
import { formatReadingTime } from './readingsModel'

const states: Record<InventoryExportJob['state'], string> = { QUEUED: 'В очереди', RUNNING: 'Формируется', SUCCEEDED: 'Готов', FAILED: 'Ошибка', CANCELLED: 'Отменён' }
export function InventoryExportJobCard({ job, session, busy, onCancel, onRetry, onDownload }: {
  job: InventoryExportJob; session: Session; busy: boolean; onCancel: () => void; onRetry: () => void; onDownload: () => void
}) {
  const manage = session.permissions.includes('inventory.read') && (job.requestedBy === session.id || session.permissions.includes('integrations.manage'))
  return <li>
    <div><h3>Реестр приборов · XLSX</h3><strong>{states[job.state]}</strong>
      <p>{job.inputs.mode === 'SELECTED' ? `Выбрано приборов: ${job.inputs.selectedCount}` : 'Приборы по сохранённым фильтрам'} · {job.progressCurrent} / {job.progressTotal} приборов</p>
      <p>Снимок: {formatReadingTime(job.source.capturedAt)} МСК. Обновления реестра после запроса не меняют этот файл.</p>
      <p>Создан: {formatReadingTime(job.queuedAt)} МСК</p>
      {job.state === 'RUNNING' && <progress max={Math.max(1, job.progressTotal)} value={job.progressCurrent} aria-label="Готовность экспорта реестра" />}
      {job.resultSummary && <p className={job.state === 'FAILED' ? 'reading-validation' : ''}>{job.resultSummary}</p>}
      <details><summary>Условия и снимок</summary>
        {job.inputs.q && <p>Поиск: {job.inputs.q}</p>}{job.inputs.type && <p>Тип: {job.inputs.type}</p>}
        {(job.inputs.attached != null || job.inputs.attachmentState) && <p>Размещение: {job.inputs.attachmentState ?? (job.inputs.attached ? 'Привязан' : 'Не привязан')}</p>}
        {(job.inputs.verificationFrom || job.inputs.verificationTo || job.inputs.verificationState) && <p>Дата поверки: {job.inputs.verificationFrom ?? '—'} — {job.inputs.verificationTo ?? '—'} · {job.inputs.verificationState ?? 'Все'}</p>}
        <p>SHA-256 снимка: <code>{job.snapshotSha256}</code></p>
        <p>Повтор сохранённого снимка доступен до {formatReadingTime(job.inputRetainUntil)} МСК.</p>
      </details>
      {job.artifact && <details><summary>Сведения о файле</summary><p>{job.artifact.filename} · {job.artifact.sizeBytes} байт</p>
        <p>SHA-256: <code>{job.artifact.sha256}</code></p><p>Хранится до {formatReadingTime(job.artifact.retainUntil)} МСК</p></details>}
    </div>
    <div className="export-actions">
      {manage && session.permissions.includes('inventory.read') && ['QUEUED', 'RUNNING'].includes(job.state) && <button className="secondary" disabled={busy} onClick={onCancel}>Отменить</button>}
      {manage && ['FAILED', 'CANCELLED'].includes(job.state) && !job.inputsExpired && <button className="secondary" disabled={busy} onClick={onRetry}>Повторить сохранённый снимок</button>}
      {job.inputsExpired && <span className="muted">Срок повтора снимка истёк</span>}
      {job.artifact?.expired && <span className="muted">Срок хранения файла истёк</span>}
      {manage && session.permissions.includes('reports.download') && job.state === 'SUCCEEDED' && job.artifact && !job.artifact.expired && <button className="secondary" disabled={busy} onClick={onDownload}>Скачать XLSX</button>}
    </div>
  </li>
}
