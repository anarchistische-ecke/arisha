import type { ReadingRow, ReadingValue } from '../api/client'

export const qualityLabels: Record<ReadingValue['quality'], string> = {
  OK: 'OK',
  UNKNOWN: 'Качество не проверено',
  NULL_VALUE: 'Нет значения',
  MISSING_TIMESTAMP: 'Нет записи за час',
  DEVICE_FLAGGED: 'Флаг качества прибора',
}

export function formatReadingTime(instant: string) {
  return new Intl.DateTimeFormat('ru-RU', {
    timeZone: 'Europe/Moscow', dateStyle: 'short', timeStyle: 'short',
  }).format(new Date(instant))
}

export function moscowInput(instant: string) {
  // Explicit Moscow offset: do not let the browser's local timezone shift the query.
  return new Date(new Date(instant).getTime() + 3 * 3600_000).toISOString().slice(0, 16)
}

export function moscowInstant(value: string) {
  return new Date(`${value}:00+03:00`).toISOString()
}

export function numericLabel(value: ReadingValue) {
  return value.value === null ? qualityLabels[value.quality]
    : new Intl.NumberFormat('ru-RU', { maximumFractionDigits: 6 }).format(value.value)
}

export function chartSegments(rows: ReadingRow[], channel: string, intervalSeconds: number) {
  const segments: ReadingRow[][] = []
  let segment: ReadingRow[] = []
  for (const row of rows) {
    const value = row.values[channel]
    const previous = segment.at(-1)
    if (!value || value.value === null || !['OK', 'UNKNOWN'].includes(value.quality)
      || (previous && Date.parse(row.timestamp) - Date.parse(previous.timestamp) !== intervalSeconds * 1000)) {
      if (segment.length) segments.push(segment)
      segment = []
    }
    if (value?.value !== null && value && ['OK', 'UNKNOWN'].includes(value.quality)) segment.push(row)
  }
  if (segment.length) segments.push(segment)
  return segments
}
