// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { cleanup, fireEvent, render, screen, within, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api, type AdminUser, type Session } from '../api/client'
import { UserAdministration } from './UserAdministration'

vi.mock('../api/client', () => ({ api: vi.fn(), sessionChangedEvent: 'test-session-change' }))
const mockApi = vi.mocked(api)
const session: Session = { id: 'admin', authenticated: true, roles: ['ADMINISTRATOR'], permissions: ['users.manage'], forcePasswordChange: false }
const user: AdminUser = { id: 'staff', username: 'staff_one', displayName: 'Сотрудник', enabled: true, forcePasswordChange: false,
  version: 7, roles: ['VIEWER'], activeSessionCount: 2, lockedUntil: null, createdAt: '2026-10-01T00:00:00Z', updatedAt: '2026-10-01T00:00:00Z' }
beforeEach(() => { mockApi.mockReset(); mockApi.mockImplementation(async path => path.includes('/audit') ? { items: [], nextCursor: null } : { items: [user], nextCursor: null }) })
afterEach(cleanup)
function confirm(form: HTMLElement) {
  fireEvent.change(within(form).getByLabelText('Причина изменения'), { target: { value: 'Изменение обязанностей' } })
  fireEvent.change(within(form).getByLabelText('Ваш пароль администратора'), { target: { value: 'Synthetic-administrator-password' } })
  fireEvent.click(within(form).getByLabelText('Подтверждаю действие и выбранные права'))
  fireEvent.submit(form.querySelector('form')!)
}
it('creates an account with a separate bound proof and clears the form after success', async () => {
  render(<UserAdministration session={session} />)
  await screen.findByText('staff_one')
  fireEvent.click(screen.getByRole('button', { name: 'Создать учётную запись' }))
  const form = screen.getByRole('region', { name: 'Создать учётную запись' })
  fireEvent.change(within(form).getByLabelText('Новый логин'), { target: { value: 'new_staff' } })
  fireEvent.change(within(form).getByLabelText('Имя сотрудника'), { target: { value: 'Новый сотрудник' } })
  fireEvent.change(within(form).getByLabelText('Временный пароль'), { target: { value: 'Synthetic-temporary-password' } })
  mockApi.mockResolvedValueOnce({ proof: 'one-time-proof' }).mockResolvedValueOnce({ ...user, username: 'new_staff' })
  confirm(form)
  await screen.findByText('Изменения сохранены.')
  const mutation = mockApi.mock.calls.find(call => call[0] === '/administration/users' && call[1]?.method === 'POST')!
  const payload = JSON.parse(mutation[1]!.body as string)
  expect(payload).toMatchObject({ username: 'new_staff', roles: ['VIEWER'], reauthenticationProof: 'one-time-proof', temporaryPassword: 'Synthetic-temporary-password' })
  expect(mutation[1]!.body).not.toContain('Synthetic-administrator-password')
  expect(screen.queryByLabelText('Временный пароль')).not.toBeInTheDocument()
})
it('updates roles with the displayed version and marks a stale form for authoritative reload', async () => {
  render(<UserAdministration session={session} />)
  await screen.findByText('staff_one')
  fireEvent.click(screen.getByRole('button', { name: 'Профиль и права' }))
  const form = screen.getByRole('region', { name: 'Изменить профиль и права' })
  fireEvent.click(within(form).getByLabelText('Менеджер отчётов'))
  mockApi.mockResolvedValueOnce({ proof: 'proof' }).mockRejectedValueOnce({ code: 'VERSION_CONFLICT', detail: 'Учётная запись изменилась.' })
  confirm(form)
  await screen.findByRole('alert')
  expect(within(form).getByRole('button', { name: 'Подтвердить действие' })).toBeDisabled()
  expect(within(form).getByLabelText('Ваш пароль администратора')).toHaveValue('')
  const payload = JSON.parse(mockApi.mock.calls.find(call => call[1]?.method === 'PUT')![1]!.body as string)
  expect(payload.expectedVersion).toBe(7); expect(payload.roles).toEqual(['VIEWER', 'REPORT_MANAGER'])
  fireEvent.click(within(form).getByRole('button', { name: 'Обновить сведения и открыть заново' }))
  expect(screen.queryByRole('region', { name: 'Изменить профиль и права' })).not.toBeInTheDocument()
})
it('clears temporary and administrator passwords after a failed reset', async () => {
  render(<UserAdministration session={session} />)
  fireEvent.click(await screen.findByRole('button', { name: 'Сбросить пароль' }))
  const form = screen.getByRole('region', { name: 'Сбросить пароль' })
  fireEvent.change(within(form).getByLabelText('Временный пароль'), { target: { value: 'Synthetic-temporary-password' } })
  mockApi.mockRejectedValueOnce({ detail: 'Пароль не подтверждён.' })
  confirm(form)
  await screen.findByRole('alert')
  expect(within(form).getByLabelText('Временный пароль')).toHaveValue('')
  expect(within(form).getByLabelText('Ваш пароль администратора')).toHaveValue('')
  expect(mockApi.mock.calls.some(call => call[0].endsWith('/reset-password'))).toBe(false)
})
it('hides self reset and role/state controls, and refreshes the session after self revocation', async () => {
  mockApi.mockResolvedValue({ items: [{ ...user, id: 'admin', roles: ['ADMINISTRATOR'] }], nextCursor: null })
  const changed = vi.fn(); window.addEventListener('test-session-change', changed)
  render(<UserAdministration session={session} />)
  await screen.findByText(/staff_one/)
  expect(screen.queryByRole('button', { name: 'Сбросить пароль' })).not.toBeInTheDocument()
  fireEvent.click(screen.getByRole('button', { name: 'Профиль и права' }))
  expect(screen.queryByLabelText('Учётная запись включена')).not.toBeInTheDocument()
  expect(screen.queryByRole('group', { name: 'Роли сотрудника' })).not.toBeInTheDocument()
  fireEvent.click(screen.getByRole('button', { name: 'Отмена' }))
  fireEvent.click(screen.getByRole('button', { name: 'Отозвать сессии' }))
  mockApi.mockResolvedValueOnce({ proof: 'proof' }).mockResolvedValueOnce({ ...user, id: 'admin' })
  confirm(screen.getByRole('region', { name: 'Отозвать все сессии' }))
  await waitFor(() => expect(changed).toHaveBeenCalledOnce())
  window.removeEventListener('test-session-change', changed)
})
it('opens only the selected user audit and retains explicit empty feedback', async () => {
  render(<UserAdministration session={session} />)
  fireEvent.click(await screen.findByRole('button', { name: 'Журнал аккаунта' }))
  expect(await screen.findByText('Событий управления аккаунтом нет.')).toBeInTheDocument()
  expect(mockApi.mock.calls.map(call => call[0])).toContain('/administration/users/staff/audit?limit=25')
})
