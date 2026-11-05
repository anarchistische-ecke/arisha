// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api, type InventorySearchResults } from '../api/client'
import { GlobalSearch } from './GlobalSearch'

vi.mock('../api/client', () => ({ api: vi.fn() }))
const mockApi = vi.mocked(api)
const results: InventorySearchResults = { query: 'Search', groups: [
  { kind: 'ADDRESS', hasMore: true, items: [{ id: 'address-id', title: 'Адрес 1', subtitle: 'Address 101', observedAt: '2026-10-01T00:00:00Z', synthetic: true }] },
  { kind: 'UUTE', hasMore: false, items: [] },
  { kind: 'DEVICE', hasMore: false, items: [{ id: 'device-id', title: 'Прибор 1', subtitle: 'Equip 413', observedAt: '2026-10-01T00:00:00Z', synthetic: false }] },
  { kind: 'ISSUE', hasMore: false, items: [{ id: 'issue-id', title: 'INC-204 · Synthetic issue', subtitle: 'УУТЭ', observedAt: '2026-11-04T00:00:00Z', synthetic: false }] },
] }
beforeEach(() => { vi.useFakeTimers(); mockApi.mockReset(); mockApi.mockResolvedValue(results) })
afterEach(() => { cleanup(); vi.useRealTimers() })
async function query(value: string) {
  fireEvent.change(screen.getByRole('textbox', { name: 'Глобальный поиск' }), { target: { value } })
  await act(async () => { await vi.advanceTimersByTimeAsync(250) })
}
it('debounces typing, encodes literal input and opens a stable result identity', async () => {
  const onOpen = vi.fn(); render(<GlobalSearch onOpen={onOpen} />)
  expect(mockApi).not.toHaveBeenCalled()
  fireEvent.change(screen.getByRole('textbox'), { target: { value: 'old' } })
  await query('  %_! &  ')
  expect(mockApi).toHaveBeenCalledTimes(1)
  expect(new URLSearchParams(mockApi.mock.calls[0][0].split('?')[1]).get('q')).toBe('%_! &')
  expect(screen.getByRole('region', { name: 'Адреса' })).toBeInTheDocument()
  expect(screen.getByText('Показаны первые 5 совпадений. Уточните запрос.')).toBeInTheDocument()
  expect(screen.getByText(/Учебные данные/)).toBeInTheDocument()
  fireEvent.click(screen.getByRole('button', { name: /Прибор 1/ }))
  expect(onOpen).toHaveBeenCalledWith({ kind: 'DEVICE', id: 'device-id' })
  expect(screen.queryByRole('region', { name: 'Результаты глобального поиска' })).not.toBeInTheDocument()
})
it('aborts superseded requests and hides late results, including after close', async () => {
  let resolveOld: (value: InventorySearchResults) => void = () => {}
  mockApi.mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve }))
  render(<GlobalSearch onOpen={vi.fn()} />)
  await query('old')
  const oldSignal = mockApi.mock.calls[0][1]!.signal!
  await query('new')
  expect(oldSignal.aborted).toBe(true)
  await act(async () => { resolveOld({ ...results, groups: [] }) })
  expect(screen.getByRole('button', { name: /Прибор 1/ })).toBeInTheDocument()
  const signal = mockApi.mock.calls[1][1]!.signal!
  fireEvent.keyDown(screen.getByRole('textbox'), { key: 'Escape' })
  expect(signal.aborted).toBe(true)
  expect(screen.getByRole('textbox')).toHaveFocus()
})
it('shows errors, retries and reports empty groups without inventing matches', async () => {
  mockApi.mockRejectedValueOnce(new Error('offline'))
  render(<GlobalSearch onOpen={vi.fn()} />)
  await query('missing')
  expect(screen.getByRole('alert')).toHaveTextContent('Поиск недоступен')
  mockApi.mockResolvedValue({ query: 'missing', groups: results.groups.map(group => ({ ...group, hasMore: false, items: [] })) })
  fireEvent.click(screen.getByRole('button', { name: 'Повторить поиск' }))
  await act(async () => { await vi.advanceTimersByTimeAsync(250) })
  expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  expect(screen.getByRole('status')).toHaveTextContent('Найдено в показанных группах: 0')
})
it('supports the shortcut, Escape, outside dismissal and blank input without a request', async () => {
  render(<GlobalSearch onOpen={vi.fn()} />)
  fireEvent.keyDown(window, { key: 'k', ctrlKey: true })
  expect(screen.getByRole('textbox')).toHaveFocus()
  expect(screen.getByRole('status')).toHaveTextContent('Введите')
  await query('   ')
  expect(mockApi).not.toHaveBeenCalled()
  fireEvent.pointerDown(document.body)
  expect(screen.queryByRole('region', { name: 'Результаты глобального поиска' })).not.toBeInTheDocument()
})
it('cancels a timed-out request and stops outstanding work on unmount', async () => {
  mockApi.mockImplementation((_path, options) => new Promise((_resolve, reject) => options?.signal?.addEventListener('abort', () => reject(new Error('aborted')))))
  const view = render(<GlobalSearch onOpen={vi.fn()} />)
  await query('slow')
  await act(async () => { await vi.advanceTimersByTimeAsync(10000) })
  expect(screen.getByRole('alert')).toHaveTextContent('Поиск недоступен')
  await query('next')
  const signal = mockApi.mock.calls[1][1]!.signal!
  view.unmount(); expect(signal.aborted).toBe(true)
})

it('opens an issue by stable identity and distinguishes application changes from source observations', async () => {
  const onOpen=vi.fn();render(<GlobalSearch onOpen={onOpen} />);await query('INC-204')
  const group=screen.getByRole('region',{name:'Неисправности'})
  expect(group).toHaveTextContent('Изменено:')
  fireEvent.click(screen.getByRole('button',{name:/INC-204/}))
  expect(onOpen).toHaveBeenCalledWith({kind:'ISSUE',id:'issue-id'})
})
