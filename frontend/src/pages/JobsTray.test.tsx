// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api, downloadArtifact, downloadInventoryArtifact, type InventoryExportJob, type JobPage, type ReadingExportJob, type Session } from '../api/client'
import { JobsTray } from './JobsTray'

vi.mock('../api/client', () => ({ api: vi.fn(), downloadArtifact: vi.fn(), downloadInventoryArtifact: vi.fn() }))
const mockApi = vi.mocked(api)
const session: Session = { id: 'employee', authenticated: true, roles: ['DEVICE_MANAGER'], permissions: ['readings.read', 'readings.export', 'reports.download'], forcePasswordChange: false }
const queued: ReadingExportJob = {
  id: 'job', type: 'READING_EXPORT', format: 'XLSX', deviceId: 'device', requestedBy: 'employee', state: 'QUEUED', progressCurrent: 0, progressTotal: 24,
  queuedAt: '2026-09-21T00:00:00Z', query: { deviceId: 'device', start: '2026-09-20T00:00:00Z', end: '2026-09-21T00:00:00Z', channels: ['T1'], resolution: 'RAW_HOURLY' },
  sourceSnapshot: { deviceId: 'device', vzljotDeviceId: 1101, channels: [], resolutions: ['RAW_HOURLY'], availableStart: '2026-09-20T00:00:00Z', availableEnd: '2026-09-21T00:00:00Z', warnings: [],
    source: { kind: 'SYNTHETIC', table: 'synthetic.hourly', mappingVersion: 'test', sourceUpdatedAt: '2026-09-21T00:00:00Z', timeZone: 'Europe/Moscow', intervalSeconds: 3600 } },
}
const done: ReadingExportJob = { ...queued, state: 'SUCCEEDED', progressCurrent: 24,
  artifact: { id: 'artifact', filename: 'readings.xlsx', sizeBytes: 500, sha256: 'a'.repeat(64), retainUntil: '2031-09-21T00:00:00Z', expired: false } }
const page = (jobs = [queued], nextCursor: string | null = null): JobPage => ({ items: jobs.map(job => ({ job, deviceName: 'СПТ940' })), nextCursor, activeCount: jobs.filter(job => ['QUEUED', 'RUNNING'].includes(job.state)).length })
beforeEach(() => { mockApi.mockReset(); mockApi.mockResolvedValue(page()); vi.mocked(downloadArtifact).mockReset() })
afterEach(() => { cleanup(); vi.useRealTimers() })

it('polls persisted progress and downloads the completed artifact', async () => {
  vi.useFakeTimers()
  mockApi.mockResolvedValueOnce(page()).mockResolvedValue(page([done]))
  await act(async () => { render(<JobsTray session={session} onClose={vi.fn()} />) })
  expect(screen.getByText('Активных заданий: 1')).toBeInTheDocument()
  await act(async () => { await vi.advanceTimersByTimeAsync(3000) })
  expect(screen.getByText('Активных заданий: 0')).toBeInTheDocument()
  await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Скачать XLSX' })) })
  expect(downloadArtifact).toHaveBeenCalledWith('artifact', 'readings.xlsx')
})

it('resets keyset pages when filters change and rejects late responses', async () => {
  let resolveOld: (value: JobPage) => void = () => {}
  mockApi.mockResolvedValueOnce(page([queued], 'next-token'))
    .mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve as typeof resolveOld }))
    .mockResolvedValue(page([]))
  render(<JobsTray session={session} onClose={vi.fn()} />)
  await waitFor(() => expect(screen.getByRole('button', { name: 'Далее' })).toBeEnabled())
  fireEvent.click(screen.getByRole('button', { name: 'Далее' }))
  await waitFor(() => expect(mockApi.mock.calls[1][0]).toContain('cursor=next-token'))
  fireEvent.change(screen.getByRole('combobox', { name: 'Чьи задания' }), { target: { value: 'all' } })
  expect(await screen.findByText('Заданий по выбранным условиям нет.')).toBeInTheDocument()
  await act(async () => { resolveOld(page([done])) })
  expect(screen.queryByRole('button', { name: 'Скачать XLSX' })).not.toBeInTheDocument()
  expect(mockApi.mock.calls[2][0]).toBe('/jobs?scope=all&limit=25')
  expect(screen.getByText('Страница 1')).toBeInTheDocument()
  fireEvent.change(screen.getByRole('combobox', { name: 'Состояние задания' }), { target: { value: 'ACTIVE' } })
  await waitFor(() => expect(mockApi.mock.calls.at(-1)?.[0]).toBe('/jobs?scope=all&state=ACTIVE&limit=25'))
})

it('refreshes authoritative state after a cancellation race and displays the conflict', async () => {
  mockApi.mockImplementation(async (_path, init) => {
    if (init?.method === 'POST') throw { detail: 'Задание уже формируется.' }
    return page()
  })
  render(<JobsTray session={session} onClose={vi.fn()} />)
  fireEvent.click(await screen.findByRole('button', { name: 'Отменить' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('Задание уже формируется.')
  await waitFor(() => expect(mockApi).toHaveBeenCalledWith('/jobs/job/cancel', { method: 'POST' }))
  await waitFor(() => expect(mockApi.mock.calls.filter(call => call[0].startsWith('/jobs?'))).toHaveLength(2))
})

it('offers cancellation only to the author or administrator for queued jobs', async () => {
  mockApi.mockResolvedValue(page([{ ...queued, requestedBy: 'other' }, { ...queued, id: 'running', state: 'RUNNING' }]))
  const result = render(<JobsTray session={session} onClose={vi.fn()} />)
  await screen.findAllByText('СПТ940')
  expect(screen.queryByRole('button', { name: 'Отменить' })).not.toBeInTheDocument()
  result.rerender(<JobsTray session={{ ...session, permissions: [...session.permissions, 'integrations.manage'] }} onClose={vi.fn()} />)
  expect(screen.getAllByRole('button', { name: 'Отменить' })).toHaveLength(1)
})

it('allows viewer downloads without cancellation and excludes expired files', async () => {
  mockApi.mockResolvedValue(page([queued, done, { ...done, id: 'expired', artifact: { ...done.artifact!, expired: true } }]))
  render(<JobsTray session={{ ...session, roles: ['VIEWER'], permissions: ['readings.read', 'reports.download'] }} onClose={vi.fn()} />)
  expect(await screen.findByRole('button', { name: 'Скачать XLSX' })).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Отменить' })).not.toBeInTheDocument()
  expect(screen.getByText('Срок хранения истёк')).toBeInTheDocument()
})

it('recovers from failed list requests and closes with Escape', async () => {
  mockApi.mockRejectedValueOnce(new Error('offline')).mockResolvedValue(page([]))
  const close = vi.fn()
  render(<JobsTray session={session} onClose={close} />)
  await screen.findByRole('alert')
  fireEvent.click(screen.getByRole('button', { name: 'Повторить' }))
  await screen.findByText('Заданий по выбранным условиям нет.')
  fireEvent.keyDown(window, { key: 'Escape' })
  expect(close).toHaveBeenCalledTimes(1)
})

const inventory: InventoryExportJob = {
  id: 'inventory-job', type: 'INVENTORY_EXPORT', format: 'XLSX', requestedBy: 'employee', state: 'RUNNING',
  progressCurrent: 0, progressTotal: 2, queuedAt: '2026-10-01T00:00:00Z',
  inputs: { mode: 'SELECTED', selectedCount: 2 }, source: { capturedAt: '2026-10-01T00:00:00Z', sources: [] },
  snapshotSha256: 'b'.repeat(64), inputRetainUntil: '2031-10-01T00:00:00Z', inputsExpired: false,
}
const inventorySession = { ...session, permissions: [...session.permissions, 'inventory.read'] }

it('switches to inventory jobs, restricts all scope and cancels an active export', async () => {
  mockApi.mockImplementation(async path => path.startsWith('/inventory-export-jobs')
    ? { items: [{ job: inventory }], nextCursor: null, activeCount: 1 } : page())
  render(<JobsTray session={inventorySession} onClose={vi.fn()} />)
  fireEvent.change(screen.getByLabelText('Тип задания'), { target: { value: 'inventory' } })
  await screen.findByText('Реестр приборов · XLSX')
  expect(screen.getByRole('option', { name: 'Все сотрудники' })).toBeDisabled()
  fireEvent.click(screen.getByRole('button', { name: 'Отменить' }))
  await waitFor(() => expect(mockApi).toHaveBeenCalledWith('/inventory-export-jobs/inventory-job/cancel', { method: 'POST' }))
})

it('retries the frozen inventory snapshot with a stable key after a failed response', async () => {
  const failed = { ...inventory, state: 'FAILED' as const }
  mockApi.mockImplementation(async (path, init) => {
    if (init?.method === 'POST') throw { detail: 'Ответ не получен' }
    return path.startsWith('/inventory-export-jobs') ? { items: [{ job: failed }], nextCursor: null, activeCount: 0 } : page()
  })
  render(<JobsTray session={inventorySession} onClose={vi.fn()} />)
  fireEvent.change(screen.getByLabelText('Тип задания'), { target: { value: 'inventory' } })
  fireEvent.click(await screen.findByRole('button', { name: 'Повторить сохранённый снимок' }))
  await screen.findByRole('alert')
  await waitFor(() => expect(screen.getByRole('button', { name: 'Повторить сохранённый снимок' })).toBeEnabled())
  fireEvent.click(screen.getByRole('button', { name: 'Повторить сохранённый снимок' }))
  await waitFor(() => expect(mockApi.mock.calls.filter(([path]) => path.endsWith('/retry'))).toHaveLength(2))
  const calls = mockApi.mock.calls.filter(([path]) => path.endsWith('/retry'))
  expect(calls[0][1]?.headers).toEqual(calls[1][1]?.headers)
})

it('uses the inventory artifact download route and hides expired retry actions', async () => {
  const ready = { ...inventory, state: 'SUCCEEDED' as const, artifact: { ...done.artifact!, filename: 'inventory.xlsx' } }
  mockApi.mockImplementation(async path => path.startsWith('/inventory-export-jobs')
    ? { items: [{ job: ready }, { job: { ...inventory, id: 'expired-inventory', state: 'FAILED', inputsExpired: true } }], nextCursor: null, activeCount: 0 } : page())
  render(<JobsTray session={inventorySession} onClose={vi.fn()} />)
  fireEvent.change(screen.getByLabelText('Тип задания'), { target: { value: 'inventory' } })
  fireEvent.click(await screen.findByRole('button', { name: 'Скачать XLSX' }))
  await waitFor(() => expect(downloadInventoryArtifact).toHaveBeenCalledWith('artifact', 'inventory.xlsx'))
  expect(screen.queryByRole('button', { name: 'Повторить сохранённый снимок' })).not.toBeInTheDocument()
  expect(screen.getByText('Срок повтора снимка истёк')).toBeInTheDocument()
})
