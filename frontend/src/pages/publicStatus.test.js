// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { afterEach, expect, it, vi } from 'vitest'
import { readFileSync } from 'node:fs'
import { totals, percentage, dayState, fresh, validate, start } from '../../public/status/status.js'
const keys = ['overall', 'application', 'database', 'storage', 'refresh', 'exports']
function feed() {
  const today = Math.floor(Date.now() / 86400000) * 86400000
  const days = Array.from({ length: 90 }, (_, i) => ({ date: new Date(today - (89 - i) * 86400000).toISOString().slice(0, 10), expected: 1,
    counts: Object.fromEntries(keys.map(key => [key, { up: 1, down: 0, degraded: 0, unknown: 0, disabled: 0 }])) }))
  return { version: 1, generatedAt: new Date().toISOString(), current: Object.fromEntries(keys.map(key => [key, 'up'])), days }
}
let stop
const flush = async () => { await Promise.resolve(); await Promise.resolve(); await Promise.resolve(); await Promise.resolve() }
afterEach(() => { stop?.(); stop = undefined; document.body.replaceChildren(); vi.useRealTimers(); vi.unstubAllGlobals() })
it('excludes unknown and disabled samples from uptime while retaining coverage', () => {
  const data = feed()
  data.days[89].counts.overall = { up: 0, down: 0, degraded: 0, unknown: 1, disabled: 0 }
  expect(totals(data.days, 'overall')).toMatchObject({ up: 89, unknown: 1, expected: 90 })
  expect(percentage(0, 0)).toBe('—')
  expect(percentage(999999, 1000000)).toContain('99,99')
  expect(dayState({ up: 1439, down: 1, unknown: 0 })).toBe('down')
  expect(dayState({ up: 1439, down: 0, unknown: 1 })).toBe('unknown')
  expect(fresh({ generatedAt: new Date(Date.now() - 180000).toISOString() })).toBe(false)
  expect(fresh({ generatedAt: new Date(Date.now() + 31000).toISOString() })).toBe(false)
  data.days[0].counts.overall.up = 2
  expect(() => validate(data)).toThrow()
})
it('refreshes, exposes day details and period selection, loses current certainty on failure, then recovers', async () => {
  vi.useFakeTimers()
  document.body.innerHTML = readFileSync('public/status/index.html', 'utf8')
  const fetch = vi.fn().mockImplementation(async () => ({ ok: true, json: async () => feed() }))
  vi.stubGlobal('fetch', fetch)
  stop = start(document)
  await flush()
  expect(document.getElementById('banner-text')).toHaveTextContent('Все системы работают штатно')
  expect(document.querySelector('.refresh .component-note')).toHaveTextContent('Состояние планового обновления полного реестра и показаний пилотных приборов.')
  expect(document.querySelectorAll('.overall .day')).toHaveLength(30)
  document.querySelector('[data-period="7"]').click()
  expect(document.querySelectorAll('.overall .day')).toHaveLength(7)
  document.querySelector('.overall .day').click()
  expect(document.getElementById('detail-overall')).toHaveTextContent('успешно 1')
  fetch.mockRejectedValueOnce(new Error('network down'))
  await vi.advanceTimersByTimeAsync(30000)
  expect(document.getElementById('banner-text')).toHaveTextContent('Нет свежих данных')
  expect(document.querySelector('.overall .state-label')).toHaveTextContent('Нет данных')
  expect(document.querySelectorAll('.overall .day')).toHaveLength(7)
  await vi.advanceTimersByTimeAsync(30000)
  expect(document.getElementById('banner-text')).toHaveTextContent('Все системы работают штатно')
  stop(); stop = undefined
  const calls = fetch.mock.calls.length
  await vi.advanceTimersByTimeAsync(90000)
  expect(fetch).toHaveBeenCalledTimes(calls)
})
