// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import App from './App'
import { api, passwordChangeRequiredEvent, type Session } from './api/client'

vi.mock('./pages/Workspace', () => ({ Workspace: () => <h1>Test workspace</h1> }))
const session: Session = { authenticated: true, roles: ['VIEWER'], permissions: ['inventory.read'], forcePasswordChange: false }
const response = (value: unknown, ok = true) => ({ ok, json: async () => value, status: ok ? 200 : 403 })
afterEach(() => { cleanup(); vi.unstubAllGlobals(); vi.restoreAllMocks() })

it('refreshes authoritative session on forced-change API error and leaves the workspace', async () => {
  const fetcher = vi.fn().mockResolvedValueOnce(response(session))
    .mockResolvedValueOnce(response({ code: 'PASSWORD_CHANGE_REQUIRED' }, false))
    .mockResolvedValueOnce(response({ ...session, forcePasswordChange: true }))
  vi.stubGlobal('fetch', fetcher)
  render(<App />)
  expect(await screen.findByRole('heading', { name: 'Test workspace' })).toBeVisible()
  await act(async () => { await expect(api('/devices')).rejects.toMatchObject({ code: 'PASSWORD_CHANGE_REQUIRED' }) })
  expect(await screen.findByRole('heading', { name: 'Смените временный пароль' })).toBeVisible()
  expect(screen.queryByRole('heading', { name: 'Test workspace' })).toBeNull()
})

it('logs out from the password-change screen', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(response({ ...session, forcePasswordChange: true }))
    .mockResolvedValueOnce({ ok: true, status: 204 }).mockResolvedValue({ ok: true }))
  render(<App />)
  fireEvent.click(await screen.findByRole('button', { name: 'Выйти из системы' }))
  expect(await screen.findByRole('heading', { name: 'Вход в систему' })).toBeVisible()
})

it('removes workspace access if forced-change session refresh fails', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(response(session)).mockRejectedValueOnce({ detail: 'Unavailable' }).mockResolvedValue({ ok: true }))
  render(<App />)
  await screen.findByRole('heading', { name: 'Test workspace' })
  await act(async () => { window.dispatchEvent(new Event(passwordChangeRequiredEvent)) })
  expect(await screen.findByRole('heading', { name: 'Вход в систему' })).toBeVisible()
})

it('refreshes a revoked session after an authenticated API denial and returns to login', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(response(session))
    .mockResolvedValueOnce(response({ code: 'AUTHENTICATION_REQUIRED' }, false))
    .mockResolvedValueOnce(response({ ...session, authenticated: false })).mockResolvedValue(response({})))
  render(<App />)
  await screen.findByRole('heading', { name: 'Test workspace' })
  await act(async () => { await expect(api('/jobs')).rejects.toMatchObject({ code: 'AUTHENTICATION_REQUIRED' }) })
  expect(await screen.findByRole('heading', { name: 'Вход в систему' })).toBeVisible()
})
