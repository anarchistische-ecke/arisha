// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api, type Device, type ReadingChannels, type ReadingPage as Page } from '../api/client'
import { ReadingsPage } from './ReadingsPage'

vi.mock('./ReadingExports', () => ({ ReadingExports: () => null }))
const session = { authenticated: true, roles: [], permissions: ['readings.read'], forcePasswordChange: false }

vi.mock('../api/client', () => ({ api: vi.fn() }))
const mockApi = vi.mocked(api)
const device: Device = { id: 'fixture-device', vzljotDeviceId: 1101, name: 'СПТ943', attachmentCount: 1,
  currentAttachments: [], normalizedSerial: null, active: true, observedAt: '2026-09-21T00:00:00Z' }
const metadata: ReadingChannels = {
  deviceId: device.id, vzljotDeviceId: 1101,
  channels: [{ code: 'T1', name: 'Температура', unit: '°C' }, { code: 'M1', name: 'Масса', unit: 'т' }],
  resolutions: ['RAW_HOURLY'], availableStart: '2026-08-21T00:00:00Z', availableEnd: '2026-09-21T00:00:00Z',
  source: { kind: 'SYNTHETIC', table: 'synthetic.hourly', mappingVersion: 'test', sourceUpdatedAt: '2026-09-21T00:00:00Z', timeZone: 'Europe/Moscow', intervalSeconds: 3600 },
  warnings: [{ code: 'SYNTHETIC_DATA', message: 'Учебные показания' }],
}
const page: Page = {
  items: [
    { timestamp: '2026-09-20T00:00:00Z', values: { T1: { value: 0, quality: 'OK' }, M1: { value: null, quality: 'NULL_VALUE' } } },
    { timestamp: '2026-09-20T01:00:00Z', values: { T1: { value: null, quality: 'MISSING_TIMESTAMP' }, M1: { value: 12, quality: 'DEVICE_FLAGGED' } } },
  ], nextCursor: 'next-page', totalEstimate: 24, sourceUpdatedAt: metadata.source.sourceUpdatedAt, warnings: [],
  query: { deviceId: device.id, start: '2026-09-14T00:00:00Z', end: metadata.availableEnd, channels: ['T1', 'M1'], resolution: 'RAW_HOURLY' },
  source: metadata.source, channels: metadata.channels,
}

beforeEach(() => {
  mockApi.mockReset()
  mockApi.mockImplementation(async (path) => path.includes('reading-channels') ? metadata : page)
})
afterEach(cleanup)

describe('ReadingsPage', () => {
  it('shows provenance, units, zero, null, gaps and quality flags from one response', async () => {
    render(<ReadingsPage device={device} session={session} onBack={vi.fn()} />)
    const table = await screen.findByRole('table')
    expect(screen.getByText('Учебный источник')).toBeInTheDocument()
    expect(within(table).getByText('0')).toBeInTheDocument()
    expect(within(table).getByText('Нет значения')).toBeInTheDocument()
    expect(within(table).getByText('Нет записи за час')).toBeInTheDocument()
    expect(within(table).getByText('⚠ Флаг качества прибора')).toBeInTheDocument()
    expect(within(table).getByText('T1, °C')).toBeInTheDocument()
    expect(screen.getAllByRole('img')).toHaveLength(2)
  })

  it('submits Moscow dates as UTC, preserves the query while paging, and resets its cursor on filters', async () => {
    render(<ReadingsPage device={device} session={session} onBack={vi.fn()} />)
    await screen.findByRole('table')
    fireEvent.click(screen.getByRole('button', { name: 'Следующая страница →' }))
    await waitFor(() => expect(mockApi.mock.calls.at(-1)?.[0]).toContain('cursor=next-page'))
    await screen.findByRole('table')
    fireEvent.change(screen.getByLabelText('Начало, МСК'), { target: { value: '2026-09-20T03:00' } })
    fireEvent.click(screen.getByLabelText('M1 · Масса, т'))
    fireEvent.click(screen.getByRole('button', { name: 'Показать' }))
    await waitFor(() => {
      const params = new URLSearchParams(mockApi.mock.calls.at(-1)![0].split('?')[1])
      expect(params.get('start')).toBe('2026-09-20T00:00:00.000Z')
      expect(params.get('channels')).toBe('T1')
      expect(params.has('cursor')).toBe(false)
    })
  })

  it('requires a selected channel and a positive period', async () => {
    render(<ReadingsPage device={device} session={session} onBack={vi.fn()} />)
    await screen.findByRole('table')
    fireEvent.click(screen.getByLabelText('T1 · Температура, °C'))
    fireEvent.click(screen.getByLabelText('M1 · Масса, т'))
    fireEvent.click(screen.getByRole('button', { name: 'Показать' }))
    expect(screen.getByRole('alert')).toHaveTextContent('Выберите хотя бы один канал.')
    expect(mockApi).toHaveBeenCalledTimes(2)
    fireEvent.click(screen.getByLabelText('T1 · Температура, °C'))
    fireEvent.change(screen.getByLabelText('Начало, МСК'), { target: { value: '2026-09-22T00:00' } })
    fireEvent.click(screen.getByRole('button', { name: 'Показать' }))
    expect(screen.getByRole('alert')).toHaveTextContent('Начало периода должно быть раньше конца.')
    expect(mockApi).toHaveBeenCalledTimes(2)
  })

  it('shows unavailable sources honestly and retries metadata loading', async () => {
    mockApi.mockRejectedValueOnce({ code: 'READINGS_SOURCE_UNAVAILABLE', detail: 'Источник не проверен.' })
    render(<ReadingsPage device={device} session={session} onBack={vi.fn()} />)
    expect(await screen.findByRole('alert')).toHaveTextContent('Источник не проверен.')
    expect(screen.queryByRole('table')).not.toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Повторить' }))
    expect(await screen.findByRole('table')).toBeInTheDocument()
  })

  it('handles an oversized period without showing stale results', async () => {
    render(<ReadingsPage device={device} session={session} onBack={vi.fn()} />)
    await screen.findByRole('table')
    mockApi.mockRejectedValueOnce({ code: 'READING_RANGE_REQUIRES_EXPORT', detail: 'Требуется фоновый экспорт.' })
    fireEvent.change(screen.getByLabelText('Начало, МСК'), { target: { value: '2026-07-01T03:00' } })
    fireEvent.click(screen.getByRole('button', { name: 'Показать' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Требуется фоновый экспорт.')
    expect(screen.queryByRole('table')).not.toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Показать последние 31 день' }))
    expect(await screen.findByRole('table')).toBeInTheDocument()
  })

  it('ignores a superseded request even if its response arrives last', async () => {
    render(<ReadingsPage device={device} session={session} onBack={vi.fn()} />)
    await screen.findByRole('table')
    let resolveOld!: (value: Page) => void
    mockApi.mockImplementationOnce(() => new Promise((resolve) => { resolveOld = resolve }))
    fireEvent.click(screen.getByRole('button', { name: '31 день' }))
    const signal = mockApi.mock.calls.at(-1)![1]!.signal!
    fireEvent.click(screen.getByRole('button', { name: '7 дней' }))
    await screen.findByRole('table')
    expect(signal.aborted).toBe(true)
    await act(async () => resolveOld({ ...page, items: [] }))
    expect(screen.getByRole('table')).toBeInTheDocument()
  })
})
