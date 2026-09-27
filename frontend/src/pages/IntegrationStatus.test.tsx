// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api, type IntegrationStatus, type Session } from '../api/client'
import { IntegrationStatusPage } from './IntegrationStatus'
import { useIntegrationStatus } from './integrationHealthModel'
import { Workspace } from './Workspace'

vi.mock('../api/client', () => ({ api: vi.fn() }))
const mockApi = vi.mocked(api)
const health: IntegrationStatus = {
  checkedAt: '2026-09-21T12:00:00Z', state: 'DISABLED',
  connectors: [
    { code: 'VZLJOT_READ', state: 'DISABLED', reasonCode: 'DISABLED_BY_CONFIGURATION' },
    { code: 'VZLJOT_WRITE', state: 'DISABLED', reasonCode: 'WRITE_GATE_LOCKED' },
    { code: 'GOOGLE_SHEETS', state: 'DISABLED', reasonCode: 'DISABLED_BY_CONFIGURATION' },
  ],
  snapshot: { origin: 'SYNTHETIC', freshness: 'FRESH', recordCount: 18, syntheticRecordCount: 18,
    oldestObservedAt: '2026-09-21T11:58:00Z', newestObservedAt: '2026-09-21T11:58:00Z', staleAfterSeconds: 600 },
}
const viewer: Session = { authenticated: true, roles: ['VIEWER'], permissions: ['inventory.read'], forcePasswordChange: false }
function TestPage() { return <IntegrationStatusPage view={useIntegrationStatus()} /> }

beforeEach(() => { mockApi.mockReset(); mockApi.mockResolvedValue(health) })
afterEach(() => { cleanup(); vi.useRealTimers() })

it('lets a viewer open shared health from the overview without requesting administrative evidence', async () => {
  render(<Workspace session={viewer} onSignedOut={vi.fn()} />)
  fireEvent.click(await screen.findByRole('button', { name: 'Состояние интеграций →' }))
  expect(await screen.findByRole('heading', { name: 'Учебные данные' })).toBeInTheDocument()
  expect(screen.getByText('Учебные записи не подтверждают подключение к Vzljot или актуальность реальных данных.')).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Администрирование' })).not.toBeInTheDocument()
  expect(mockApi.mock.calls.map(call => call[0])).toEqual(['/integration-health'])
})

it('polls freshness, marks failed refresh as unknown, and recovers while preserving last evidence', async () => {
  vi.useFakeTimers()
  await act(async () => { render(<TestPage />) })
  mockApi.mockResolvedValueOnce({ ...health, state: 'STALE', snapshot: { ...health.snapshot, freshness: 'STALE' } })
  await act(async () => { await vi.advanceTimersByTimeAsync(30000) })
  expect(screen.getByText('Есть наблюдения старше 10 минут')).toBeInTheDocument()
  mockApi.mockRejectedValueOnce(new Error('offline'))
  await act(async () => { await vi.advanceTimersByTimeAsync(30000) })
  expect(screen.getByRole('alert')).toHaveTextContent('Состояние неизвестно')
  expect(screen.getByRole('heading', { name: 'Учебные данные' })).toBeInTheDocument()
  await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Обновить состояние' })) })
  expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  expect(screen.getByText('Наблюдения не старше 10 минут')).toBeInTheDocument()
})

it('aborts a superseded request and ignores its late response', async () => {
  let resolveOld: (value: IntegrationStatus) => void = () => {}
  mockApi.mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve }))
  render(<TestPage />)
  const oldSignal = mockApi.mock.calls[0][1]!.signal!
  fireEvent.click(screen.getByRole('button', { name: 'Обновить состояние' }))
  expect(oldSignal.aborted).toBe(true)
  expect(await screen.findByRole('heading', { name: 'Учебные данные' })).toBeInTheDocument()
  await act(async () => { resolveOld({ ...health, snapshot: { ...health.snapshot, origin: 'EMPTY' } }) })
  expect(screen.queryByRole('heading', { name: 'Снимок отсутствует' })).not.toBeInTheDocument()
  const latestSignal = mockApi.mock.calls[1][1]!.signal!
  cleanup()
  expect(latestSignal.aborted).toBe(true)
})

it('shows a timed-out initial request as unknown and retries on the next poll', async () => {
  vi.useFakeTimers()
  mockApi.mockImplementationOnce((_path, init) => new Promise((_resolve, reject) => {
    init!.signal!.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')))
  }))
  await act(async () => { render(<TestPage />) })
  await act(async () => { await vi.advanceTimersByTimeAsync(10000) })
  expect(screen.getByRole('alert')).toHaveTextContent('Состояние неизвестно')
  expect(screen.queryByText('Загружаем состояние…')).not.toBeInTheDocument()
  await act(async () => { await vi.advanceTimersByTimeAsync(30000) })
  expect(screen.getByRole('heading', { name: 'Учебные данные' })).toBeInTheDocument()
})

it('keeps requested unimplemented connectors unavailable and displays mixed stale data explicitly', () => {
  render(<IntegrationStatusPage view={{ health: { ...health, state: 'UNAVAILABLE',
    connectors: [{ code: 'VZLJOT_READ', state: 'UNAVAILABLE', reasonCode: 'LIVE_ADAPTER_NOT_IMPLEMENTED' }],
    snapshot: { ...health.snapshot, origin: 'MIXED', freshness: 'STALE' } }, failed: false, refresh: vi.fn() }} />)
  expect(screen.getByText('Недоступно')).toBeInTheDocument()
  expect(screen.getByText(/рабочий адаптер ещё не реализован/)).toBeInTheDocument()
  expect(screen.getByRole('heading', { name: 'Снимок содержит учебные данные' })).toBeInTheDocument()
  expect(screen.getByText('Есть наблюдения старше 10 минут')).toBeInTheDocument()
})
