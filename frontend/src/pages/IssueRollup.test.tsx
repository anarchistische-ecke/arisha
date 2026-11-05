// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api, type IssueRollupBatch } from '../api/client'
import { rollupFixture } from '../test/issueFixtures'
import { IssueRollupBadge, IssueRollupStatus, RelatedIssues } from './IssueRollup'
import { useIssueRollups } from './useIssueRollups'
vi.mock('../api/client', () => ({ api: vi.fn() }))
const mockApi=vi.mocked(api)
function batch(ids: string[]): IssueRollupBatch { return { entityType: 'UUTE', computedAt: '2026-11-05T00:00:00Z', previewLimit: 5, items: ids.map(id => rollupFixture(id)) } }
beforeEach(() => { mockApi.mockReset() })
afterEach(() => { cleanup(); vi.useRealTimers() })
function Harness({ ids }: { ids: string[] }) {
  const view=useIssueRollups('UUTE',ids)
  return <><IssueRollupStatus view={view} /><output>{view.items ? [...view.items.keys()].join(',') : 'unknown'}</output></>
}
it('requests one bounded batch and does not refetch when visible IDs only reorder', async () => {
  mockApi.mockResolvedValue(batch(['a','b']))
  const view=render(<Harness ids={['b','a','a']} />)
  await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('a,b'))
  const params=new URLSearchParams(mockApi.mock.calls[0][0].split('?')[1])
  expect(params.get('entityType')).toBe('UUTE');expect(params.get('ids')).toBe('a,b')
  view.rerender(<Harness ids={['a','b']} />)
  expect(mockApi).toHaveBeenCalledTimes(1)
})
it('aborts old scope requests and never displays late results from the previous page', async () => {
  let old: (value: IssueRollupBatch) => void = () => {}
  mockApi.mockImplementationOnce(() => new Promise(resolve => { old=resolve })).mockResolvedValue(batch(['b']))
  const view=render(<Harness ids={['a']} />)
  const signal=mockApi.mock.calls[0][1]!.signal!
  view.rerender(<Harness ids={['b']} />)
  await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('b'))
  expect(signal.aborted).toBe(true)
  await act(async () => { old(batch(['a'])) })
  expect(screen.getByRole('status')).toHaveTextContent('b')
  view.rerender(<Harness ids={[]} />)
  expect(screen.getByRole('status')).toHaveTextContent('unknown')
  expect(mockApi).toHaveBeenCalledTimes(2)
})
it('shows unavailable rather than zero when the batch is invalid, and can retry', async () => {
  mockApi.mockResolvedValueOnce({ ...batch(['wrong']), items: [rollupFixture('wrong')] }).mockResolvedValue(batch(['a']))
  render(<Harness ids={['a']} />)
  await screen.findByRole('alert')
  expect(screen.getByRole('status')).toHaveTextContent('unknown')
  fireEvent.click(screen.getByRole('button',{name:'Обновить сводку неисправностей'}))
  await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('a'))
})
it('bounds a slow request and cleans it up after unmount', async () => {
  vi.useFakeTimers()
  mockApi.mockImplementation((_path, options) => new Promise((_resolve,reject) => options?.signal?.addEventListener('abort',()=>reject(new Error('aborted')))))
  const view=render(<Harness ids={['a']} />)
  await act(async () => { await vi.advanceTimersByTimeAsync(15000) })
  expect(screen.getByRole('alert')).toHaveTextContent('Сводка неисправностей недоступна')
  fireEvent.click(screen.getByRole('button',{name:'Обновить сводку неисправностей'}))
  const signal=mockApi.mock.calls.at(-1)![1]!.signal!
  view.unmount();expect(signal.aborted).toBe(true)
})
it('separates active work from the latest resolution and navigates despite a summary error', async () => {
  const open=vi.fn();mockApi.mockRejectedValueOnce(new Error('offline'))
  const view=render(<RelatedIssues entityType="UUTE" id="a" onOpen={open} />)
  await screen.findByRole('alert')
  expect(screen.queryByText(/Открыто: 0/)).not.toBeInTheDocument()
  fireEvent.click(screen.getByRole('button',{name:'Все связанные неисправности →'}));expect(open).toHaveBeenCalledOnce()
  mockApi.mockResolvedValue({ ...batch(['a']), items: [rollupFixture('a',{totalCount:8,openCount:6,resolvedCount:1,cancelledCount:1,overdueCount:2,highestOpenPriority:'HIGH',previewedActiveCount:5,activeHasMore:true,faultSummary:'INC-1: Synthetic active fault',lastResolved:{id:'resolved',number:7,resolvedAt:'2026-11-04T23:00:00Z',resolutionSummary:'Synthetic repaired',verificationResult:'Synthetic verified'}})] })
  fireEvent.click(screen.getByRole('button',{name:'Обновить сводку неисправностей'}))
  expect(await screen.findByText('Открыто: 6 · всего: 8')).toBeInTheDocument()
  expect(screen.getByText(/Предпросмотр: 5 из 6/)).toBeInTheDocument()
  expect(screen.getByRole('heading',{name:/Последняя устранённая неисправность/})).toHaveTextContent('INC-7')
  expect(screen.getByText('INC-1: Synthetic active fault')).toBeInTheDocument()
  view.unmount()
})
it('does not bubble issue navigation into the parent registry row', () => {
  const row=vi.fn(),open=vi.fn()
  render(<div onClick={row}><IssueRollupBadge rollup={rollupFixture('a',{totalCount:1,openCount:1})} loading={false} onOpen={open} /></div>)
  fireEvent.click(screen.getByRole('button'))
  expect(open).toHaveBeenCalledOnce();expect(row).not.toHaveBeenCalled()
})
