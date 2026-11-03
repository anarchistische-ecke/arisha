// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { act, cleanup, render, screen } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import { LoginPage } from './LoginPage'

const response = (up: boolean) => ({ ok: up, json: async () => ({ status: up ? 'UP' : 'DOWN' }) })
afterEach(() => { cleanup(); vi.useRealTimers(); vi.unstubAllGlobals() })

it('links to public status and recovers from a failed readiness check without reloading', async () => {
  vi.useFakeTimers()
  const fetch = vi.fn().mockResolvedValueOnce(response(false)).mockResolvedValue(response(true))
  vi.stubGlobal('fetch', fetch)
  await act(async () => { render(<LoginPage initialProblem={null} onAuthenticated={vi.fn()} />) })
  expect(screen.getByRole('link', { name: /Сервис временно недоступен/ })).toHaveAttribute('href', '/status/')
  expect(screen.getByRole('button', { name: 'Войти' })).toBeDisabled()
  await act(async () => { await vi.advanceTimersByTimeAsync(30000) })
  expect(screen.getByRole('link', { name: /Сервис доступен/ })).toBeInTheDocument()
  expect(screen.getByRole('button', { name: 'Войти' })).toBeEnabled()
  expect(fetch).toHaveBeenCalledTimes(2)
  cleanup()
  await vi.advanceTimersByTimeAsync(60000)
  expect(fetch).toHaveBeenCalledTimes(2)
})

it('times out an unresponsive check, aborts it, and retries with a fresh signal', async () => {
  vi.useFakeTimers()
  const fetch = vi.fn().mockImplementationOnce((_url, options) => new Promise((_resolve, reject) => {
    options.signal.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')))
  })).mockResolvedValue(response(true))
  vi.stubGlobal('fetch', fetch)
  await act(async () => { render(<LoginPage initialProblem={null} onAuthenticated={vi.fn()} />) })
  await act(async () => { await vi.advanceTimersByTimeAsync(8000) })
  expect(screen.getByText('Сервис временно недоступен')).toBeInTheDocument()
  expect(fetch.mock.calls[0][1].signal.aborted).toBe(true)
  await act(async () => { await vi.advanceTimersByTimeAsync(30000) })
  expect(screen.getByText('Сервис доступен')).toBeInTheDocument()
  expect(fetch.mock.calls[1][1].signal.aborted).toBe(false)
  cleanup()
  expect(fetch.mock.calls[1][1].signal.aborted).toBe(true)
})
