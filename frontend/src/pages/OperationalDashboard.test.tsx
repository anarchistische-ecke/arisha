// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api, type OperationalSnapshot } from '../api/client'
import { OperationalDashboard } from './OperationalDashboard'

vi.mock('../api/client', () => ({ api: vi.fn() }))
const mockApi = vi.mocked(api)
const value = (n: number) => ({ available: true, value: n })
const snapshot: OperationalSnapshot = {
  sampledAt: '2026-10-05T19:00:00Z', state: 'WARNING',
  http: { requests: value(100), serverErrors: value(1), meanDurationMs: value(20), maxDurationMs: value(200) },
  jvm: { heapUsedBytes: value(1048576), heapMaxBytes: value(2097152), liveThreads: value(12), uptimeSeconds: value(60), cpuUsage: { available: false } },
  jobs: { inventory: { queued: 2, running: 1, failedLastDay: 0, succeededLastDay: 1, cancelledLastDay: 0, staleRunning: 1 } },
  outboxPending: 4, inventory: { fullOwners: value(0), paused: value(0) }, reasonCodes: ['EXPORT_WORKER_STALE'],
}
beforeEach(() => { mockApi.mockReset(); mockApi.mockImplementation(async path => path.includes('/current') ? snapshot : path.includes('/history') ? { items: [snapshot] } : { items: [], pendingCount: 0, destination: 'DISABLED' }) })
afterEach(() => { cleanup(); vi.useRealTimers() })
it('shows actual aggregates, unavailable CPU, queued work and disabled delivery', async () => {
  render(<OperationalDashboard />)
  await screen.findByText('Формирование экспорта прервано', { selector: 'li' })
  expect(screen.getByText('Нет данных')).toBeInTheDocument()
  expect(screen.getByText('1 МиБ / 2 МиБ')).toBeInTheDocument()
  expect(screen.getByRole('table', { name: 'Состояние очередей экспорта' })).toHaveTextContent('Реестр приборов')
  fireEvent.click(screen.getByText('Доставка эксплуатационных сигналов'))
  expect(screen.getByText(/Доставка отключена. Реальный получатель не настроен/)).toBeInTheDocument()
})
it('shows unknown state after failed refresh and recovers without retaining a healthy badge', async () => {
  mockApi.mockImplementation(async path => { if (path.includes('/current')) throw new Error('private driver message'); return { items: [], pendingCount: 0, destination: 'DISABLED' } })
  render(<OperationalDashboard />)
  expect(await screen.findByRole('alert')).toHaveTextContent('Состояние неизвестно')
  expect(screen.queryByText('Проверки в норме')).not.toBeInTheDocument()
  expect(screen.queryByText(/private/)).not.toBeInTheDocument()
  mockApi.mockImplementation(async path => path.includes('/current') ? { ...snapshot, state: 'OK', reasonCodes: [] } : { items: [], pendingCount: 0, destination: 'DISABLED' })
  fireEvent.click(screen.getByRole('button', { name: 'Обновить мониторинг' }))
  await screen.findByText(/Проверки в норме/)
})
it('paginates history with an encoded timestamp and polls current observations', async () => {
  const next = '2026-10-05T18:59:00Z'
  mockApi.mockImplementation(async path => path.includes('/current') ? snapshot : path.includes('/history') ? { items: [snapshot], nextCursor: path.includes('cursor=') ? null : next } : { items: [], pendingCount: 0, destination: 'DISABLED' })
  render(<OperationalDashboard />)
  await waitFor(() => expect(screen.getByRole('button', { name: 'Ранее' })).toBeEnabled())
  fireEvent.click(screen.getByText('История проверок'))
  fireEvent.click(screen.getByRole('button', { name: 'Ранее' }))
  await waitFor(() => expect(mockApi.mock.calls.some(([path]) => path.includes('cursor=2026-10-05T18%3A59%3A00Z'))).toBe(true))
  expect(screen.getByText('Страница 2')).toBeInTheDocument()
})
it('polls all three observations every thirty seconds and aborts on unmount', async () => {
  vi.useFakeTimers()
  const result = render(<OperationalDashboard />)
  await act(async () => {})
  expect(mockApi).toHaveBeenCalledTimes(3)
  await act(async () => { await vi.advanceTimersByTimeAsync(30000) })
  expect(mockApi).toHaveBeenCalledTimes(6)
  const signals = mockApi.mock.calls.slice(-3).map(([, init]) => init!.signal!)
  result.unmount()
  expect(signals.every(signal => signal.aborted)).toBe(true)
})
