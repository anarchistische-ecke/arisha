import type { components } from './generated'

export const sessionChangedEvent = 'vzljot:session-changed'
export type JobEventHint = components['schemas']['JobEventHint']

export const passwordChangeRequiredEvent = 'vzljot:password-change-required'

function notifyPasswordChange(problem: { code?: string }) {
  if (problem.code === 'AUTHENTICATION_REQUIRED') window.dispatchEvent(new Event(sessionChangedEvent))
  if (problem.code === 'PASSWORD_CHANGE_REQUIRED') window.dispatchEvent(new Event(passwordChangeRequiredEvent))
}

export type InventorySearchResults = components['schemas']['InventorySearchResults']
export type Address = components['schemas']['Address']
export type NodePage = components['schemas']['NodePage']

export type AdminUser = components['schemas']['AdminUser']
export type AdminUserPage = components['schemas']['AdminUserPage']
export type AdminUserAuditPage = components['schemas']['AdminUserAuditPage']

export type OperationalSnapshot = components['schemas']['OperationalSnapshot']
export type OperationalHistory = components['schemas']['OperationalHistory']
export type OperationalDelivery = components['schemas']['OperationalDelivery']
export type OperationalMetric = components['schemas']['OperationalMetric']
export type UuteOperationalProfile = components['schemas']['UuteOperationalProfile']
export type UuteOperationalValues = components['schemas']['UuteOperationalValues']
export type OperationalDictionaryEntry = components['schemas']['OperationalDictionaryEntry']
export type Session = components['schemas']['Session']
export type Problem = components['schemas']['Problem']
export type IntegrationHealth = components['schemas']['IntegrationHealth']
export type IntegrationStatus = components['schemas']['IntegrationStatus']
export type SavedView = components['schemas']['SavedView']
export type SavedViewSettings = components['schemas']['SavedViewSettings']
export type UutePage = components['schemas']['UutePage']
export type Uute = components['schemas']['Uute']
export type UuteSummary = components['schemas']['UuteSummary']
export type DevicePage = components['schemas']['DevicePage']
export type Device = components['schemas']['Device']
export type DeviceSummary = components['schemas']['DeviceSummary']
export type ReadingChannels = components['schemas']['ReadingChannels']
export type ReadingPage = components['schemas']['ReadingPage']
export type ReadingQuery = components['schemas']['ReadingQuery']
export type ReadingRow = components['schemas']['ReadingRow']
export type ReadingValue = components['schemas']['ReadingValue']
export type ReadingChannel = components['schemas']['ReadingChannel']
export type JobPage = components['schemas']['JobPage']
export type ReadingExportJob = components['schemas']['ReadingExportJob']
export type ReadingExportRequest = components['schemas']['ReadingExportRequest']
export type InventoryExportJob = components['schemas']['InventoryExportJob']
export type InventoryExportRequest = components['schemas']['InventoryExportRequest']
export type InventoryExportPage = components['schemas']['InventoryExportPage']

export async function downloadArtifact(id: string, filename: string): Promise<void> {
  return downloadExportFile(`/api/v1/artifacts/${encodeURIComponent(id)}/download`, filename)
}

export async function downloadInventoryArtifact(id: string, filename: string): Promise<void> {
  return downloadExportFile(`/api/v1/inventory-export-artifacts/${encodeURIComponent(id)}/download`, filename)
}

export async function downloadVerificationSource(id: string, format: 'CSV' | 'XLSX'): Promise<void> {
  return downloadExportFile(`/api/v1/bulk-verification-jobs/${encodeURIComponent(id)}/source`,
    `verification-${id}.${format.toLowerCase()}`)
}

export function downloadReportArchive(id: string) {
  return downloadExportFile(`/api/v1/report-runs/${encodeURIComponent(id)}/download`, `tgk01-${id}.zip`)
}

export function downloadReportManifest(id: string) {
  return downloadExportFile(`/api/v1/report-runs/${encodeURIComponent(id)}/manifest`, `tgk01-${id}-manifest.json`)
}

export function downloadReportItem(id: string, selectionId: number) {
  return downloadExportFile(`/api/v1/report-runs/${encodeURIComponent(id)}/items/${selectionId}/download`, `tgk01-${selectionId}.txt`)
}

async function downloadExportFile(path: string, filename: string): Promise<void> {
  const response = await fetch(path, { credentials: 'same-origin' })
  if (!response.ok) {
    const problem = await response.json().catch(() => ({ detail: 'Не удалось скачать файл.' }))
    notifyPasswordChange(problem)
    throw problem
  }
  const url = URL.createObjectURL(await response.blob())
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  document.body.append(link)
  link.click()
  link.remove()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

export async function downloadDeviceList(filters: URLSearchParams): Promise<void> {
  const response = await fetch(`/api/v1/devices/export.xlsx?${filters}`, { credentials: 'same-origin' })
  await saveDeviceWorkbook(response)
}

export async function downloadSelectedDeviceList(deviceIds: string[]): Promise<void> {
  const csrf = cookie('XSRF-TOKEN')
  const response = await fetch('/api/v1/devices/export.xlsx', {
    method: 'POST', credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json', ...(csrf ? { 'X-XSRF-TOKEN': decodeURIComponent(csrf) } : {}) },
    body: JSON.stringify({ deviceIds }),
  })
  await saveDeviceWorkbook(response)
}

async function saveDeviceWorkbook(response: Response): Promise<void> {
  if (!response.ok) {
    const problem = await response.json().catch(() => ({ detail: 'Не удалось скачать реестр приборов.' }))
    notifyPasswordChange(problem)
    throw problem
  }
  const filename = response.headers.get('Content-Disposition')?.match(/filename="?([^";]+)"?/)?.[1] ?? 'devices.xlsx'
  const url = URL.createObjectURL(await response.blob())
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  document.body.append(link)
  link.click()
  link.remove()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

function cookie(name: string): string | undefined {
  return document.cookie
    .split('; ')
    .find((entry) => entry.startsWith(`${name}=`))
    ?.split('=')
    .slice(1)
    .join('=')
}

export async function api<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers)
  if (init.body && !headers.has('Content-Type')) headers.set('Content-Type', 'application/json')
  const csrf = cookie('XSRF-TOKEN')
  if (csrf && init.method && init.method !== 'GET') {
    headers.set('X-XSRF-TOKEN', decodeURIComponent(csrf))
  }
  const response = await fetch(`/api/v1${path}`, { ...init, headers, credentials: 'same-origin' })
  if (!response.ok) {
    const fallback: Problem = {
      type: 'about:blank',
      title: 'Ошибка',
      status: response.status,
      detail: 'Не удалось выполнить запрос.',
      code: 'NETWORK_ERROR',
      fieldErrors: [],
      correlationId: crypto.randomUUID(),
    }
    const problem = (await response.json().catch(() => fallback)) as Problem
    notifyPasswordChange(problem)
    throw problem
  }
  if (response.status === 204) return undefined as T
  return response.json() as Promise<T>
}

export type DeviceHistoryPage = components['schemas']['DeviceHistory']
export type ObservedDeviceState = components['schemas']['ObservedDeviceState']
export type HistoryPage = components['schemas']['HistoryPage']
export type HistoryEvent = components['schemas']['HistoryEvent']

export type Issue = components['schemas']['Issue']
export type IssueState = components['schemas']['IssueState']
export type IssuePriority = components['schemas']['IssuePriority']
export type IssueValues = components['schemas']['IssueValues']
export type IssueEditableFields = components['schemas']['IssueEditableFields']
export type IssueSummary = components['schemas']['IssueSummary']
export type IssuePage = components['schemas']['IssuePage']
export type IssueCreate = components['schemas']['IssueCreate']
export type IssueEdit = components['schemas']['IssueEdit']
export type IssueTransitionRequest = components['schemas']['IssueTransitionRequest']
export type IssueCommentRequest = components['schemas']['IssueCommentRequest']
export type IssueComment = components['schemas']['IssueComment']
export type IssueCommentPage = components['schemas']['IssueCommentPage']
export type IssueTransitionPage = components['schemas']['IssueTransitionPage']
export type IssueAssignees = components['schemas']['IssueAssignees']

export type IssueRollup = components['schemas']['IssueRollup']
export type IssueRollupBatch = components['schemas']['IssueRollupBatch']
