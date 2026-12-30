// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import { api, type UutePage } from '../api/client'
import { rollupFixture } from '../test/issueFixtures'
import { UuteRegistry } from './InventoryPages'
vi.mock('../api/client',()=>({api:vi.fn()}))
vi.mock('./SavedViews',()=>({SavedViews:()=>null}))
const mockApi=vi.mocked(api)
afterEach(()=>{cleanup();mockApi.mockReset()})
it('loads one batch, renders read-only issue columns and opens the scoped list without opening a UUTE',async()=>{
  const row:UutePage['items'][number]={id:'synthetic-uute',address:'Synthetic street',nodeName:'Synthetic node',vzljotNodeId:1,reviewState:'REVIEWED',deviceCount:1,version:0,reference:{},mappingSource:'SHEET_BASELINE'}
  const page:UutePage={items:[row],nextCursor:null,totalEstimate:1,sourceUpdatedAt:null,warnings:[]}
  const rollup=rollupFixture(row.id,{totalCount:1,openCount:1,previewedActiveCount:1,faultSummary:'INC-7: Synthetic fault',requiredAction:'INC-7: Replace seal',verificationResult:'INC-7: Checked',materialNeed:'INC-7: Material',requiredEquipment:'INC-7: Seal × 2',procurementStatus:'INC-7: Ordered',workDateSummary:'INC-7: план: 2026-11-06'})
  mockApi.mockImplementation(async path=>{
    if(path.startsWith('/uutes?'))return page
    if(path.startsWith('/issues/rollups?'))return {entityType:'UUTE',computedAt:'2026-11-05T00:00:00Z',previewLimit:5,items:[rollup]}
    throw new Error('Unexpected detail/API request')
  })
  const open=vi.fn();render(<UuteRegistry onOpenIssues={open} />)
  const link=await screen.findByText('Открыто: 1 · всего: 1',{selector:'button'})
  expect(link).toHaveRole('button')
  expect(link).toBeVisible()
  expect(link).toHaveAccessibleName('Открыть неисправности: Открыто: 1 · всего: 1')
  expect(screen.queryByRole('columnheader',{name:'Общие неисправности'})).not.toBeInTheDocument()
  const calls=mockApi.mock.calls.length
  fireEvent.click(screen.getByRole('button',{name:'Развернуть «Неисправности»'}))
  const cell=screen.getByRole('cell',{name:'INC-7: Synthetic fault'})
  expect(within(cell).queryByRole('textbox')).not.toBeInTheDocument()
  expect(screen.getByRole('cell',{name:'INC-7: Seal × 2'})).toBeInTheDocument()
  expect(screen.getAllByRole('columnheader').slice(1,6).map(node=>node.textContent)).toEqual(['№','ЖЭС','РСО','Адрес','УУТЭ'])
  const batchRollupPaths=mockApi.mock.calls.map(([path])=>path).filter(path=>path.startsWith('/issues/rollups?'))
  expect(batchRollupPaths).toEqual([`/issues/rollups?${new URLSearchParams({ entityType: 'UUTE', ids: row.id })}`])
  expect(mockApi.mock.calls.length).toBe(calls)
  fireEvent.click(link)
  expect(open).toHaveBeenCalledExactlyOnceWith(row.id)
  expect(screen.getByRole('checkbox',{name:/^Выбрать:/})).not.toBeChecked()
  await waitFor(()=>expect(mockApi.mock.calls.filter(([path])=>path==='/uutes/'+row.id)).toHaveLength(0))
})
