// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api, downloadDeviceList, downloadSelectedDeviceList, type Device, type DevicePage, type UutePage } from '../api/client'
import { DeviceRegistry, UuteRegistry } from './InventoryPages'
import { installDialogTestDouble } from './dialogTestDouble'

// Paging/layout/selection stay isolated from the separately tested issue-summary transport.
vi.mock('./useIssueRollups', () => ({ useIssueRollups: () => ({ items: new Map(), loading: false, retry: () => {} }) }))
vi.mock('../api/client', () => ({ api: vi.fn(), downloadDeviceList: vi.fn(), downloadSelectedDeviceList: vi.fn() }))
vi.mock('./ReadingsPage', () => ({ ReadingsPage: () => null }))
vi.mock('./SavedViews', () => ({ SavedViews: () => null }))
const mockApi = vi.mocked(api)
const mockDownloadDeviceList = vi.mocked(downloadDeviceList)
const mockDownloadSelectedDeviceList = vi.mocked(downloadSelectedDeviceList)
const session = { authenticated: true, roles: [], permissions: ['inventory.read'], forcePasswordChange: false }
const device: Device = { id: 'device-1', name: 'Прибор 1', vzljotDeviceId: 1, attachmentCount: 0,
  active: true, normalizedSerial: null, currentAttachments: [], observedAt: '2026-09-22T00:00:00Z' }
const devicePage: DevicePage = { items: [device], warnings: [], totalEstimate: 51, nextCursor: 'cursor+/=' }
const uutePage: UutePage = { items: [{ id: 'uute-1', address: 'Адрес 1', nodeName: 'Узел', vzljotNodeId: 1,
  reviewState: 'REVIEWED', deviceCount: 0, version: 0, reference: {}, mappingSource: 'MANUAL' }], warnings: [], totalEstimate: 51, nextCursor: 'cursor+/=' }

beforeEach(() => { installDialogTestDouble(); mockApi.mockReset(); mockDownloadDeviceList.mockReset(); mockDownloadSelectedDeviceList.mockReset() })
afterEach(() => { cleanup(); vi.useRealTimers() })

it.each(['devices', 'uutes'])('navigates %s with an encoded cursor and disables next on the last page', async resource => {
  const first = resource === 'devices' ? devicePage : uutePage
  mockApi.mockImplementation(async path => path.includes('cursor=') ? { ...first, items: [], nextCursor: null } : first)
  render(resource === 'devices' ? <DeviceRegistry session={session} /> : <UuteRegistry />)
  await waitFor(() => expect(screen.getByRole('button', { name: 'Следующая' })).toBeEnabled())
  expect(screen.getByRole('button', { name: 'Предыдущая' })).toBeDisabled()
  fireEvent.click(screen.getByRole('button', { name: 'Следующая' }))
  expect(await screen.findByText('Страница 2')).toBeInTheDocument()
  expect(mockApi.mock.calls[1][0]).toBe(`/${resource}?limit=50&cursor=cursor%2B%2F%3D`)
  expect(screen.getByRole('button', { name: 'Следующая' })).toBeDisabled()
  fireEvent.click(screen.getByRole('button', { name: 'Предыдущая' }))
  expect(await screen.findByText('Страница 1')).toBeInTheDocument()
  expect(mockApi.mock.calls[2][0]).toBe(`/${resource}?limit=50`)
})

it.each(['devices', 'uutes'])('resets %s pagination when a filter changes and when the original filter returns', async resource => {
  mockApi.mockResolvedValue(resource === 'devices' ? devicePage : uutePage)
  render(resource === 'devices' ? <DeviceRegistry session={session} /> : <UuteRegistry />)
  await waitFor(() => expect(screen.getByRole('button', { name: 'Следующая' })).toBeEnabled())
  fireEvent.click(screen.getByRole('button', { name: 'Следующая' }))
  await screen.findByText('Страница 2')
  const filter = screen.getByLabelText(resource === 'devices' ? 'Размещение' : 'Сопоставление', { selector: 'select' })
  fireEvent.change(filter, { target: { value: resource === 'devices' ? 'false' : 'AMBIGUOUS' } })
  await screen.findByText('Страница 1')
  expect(mockApi.mock.calls.at(-1)![0]).toBe(resource === 'devices' ? '/devices?limit=50&attached=false' : '/uutes?limit=50&reviewState=AMBIGUOUS')
  fireEvent.change(filter, { target: { value: '' } })
  await waitFor(() => expect(mockApi.mock.calls.at(-1)![0]).toBe(`/${resource}?limit=50`))
  expect(screen.getByRole('button', { name: 'Предыдущая' })).toBeDisabled()
})

it('aborts superseded list requests and ignores a late response after search', async () => {
  let resolveOld: (value: DevicePage) => void = () => {}
  mockApi.mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve }))
  mockApi.mockResolvedValue({ ...devicePage, items: [{ ...device, name: 'Новый прибор' }], nextCursor: null })
  render(<DeviceRegistry session={session} />)
  const oldSignal = mockApi.mock.calls[0][1]!.signal!
  fireEvent.change(screen.getByLabelText('Поиск прибора'), { target: { value: '  Новый  ' } })
  fireEvent.click(screen.getByRole('button', { name: 'Найти' }))
  await screen.findByRole('button', { name: 'Открыть карточку прибора: Новый прибор' })
  expect(oldSignal.aborted).toBe(true)
  expect(new URLSearchParams(mockApi.mock.calls[1][0].split('?')[1]).get('q')).toBe('Новый')
  await act(async () => { resolveOld(devicePage) })
  expect(screen.queryByRole('button', { name: 'Открыть карточку прибора: Прибор 1' })).not.toBeInTheDocument()
})

it('exports the active device filters and order without limiting to the visible page', async () => {
  mockApi.mockResolvedValue(devicePage)
  mockDownloadDeviceList.mockResolvedValue()
  render(<DeviceRegistry session={session} />)
  await screen.findByRole('button', { name: 'Открыть карточку прибора: Прибор 1' })
  fireEvent.change(screen.getByLabelText('Поиск прибора'), { target: { value: '  Поиск  ' } })
  fireEvent.click(screen.getByRole('button', { name: 'Найти' }))
  fireEvent.change(screen.getByLabelText('Размещение', { selector: 'select' }), { target: { value: 'MULTIPLE' } })
  fireEvent.change(screen.getByLabelText('Порядок названий', { selector: 'select' }), { target: { value: 'desc' } })
  fireEvent.click(screen.getByRole('button', { name: 'Скачать XLSX' }))
  await waitFor(() => expect(mockDownloadDeviceList).toHaveBeenCalledOnce())
  expect(mockDownloadDeviceList.mock.calls[0][0].toString()).toBe('q=%D0%9F%D0%BE%D0%B8%D1%81%D0%BA&attachmentState=MULTIPLE&direction=desc')
})

it('exports only the selected device IDs', async () => {
  mockApi.mockResolvedValue(devicePage)
  mockDownloadSelectedDeviceList.mockResolvedValue()
  render(<DeviceRegistry session={session} />)
  await screen.findByRole('button', { name: 'Открыть карточку прибора: Прибор 1' })
  fireEvent.click(screen.getByRole('checkbox', { name: /^Выбрать: Прибор 1/ }))
  fireEvent.click(screen.getByRole('button', { name: 'Скачать выбранные XLSX (1)' }))
  await waitFor(() => expect(mockDownloadSelectedDeviceList).toHaveBeenCalledWith(['device-1']))
  expect(mockDownloadDeviceList).not.toHaveBeenCalled()
})

it('retries a failed page without losing its cursor or showing stale rows', async () => {
  mockApi.mockResolvedValueOnce(devicePage).mockRejectedValueOnce(new Error('offline'))
    .mockResolvedValue({ ...devicePage, items: [{ ...device, name: 'Прибор 51' }], nextCursor: null })
  render(<DeviceRegistry session={session} />)
  await screen.findByRole('button', { name: 'Открыть карточку прибора: Прибор 1' })
  fireEvent.click(screen.getByRole('button', { name: 'Следующая' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('Не удалось загрузить страницу')
  expect(screen.queryByRole('button', { name: 'Открыть карточку прибора: Прибор 1' })).not.toBeInTheDocument()
  fireEvent.click(screen.getByRole('button', { name: 'Повторить' }))
  await screen.findByRole('button', { name: 'Открыть карточку прибора: Прибор 51' })
  expect(mockApi.mock.calls[2][0]).toBe(mockApi.mock.calls[1][0])
  expect(screen.getByText('Страница 2')).toBeInTheDocument()
})

it('shows registry warning, verification dates, and distinct observation times in the device dialog', async () => {
  const location = { nodeEquipId: 'a', vzljotNodeEquipId: 3, nodeId: 'n', vzljotNodeId: 1,
    nodeName: 'Node', uuteId: 'uute-1', observedAt: '2026-12-30T23:15:29Z' }
  mockApi.mockImplementation(async path => {
    if (path.startsWith('/devices?')) {
      return { ...devicePage, warnings: [{ code: 'LIVE_SOURCE_DISABLED', message: 'Fixture warning' }] }
    }
    if (path === '/devices/device-1') {
      return { ...device, lastVerificationDate: '2025-03-05', nextVerificationDate: '2031-10-25',
        observedAt: '2026-12-30T23:13:41Z', attachmentCount: 1, currentAttachments: [location] }
    }
    return { items: [], total: 0 }
  })
  render(<DeviceRegistry session={session} initialDetailId="device-1" />)
  const dialog = await screen.findByRole('dialog', { name: 'Карточка прибора' })
  const card = within(dialog)
  expect(await card.findByText('Fixture warning')).toBeInTheDocument()
  expect(card.getByText('05.03.2025')).toBeInTheDocument()
  expect(card.getByText('25.10.2031')).toBeInTheDocument()
  expect(card.getByText(/прибора .*02:13:41 МСК/)).toBeInTheDocument()
  expect(card.getByText(/привязки .*02:15:29 МСК/)).toBeInTheDocument()
})

it('preselects and locks the single current location when creating an issue from the registry', async () => {
  const location = { nodeEquipId: 'a', vzljotNodeEquipId: 3, nodeId: 'n', vzljotNodeId: 1,
    nodeName: 'Node', uuteId: 'uute-1', observedAt: device.observedAt }
  const locations = [location]
  mockApi.mockImplementation(async path => {
    if (path.startsWith('/devices?')) return devicePage
    if (path === '/devices/device-1') {
      return { ...device, attachmentCount: locations.length, currentAttachments: locations }
    }
    if (path === '/operational-dictionaries') return { items: [] }
    if (path === '/uutes/uute-1') {
      return { id: 'uute-1', reviewState: 'REVIEWED', node: { name: 'Node' }, devices: [device] }
    }
    return { items: [] }
  })
  render(<DeviceRegistry session={{ ...session, permissions: ['inventory.read', 'issues.edit'] }}
    initialDetailId="device-1" />)
  await screen.findByLabelText('Карточка прибора')
  fireEvent.click(await screen.findByRole('button', { name: 'Создать неисправность' }))
  const uute = await screen.findByRole('combobox', { name: 'УУТЭ *' })
  expect(uute).toHaveValue('uute-1')
  expect(uute).toBeDisabled()
  const equipment = screen.getByRole('combobox', { name: 'Прибор' })
  expect(equipment).toHaveValue(device.id)
  expect(equipment).toBeDisabled()
  await waitFor(() => expect(screen.getByRole('button', { name: 'Сохранить неисправность' })).toBeEnabled())
  fireEvent.click(screen.getByRole('button', { name: 'Закрыть редактор' }))
  await waitFor(() => expect(screen.queryByRole('button', { name: 'Закрыть редактор' })).not.toBeInTheDocument())
  expect(screen.getByLabelText('Карточка прибора')).toBeInTheDocument()
  expect(mockApi.mock.calls.some(([, init]) => init?.method === 'POST')).toBe(false)
})

it.each([
  ['multiple', [
    { nodeEquipId: 'a', vzljotNodeEquipId: 3, nodeId: 'n', vzljotNodeId: 1, nodeName: 'Node',
      uuteId: 'uute-1', observedAt: device.observedAt },
    { nodeEquipId: 'b', vzljotNodeEquipId: 4, nodeId: 'n2', vzljotNodeId: 2, nodeName: 'Node 2',
      uuteId: 'uute-2', observedAt: device.observedAt },
  ]],
  ['none', []],
] as const)('hides issue creation and skips UUTE fetch when current locations are %s', async (_label, locations) => {
  mockApi.mockImplementation(async path => {
    if (path === '/devices/device-1') return { ...device, attachmentCount: locations.length, currentAttachments: locations }
    return devicePage
  })
  render(<DeviceRegistry session={{ ...session, permissions: ['inventory.read', 'issues.edit'] }}
    initialDetailId="device-1" />)
  await screen.findByLabelText('Карточка прибора')
  await waitFor(() => expect(screen.queryByRole('button', { name: 'Создать неисправность' })).not.toBeInTheDocument())
  expect(mockApi.mock.calls.some(([path]) => path.startsWith('/uutes/'))).toBe(false)
})

function linkedDeviceFixture(loadDevice: () => Device | Promise<Device>, reviewState = 'REVIEWED') {
  const row = { ...uutePage.items[0], reviewState, deviceCount: 1 }
  mockApi.mockImplementation(async path => {
    if (path === '/uutes?limit=50') return { ...uutePage, items: [row] }
    if (path === '/uutes/uute-1') return { ...row, node: { name: 'Node', vzljotNodeId: 1 }, devices: [device] }
    if (path === '/uutes/uute-1/operational-profile') return { uuteId: 'uute-1', version: 0, fields: {} }
    if (path === '/operational-dictionaries') return { items: [] }
    if (path.startsWith('/history?')) return { items: [], nextCursor: null }
    if (path === '/devices/device-1') return loadDevice()
    throw new Error('Unexpected fixture request')
  })
}

it('hides create for a reader on a reviewed unit and recovers from a mismatched device detail', async () => {
  let attempts = 0
  linkedDeviceFixture(() => ++attempts === 1 ? { ...device, id: 'wrong' } : device)
  render(<UuteRegistry session={session} initialDetailId="uute-1" />)
  expect(await screen.findByLabelText('Карточка УУТЭ')).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Создать неисправность' })).not.toBeInTheDocument()
  fireEvent.click(await screen.findByRole('button', { name: 'Открыть карточку прибора: Прибор 1' }))
  expect(await screen.findByRole('alert')).toBeInTheDocument()
  expect(screen.queryByLabelText('Карточка прибора')).not.toBeInTheDocument()
  fireEvent.click(await screen.findByRole('button', { name: 'Повторить загрузку карточки' }))
  expect(await screen.findByLabelText('Карточка прибора')).toBeInTheDocument()
  expect(screen.getByLabelText('Карточка УУТЭ')).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Создать неисправность' })).not.toBeInTheDocument()
})

it('hides create on an ambiguous unit even inside the linked device', async () => {
  linkedDeviceFixture(() => device, 'AMBIGUOUS')
  render(<UuteRegistry session={{ ...session, permissions: ['inventory.read', 'issues.edit'] }} initialDetailId="uute-1" />)
  expect(await screen.findByLabelText('Карточка УУТЭ')).toBeInTheDocument()
  fireEvent.click(await screen.findByRole('button', { name: 'Открыть карточку прибора: Прибор 1' }))
  expect(await screen.findByLabelText('Карточка прибора')).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Создать неисправность' })).not.toBeInTheDocument()
})

it('cancels a slow device detail and ignores its late correct result', async () => {
  let resolveDevice: (value: Device) => void = () => {}
  linkedDeviceFixture(() => new Promise<Device>(resolve => { resolveDevice = resolve }))
  render(<UuteRegistry session={session} initialDetailId="uute-1" />)
  expect(await screen.findByLabelText('Карточка УУТЭ')).toBeInTheDocument()
  fireEvent.click(await screen.findByRole('button', { name: 'Открыть карточку прибора: Прибор 1' }))
  fireEvent.click(await screen.findByRole('button', { name: 'Отменить открытие карточки' }))
  expect(mockApi.mock.calls.find(([path]) => path === '/devices/device-1')?.[1]?.signal?.aborted).toBe(true)
  await act(async () => { resolveDevice(device) })
  expect(screen.queryByLabelText('Карточка прибора')).not.toBeInTheDocument()
  expect(screen.getByLabelText('Карточка УУТЭ')).toBeInTheDocument()
})

it('ignores cancelled detail responses and can reopen the same record', async () => {
  let resolveOld: (value: Device) => void = () => {}
  mockApi.mockResolvedValueOnce(devicePage)
    .mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve }))
    .mockResolvedValue(device)
  render(<DeviceRegistry session={session} />)
  fireEvent.click(await screen.findByRole('button', { name: 'Открыть карточку прибора: Прибор 1' }))
  expect(mockApi.mock.calls.filter(call => call[0] === '/devices/device-1')).toHaveLength(1)
  const signal = mockApi.mock.calls[1][1]!.signal!
  fireEvent.click(screen.getByRole('button', { name: 'Отменить открытие карточки' }))
  expect(signal.aborted).toBe(true)
  await act(async () => { resolveOld(device) })
  expect(screen.queryByLabelText('Карточка прибора')).not.toBeInTheDocument()
  fireEvent.click(screen.getByRole('button', { name: 'Открыть карточку прибора: Прибор 1' }))
  expect(await screen.findByLabelText('Карточка прибора')).toBeInTheDocument()
})

it('times out a stalled list request and aborts requests on unmount', async () => {
  vi.useFakeTimers()
  mockApi.mockImplementation((_path, init) => new Promise((_resolve, reject) => {
    init!.signal!.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')))
  }))
  await act(async () => { render(<UuteRegistry />) })
  await act(async () => { await vi.advanceTimersByTimeAsync(15000) })
  expect(screen.getByRole('alert')).toHaveTextContent('Не удалось загрузить страницу')
  fireEvent.click(screen.getByRole('button', { name: 'Повторить' }))
  const signal = mockApi.mock.calls.at(-1)![1]!.signal!
  cleanup()
  expect(signal.aborted).toBe(true)
})


it('applies reference/date filters atomically, clears selection and paging, and exports the applied filters', async () => {
  mockApi.mockResolvedValue(devicePage);mockDownloadDeviceList.mockResolvedValue();
  render(<DeviceRegistry session={session} />)
  fireEvent.click(await screen.findByRole('checkbox', { name: /^Выбрать: Прибор 1/ }))
  fireEvent.click(screen.getByRole('button', { name: 'Следующая' }))
  await screen.findByText('Страница 2')
  const previous = mockApi.mock.calls.length
  fireEvent.change(screen.getByLabelText('Тип прибора'), { target: { value: '  Тепловычислитель  ' } })
  fireEvent.change(screen.getByLabelText('Поверка от'), { target: { value: '2026-10-01' } })
  fireEvent.change(screen.getByLabelText('Поверка до'), { target: { value: '2026-10-02' } })
  expect(mockApi).toHaveBeenCalledTimes(previous)
  fireEvent.click(screen.getByRole('button', { name: 'Применить фильтры' }))
  await waitFor(() => expect(new URLSearchParams(mockApi.mock.calls.at(-1)![0].split('?')[1]).get('verificationTo')).toBe('2026-10-02'))
  expect(screen.getByText('Страница 1')).toBeInTheDocument()
  expect(screen.getByRole('checkbox', { name: /^Выбрать: Прибор 1/ })).not.toBeChecked()
  expect(mockApi.mock.calls.at(-1)![0]).not.toContain('cursor=')
  fireEvent.click(screen.getByRole('button', { name: 'Скачать XLSX' }))
  await waitFor(() => expect(mockDownloadDeviceList).toHaveBeenCalledOnce())
  expect(mockDownloadDeviceList.mock.calls[0][0].get('type')).toBe('Тепловычислитель')
  expect(mockDownloadDeviceList.mock.calls[0][0].get('verificationFrom')).toBe('2026-10-01')
  fireEvent.click(screen.getByRole('button', { name: 'Сбросить фильтры' }))
  await waitFor(() => expect(mockApi.mock.calls.at(-1)![0]).toBe('/devices?limit=50'))
  expect(screen.getByLabelText('Тип прибора')).toHaveValue('')
})
it('rejects reversed dates without fetching and makes missing dates mutually exclusive with bounds', async () => {
  mockApi.mockResolvedValue(devicePage);render(<DeviceRegistry session={session} />)
  await screen.findByRole('button', { name: 'Открыть карточку прибора: Прибор 1' })
  fireEvent.change(screen.getByLabelText('Поверка от'), { target: { value: '2026-10-03' } })
  fireEvent.change(screen.getByLabelText('Поверка до'), { target: { value: '2026-10-02' } })
  fireEvent.click(screen.getByRole('button', { name: 'Применить фильтры' }))
  expect(screen.getByRole('alert')).toHaveTextContent('Дата «от»')
  expect(mockApi).toHaveBeenCalledOnce()
  fireEvent.change(screen.getByLabelText('Дата следующей поверки'), { target: { value: 'MISSING' } })
  expect(screen.getByLabelText('Поверка от')).toBeDisabled();expect(screen.getByLabelText('Поверка до')).toHaveValue('')
  expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  fireEvent.click(screen.getByRole('button', { name: 'Применить фильтры' }))
  await waitFor(() => expect(mockApi.mock.calls.at(-1)![0]).toContain('verificationState=MISSING'))
  expect(mockApi.mock.calls.at(-1)![0]).not.toContain('verificationFrom=')
})
it('applies operational state, readiness and issue filters for UUTE', async () => {
  mockApi.mockImplementation(async (path: string) => path === '/operational-dictionaries'
    ? { items: [{ dictionary: 'operationalState', code: 'FAULTY', label: 'Не исправен', active: false }] }
    : uutePage)
  render(<UuteRegistry />)
  await screen.findByRole('button', { name: /Открыть карточку УУТЭ:/ })
  fireEvent.click(screen.getByText('Дополнительные фильтры'))
  const retired = await screen.findByRole('option', { name: 'Не исправен · отключено' })
  expect(retired).toBeEnabled()
  fireEvent.change(screen.getByRole('combobox', { name: 'Состояние УУТЭ' }), { target: { value: 'FAULTY' } })
  fireEvent.change(screen.getByRole('combobox', { name: 'Готовность к вводу' }), { target: { value: '__UNSET__' } })
  fireEvent.change(screen.getByRole('combobox', { name: 'Состояние связи' }), { target: { value: '__UNSET__' } })
  fireEvent.change(screen.getByRole('combobox', { name: 'Неисправности' }), { target: { value: 'ACTIVE' } })
  fireEvent.click(screen.getByRole('button', { name: 'Применить фильтры' }))
  await waitFor(() => {
    const url = new URL(mockApi.mock.calls.at(-1)![0], 'http://localhost')
    expect(url.searchParams.get('operationalState')).toBe('FAULTY')
    expect(url.searchParams.get('communicationState')).toBe('__UNSET__')
    expect(url.searchParams.get('readiness')).toBe('__UNSET__')
    expect(url.searchParams.get('issueState')).toBe('ACTIVE')
  })
  fireEvent.click(screen.getByRole('button', { name: 'Сбросить фильтры' }))
  await waitFor(() => expect(mockApi.mock.calls.at(-1)![0]).toBe('/uutes?limit=50'))
})

it('applies and resets exact UUTE organization filters', async () => {
  mockApi.mockResolvedValue(uutePage);render(<UuteRegistry />)
  await screen.findByRole('button', { name: /Открыть карточку УУТЭ:/ })
  fireEvent.change(screen.getByRole('textbox', { name: 'ЖЭС' }), { target: { value: ' ЖЭС №2 ' } })
  fireEvent.change(screen.getByRole('textbox', { name: 'РСО' }), { target: { value: 'ГУП ТЭК' } })
  expect(mockApi).toHaveBeenCalledOnce()
  fireEvent.click(screen.getByRole('button', { name: 'Применить фильтры' }))
  await waitFor(() => expect(new URLSearchParams(mockApi.mock.calls.at(-1)![0].split('?')[1]).get('zhes')).toBe('ЖЭС №2'))
  expect(new URLSearchParams(mockApi.mock.calls.at(-1)![0].split('?')[1]).get('rso')).toBe('ГУП ТЭК')
  fireEvent.click(screen.getByRole('button', { name: 'Сбросить фильтры' }))
  await waitFor(() => expect(mockApi.mock.calls.at(-1)![0]).toBe('/uutes?limit=50'))
})

it('queues applied filters and reuses the request key after a lost response', async () => {
  let submissions = 0
  mockApi.mockImplementation(async path => {
    if (path === '/inventory-export-jobs') {
      if (++submissions === 1) throw { detail: 'Ответ не получен' }
      return { progressTotal: 51 }
    }
    return devicePage
  })
  render(<DeviceRegistry session={session} />)
  await screen.findByRole('button', { name: 'Открыть карточку прибора: Прибор 1' })
  fireEvent.change(screen.getByLabelText('Размещение', { selector: 'select' }), { target: { value: 'MULTIPLE' } })
  fireEvent.change(screen.getByLabelText('Порядок названий', { selector: 'select' }), { target: { value: 'desc' } })
  fireEvent.change(screen.getByLabelText('Тип прибора'), { target: { value: ' Тепловычислитель ' } })
  fireEvent.click(screen.getByRole('button', { name: 'Применить фильтры' }))
  fireEvent.click(screen.getByRole('button', { name: 'Фоновый XLSX' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('Ответ не получен')
  fireEvent.click(screen.getByRole('button', { name: 'Фоновый XLSX' }))
  await screen.findByText(/Экспорт поставлен в очередь · 51 приборов/)
  const calls = mockApi.mock.calls.filter(([path]) => path === '/inventory-export-jobs')
  expect(calls).toHaveLength(2)
  expect(calls[0][1]?.headers).toEqual(calls[1][1]?.headers)
  expect(JSON.parse(calls[0][1]?.body as string)).toEqual({ mode: 'FILTERED', type: 'Тепловычислитель', attachmentState: 'MULTIPLE', sort: 'name', direction: 'desc' })
  expect(mockDownloadDeviceList).not.toHaveBeenCalled()
})

it('queues selected devices retained across pages without adding filters', async () => {
  mockApi.mockImplementation(async path => path === '/inventory-export-jobs'
    ? { progressTotal: 2 }
    : path.includes('cursor=') ? { ...devicePage, items: [{ ...device, id: 'device-2', name: 'Прибор 2' }], nextCursor: null } : devicePage)
  render(<DeviceRegistry session={session} />)
  fireEvent.click(await screen.findByRole('checkbox', { name: /^Выбрать: Прибор 1/ }))
  fireEvent.click(screen.getByRole('button', { name: 'Следующая' }))
  fireEvent.click(await screen.findByRole('checkbox', { name: /^Выбрать: Прибор 2/ }))
  fireEvent.click(screen.getByRole('button', { name: 'Выбранные в очередь XLSX (2)' }))
  await screen.findByText(/Экспорт поставлен в очередь · 2 приборов/)
  const call = mockApi.mock.calls.find(([path]) => path === '/inventory-export-jobs')!
  expect(JSON.parse(call[1]?.body as string)).toEqual({ mode: 'SELECTED', deviceIds: ['device-1', 'device-2'] })
})
