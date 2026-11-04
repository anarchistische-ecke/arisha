// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api, type UuteOperationalProfile as Profile, type OperationalDictionaryEntry } from '../api/client'
import { UuteOperationalProfile } from './UuteOperationalProfile'

vi.mock('../api/client', () => ({ api: vi.fn() }))
const mockApi = vi.mocked(api)
const initial: Profile = { uuteId: 'uute-1', version: 0, initialized: false, editable: true, fields: { portalLoaded: 'UNKNOWN' }, applicationDateComparison: 'UNKNOWN', updatedBy: null, updatedAt: null }
const dictionary: OperationalDictionaryEntry[] = [
  { dictionary: 'portalLoaded', code: 'UNKNOWN', label: 'Неизвестно', active: true, version: 0, updatedAt: '2026-11-04T00:00:00Z' },
  { dictionary: 'operationalState', code: 'FAULTY', label: 'Не исправен', active: true, version: 0, updatedAt: '2026-11-04T00:00:00Z' },
]
let current: Profile
const saved = vi.fn(), dirty = vi.fn()
beforeEach(() => {
  current = structuredClone(initial); saved.mockReset(); dirty.mockReset(); mockApi.mockReset()
  mockApi.mockImplementation(async (path, options) => {
    if (path === '/operational-dictionaries') return { items: dictionary }
    if (options?.method === 'PATCH') {
      const body = JSON.parse(String(options.body))
      current = { ...current, initialized: true, version: current.version + 1, fields: { ...current.fields, ...body.changes } }
      return current
    }
    return current
  })
})
afterEach(cleanup)
function view(canEdit = true) { return render(<UuteOperationalProfile uuteId="uute-1" canEdit={canEdit} onSaved={saved} onDirtyChange={dirty} />) }
async function edit() { fireEvent.click(await screen.findByRole('button', { name: 'Изменить профиль' })) }
function reason() { fireEvent.change(screen.getByLabelText('Причина изменения'), { target: { value: 'Проверено сотрудником' } }) }

it('shows an honest uninitialized read-only state to a viewer', async () => {
  view(false)
  expect(await screen.findByText(/Профиль ещё не заполнен/)).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Изменить профиль' })).not.toBeInTheDocument()
  expect(screen.getByText(/Исторические значения исходной таблицы/)).toBeInTheDocument()
})

it('submits only changed operational fields, preserves leading zeroes and parses comma decimals', async () => {
  view(); await edit()
  fireEvent.change(screen.getByLabelText('Домофон и доступ'), { target: { value: 'Новый порядок доступа' } })
  fireEvent.change(screen.getByLabelText('Уровень сигнала, дБ'), { target: { value: '-72,5' } })
  fireEvent.change(screen.getByLabelText('Номер заявки на вывод'), { target: { value: '000045' } })
  reason(); fireEvent.click(screen.getByRole('button', { name: 'Сохранить профиль' }))
  await waitFor(() => expect(saved).toHaveBeenCalledTimes(1))
  const writes = mockApi.mock.calls.filter(([, options]) => options?.method === 'PATCH')
  expect(JSON.parse(String(writes[0][1]?.body))).toEqual({ expectedVersion: 0, reason: 'Проверено сотрудником', changes: { accessNotes: 'Новый порядок доступа', signalValue: -72.5, rsoOutputApplicationNumber: '000045' } })
  expect(new Headers(writes[0][1]?.headers).get('Idempotency-Key')).toMatch(/^operational-/)
  expect(dirty).toHaveBeenCalledWith(true)
  expect(dirty).toHaveBeenLastCalledWith(false)
})

it('keeps the draft through a conflict and preserves unrelated changes when explicitly rebasing', async () => {
  current = { ...initial, initialized: true, fields: { portalLoaded: 'UNKNOWN', accessNotes: 'Было' } }
  let writeCount = 0
  mockApi.mockImplementation(async (path, options) => {
    if (path === '/operational-dictionaries') return { items: dictionary }
    if (options?.method === 'PATCH') {
      writeCount++
      if (writeCount === 1) {
        current = { ...current, version: 1, fields: { ...current.fields, accessNotes: 'Коллега', heatSupplySource: 'ТЭК' } }
        throw { code: 'OPERATIONAL_VERSION_CONFLICT', currentResource: current }
      }
      return { ...current, version: 2 }
    }
    return current
  })
  view(); await edit()
  fireEvent.change(screen.getByLabelText('Домофон и доступ'), { target: { value: 'Мой вариант' } }); reason()
  fireEvent.click(screen.getByRole('button', { name: 'Сохранить профиль' }))
  await screen.findByRole('heading', { name: 'Профиль изменился после открытия' })
  expect(screen.getByLabelText('Домофон и доступ')).toHaveValue('Мой вариант')
  expect(screen.getByRole('button', { name: 'Обновить черновик выбранными значениями' })).toBeDisabled()
  fireEvent.change(screen.getByLabelText('Выбор: Домофон и доступ'), { target: { value: 'mine' } })
  fireEvent.click(screen.getByRole('button', { name: 'Обновить черновик выбранными значениями' }))
  expect(screen.getByLabelText('Источник теплоснабжения')).toHaveValue('ТЭК')
  expect(screen.getByLabelText('Домофон и доступ')).toHaveValue('Мой вариант')
  fireEvent.click(screen.getByRole('button', { name: 'Сохранить профиль' }))
  await waitFor(() => expect(saved).toHaveBeenCalledTimes(1))
  const writes = mockApi.mock.calls.filter(([, options]) => options?.method === 'PATCH')
  expect(JSON.parse(String(writes[1][1]?.body))).toEqual({ expectedVersion: 1, reason: 'Проверено сотрудником', changes: { accessNotes: 'Мой вариант' } })
})

it('can accept the current value without accidentally saving a stale draft', async () => {
  mockApi.mockImplementation(async (path, options) => {
    if (path === '/operational-dictionaries') return { items: dictionary }
    if (options?.method === 'PATCH') throw { code: 'OPERATIONAL_VERSION_CONFLICT', currentResource: { ...current, version: 1, fields: { portalLoaded: 'UNKNOWN', accessNotes: 'Актуальное' } } }
    return current
  })
  view(); await edit()
  fireEvent.change(screen.getByLabelText('Домофон и доступ'), { target: { value: 'Черновик' } }); reason()
  fireEvent.click(screen.getByRole('button', { name: 'Сохранить профиль' }))
  fireEvent.change(await screen.findByLabelText('Выбор: Домофон и доступ'), { target: { value: 'current' } })
  fireEvent.click(screen.getByRole('button', { name: 'Обновить черновик выбранными значениями' }))
  expect(screen.getByLabelText('Домофон и доступ')).toHaveValue('Актуальное')
  expect(screen.getByRole('button', { name: 'Сохранить профиль' })).toBeDisabled()
  expect(dirty).toHaveBeenLastCalledWith(false)
})

it('reuses the same command key when a network failure leaves the outcome unknown', async () => {
  let writes = 0
  mockApi.mockImplementation(async (path, options) => {
    if (path === '/operational-dictionaries') return { items: dictionary }
    if (options?.method === 'PATCH') { if (++writes === 1) throw new Error('network'); return { ...current, version: 1 } }
    return current
  })
  view(); await edit(); fireEvent.change(screen.getByLabelText('Домофон и доступ'), { target: { value: 'Значение' } }); reason()
  fireEvent.click(screen.getByRole('button', { name: 'Сохранить профиль' }))
  await screen.findByText(/Не удалось подтвердить сохранение/)
  fireEvent.click(screen.getByRole('button', { name: 'Сохранить профиль' }))
  await waitFor(() => expect(saved).toHaveBeenCalledTimes(1))
  const requests = mockApi.mock.calls.filter(([, options]) => options?.method === 'PATCH')
  expect(new Headers(requests[0][1]?.headers).get('Idempotency-Key')).toEqual(new Headers(requests[1][1]?.headers).get('Idempotency-Key'))
  expect(requests[0][1]?.body).toEqual(requests[1][1]?.body)
})

it('rejects ambiguous signal text before sending changes', async () => {
  view(); await edit(); fireEvent.change(screen.getByLabelText('Уровень сигнала, дБ'), { target: { value: 'хорошая' } }); reason()
  fireEvent.click(screen.getByRole('button', { name: 'Сохранить профиль' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('введите число')
  expect(mockApi.mock.calls.some(([, options]) => options?.method === 'PATCH')).toBe(false)
})

it('aborts old requests and ignores late responses when another record opens', async () => {
  let resolveOld: (value: Profile) => void = () => {}
  mockApi.mockImplementation(async path => {
    if (path === '/operational-dictionaries') return { items: dictionary }
    if (path.includes('uute-1')) return new Promise<Profile>(resolve => { resolveOld = resolve })
    return { ...initial, uuteId: 'uute-2', initialized: true, fields: { accessNotes: 'Другая карточка' } }
  })
  const view = render(<UuteOperationalProfile uuteId="uute-1" canEdit={false} onSaved={saved} onDirtyChange={dirty} />)
  const signal = mockApi.mock.calls.find(([path]) => path.includes('uute-1'))?.[1]?.signal
  view.rerender(<UuteOperationalProfile uuteId="uute-2" canEdit={false} onSaved={saved} onDirtyChange={dirty} />)
  expect(signal?.aborted).toBe(true)
  await act(async () => { resolveOld({ ...initial, initialized: true, fields: { accessNotes: 'Не показывать старую карточку' } }) })
  expect(await screen.findByText('Другая карточка')).toBeInTheDocument()
  expect(screen.queryByText('Не показывать старую карточку')).not.toBeInTheDocument()
})
