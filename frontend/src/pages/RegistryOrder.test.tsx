// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import { api, type SavedViewSettings } from '../api/client'
import { DeviceRegistry, UuteRegistry } from './InventoryPages'
vi.mock('../api/client', () => ({ api: vi.fn() }))
vi.mock('./SavedViews', () => ({ SavedViews: ({ configuration, onApply }: { configuration: SavedViewSettings; onApply: (s: SavedViewSettings) => void }) => <>
  <output data-testid="settings">{JSON.stringify(configuration)}</output>
  <button onClick={() => onApply({ direction: 'desc' })}>Загрузить порядок</button>
  <button onClick={() => onApply({})}>Загрузить старый вид</button>
</> }))
const mockApi = vi.mocked(api)
const session = { authenticated: true, roles: [], permissions: ['inventory.read'], forcePasswordChange: false }
afterEach(() => { cleanup(); mockApi.mockReset() })
function setup(resource: string) {
  const item = resource === 'devices' ? { id: 'one', name: 'Прибор', vzljotDeviceId: 1, attachmentCount: 0 }
    : { id: 'one', address: 'Адрес', nodeName: 'Узел', vzljotNodeId: 1, reviewState: 'REVIEWED', deviceCount: 0, version: 0 }
  mockApi.mockResolvedValue({ items: [item], nextCursor: 'page-two', totalEstimate: 2, warnings: [] })
  render(resource === 'devices' ? <DeviceRegistry session={session} /> : <UuteRegistry />)
}
it.each(['devices', 'uutes'])('changes %s ordering from page two while keeping selected identities', async resource => {
  setup(resource)
  fireEvent.click(await screen.findByRole('checkbox', { name: /^Выбрать:/ }))
  fireEvent.click(screen.getByRole('button', { name: 'Следующая' }))
  await waitFor(() => expect(mockApi.mock.calls.at(-1)?.[0]).toContain('cursor=page-two'))
  fireEvent.change(screen.getByLabelText(resource === 'devices' ? 'Порядок названий' : 'Порядок адресов'), { target: { value: 'desc' } })
  await waitFor(() => expect(mockApi.mock.calls.at(-1)?.[0]).toBe(`/${resource}?limit=50&direction=desc`))
  expect(await screen.findByRole('checkbox', { name: /^Выбрать:/ })).toBeChecked()
  expect(screen.getByRole('button', { name: 'Предыдущая' })).toBeDisabled()
  expect(JSON.parse(screen.getByTestId('settings').textContent!)).toHaveProperty('direction', 'desc')
})
it.each(['devices', 'uutes'])('restores %s saved ordering and defaults old views to ascending', async resource => {
  setup(resource)
  fireEvent.click(screen.getByRole('button', { name: 'Загрузить порядок' }))
  await waitFor(() => expect(mockApi.mock.calls.at(-1)?.[0]).toBe(`/${resource}?limit=50&direction=desc`))
  fireEvent.click(screen.getByRole('button', { name: 'Загрузить старый вид' }))
  await waitFor(() => expect(mockApi.mock.calls.at(-1)?.[0]).toBe(`/${resource}?limit=50`))
  expect(screen.getByLabelText(resource === 'devices' ? 'Порядок названий' : 'Порядок адресов')).toHaveValue('asc')
})
