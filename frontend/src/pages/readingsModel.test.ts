import { describe, expect, it } from 'vitest'
import type { ReadingRow, ReadingValue } from '../api/client'
import { chartSegments, moscowInput, moscowInstant, numericLabel } from './readingsModel'

function row(hour: number, value: number | null, quality: ReadingValue['quality'] = 'OK'): ReadingRow {
  return { timestamp: `2026-09-20T${String(hour).padStart(2, '0')}:00:00Z`, values: { T1: { value, quality } } }
}

describe('reading presentation', () => {
  it('uses Moscow time independently of the browser timezone and crosses date boundaries', () => {
    expect(moscowInput('2026-09-20T23:00:00Z')).toBe('2026-09-21T02:00')
    expect(moscowInstant('2026-09-21T02:00')).toBe('2026-09-20T23:00:00.000Z')
  })

  it('does not label numeric zero as a missing value', () => {
    expect(numericLabel({ value: 0, quality: 'OK' })).toBe('0')
    expect(numericLabel({ value: null, quality: 'NULL_VALUE' })).toBe('Нет значения')
    expect(numericLabel({ value: null, quality: 'MISSING_TIMESTAMP' })).toBe('Нет записи за час')
  })

  it('breaks lines at nulls, missing records, flagged values and absent timestamps', () => {
    const rows = [row(0, 3), row(1, 0), row(2, null, 'NULL_VALUE'), row(3, 4),
      row(4, null, 'MISSING_TIMESTAMP'), row(5, 6, 'DEVICE_FLAGGED'), row(6, 4), row(8, 5), row(9, 6)]
    expect(chartSegments(rows, 'T1', 3600)).toEqual([[rows[0], rows[1]], [rows[3]], [rows[6]], [rows[7], rows[8]]])
  })
})

it('undecoded quality retains numeric plot values without being labelled OK', () => {
  const unknown = row(0, 12, 'UNKNOWN')
  expect(chartSegments([unknown], 'T1', 3600)).toHaveLength(1)
  expect(unknown.values.T1.quality).toBe('UNKNOWN')
})
