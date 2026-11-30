// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import { api } from '../api/client'
import { SheetConflictReview } from './SheetConflictReview'

vi.mock('../api/client', () => ({ api: vi.fn() }))
const mockApi = vi.mocked(api)

afterEach(() => { cleanup(); mockApi.mockReset() })

it('keeps the journal idle until opened and recovers after a refused read', async () => {
  mockApi.mockRejectedValueOnce({ code: 'SHEET_SHADOW_DISABLED', detail: 'private diagnostic' })
    .mockResolvedValueOnce({ items: [], nextAfterLogRow: null })
  render(<SheetConflictReview />)
  expect(mockApi).not.toHaveBeenCalled()
  fireEvent.click(screen.getByRole('button', { name: 'Открыть журнал' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('Стенд Google Таблиц отключён.')
  expect(screen.queryByText(/private diagnostic/)).not.toBeInTheDocument()
  fireEvent.click(screen.getByRole('button', { name: 'Обновить журнал' }))
  expect(await screen.findByText('Конфликты не обнаружены.')).toBeVisible()
  expect(screen.getByRole('button', { name: 'Следующая' })).toBeDisabled()
  expect(mockApi).toHaveBeenCalledTimes(2)
})

it('cancels an in-flight read when the journal is closed', () => {
  mockApi.mockImplementationOnce(() => new Promise(() => {}))
  render(<SheetConflictReview />)
  fireEvent.click(screen.getByRole('button', { name: 'Открыть журнал' }))
  expect(screen.getByRole('status')).toHaveTextContent('Загружаем журнал конфликтов')
  const signal = mockApi.mock.calls[0][1]?.signal
  fireEvent.click(screen.getByRole('button', { name: 'Закрыть журнал' }))
  expect(signal?.aborted).toBe(true)
  expect(screen.queryByRole('status')).not.toBeInTheDocument()
})
