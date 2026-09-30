// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api, downloadArtifact, type ReadingExportJob, type ReadingQuery, type Session } from '../api/client'
import { ReadingExports } from './ReadingExports'

vi.mock('../api/client', () => ({ api: vi.fn(), downloadArtifact: vi.fn() }))
const mockApi = vi.mocked(api)
const query: ReadingQuery = { deviceId: 'device', start: '2026-08-12T00:00:00Z', end: '2026-09-21T00:00:00Z', channels: ['T1', 'M1'], resolution: 'RAW_HOURLY' }
const session: Session = { id: 'employee', authenticated: true, roles: ['DEVICE_MANAGER'], permissions: ['readings.read', 'readings.export', 'reports.download'], forcePasswordChange: false }
const queued: ReadingExportJob = {
  id: 'job', type: 'READING_EXPORT', format: 'CSV', deviceId: 'device', requestedBy: 'employee', state: 'QUEUED', progressCurrent: 0, progressTotal: 960,
  queuedAt: '2026-09-21T00:00:00Z', query,
  sourceSnapshot: { deviceId: 'device', vzljotDeviceId: 1101, channels: [], resolutions: ['RAW_HOURLY'],
    availableStart: query.start, availableEnd: query.end, warnings: [],
    source: { kind: 'SYNTHETIC', table: 'synthetic.hourly', mappingVersion: 'test', sourceUpdatedAt: query.end, timeZone: 'Europe/Moscow', intervalSeconds: 3600 } },
}
const done: ReadingExportJob = { ...queued, state: 'SUCCEEDED', progressCurrent: 960,
  artifact: { id: 'artifact', filename: 'readings-job.csv', sizeBytes: 500, sha256: 'a'.repeat(64), retainUntil: '2031-09-21T00:00:00Z', expired: false } }

beforeEach(() => { mockApi.mockReset(); mockApi.mockResolvedValue([]); vi.mocked(downloadArtifact).mockReset() })
afterEach(() => { cleanup(); vi.useRealTimers() })

describe('reading exports', () => {
  it('changes the retry key when switching to XLSX and downloads the XLSX artifact', async () => {
    const xlsx = { ...done, format: 'XLSX' as const, artifact: { ...done.artifact!, filename: 'readings-job.xlsx' } }
    let requests = 0
    mockApi.mockImplementation(async (_path, init) => {
      if (init?.method === 'POST') {
        if (++requests === 1) throw new Error('connection lost')
        return xlsx
      }
      return [xlsx]
    })
    render(<ReadingExports query={query} deviceId="device" session={session} />)
    fireEvent.click(screen.getByRole('button', { name: 'Создать CSV' }))
    await screen.findByRole('alert')
    fireEvent.change(screen.getByRole('combobox', { name: 'Формат экспорта' }), { target: { value: 'XLSX' } })
    fireEvent.click(screen.getByRole('button', { name: 'Создать XLSX' }))
    await screen.findByText('Экспорт зарегистрирован. Текущее состояние показано в списке заданий.')
    const posts = mockApi.mock.calls.filter((call) => call[1]?.method === 'POST')
    expect(JSON.parse(posts[1][1]!.body as string).format).toBe('XLSX')
    expect(posts[1][1]!.headers).not.toEqual(posts[0][1]!.headers)
    fireEvent.click(await screen.findByRole('button', { name: 'Скачать XLSX' }))
    await waitFor(() => expect(downloadArtifact).toHaveBeenCalledWith('artifact', 'readings-job.xlsx'))
  })

  it('creates an export for the entire applied period and reuses the key after an uncertain failure', async () => {
    let requests = 0
    mockApi.mockImplementation(async (_path, init) => {
      if (init?.method === 'POST') {
        if (++requests === 1) throw new Error('connection lost')
        return queued
      }
      return requests >= 2 ? [queued] : []
    })
    render(<ReadingExports query={query} deviceId="device" session={session} />)
    fireEvent.click(screen.getByRole('button', { name: 'Создать CSV' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Повторите запрос')
    fireEvent.click(screen.getByRole('button', { name: 'Создать CSV' }))
    expect(await screen.findByText('В очереди · Учебные данные')).toBeInTheDocument()
    const posts = mockApi.mock.calls.filter((call) => call[1]?.method === 'POST')
    expect(posts).toHaveLength(2)
    expect(posts[0][1]!.headers).toEqual(posts[1][1]!.headers)
    expect(JSON.parse(posts[1][1]!.body as string)).toEqual({ start: query.start, end: query.end, channels: ['M1', 'T1'], resolution: 'RAW_HOURLY', format: 'CSV' })
  })

  it('polls active jobs until a download becomes available', async () => {
    vi.useFakeTimers()
    mockApi.mockResolvedValueOnce([queued]).mockResolvedValue([done])
    await act(async () => { render(<ReadingExports query={query} deviceId="device" session={session} />) })
    expect(screen.getByText('В очереди · Учебные данные')).toBeInTheDocument()
    await act(async () => { await vi.advanceTimersByTimeAsync(3000) })
    expect(screen.getByRole('button', { name: 'Скачать CSV' })).toBeInTheDocument()
  })

  it('lets viewers download retained artifacts during a source outage without offering creation', async () => {
    mockApi.mockResolvedValue([done])
    const viewer: Session = { ...session, roles: ['VIEWER'], permissions: ['readings.read', 'reports.download'] }
    render(<ReadingExports query={null} deviceId="device" session={viewer} />)
    fireEvent.click(await screen.findByRole('button', { name: 'Скачать CSV' }))
    await waitFor(() => expect(downloadArtifact).toHaveBeenCalledWith('artifact', 'readings-job.csv'))
    expect(screen.queryByRole('button', { name: 'Создать CSV' })).not.toBeInTheDocument()
    expect(screen.getByText('Ранее созданные файлы доступны независимо от состояния источника.')).toBeInTheDocument()
  })

  it('shows download errors and keeps expired artifacts unavailable', async () => {
    mockApi.mockResolvedValue([done, { ...done, id: 'expired', artifact: { ...done.artifact!, expired: true } }])
    vi.mocked(downloadArtifact).mockRejectedValue({ detail: 'Файл не прошёл проверку целостности.' })
    render(<ReadingExports query={query} deviceId="device" session={session} />)
    fireEvent.click(await screen.findByRole('button', { name: 'Скачать CSV' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('не прошёл проверку')
    expect(screen.getByText('Срок хранения истёк')).toBeInTheDocument()
  })

  it('only offers cancellation for the author’s queued job and refreshes after cancellation', async () => {
    let cancelled = false
    mockApi.mockImplementation(async (_path, init) => {
      if (init?.method === 'POST') { cancelled = true; return { ...queued, state: 'CANCELLED' } }
      return [{ ...queued, state: cancelled ? 'CANCELLED' : 'QUEUED' }, { ...queued, id: 'other-job', requestedBy: 'other' }]
    })
    render(<ReadingExports query={query} deviceId="device" session={session} />)
    fireEvent.click(await screen.findByRole('button', { name: 'Отменить' }))
    expect(await screen.findByText('Отменён · Учебные данные')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Отменить' })).not.toBeInTheDocument()
  })
})
