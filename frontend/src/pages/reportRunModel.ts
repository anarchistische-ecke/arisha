import type { components } from '../api/generated'

type Run = components['schemas']['ReportRun']

export const statusLabel: Record<Run['state'], string> = {
  QUEUED: 'В очереди',
  RUNNING: 'Выполняется',
  SUCCEEDED: 'Готово',
  PARTIAL: 'Готово частично',
  FAILED: 'Ошибка',
  CANCELLED: 'Отменено',
}

export function retainedReport(run: Run, checkedAt: number) {
  return !!run.artifact && !run.artifact.expiredAt && Date.parse(run.artifact.retainUntil) > checkedAt
}
