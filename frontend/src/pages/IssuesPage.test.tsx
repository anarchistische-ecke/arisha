// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api } from '../api/client'
import { issueFixture, issueSession, summaryFixture } from '../test/issueFixtures'
import { IssuesPage } from './IssuesPage'
import { confirmIssueClose, useIssueDraftGuard, workspaceNavigateEvent } from './useIssueDraftGuard'
vi.mock('../api/client', () => ({ api: vi.fn() }))
vi.mock('./InventoryInspector', () => ({ InventoryInspector: ({ children }: { children: React.ReactNode }) => <div role="dialog">{children}</div> }))
const mockApi = vi.mocked(api)
beforeEach(() => {
  mockApi.mockReset()
  mockApi.mockImplementation(async path => {
    if (path === '/operational-dictionaries') return { items: [] }
    if (path.startsWith('/issues/assignees')) return { items: [], hasMore: false }
    if (path === `/issues/${issueFixture.id}`) return issueFixture
    if (path.startsWith('/issues?')) return { items: [summaryFixture], totalEstimate: 53, nextCursor: 'next-page' }
    if (path.startsWith('/uutes?')) return { items: [], totalEstimate: 0, warnings: [], nextCursor: null }
    if (path.startsWith('/uutes/')) return { node: { name: 'Synthetic node', addressPath: 'Synthetic address' }, devices: [] }
    return { items: [], totalEstimate: 0, nextCursor: null }
  })
})
afterEach(() => { cleanup(); vi.restoreAllMocks() })
function view(edit = true) { render(<IssuesPage session={edit ? issueSession : { ...issueSession, permissions: ['inventory.read'] }} onUute={() => {}} onDevice={() => {}} />) }
it('groups the current filtered page on the board without implying it contains all records', async () => {
  view(); await screen.findByRole('button', { name: 'INC-204' })
  fireEvent.change(screen.getByLabelText('Поиск неисправностей'), { target: { value: 'Synthetic' } })
  fireEvent.change(screen.getByLabelText('Состояние'), { target: { value: 'ACTIVE' } })
  fireEvent.change(screen.getByLabelText('Срок до · включительно'), { target: { value: '2026-11-30' } })
  fireEvent.click(screen.getByRole('button', { name: 'Применить фильтры' }))
  await screen.findByRole('button', { name: 'INC-204' })
  fireEvent.click(screen.getByRole('button', { name: 'Доска' }))
  expect(await screen.findByText(/Доска показывает текущую страницу: 1 из 53/)).toBeInTheDocument()
  expect(within(screen.getByRole('region', { name: 'Колонка: Открыта' })).getByRole('button', { name: /INC-204/ })).toBeInTheDocument()
  expect(mockApi.mock.calls.some(([path]) => path.includes('q=Synthetic') && path.includes('state=ACTIVE') && path.includes('dueTo=2026-11-30'))).toBe(true)
  expect(mockApi.mock.calls.filter(([, options]) => options?.method)).toHaveLength(0)
})
it('opens a transition form after a drop and performs no mutation before confirmation', async () => {
  view(); await screen.findByRole('button', { name: 'INC-204' }); fireEvent.click(screen.getByRole('button', { name: 'Доска' }))
  fireEvent.drop(await screen.findByRole('region', { name: 'Колонка: В работе' }), { dataTransfer: { getData: () => issueFixture.id } })
  expect(await screen.findByRole('form', { name: 'Изменение состояния неисправности' })).toBeInTheDocument()
  expect(screen.getByLabelText('Новое состояние *')).toHaveValue('IN_PROGRESS')
  expect(mockApi.mock.calls.filter(([, options]) => options?.method)).toHaveLength(0)
})
it('hides editing controls for readers and keeps keyboard opening available', async () => {
  view(false); fireEvent.click(await screen.findByRole('button', { name: 'INC-204' }))
  await screen.findByRole('heading', { name: 'INC-204' })
  expect(screen.queryByRole('button', { name: 'Создать неисправность' })).not.toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Редактировать неисправность' })).not.toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Изменить состояние' })).not.toBeInTheDocument()
  expect(screen.getByText(/Google Sheets: синхронизация не подключена/)).toBeInTheDocument()
})
it('explains why creation cannot proceed before a reviewed UUTE exists', async () => {
  view(); fireEvent.click(await screen.findByRole('button', { name: 'Создать неисправность' }))
  expect(await screen.findByText(/Для создания неисправности нужен заполненный реестр/)).toBeInTheDocument()
  expect(screen.getByRole('button', { name: 'Сохранить неисправность' })).toBeDisabled()
})
it('vetoes workspace navigation for an unsaved draft, then removes the guard after unmount', async () => {
  function Guard() { useIssueDraftGuard(true); return null }
  const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false)
  const rendered = render(<Guard />)
  await waitFor(() => expect(window.dispatchEvent(new Event(workspaceNavigateEvent, { cancelable: true }))).toBe(false))
  expect(confirm).toHaveBeenCalledOnce(); expect(confirmIssueClose(false)).toBe(true)
  rendered.unmount()
  expect(window.dispatchEvent(new Event(workspaceNavigateEvent, { cancelable: true }))).toBe(true)
})

it('opens a linked device scope and clears it only through explicit filter reset', async () => {
  render(<IssuesPage session={issueSession} initialScope={{deviceId:'synthetic-device'}} onUute={() => {}} onDevice={() => {}} />)
  await screen.findByRole('button',{name:'INC-204'})
  expect(mockApi.mock.calls.some(([path]) => path.startsWith('/issues?') && path.includes('deviceId=synthetic-device'))).toBe(true)
  expect(screen.getByText(/Показаны неисправности выбранного прибора/)).toBeInTheDocument()
  fireEvent.click(screen.getByRole('button',{name:'Сбросить фильтры'}))
  await waitFor(() => expect(mockApi.mock.calls.filter(([path]) => path.startsWith('/issues?')).at(-1)![0]).toBe('/issues?limit=50'))
  expect(screen.queryByText(/Показаны неисправности выбранного прибора/)).not.toBeInTheDocument()
})

const initialScope = { uuteId: 'unit-A', deviceId: 'meter-A', revision: 42 }
function overrideSyntheticDetail(detail: Record<string, unknown>) {
  const defaultApiImpl = mockApi.getMockImplementation()!
  mockApi.mockImplementation(async path => {
    if (path === '/uutes/unit-A') {
      return detail
    }
    return defaultApiImpl(path)
  })
}

it('keeps an initial uute/device scope, prefills the create form, and does not confirm a clean close', async () => {
  overrideSyntheticDetail({ id: 'unit-A', reviewState: 'REVIEWED', node: { name: 'Fixture' }, devices: [{ id: 'meter-A', name: 'Meter A' }] })
  const confirmSpy = vi.spyOn(window, 'confirm').mockReturnValue(true)
  render(<IssuesPage session={issueSession} initialScope={initialScope} onUute={() => {}} onDevice={() => {}} />)
  await screen.findByRole('button', { name: 'INC-204' })
  const listCalls = mockApi.mock.calls.filter(([path]) => path.startsWith('/issues?'))
  expect(listCalls.length).toBeGreaterThan(0)
  const lastList = listCalls.at(-1)![0]
  expect(lastList).toContain('uuteId=unit-A')
  expect(lastList).toContain('deviceId=meter-A')
  expect(lastList).not.toContain('revision')
  const callsBeforeWrites = mockApi.mock.calls.length
  fireEvent.click(screen.getByRole('button', { name: 'Создать неисправность' }))
  const form = screen.getByRole('form', { name: 'Создание неисправности' })
  const scope = within(form)
  await waitFor(() => expect(scope.getByRole('combobox', { name: 'УУТЭ *' })).toHaveDisplayValue(/Fixture/))
  expect(scope.getByRole('combobox', { name: 'УУТЭ *' })).toHaveValue('unit-A')
  expect(scope.getByRole('combobox', { name: 'Прибор' })).toHaveValue('meter-A')
  const save = scope.getByRole('button', { name: 'Сохранить неисправность' })
  expect(save).toBeEnabled()
  fireEvent.click(scope.getByRole('button', { name: 'Закрыть редактор' }))
  expect(confirmSpy).not.toHaveBeenCalled()
  expect(mockApi.mock.calls.slice(callsBeforeWrites).some(([, init]) => init?.method === 'POST')).toBe(false)
})

it.each([
  ['stale device', { id: 'unit-A', reviewState: 'REVIEWED', node: { name: 'Fixture' }, devices: [] }],
  ['ambiguous unit', { id: 'unit-A', reviewState: 'AMBIGUOUS', node: { name: 'Fixture' }, devices: [{ id: 'meter-A', name: 'Meter A' }] }],
])('blocks saving when initial scope is %s', async (_label, detail) => {
  overrideSyntheticDetail(detail)
  render(<IssuesPage session={issueSession} initialScope={initialScope} onUute={() => {}} onDevice={() => {}} />)
  await screen.findByRole('button', { name: 'INC-204' })
  fireEvent.click(screen.getByRole('button', { name: 'Создать неисправность' }))
  const form = screen.getByRole('form', { name: 'Создание неисправности' })
  const scope = within(form)
  await waitFor(() => expect(scope.getByRole('alert')).toBeInTheDocument())
  expect(scope.getByRole('button', { name: 'Сохранить неисправность' })).toBeDisabled()
  const description = scope.getByLabelText(/Описание неисправности/)
  const cause = scope.getByLabelText(/Причина создания/)
  fireEvent.change(description, { target: { value: 'Synthetic description' } })
  fireEvent.change(cause, { target: { value: 'Synthetic cause' } })
  fireEvent.submit(form)
  expect(mockApi.mock.calls.some(([, init]) => init?.method === 'POST')).toBe(false)
})
