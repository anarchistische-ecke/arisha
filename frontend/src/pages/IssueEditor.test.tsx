// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api } from '../api/client'
import { issueFixture, issueSession } from '../test/issueFixtures'
import { IssueEditor } from './IssueEditor'
import { IssueCommentForm, IssueTransitionForm } from './IssueActionForms'
vi.mock('../api/client', () => ({ api: vi.fn() }))
const mockApi = vi.mocked(api), saved = vi.fn(), dirty = vi.fn()
beforeEach(() => { mockApi.mockReset(); saved.mockReset(); dirty.mockReset(); mockApi.mockResolvedValue({ items: [], hasMore: false }) })
afterEach(cleanup)
function view() { render(<IssueEditor issue={issueFixture} session={issueSession} dictionaries={[]} onDirty={dirty} onCancel={() => {}} onSaved={saved} />) }
function edit() {
  fireEvent.change(screen.getByLabelText('Описание неисправности *'), { target: { value: 'My draft' } })
  fireEvent.change(screen.getByLabelText('Причина изменения *'), { target: { value: 'Synthetic reason' } })
  fireEvent.click(screen.getByRole('button', { name: 'Сохранить неисправность' }))
}
it('retains the draft and requests explicit conflict resolution without clobbering other fields', async () => {
  const current = { ...issueFixture, version: 1, fields: { ...issueFixture.fields, description: 'Colleague', materialRequirement: 'Retain this' } }
  let writes = 0
  mockApi.mockImplementation(async (_path, options) => {
    if (options?.method === 'PATCH') { if (++writes === 1) throw { status: 409, code: 'ISSUE_VERSION_CONFLICT', currentResource: current }; return { ...current, version: 2 } }
    return { items: [], hasMore: false }
  })
  view(); edit()
  await screen.findByRole('heading', { name: 'Запись изменилась после открытия' })
  expect(screen.getByLabelText('Описание неисправности *')).toHaveValue('My draft')
  expect(screen.getByRole('button', { name: 'Обновить черновик для повторного сохранения' })).toBeDisabled()
  fireEvent.click(screen.getByLabelText('Мой черновик: My draft'))
  fireEvent.click(screen.getByRole('button', { name: 'Обновить черновик для повторного сохранения' }))
  expect(screen.queryByRole('heading', { name: 'Запись изменилась после открытия' })).not.toBeInTheDocument()
  expect(screen.getByLabelText('Потребность в материалах')).toHaveValue('Retain this')
  fireEvent.click(screen.getByRole('button', { name: 'Сохранить неисправность' }))
  await waitFor(() => expect(saved).toHaveBeenCalledTimes(1))
  const calls = mockApi.mock.calls.filter(([, options]) => options?.method === 'PATCH')
  expect(JSON.parse(String(calls[1][1]?.body))).toMatchObject({ expectedVersion: 1, changes: { description: 'My draft' } })
  expect(new Headers(calls[0][1]?.headers).get('Idempotency-Key')).not.toBe(new Headers(calls[1][1]?.headers).get('Idempotency-Key'))
})
it('retries the exact command after an uncertain response and freezes the editable controls', async () => {
  let writes = 0
  mockApi.mockImplementation(async (_path, options) => {
    if (options?.method === 'PATCH') { if (++writes === 1) throw new TypeError('Synthetic lost response'); return { ...issueFixture, version: 1 } }
    return { items: [], hasMore: false }
  })
  view(); edit()
  await screen.findByRole('button', { name: 'Повторить отправку' })
  expect(screen.getByLabelText('Описание неисправности *')).toBeDisabled()
  fireEvent.click(screen.getByRole('button', { name: 'Повторить отправку' }))
  await waitFor(() => expect(saved).toHaveBeenCalledTimes(1))
  const calls = mockApi.mock.calls.filter(([, options]) => options?.method === 'PATCH')
  expect(calls[0][1]?.body).toBe(calls[1][1]?.body)
  expect(new Headers(calls[0][1]?.headers).get('Idempotency-Key')).toBe(new Headers(calls[1][1]?.headers).get('Idempotency-Key'))
})
it('uses allowed transitions and collects a resolution and verification before resolving', async () => {
  mockApi.mockResolvedValue({ ...issueFixture, state: 'RESOLVED' })
  render(<IssueTransitionForm issue={{ ...issueFixture, state: 'IN_PROGRESS', allowedTransitions: ['BLOCKED', 'RESOLVED', 'CANCELLED'] }} target="RESOLVED" onDirty={dirty} onCancel={() => {}} onSaved={saved} />)
  expect(screen.queryByRole('option', { name: 'Открыта' })).not.toBeInTheDocument()
  fireEvent.change(screen.getByLabelText('Причина перехода *'), { target: { value: 'Repaired' } })
  fireEvent.change(screen.getByLabelText('Результат устранения *'), { target: { value: 'Synthetic part replaced' } })
  fireEvent.change(screen.getByLabelText('Проверка результата'), { target: { value: 'Reading verified' } })
  fireEvent.click(screen.getByRole('button', { name: 'Подтвердить переход' }))
  await waitFor(() => expect(saved).toHaveBeenCalledTimes(1))
  expect(JSON.parse(String(mockApi.mock.calls[0][1]?.body))).toEqual({ expectedVersion: 0, state: 'RESOLVED', reason: 'Repaired', resolutionSummary: 'Synthetic part replaced', verificationResult: 'Reading verified' })
})
it('preserves a work log when a colleague changes the version and waits for explicit review', async () => {
  let writes = 0
  mockApi.mockImplementation(async () => { if (++writes === 1) throw { status: 409, currentResource: { ...issueFixture, version: 2, state: 'BLOCKED' } }; return {} })
  render(<IssueCommentForm issue={issueFixture} onDirty={dirty} onCancel={() => {}} onSaved={saved} />)
  fireEvent.change(screen.getByLabelText('Текст записи *'), { target: { value: 'Synthetic field work' } })
  fireEvent.click(screen.getByLabelText('Запись о выполненной работе'))
  fireEvent.click(screen.getByRole('button', { name: 'Добавить запись в журнал' }))
  await screen.findByRole('heading', { name: 'Запись обновлена' })
  expect(screen.getByLabelText('Текст записи *')).toHaveValue('Synthetic field work')
  expect(screen.getByRole('button', { name: 'Добавить запись в журнал' })).toBeDisabled()
  fireEvent.click(screen.getByRole('button', { name: 'Проверено, отправить с актуальной версией' }))
  fireEvent.click(screen.getByRole('button', { name: 'Добавить запись в журнал' }))
  await waitFor(() => expect(saved).toHaveBeenCalledTimes(1))
  expect(JSON.parse(String(mockApi.mock.calls[1][1]?.body))).toEqual({ expectedVersion: 2, body: 'Synthetic field work', workLog: true })
})
