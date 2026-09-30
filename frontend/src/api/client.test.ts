// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { downloadArtifact, downloadDeviceList, downloadSelectedDeviceList } from './client'

afterEach(() => { vi.restoreAllMocks(); vi.unstubAllGlobals(); vi.useRealTimers() })

describe('artifact downloads', () => {
  it('uses the authenticated endpoint and saves the returned bytes under the server filename', async () => {
    vi.useFakeTimers()
    const blob = new Blob(['timestamp,value\r\n2026-09-21,0\r\n'], { type: 'text/csv' })
    const fetcher = vi.fn().mockResolvedValue({ ok: true, blob: async () => blob })
    vi.stubGlobal('fetch', fetcher)
    const create = vi.fn().mockReturnValue('blob:export-test')
    const revoke = vi.fn()
    vi.stubGlobal('URL', { createObjectURL: create, revokeObjectURL: revoke })
    let link: { href: string; download: string } | undefined
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      link = { href: this.href, download: this.download }
    })
    await downloadArtifact('artifact-id', 'readings-job.csv')
    expect(fetcher).toHaveBeenCalledWith('/api/v1/artifacts/artifact-id/download', { credentials: 'same-origin' })
    expect(create).toHaveBeenCalledWith(blob)
    expect(link?.download).toBe('readings-job.csv')
    expect(link?.href).toBe('blob:export-test')
    expect(document.querySelector('a')).toBeNull()
    await vi.advanceTimersByTimeAsync(1000)
    expect(revoke).toHaveBeenCalledWith('blob:export-test')
  })

  it('surfaces denied, expired and damaged artifact errors without saving a JSON response as CSV', async () => {
    const problem = { code: 'ARTIFACT_UNAVAILABLE', detail: 'Файл недоступен.' }
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: false, json: async () => problem }))
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click')
    await expect(downloadArtifact('artifact-id', 'readings-job.csv')).rejects.toEqual(problem)
    expect(click).not.toHaveBeenCalled()
  })
})

it('downloads a scoped device XLSX using the server filename', async () => {
  vi.useFakeTimers()
  const blob = new Blob(['xlsx'], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' })
  const fetcher = vi.fn().mockResolvedValue({ ok: true, headers: new Headers({ 'Content-Disposition': 'attachment; filename="devices-20260930T120000Z.xlsx"' }), blob: async () => blob })
  vi.stubGlobal('fetch', fetcher)
  vi.stubGlobal('URL', { createObjectURL: () => 'blob:devices', revokeObjectURL: vi.fn() })
  let filename = ''
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) { filename = this.download })
  await downloadDeviceList(new URLSearchParams('attachmentState=MULTIPLE'))
  expect(fetcher).toHaveBeenCalledWith('/api/v1/devices/export.xlsx?attachmentState=MULTIPLE', { credentials: 'same-origin' })
  expect(filename).toBe('devices-20260930T120000Z.xlsx')
  await vi.advanceTimersByTimeAsync(1000)
})

it('posts selected device IDs with CSRF and saves the returned workbook', async () => {
  document.cookie = 'XSRF-TOKEN=selected%20csrf'
  const blob = new Blob(['xlsx'])
  const fetcher = vi.fn().mockResolvedValue({ ok: true, headers: new Headers({ 'Content-Disposition': 'attachment; filename="devices-selected.xlsx"' }), blob: async () => blob })
  vi.stubGlobal('fetch', fetcher)
  vi.stubGlobal('URL', Object.assign(class extends URL {}, { createObjectURL: () => 'blob:selected', revokeObjectURL: vi.fn() }))
  let filename = ''
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) { filename = this.download })
  await downloadSelectedDeviceList(['device-1', 'device-2'])
  expect(fetcher).toHaveBeenCalledWith('/api/v1/devices/export.xlsx', {
    method: 'POST', credentials: 'same-origin', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': 'selected csrf' },
    body: '{"deviceIds":["device-1","device-2"]}',
  })
  expect(filename).toBe('devices-selected.xlsx')
  document.cookie = 'XSRF-TOKEN=; Max-Age=0'
})
