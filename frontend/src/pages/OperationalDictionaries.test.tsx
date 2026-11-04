// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api, type OperationalDictionaryEntry as Entry } from '../api/client'
import { OperationalDictionaries } from './OperationalDictionaries'

vi.mock('../api/client', () => ({ api: vi.fn() }))
const mockApi = vi.mocked(api)
const entry: Entry = { dictionary: 'workPrinciple', code: 'GENERAL', label: 'Общий', active: true, version: 0, updatedAt: '2026-11-04T00:00:00Z' }
beforeEach(() => { mockApi.mockReset(); mockApi.mockResolvedValue({ items: [entry] }) })
afterEach(cleanup)

it('creates an approved label without asking the administrator to invent a storage code', async () => {
  render(<OperationalDictionaries />)
  await screen.findByText('Общий')
  fireEvent.change(screen.getByLabelText('Справочник'), { target: { value: 'communicationState' } })
  fireEvent.click(screen.getByRole('button', { name: 'Добавить значение' }))
  expect(screen.getByLabelText('Справочник')).toBeDisabled()
  fireEvent.change(screen.getByLabelText('Название значения'), { target: { value: 'Согласованное состояние' } })
  fireEvent.change(screen.getByLabelText('Причина изменения справочника'), { target: { value: 'Согласовано с командой' } })
  mockApi.mockImplementation(async (_path, options) => options?.method === 'PUT'
    ? { ...entry, dictionary: 'communicationState', label: 'Согласованное состояние' }
    : { items: [{ ...entry, dictionary: 'communicationState', label: 'Согласованное состояние' }] })
  fireEvent.click(screen.getByRole('button', { name: 'Сохранить значение' }))
  await waitFor(() => expect(mockApi.mock.calls.some(([, options]) => options?.method === 'PUT')).toBe(true))
  const request = mockApi.mock.calls.find(([, options]) => options?.method === 'PUT')!
  expect(request[0]).toMatch(/^\/operational-dictionaries\/communicationState\/TEAM_[A-F0-9]{16}$/)
  expect(JSON.parse(String(request[1]?.body))).toEqual({ expectedVersion: null, label: 'Согласованное состояние', active: true, reason: 'Согласовано с командой' })
})

it('disables an existing value using its exact version without deleting it', async () => {
  render(<OperationalDictionaries />)
  fireEvent.click(await screen.findByRole('button', { name: 'Изменить значение: Общий' }))
  fireEvent.click(screen.getByLabelText('Можно выбирать в новых профилях'))
  fireEvent.change(screen.getByLabelText('Причина изменения справочника'), { target: { value: 'Больше не используется' } })
  fireEvent.click(screen.getByRole('button', { name: 'Сохранить значение' }))
  await waitFor(() => expect(mockApi.mock.calls.some(([, options]) => options?.method === 'PUT')).toBe(true))
  const request = mockApi.mock.calls.find(([, options]) => options?.method === 'PUT')!
  expect(request[0]).toBe('/operational-dictionaries/workPrinciple/GENERAL')
  expect(JSON.parse(String(request[1]?.body))).toMatchObject({ expectedVersion: 0, active: false })
  expect(mockApi.mock.calls.some(([, options]) => options?.method === 'DELETE')).toBe(false)
})

it('keeps a stale label draft until the administrator explicitly compares and rebases it', async () => {
  let writes = 0
  mockApi.mockImplementation(async (_path, options) => {
    if (options?.method === 'PUT') {
      if (++writes === 1) throw { code: 'DICTIONARY_VERSION_CONFLICT', currentResource: { ...entry, label: 'Коллега', version: 1 } }
      return { ...entry, label: 'Мой вариант', version: 2 }
    }
    return { items: [entry] }
  })
  render(<OperationalDictionaries />)
  fireEvent.click(await screen.findByRole('button', { name: 'Изменить значение: Общий' }))
  fireEvent.change(screen.getByLabelText('Название значения'), { target: { value: 'Мой вариант' } })
  fireEvent.change(screen.getByLabelText('Причина изменения справочника'), { target: { value: 'Проверено' } })
  fireEvent.click(screen.getByRole('button', { name: 'Сохранить значение' }))
  await screen.findByRole('heading', { name: 'Значение изменилось после открытия' })
  expect(screen.getByLabelText('Название значения')).toHaveValue('Мой вариант')
  fireEvent.click(screen.getByRole('button', { name: 'Оставить мой вариант в черновике' }))
  fireEvent.click(screen.getByRole('button', { name: 'Сохранить значение' }))
  await waitFor(() => expect(writes).toBe(2))
  const requests = mockApi.mock.calls.filter(([, options]) => options?.method === 'PUT')
  expect(JSON.parse(String(requests[1][1]?.body))).toMatchObject({ expectedVersion: 1, label: 'Мой вариант' })
})
