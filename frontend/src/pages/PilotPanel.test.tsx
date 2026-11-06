// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, expect, test, vi } from 'vitest'
import { PilotPanel } from './PilotPanel'
import { api } from '../api/client'
vi.mock('../api/client', () => ({ api: vi.fn() }))
afterEach(() => { cleanup(); vi.resetAllMocks() })
test('disabled scope cannot refresh but can list candidates', async () => {
  vi.mocked(api).mockResolvedValueOnce({ enabled: false, deviceIds: [] }).mockResolvedValueOnce([{ id: 42, name: 'Pilot', serial: '123', typeName: 'СПТ940' }])
  render(<PilotPanel onRefresh={() => {}} />)
  await screen.findByText(/Пилот отключён/)
  expect(screen.getByRole('button', { name: 'Обновить пилотные показания' })).toBeDisabled()
  fireEvent.click(screen.getByRole('button', { name: 'Найти приборы СПТ940' }))
  await screen.findByText(/Equip 42/)
  expect(api).toHaveBeenLastCalledWith('/administration/pilot/candidates')
})
test('refresh reports failure without claiming success and allows retry', async () => {
  vi.mocked(api).mockResolvedValueOnce({ enabled: true, deviceIds: [42] }).mockRejectedValueOnce({ detail: 'Источник недоступен' })
  const refresh = vi.fn()
  render(<PilotPanel onRefresh={refresh} />)
  const button = screen.getByRole('button', { name: 'Обновить пилотные показания' })
  await waitFor(() => expect(button).toBeEnabled())
  fireEvent.click(button)
  expect(await screen.findByRole('alert')).toHaveTextContent('Источник недоступен')
  expect(api).toHaveBeenLastCalledWith('/administration/pilot/refresh', { method: 'POST' })
  expect(refresh).toHaveBeenCalledOnce()
  expect(screen.queryByText(/Пилотные показания обновлены/)).not.toBeInTheDocument()
})
