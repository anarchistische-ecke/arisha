// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api, type HistoryEvent } from '../api/client'
import { HistoryPage } from './HistoryPage'

vi.mock('../api/client', () => ({ api: vi.fn() }))
const mockApi = vi.mocked(api)
const observation: HistoryEvent = {
  id: 'external', entityType: 'DEVICE', entityId: 'device', eventType: 'SOURCE_CHANGED', source: 'VZLJOT_EXTERNAL',
  actorUserId: null, actorName: null, precision: 'OBSERVATION_ONLY', occurredAt: null,
  observedAfter: '2026-09-30T09:58:00Z', observedAt: '2026-09-30T10:00:00Z', changedFields: ['serial'],
  beforeValues: { name: 'СПТ940', serial: 'OLD' }, afterValues: { name: 'СПТ940', serial: 'NEW' }, details: {},
}
beforeEach(() => { mockApi.mockReset(); mockApi.mockResolvedValue({ items: [observation], nextCursor: null }) })
afterEach(cleanup)

it('shows imported UUTE events and lets operators filter them', async () => {
  mockApi.mockResolvedValue({ items: [{ ...observation, id: 'import', entityType: 'UUTE',
    eventType: 'UUTE_BASELINE_IMPORTED', source: 'APPLICATION', actorName: 'Администратор',
    actorUserId: 'actor', precision: 'EXACT', occurredAt: '2026-11-04T03:00:00Z', observedAfter: null,
    beforeValues: null, afterValues: { nodeId: 'node', sourceRow: 42, reviewState: 'REVIEWED' },
    changedFields: ['nodeId', 'sourceRow', 'reviewState'], details: { importId: 'receipt-id' },
  }], nextCursor: null })
  render(<HistoryPage />)
  expect(await screen.findByRole('heading', { name: 'УУТЭ добавлен из проверенного реестра' })).toBeInTheDocument()
  expect(screen.getByText('Приложение · Администратор')).toBeInTheDocument()
  fireEvent.click(screen.getByText('Подробнее'))
  expect(screen.getByRole('cell', { name: '42' })).toBeInTheDocument()
  fireEvent.change(screen.getByLabelText('Объект'), { target: { value: 'UUTE' } })
  fireEvent.change(screen.getByLabelText('Событие'), { target: { value: 'UUTE_BASELINE_IMPORTED' } })
  fireEvent.click(screen.getByRole('button', { name: 'Применить' }))
  expect(mockApi.mock.lastCall?.[0]).toContain('entityType=UUTE')
  expect(mockApi.mock.lastCall?.[0]).toContain('eventType=UUTE_BASELINE_IMPORTED')
})

it('shows changed values and honest observation time without inventing a source actor', async () => {
  render(<HistoryPage />)
  expect(await screen.findByRole('heading', { name: 'Обнаружено изменение прибора' })).toBeInTheDocument()
  expect(screen.getByText('Vzljot · автор неизвестен')).toBeInTheDocument()
  expect(screen.getByText(/Интервал наблюдений не гарантирует время изменения/)).toBeInTheDocument()
  expect(screen.getByText(/Предыдущее наблюдение:/)).toHaveTextContent('12:58:00')
  fireEvent.click(screen.getByText('Подробнее'))
  expect(screen.getByRole('cell', { name: 'OLD' })).toBeInTheDocument()
  expect(screen.getByRole('cell', { name: 'NEW' })).toBeInTheDocument()
  expect(screen.getByRole('button', { name: 'Следующая' })).toBeDisabled()
})

it('renders exact application operations and deleted view state safely as text', async () => {
  mockApi.mockResolvedValue({ items: [{ ...observation, id: 'app', entityType: 'SAVED_VIEW', eventType: 'SAVED_VIEW_DELETED',
    source: 'APPLICATION', actorName: 'Иван', actorUserId: 'actor', precision: 'EXACT', occurredAt: '2026-09-30T10:00:00Z',
    observedAfter: null, beforeValues: { name: '<script>private</script>' }, afterValues: null, changedFields: ['name'],
  }], nextCursor: null })
  render(<HistoryPage />)
  expect(await screen.findByRole('heading', { name: 'Представление удалено' })).toBeInTheDocument()
  expect(screen.getByText('Приложение · Иван')).toBeInTheDocument()
  expect(screen.getByRole('cell', { name: '<script>private</script>' })).toBeInTheDocument()
  expect(screen.getByRole('cell', { name: 'Не указано' })).toBeInTheDocument()
  expect(document.querySelector('script')).toBeNull()
  expect(screen.queryByText(/Точное время изменения в источнике неизвестно/)).not.toBeInTheDocument()
})

it('applies filters from page one and encodes Moscow dates with an exclusive end', async () => {
  mockApi.mockResolvedValue({ items: [observation], nextCursor: 'cursor-old' })
  render(<HistoryPage />)
  fireEvent.click(await screen.findByRole('button', { name: 'Следующая' }))
  expect(await screen.findByText('Страница 2')).toBeInTheDocument()
  expect(mockApi.mock.lastCall?.[0]).toContain('cursor=cursor-old')
  fireEvent.change(screen.getByLabelText('Источник'), { target: { value: 'VZLJOT_EXTERNAL' } })
  fireEvent.change(screen.getByLabelText('Изменённое поле'), { target: { value: 'serial' } })
  fireEvent.change(screen.getByLabelText('От · МСК'), { target: { value: '2026-09-30T12:00' } })
  fireEvent.change(screen.getByLabelText('До · МСК, не включая'), { target: { value: '2026-09-30T13:00' } })
  fireEvent.click(screen.getByRole('button', { name: 'Применить' }))
  expect(await screen.findByText('Страница 1')).toBeInTheDocument()
  const query = new URLSearchParams(String(mockApi.mock.lastCall?.[0]).split('?')[1])
  expect(query.get('from')).toBe('2026-09-30T12:00:00+03:00')
  expect(query.get('to')).toBe('2026-09-30T13:00:00+03:00')
  expect(query.get('changedField')).toBe('serial')
  expect(query.has('cursor')).toBe(false)
  fireEvent.click(screen.getByRole('button', { name: 'Обновить историю' }))
  expect(mockApi.mock.lastCall?.[0]).not.toContain('cursor=')
})

it('rejects reversed dates without requesting an invalid period', async () => {
  render(<HistoryPage />)
  await screen.findByRole('heading', { name: 'Обнаружено изменение прибора' })
  fireEvent.change(screen.getByLabelText('От · МСК'), { target: { value: '2026-09-30T14:00' } })
  fireEvent.change(screen.getByLabelText('До · МСК, не включая'), { target: { value: '2026-09-30T13:00' } })
  fireEvent.click(screen.getByRole('button', { name: 'Применить' }))
  expect(screen.getByRole('alert')).toHaveTextContent('Начало периода должно быть раньше конца.')
  expect(mockApi).toHaveBeenCalledTimes(1)
})

it('retries failures and ignores aborted responses after filters change', async () => {
  mockApi.mockRejectedValueOnce(new Error('offline'))
  render(<HistoryPage />)
  fireEvent.click(await screen.findByRole('button', { name: 'Повторить' }))
  await screen.findByRole('heading', { name: 'Обнаружено изменение прибора' })
  let resolveOld: (value: unknown) => void = () => {}
  mockApi.mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve }))
  fireEvent.click(screen.getByRole('button', { name: 'Обновить историю' }))
  const signal = mockApi.mock.lastCall?.[1]?.signal
  mockApi.mockResolvedValue({ items: [], nextCursor: null })
  fireEvent.change(screen.getByLabelText('Автор'), { target: { value: 'ME' } })
  fireEvent.click(screen.getByRole('button', { name: 'Применить' }))
  expect(signal?.aborted).toBe(true)
  expect(await screen.findByText('Событий по выбранным условиям нет.')).toBeInTheDocument()
  await act(async () => { resolveOld({ items: [observation], nextCursor: null }) })
  expect(screen.queryByRole('heading', { name: 'Обнаружено изменение прибора' })).not.toBeInTheDocument()
})
