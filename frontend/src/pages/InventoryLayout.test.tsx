// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api, type SavedViewSettings } from '../api/client'
import { DeviceRegistry, UuteRegistry } from './InventoryPages'

// Paging/layout/selection stay isolated from the separately tested issue-summary transport.
vi.mock('./useIssueRollups', () => ({ useIssueRollups: () => ({ items: new Map(), loading: false, retry: () => {} }) }))
vi.mock('../api/client', () => ({ api: vi.fn() }))
vi.mock('./SavedViews', () => ({ SavedViews: ({ configuration, onApply }: { configuration: SavedViewSettings; onApply: (settings: SavedViewSettings) => void }) => <>
  <output data-testid="saved-settings">{JSON.stringify(configuration)}</output>
  <button onClick={() => onApply({ density: 'COMFORTABLE', hiddenColumns: ['serial'], columnOrder: ['attachmentCount', 'serial', 'type', 'address', 'verification'], columnWidths: { attachmentCount: 231 } })}>Загрузить вид</button>
  <button onClick={() => onApply({ type: 'Тепловычислитель', verificationFrom: '2026-10-01', verificationState: 'DATED' })}>Загрузить фильтры</button>
  <button onClick={() => onApply({ hiddenColumns: ['ordinal', 'zhes', 'rso'], columnOrder: ['rso', 'reviewState', 'ordinal', 'zhes', 'deviceCount'], columnWidths: { zhes: 300 }, collapsedGroups: [] })}>Загрузить старый вид УУТЭ</button>
  <button onClick={() => onApply({})}>Загрузить старый вид</button>
</> }))
const mockApi = vi.mocked(api)
const session = { authenticated: true, roles: [], permissions: ['inventory.read'], forcePasswordChange: false }
beforeEach(() => { mockApi.mockReset() })
afterEach(cleanup)

it.each(['DEVICES', 'UUTES'] as const)('changes %s layout without fetching or clearing selected rows', async resource => {
  const items = resource === 'DEVICES' ? [{ id: 'one', name: 'Прибор 1', vzljotDeviceId: 1, serial: 'SERIAL', attachmentCount: 0 }] : [{ id: 'one', address: 'Адрес 1', nodeName: 'Узел', vzljotNodeId: 1, zhes: 'ЖЭС 7', reference: { rawCalculatorNumber: '00123', calculatorTypeText: 'СПТ 940' }, reviewState: 'REVIEWED', deviceCount: 0 }]
  mockApi.mockResolvedValue({ items, nextCursor: null, totalEstimate: 1, warnings: [] })
  render(resource === 'DEVICES' ? <DeviceRegistry session={session} /> : <UuteRegistry />)
  fireEvent.click(await screen.findByRole('checkbox', { name: /^Выбрать:/ }))
  // Open details explicitly: jsdom does not emulate the summary toggle.
  screen.getByText('Вид таблицы').parentElement!.setAttribute('open', '')
  fireEvent.change(screen.getByLabelText('Плотность строк'), { target: { value: 'COMFORTABLE' } })
  fireEvent.click(screen.getByRole('checkbox', { name: resource === 'DEVICES' ? 'Показать столбец: Серийный номер' : 'Показать столбец: № Вычислителя на УУТЭ' }))
  expect(screen.getByRole('table')).toHaveAttribute('data-density', 'COMFORTABLE')
  expect(screen.queryByRole('columnheader', { name: resource === 'DEVICES' ? 'Серийный номер' : '№ Вычислителя на УУТЭ' })).not.toBeInTheDocument()
  expect(screen.queryByText(resource === 'DEVICES' ? 'SERIAL' : '00123')).not.toBeInTheDocument()
  expect(screen.getByRole('columnheader', { name: resource === 'DEVICES' ? 'Прибор' : 'Адрес' })).toBeInTheDocument()
  expect(screen.getByRole('checkbox', { name: /^Выбрать:/ })).toBeChecked()
  expect(mockApi).toHaveBeenCalledTimes(1)
  expect(JSON.parse(screen.getByTestId('saved-settings').textContent!)).toMatchObject({ density: 'COMFORTABLE', hiddenColumns: [resource === 'DEVICES' ? 'serial' : 'calculatorNumber'] })
  fireEvent.click(screen.getByRole('button', { name: 'Сбросить вид таблицы' }))
  expect(screen.getByRole('table')).toHaveAttribute('data-density', 'COMPACT')
  expect(screen.getByRole('columnheader', { name: resource === 'DEVICES' ? 'Серийный номер' : '№ Вычислителя на УУТЭ' })).toBeInTheDocument()
})

it('restores layouts and resets to defaults when applying an older view', async () => {
  mockApi.mockResolvedValue({ items: [], nextCursor: null, totalEstimate: 0, warnings: [] })
  render(<DeviceRegistry session={session} />)
  await screen.findByText('Приборы не найдены.')
  fireEvent.click(screen.getByRole('button', { name: 'Загрузить вид' }))
  expect(screen.getByRole('table')).toHaveAttribute('data-density', 'COMFORTABLE')
  expect(screen.queryByRole('columnheader', { name: 'Серийный номер' })).not.toBeInTheDocument()
  expect(screen.getAllByRole('columnheader')[2]).toHaveTextContent('Привязки')
  expect(screen.getByRole('table').querySelectorAll('col')[2]).toHaveStyle({ width: '231px' })
  await waitFor(() => expect(screen.getByText('Приборы не найдены.').closest('td')).toHaveAttribute('colspan', '6'))
  fireEvent.click(screen.getByRole('button', { name: 'Загрузить старый вид' }))
  expect(screen.getByRole('table')).toHaveAttribute('data-density', 'COMPACT')
  expect(screen.getByRole('columnheader', { name: 'Серийный номер' })).toBeInTheDocument()
  await waitFor(() => expect(screen.getByText('Приборы не найдены.').closest('td')).toHaveAttribute('colspan', '7'))
})

it.each(['DEVICES', 'UUTES'] as const)('reorders and sizes %s columns with matching cells while preserving selection', async resource => {
  mockApi.mockResolvedValue({ items: resource === 'DEVICES'
    ? [{ id: 'one', name: 'Прибор 1', vzljotDeviceId: 1, serial: 'SERIAL', type: 'TYPE', attachmentCount: 0 }]
    : [{ id: 'one', address: 'Адрес 1', nodeName: 'Узел', vzljotNodeId: 1, legacyOrdinal: 42, zhes: 'ЖЭС 7', reference: { rawCalculatorNumber: '00123', calculatorTypeText: 'СПТ 940' }, reviewState: 'REVIEWED', deviceCount: 0 }], nextCursor: null, totalEstimate: 1, warnings: [] })
  render(resource === 'DEVICES' ? <DeviceRegistry session={session} /> : <UuteRegistry />)
  fireEvent.click(await screen.findByRole('checkbox', { name: /^Выбрать:/ }))
  screen.getByText('Вид таблицы').parentElement!.setAttribute('open', '')
  const first = resource === 'DEVICES' ? 'Серийный номер' : '№ Вычислителя на УУТЭ'
  const second = resource === 'DEVICES' ? 'Тип / модификация' : 'Тип тепловычислителя'
  const offset = resource === 'DEVICES' ? 2 : 6
  expect(screen.getByRole('button', { name: `Сдвинуть влево: ${first}` })).toBeDisabled()
  fireEvent.click(screen.getByRole('button', { name: `Сдвинуть влево: ${second}` }))
  const headers = screen.getAllByRole('columnheader')
  expect(headers[offset]).toHaveTextContent(second)
  expect(headers[offset + 1]).toHaveTextContent(first)
  const cells = screen.getAllByRole('row')[1].querySelectorAll('td')
  expect(cells[offset]).toHaveTextContent(resource === 'DEVICES' ? 'TYPE' : 'СПТ 940')
  expect(cells[offset + 1]).toHaveTextContent(resource === 'DEVICES' ? 'SERIAL' : '00123')
  fireEvent.change(screen.getByRole('slider', { name: `Ширина столбца: ${first}` }), { target: { value: '321' } })
  expect(screen.getByRole('table').querySelectorAll('col')[offset + 1]).toHaveStyle({ width: '321px' })
  const settings = JSON.parse(screen.getByTestId('saved-settings').textContent!)
  expect(settings.columnOrder.slice(0, 2)).toEqual(resource === 'DEVICES' ? ['type', 'serial'] : ['calculatorType', 'calculatorNumber'])
  expect(settings.columnWidths[resource === 'DEVICES' ? 'serial' : 'calculatorNumber']).toBe(321)
  fireEvent.click(screen.getByRole('checkbox', { name: `Показать столбец: ${first}` }))
  fireEvent.click(screen.getByRole('checkbox', { name: `Показать столбец: ${first}` }))
  expect(screen.getByRole('table').querySelectorAll('col')[offset + 1]).toHaveStyle({ width: '321px' })
  expect(screen.getByRole('checkbox', { name: /^Выбрать:/ })).toBeChecked()
  expect(mockApi).toHaveBeenCalledTimes(1)
  fireEvent.click(screen.getByRole('button', { name: 'Сбросить вид таблицы' }))
  expect(screen.getAllByRole('columnheader')[offset]).toHaveTextContent(first)
  expect(JSON.parse(screen.getByTestId('saved-settings').textContent!).columnWidths).toEqual({})
})


it('restores reference/date filters in controls, requests and saved settings; old views clear them', async () => {
  mockApi.mockResolvedValue({ items: [], nextCursor: null, totalEstimate: 0, warnings: [] })
  render(<DeviceRegistry session={session} />)
  fireEvent.click(screen.getByRole('button', { name: 'Загрузить фильтры' }))
  await waitFor(() => expect(mockApi.mock.calls.at(-1)![0]).toContain('verificationState=DATED'))
  expect(screen.getByLabelText('Тип прибора')).toHaveValue('Тепловычислитель')
  expect(screen.getByLabelText('Поверка от')).toHaveValue('2026-10-01')
  expect(JSON.parse(screen.getByTestId('saved-settings').textContent!)).toMatchObject({ type: 'Тепловычислитель', verificationFrom: '2026-10-01', verificationState: 'DATED' })
  fireEvent.click(screen.getByRole('button', { name: 'Загрузить старый вид' }))
  await waitFor(() => expect(mockApi.mock.calls.at(-1)![0]).toBe('/devices?limit=50'))
  expect(screen.getByLabelText('Тип прибора')).toHaveValue('')
  expect(screen.getByLabelText('Поверка от')).toHaveValue('')
})


it('keeps the full identity block while collapsing groups, retaining selection and avoiding requests', async () => {
  mockApi.mockResolvedValue({ items: [{ id: 'one', address: 'Адрес 1', nodeName: 'Узел', schemeName: 'ЦО', vzljotNodeId: 1, legacyOrdinal: 7, zhes: 'ЖЭС 2', rso: 'ТЭК', reference: { contractNumber: '00042' }, reviewState: 'REVIEWED', deviceCount: 2 }], nextCursor: null, totalEstimate: 1, warnings: [] })
  render(<UuteRegistry />)
  fireEvent.click(await screen.findByRole('checkbox', { name: /^Выбрать:/ }))
  expect(screen.getAllByRole('columnheader').slice(1, 6).map(header => header.textContent)).toEqual(['№', 'ЖЭС', 'РСО', 'Адрес', 'УУТЭ'])
  fireEvent.click(screen.getByRole('button', { name: 'Развернуть «Справочные данные»' }))
  expect(screen.getByRole('cell', { name: '00042' })).toBeInTheDocument()
  fireEvent.click(screen.getByRole('button', { name: 'Свернуть «Справочные данные»' }))
  expect(screen.queryByRole('cell', { name: '00042' })).not.toBeInTheDocument()
  expect(screen.queryByRole('checkbox', { name: 'Показать столбец: ЖЭС' })).not.toBeInTheDocument()
  expect(screen.getByRole('columnheader', { name: /^ЖЭС$/ })).toBeInTheDocument()
  expect(screen.getByRole('checkbox', { name: /^Выбрать:/ })).toBeChecked()
  expect(mockApi).toHaveBeenCalledTimes(1)
})


it('explains an initial import separately from an empty filtered result', async () => {
  mockApi.mockResolvedValue({ items: [], nextCursor: null, totalEstimate: 0, warnings: [{ code: 'UUTE_INITIAL_IMPORT_PENDING', message: 'Первоначальный импорт УУТЭ ещё не выполнен.' }] })
  render(<UuteRegistry />)
  expect(await screen.findByText('Реестр УУТЭ ещё не заполнен')).toBeInTheDocument()
  expect(screen.getByText('Первоначальный импорт УУТЭ ещё не выполнен.')).toBeInTheDocument()
  expect(screen.queryByText('По заданным условиям УУТЭ не найдены.')).not.toBeInTheDocument()
})

it('restores legacy UUTE views with mandatory identity and defaults for newly added fields', async () => {
  mockApi.mockResolvedValue({ items: [], nextCursor: null, totalEstimate: 0, warnings: [] })
  render(<UuteRegistry />)
  await screen.findByText('По заданным условиям УУТЭ не найдены.')
  fireEvent.click(screen.getByRole('button', { name: 'Загрузить старый вид УУТЭ' }))
  expect(screen.getAllByRole('columnheader').slice(1, 6).map(header => header.textContent)).toEqual(['№', 'ЖЭС', 'РСО', 'Адрес', 'УУТЭ'])
  expect(screen.getByRole('columnheader', { name: '№ договора' })).toBeInTheDocument()
  const settings = JSON.parse(screen.getByTestId('saved-settings').textContent!)
  expect(settings.hiddenColumns).toEqual([])
  expect(settings.columnOrder).toEqual(['reviewState', 'deviceCount'])
  expect(settings.columnWidths).toEqual({})
  expect(screen.getByRole('table').querySelectorAll('col')[2]).toHaveStyle({ width: '76px' })
  fireEvent.click(screen.getByRole('button', { name: 'Загрузить старый вид' }))
  expect(screen.getByRole('button', { name: 'Развернуть «Справочные данные»' })).toHaveAttribute('aria-expanded', 'false')
})
