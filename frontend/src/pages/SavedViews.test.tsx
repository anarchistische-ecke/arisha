// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api, type SavedView } from '../api/client'
import { SavedViews } from './SavedViews'
import { DeviceRegistry, UuteRegistry } from './InventoryPages'

vi.mock('../api/client', () => ({ api: vi.fn() }))
vi.mock('./ReadingsPage', () => ({ ReadingsPage: () => null }))
const mockApi = vi.mocked(api)
const saved: SavedView = { id: 'view', name: 'Без привязки', resourceType: 'DEVICES', isDefault: false, configuration: { q: 'СПТ', attached: false, density: 'COMFORTABLE', hiddenColumns: ['serial'], columnOrder: ['attachmentCount', 'serial', 'type', 'address', 'verification'], columnWidths: { serial: 231 } }, version: 3, updatedAt: '2026-09-22T00:00:00Z' }
beforeEach(() => { mockApi.mockReset(); mockApi.mockResolvedValue([saved]) })
afterEach(cleanup)

it('applies a personal view only on explicit request and preserves false', async () => {
  const apply = vi.fn()
  render(<SavedViews resourceType="DEVICES" configuration={{}} onApply={apply} />)
  await screen.findByRole('option', { name: saved.name })
  expect(apply).not.toHaveBeenCalled()
  fireEvent.change(screen.getByLabelText('Личное представление'), { target: { value: 'view' } })
  expect(apply).not.toHaveBeenCalled()
  fireEvent.click(screen.getByRole('button', { name: 'Применить' }))
  expect(apply).toHaveBeenCalledWith(saved.configuration)
})

it('creates a view from applied settings and updates it with its returned version', async () => {
  mockApi.mockResolvedValueOnce([]).mockResolvedValueOnce({ ...saved, version: 0 }).mockResolvedValueOnce({ ...saved, name: 'Новое имя', version: 1 })
  render(<SavedViews resourceType="DEVICES" configuration={saved.configuration} onApply={vi.fn()} />)
  await waitFor(() => expect(screen.getByLabelText('Личное представление')).toBeEnabled())
  fireEvent.change(screen.getByLabelText('Название представления'), { target: { value: ' Без привязки ' } })
  fireEvent.click(screen.getByRole('button', { name: 'Сохранить как новое' }))
  await screen.findByText('Представление сохранено.')
  expect(JSON.parse(mockApi.mock.calls[1][1]!.body as string)).toEqual({ name: saved.name, resourceType: 'DEVICES', isDefault: false, configuration: saved.configuration })
  fireEvent.change(screen.getByLabelText('Название представления'), { target: { value: 'Новое имя' } })
  fireEvent.click(screen.getByRole('button', { name: 'Обновить выбранное' }))
  await waitFor(() => expect(screen.getByLabelText('Название представления')).toBeEnabled())
  expect(mockApi.mock.calls[2][0]).toBe('/saved-views/view')
  expect(JSON.parse(mockApi.mock.calls[2][1]!.body as string).version).toBe(0)
})

it('shows version conflicts without retrying or applying settings automatically', async () => {
  mockApi.mockResolvedValueOnce([saved]).mockRejectedValueOnce({ detail: 'Представление изменено в другой вкладке.' }).mockResolvedValueOnce([{ ...saved, version: 4 }])
  const apply = vi.fn()
  render(<SavedViews resourceType="DEVICES" configuration={{}} onApply={apply} />)
  await screen.findByRole('option', { name: saved.name })
  fireEvent.change(screen.getByLabelText('Личное представление'), { target: { value: saved.id } })
  fireEvent.click(screen.getByRole('button', { name: 'Обновить выбранное' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('другой вкладке')
  expect(mockApi).toHaveBeenCalledTimes(2)
  fireEvent.click(screen.getByRole('button', { name: 'Обновить список' }))
  await waitFor(() => expect(screen.getByLabelText('Личное представление')).toBeEnabled())
  expect(apply).not.toHaveBeenCalled()
})

it('deletes only the selected view using its version', async () => {
  mockApi.mockResolvedValueOnce([saved]).mockResolvedValueOnce(undefined)
  render(<SavedViews resourceType="DEVICES" configuration={{}} onApply={vi.fn()} />)
  await screen.findByRole('option', { name: saved.name })
  fireEvent.change(screen.getByLabelText('Личное представление'), { target: { value: saved.id } })
  fireEvent.click(screen.getByRole('button', { name: 'Удалить выбранное' }))
  expect(await screen.findByText('Представление удалено.')).toBeInTheDocument()
  expect(mockApi.mock.calls[1][0]).toBe('/saved-views/view?version=3')
  expect(mockApi.mock.calls[1][1]!.method).toBe('DELETE')
  expect(screen.queryByRole('option', { name: saved.name })).not.toBeInTheDocument()
})

it('offers refresh after loading fails and aborts an in-flight list on unmount', async () => {
  mockApi.mockRejectedValueOnce(new Error('offline')).mockImplementationOnce(() => new Promise(() => {}))
  const { unmount } = render(<SavedViews resourceType="UUTES" configuration={{}} onApply={vi.fn()} />)
  expect(await screen.findByRole('alert')).toHaveTextContent('Обновите список')
  fireEvent.click(screen.getByRole('button', { name: 'Обновить список' }))
  const signal = mockApi.mock.calls[1][1]!.signal!
  unmount()
  expect(signal.aborted).toBe(true)
})

it('applying identical settings resets a registry from page two to page one', async () => {
  mockApi.mockImplementation(async path => path.startsWith('/saved-views') ? [{ ...saved, configuration: {} }]
    : { items: [], nextCursor: 'next', totalEstimate: 100, warnings: [] })
  render(<DeviceRegistry session={{ authenticated: true, roles: [], permissions: ['inventory.read'], forcePasswordChange: false }} />)
  await screen.findByRole('option', { name: saved.name })
  await waitFor(() => expect(screen.getByRole('button', { name: 'Следующая' })).toBeEnabled())
  fireEvent.click(screen.getByRole('button', { name: 'Следующая' }))
  await screen.findByText('Страница 2')
  fireEvent.change(screen.getByLabelText('Личное представление'), { target: { value: saved.id } })
  fireEvent.click(screen.getByRole('button', { name: 'Применить' }))
  await screen.findByText('Страница 1')
  expect(mockApi.mock.calls.filter(call => call[0].startsWith('/devices')).at(-1)![0]).toBe('/devices?limit=50')
})

it.each(['DEVICES', 'UUTES'] as const)('automatically applies the default when %s opens', async resource => {
  const configuration = resource === 'DEVICES' ? saved.configuration : { q: 'Узел', reviewState: 'AMBIGUOUS' }
  mockApi.mockImplementation(async path => path.startsWith('/saved-views') ? [{ ...saved, resourceType: resource, isDefault: true, configuration }]
    : { items: [], nextCursor: null, totalEstimate: 0, warnings: [] })
  render(resource === 'DEVICES' ? <DeviceRegistry session={{ authenticated: true, roles: [], permissions: ['inventory.read'], forcePasswordChange: false }} /> : <UuteRegistry />)
  expect(await screen.findByText('Применено представление по умолчанию.')).toBeInTheDocument()
  expect(screen.getByLabelText(resource === 'DEVICES' ? 'Поиск прибора' : 'Поиск УУТЭ')).toHaveValue(configuration.q)
  expect(screen.getByLabelText(resource === 'DEVICES' ? 'Размещение' : 'Сопоставление', { selector: 'select' })).toHaveValue(resource === 'DEVICES' ? 'false' : 'AMBIGUOUS')
  expect(screen.getByRole('checkbox', { name: 'По умолчанию для этого реестра' })).toBeChecked()
  await waitFor(() => {
    const path = mockApi.mock.calls.filter(call => call[0].startsWith(resource === 'DEVICES' ? '/devices?' : '/uutes?')).at(-1)![0]
    expect(new URLSearchParams(path.split('?')[1]).get(resource === 'DEVICES' ? 'attached' : 'reviewState')).toBe(resource === 'DEVICES' ? 'false' : 'AMBIGUOUS')
  })
})

it.each(['DEVICES', 'UUTES'] as const)('never overwrites a draft search with a delayed %s default', async resource => {
  let resolveViews: (views: SavedView[]) => void = () => {}
  mockApi.mockImplementation(async path => path.startsWith('/saved-views') ? new Promise<SavedView[]>(resolve => { resolveViews = resolve })
    : { items: [], nextCursor: null, totalEstimate: 0, warnings: [] })
  render(resource === 'DEVICES' ? <DeviceRegistry session={{ authenticated: true, roles: [], permissions: ['inventory.read'], forcePasswordChange: false }} /> : <UuteRegistry />)
  const search = screen.getByLabelText(resource === 'DEVICES' ? 'Поиск прибора' : 'Поиск УУТЭ')
  fireEvent.change(search, { target: { value: 'Мой черновик' } })
  await act(async () => { resolveViews([{ ...saved, resourceType: resource, isDefault: true }]) })
  expect(search).toHaveValue('Мой черновик')
  expect(screen.queryByText('Применено представление по умолчанию.')).not.toBeInTheDocument()
  expect(screen.getByLabelText('Личное представление')).toHaveValue('')
})

it('does not reapply the default when the list is refreshed after initial application', async () => {
  mockApi.mockResolvedValue([{ ...saved, isDefault: true }])
  const apply = vi.fn()
  render(<SavedViews resourceType="DEVICES" configuration={{}} onApply={apply} canApplyDefault={() => true} />)
  await screen.findByText('Применено представление по умолчанию.')
  expect(apply).toHaveBeenCalledTimes(1)
  fireEvent.click(screen.getByRole('button', { name: 'Обновить список' }))
  await waitFor(() => expect(mockApi).toHaveBeenCalledTimes(2))
  await waitFor(() => expect(screen.getByLabelText('Личное представление')).toBeEnabled())
  expect(apply).toHaveBeenCalledTimes(1)
})

it('saves the default flag and refreshes the displaced view version before its next update', async () => {
  const other: SavedView = { ...saved, id: 'other', name: 'Другой', version: 0, isDefault: true }
  mockApi.mockResolvedValueOnce([saved, other])
    .mockResolvedValueOnce({ ...saved, isDefault: true, version: 4 })
    .mockResolvedValueOnce([{ ...saved, isDefault: true, version: 4 }, { ...other, isDefault: false, version: 1 }])
    .mockResolvedValueOnce({ ...other, isDefault: false, version: 2 })
  render(<SavedViews resourceType="DEVICES" configuration={{}} onApply={vi.fn()} />)
  await screen.findByRole('option', { name: saved.name })
  fireEvent.change(screen.getByLabelText('Личное представление'), { target: { value: saved.id } })
  fireEvent.click(screen.getByRole('checkbox', { name: 'По умолчанию для этого реестра' }))
  fireEvent.click(screen.getByRole('button', { name: 'Обновить выбранное' }))
  await waitFor(() => expect(mockApi).toHaveBeenCalledTimes(3))
  await waitFor(() => expect(screen.getByLabelText('Личное представление')).toBeEnabled())
  expect(JSON.parse(mockApi.mock.calls[1][1]!.body as string).isDefault).toBe(true)
  fireEvent.change(screen.getByLabelText('Личное представление'), { target: { value: 'other' } })
  expect(screen.getByRole('checkbox', { name: 'По умолчанию для этого реестра' })).not.toBeChecked()
  fireEvent.click(screen.getByRole('button', { name: 'Обновить выбранное' }))
  await waitFor(() => expect(mockApi).toHaveBeenCalledTimes(4))
  expect(JSON.parse(mockApi.mock.calls[3][1]!.body as string)).toMatchObject({ version: 1, isDefault: false })
  await waitFor(() => expect(screen.getByLabelText('Личное представление')).toBeEnabled())
})
