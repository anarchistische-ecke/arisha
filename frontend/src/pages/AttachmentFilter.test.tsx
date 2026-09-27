// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import { api, type SavedViewSettings } from '../api/client'
import { DeviceRegistry } from './InventoryPages'

vi.mock('../api/client', () => ({ api: vi.fn() }))
vi.mock('./SavedViews', () => ({ SavedViews: ({ configuration, onApply }: { configuration: SavedViewSettings; onApply: (s: SavedViewSettings) => void }) => <>
  <output data-testid="settings">{JSON.stringify(configuration)}</output>
  <button onClick={() => onApply({ attachmentState: 'MULTIPLE' })}>Загрузить конфликты</button>
  <button onClick={() => onApply({ attached: false })}>Загрузить старый фильтр</button>
</> }))
const session = { authenticated: true, roles: [], permissions: ['inventory.read'], forcePasswordChange: false }
const mockApi = vi.mocked(api)
afterEach(() => { cleanup(); mockApi.mockReset() })

it('requests conflicts and single links explicitly, resets selection, and preserves legacy filters', async () => {
  mockApi.mockResolvedValue({ items: [{ id: 'one', name: 'Прибор', vzljotDeviceId: 1, attachmentCount: 2 }], totalEstimate: 1, warnings: [], nextCursor: null })
  render(<DeviceRegistry session={session} />)
  fireEvent.click(await screen.findByRole('checkbox', { name: /^Выбрать:/ }))
  fireEvent.change(screen.getByLabelText('Размещение'), { target: { value: 'MULTIPLE' } })
  await waitFor(() => expect(mockApi.mock.calls.at(-1)?.[0]).toBe('/devices?limit=50&attachmentState=MULTIPLE'))
  expect(screen.queryByRole('region', { name: 'Выбранные записи' })).not.toBeInTheDocument()
  expect(JSON.parse(screen.getByTestId('settings').textContent!)).toMatchObject({ attachmentState: 'MULTIPLE' })
  expect(JSON.parse(screen.getByTestId('settings').textContent!)).not.toHaveProperty('attached')
  fireEvent.change(screen.getByLabelText('Размещение'), { target: { value: 'SINGLE' } })
  await waitFor(() => expect(mockApi.mock.calls.at(-1)?.[0]).toBe('/devices?limit=50&attachmentState=SINGLE'))
  fireEvent.change(screen.getByLabelText('Размещение'), { target: { value: 'true' } })
  await waitFor(() => expect(mockApi.mock.calls.at(-1)?.[0]).toBe('/devices?limit=50&attached=true'))
})

it('restores conflict views and older boolean placement views', async () => {
  mockApi.mockResolvedValue({ items: [], totalEstimate: 0, warnings: [], nextCursor: null })
  render(<DeviceRegistry session={session} />)
  fireEvent.click(screen.getByRole('button', { name: 'Загрузить конфликты' }))
  await waitFor(() => expect(mockApi.mock.calls.at(-1)?.[0]).toBe('/devices?limit=50&attachmentState=MULTIPLE'))
  expect(screen.getByLabelText('Размещение')).toHaveValue('MULTIPLE')
  fireEvent.click(screen.getByRole('button', { name: 'Загрузить старый фильтр' }))
  await waitFor(() => expect(mockApi.mock.calls.at(-1)?.[0]).toBe('/devices?limit=50&attached=false'))
  expect(screen.getByLabelText('Размещение')).toHaveValue('false')
  expect(JSON.parse(screen.getByTestId('settings').textContent!)).not.toHaveProperty('attachmentState')
})
