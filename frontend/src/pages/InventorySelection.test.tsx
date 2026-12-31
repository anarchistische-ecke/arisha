// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { act, cleanup, fireEvent, render, renderHook, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api, type Device } from '../api/client'
import { DeviceRegistry, UuteRegistry } from './InventoryPages'
import { useInventorySelection } from './useInventorySelection'
import { installDialogTestDouble } from './dialogTestDouble'

// Paging/layout/selection stay isolated from the separately tested issue-summary transport.
vi.mock('./useIssueRollups', () => ({ useIssueRollups: () => ({ items: new Map(), loading: false, retry: () => {} }) }))
vi.mock('../api/client', () => ({ api: vi.fn() }))
vi.mock('./ReadingsPage', () => ({ ReadingsPage: ({ onBack }: { onBack: () => void }) => <button onClick={onBack}>Назад из показаний</button> }))
vi.mock('./SavedViews', () => ({ SavedViews: ({ onApply }: { onApply: (settings: object) => void }) => <button onClick={() => onApply({})}>Применить тестовое представление</button> }))
const mockApi = vi.mocked(api)
const session = { authenticated: true, roles: [], permissions: ['inventory.read'], forcePasswordChange: false }
const device: Device = { id: 'one', name: 'Прибор 1', vzljotDeviceId: 1, attachmentCount: 0, normalizedSerial: null,
  active: true, observedAt: '2026-09-22T00:00:00Z', currentAttachments: [] }
const devices = [device, { ...device, id: 'two', name: 'Прибор 2', vzljotDeviceId: 2 }]
const uutes = [1, 2].map(id => ({ id: String(id), address: `Адрес ${id}`, nodeName: 'Узел', vzljotNodeId: id, reviewState: 'REVIEWED', deviceCount: 0, version: 0 }))
const page = (items: object[], nextCursor: string | null = null) => ({ items, nextCursor, totalEstimate: 3, warnings: [] })
const rowChoices = () => screen.getAllByRole('checkbox', { name: /^Выбрать:/ })
beforeEach(() => { installDialogTestDouble(); mockApi.mockReset() })
afterEach(cleanup)

it.each(['devices', 'uutes'])('supports individual, mixed, and page-only selection in %s without opening details', async resource => {
  mockApi.mockResolvedValue(page(resource === 'devices' ? devices : uutes))
  render(resource === 'devices' ? <DeviceRegistry session={session} /> : <UuteRegistry />)
  await waitFor(() => expect(rowChoices()).toHaveLength(2))
  fireEvent.click(rowChoices()[0])
  const all = screen.getByRole('checkbox', { name: 'Выбрать все на этой странице' })
  expect(all).toBePartiallyChecked()
  expect(screen.getByText('Выбрано: 1 из 500 · На текущей странице: 1')).toBeInTheDocument()
  expect(mockApi).toHaveBeenCalledTimes(1)
  fireEvent.click(all)
  expect(all).toBeChecked()
  expect(screen.getByText('Выбрано: 2 из 500 · На текущей странице: 2')).toBeInTheDocument()
  fireEvent.click(all)
  expect(all).not.toBeChecked()
  expect(screen.queryByRole('region', { name: 'Выбранные записи' })).not.toBeInTheDocument()
})

it.each(['devices', 'uutes'])('retains %s selections across pages and deselects only the visible page', async resource => {
  const first = resource === 'devices' ? devices : uutes
  const second = resource === 'devices' ? [{ ...device, id: 'three', name: 'Прибор 3', vzljotDeviceId: 3 }] : [{ ...uutes[0], id: '3', address: 'Адрес 3' }]
  mockApi.mockImplementation(async path => path.includes('cursor=') ? page(second) : page(first, 'next'))
  render(resource === 'devices' ? <DeviceRegistry session={session} /> : <UuteRegistry />)
  await waitFor(() => expect(rowChoices()).toHaveLength(2))
  fireEvent.click(rowChoices()[0])
  fireEvent.click(screen.getByRole('button', { name: 'Следующая' }))
  await screen.findByText('Страница 2')
  expect(screen.getByText('Выбрано: 1 из 500 · На текущей странице: 0')).toBeInTheDocument()
  fireEvent.click(screen.getByRole('checkbox', { name: 'Выбрать все на этой странице' }))
  expect(screen.getByText('Выбрано: 2 из 500 · На текущей странице: 1')).toBeInTheDocument()
  fireEvent.click(screen.getByRole('checkbox', { name: 'Выбрать все на этой странице' }))
  fireEvent.click(screen.getByRole('button', { name: 'Предыдущая' }))
  await screen.findByText('Страница 1')
  expect(rowChoices()[0]).toBeChecked()
  expect(rowChoices()[1]).not.toBeChecked()
})

it('retains selection through detail and readings, supports Space, and can remove a reviewed record', async () => {
  mockApi.mockImplementation(async path => path === '/devices/one' ? device : page(devices))
  render(<DeviceRegistry session={session} />)
  const opener = await screen.findByRole('button', { name: 'Открыть карточку прибора: Прибор 1' })
  fireEvent.keyDown(opener.closest('td')!, { key: ' ' })
  expect(rowChoices()[0]).toBeChecked()
  fireEvent.keyDown(opener.closest('td')!, { key: ' ', repeat: true })
  expect(rowChoices()[0]).toBeChecked()
  fireEvent.click(screen.getByText('Просмотреть выбранные записи (1)'))
  fireEvent.click(screen.getByRole('button', { name: 'Открыть выбранную запись: Прибор 1 · Equip 1' }))
  await screen.findByLabelText('Карточка прибора')
  fireEvent.click(screen.getByRole('button', { name: 'Показания · график и таблица →' }))
  fireEvent.click(await screen.findByRole('button', { name: 'Назад из показаний' }))
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  expect(rowChoices()[0]).toBeChecked()
  fireEvent.click(screen.getByText('Просмотреть выбранные записи (1)'))
  fireEvent.click(screen.getByRole('button', { name: 'Снять выбор: Прибор 1 · Equip 1' }))
  expect(rowChoices()[0]).not.toBeChecked()
})

it('returns from readings to the focused cell and scroll position without refetching or losing filters and selection', async () => {
  mockApi.mockImplementation(async path => path === '/devices/one' ? device : page(devices))
  render(<DeviceRegistry session={session} />)
  await screen.findByRole('button', { name: 'Открыть карточку прибора: Прибор 1' })
  fireEvent.change(screen.getByLabelText('Размещение', { selector: 'select' }), { target: { value: 'false' } })
  await waitFor(() => expect(mockApi.mock.calls.at(-1)![0]).toBe('/devices?limit=50&attached=false'))
  const cell = screen.getByRole('button', { name: 'Открыть карточку прибора: Прибор 1' }).closest('tr')!.querySelectorAll('td')[3]
  const viewport = screen.getByRole('table').parentElement!
  cell.focus()
  fireEvent.keyDown(cell, { key: ' ' })
  viewport.scrollLeft = 123; viewport.scrollTop = 44
  fireEvent.keyDown(cell, { key: 'Enter' })
  await screen.findByRole('dialog', { name: 'Карточка прибора' })
  fireEvent.click(screen.getByRole('button', { name: 'Показания · график и таблица →' }))
  expect(screen.queryByRole('table')).not.toBeInTheDocument()
  viewport.scrollLeft = 0; viewport.scrollTop = 0
  const calls = mockApi.mock.calls.length
  fireEvent.click(await screen.findByRole('button', { name: 'Назад из показаний' }))
  expect(cell).toHaveFocus()
  expect(viewport.scrollLeft).toBe(123)
  expect(viewport.scrollTop).toBe(44)
  expect(rowChoices()[0]).toBeChecked()
  expect(screen.getByLabelText('Размещение', { selector: 'select' })).toHaveValue('false')
  expect(mockApi).toHaveBeenCalledTimes(calls)
})

it('clears selection on changed filters and explicit view application, but keeps it while editing draft search', async () => {
  mockApi.mockResolvedValue(page(devices))
  render(<DeviceRegistry session={session} />)
  await waitFor(() => expect(rowChoices()).toHaveLength(2))
  fireEvent.click(rowChoices()[0])
  fireEvent.change(screen.getByLabelText('Поиск прибора'), { target: { value: 'Draft' } })
  expect(rowChoices()[0]).toBeChecked()
  fireEvent.click(screen.getByRole('button', { name: 'Найти' }))
  await screen.findByText('Страница 1')
  expect(rowChoices()[0]).not.toBeChecked()
  fireEvent.click(rowChoices()[0])
  fireEvent.change(screen.getByLabelText('Размещение'), { target: { value: 'false' } })
  await screen.findByText('Страница 1')
  expect(rowChoices()[0]).not.toBeChecked()
  fireEvent.click(screen.getByRole('button', { name: 'Применить тестовое представление' }))
  await screen.findByText('Страница 1')
  fireEvent.click(rowChoices()[0])
  fireEvent.click(screen.getByRole('button', { name: 'Применить тестовое представление' }))
  await screen.findByText('Страница 1')
  expect(rowChoices()[0]).not.toBeChecked()
})

it('retains selections during page errors and provides an explicit clear action', async () => {
  mockApi.mockResolvedValueOnce(page(devices, 'next')).mockRejectedValueOnce(new Error('offline'))
  render(<DeviceRegistry session={session} />)
  await waitFor(() => expect(rowChoices()).toHaveLength(2))
  fireEvent.click(rowChoices()[0])
  fireEvent.click(screen.getByRole('button', { name: 'Следующая' }))
  await screen.findByRole('alert')
  expect(screen.getByText('Выбрано: 1 из 500 · На текущей странице: 0')).toBeInTheDocument()
  expect(screen.getByRole('checkbox', { name: 'Выбрать все на этой странице' })).toBeDisabled()
  fireEvent.click(screen.getByRole('button', { name: 'Снять весь выбор' }))
  expect(screen.queryByRole('region', { name: 'Выбранные записи' })).not.toBeInTheDocument()
})

it('enforces the 500-record bound atomically and never restores selections from an old scope', () => {
  const { result, rerender } = renderHook(({ scope }) => useInventorySelection(scope), { initialProps: { scope: 'first' } })
  const records = Array.from({ length: 501 }, (_, id) => ({ id: String(id), label: `Record ${id}` }))
  act(() => result.current.togglePage(records))
  expect(result.current.items.size).toBe(0)
  act(() => result.current.togglePage(records.slice(0, 500)))
  expect(result.current.items.size).toBe(500)
  act(() => result.current.toggle(records[500]))
  expect(result.current.items.size).toBe(500)
  act(() => result.current.toggle(records[0]))
  act(() => result.current.toggle(records[500]))
  expect(result.current.items.size).toBe(500)
  expect(result.current.items.has('500')).toBe(true)
  rerender({ scope: 'second' }); expect(result.current.items.size).toBe(0)
  rerender({ scope: 'first' }); expect(result.current.items.size).toBe(0)
})
