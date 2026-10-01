// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { act, cleanup, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { sessionChangedEvent } from '../api/client'
import { useJobEvents } from './useJobEvents'

class Source extends EventTarget {
  static instances: Source[] = []
  onopen: (() => void) | null = null
  onerror: (() => void) | null = null
  close = vi.fn()
  constructor(public url: string) { super(); Source.instances.push(this) }
  hint(scope = 'mine', revision = '1') { this.dispatchEvent(new MessageEvent('jobs-changed', { data: JSON.stringify({ type: 'READING_EXPORT', scope, revision, resync: true }) })) }
}
function Harness({ scope = 'mine', invalidate }: { scope?: string; invalidate: () => void }) {
  const connected = useJobEvents(scope, invalidate)
  return <p>{connected ? 'events' : 'polling'}</p>
}
beforeEach(() => { Source.instances = []; vi.useFakeTimers(); vi.stubGlobal('EventSource', Source) })
afterEach(() => { cleanup(); vi.useRealTimers(); vi.unstubAllGlobals(); vi.restoreAllMocks() })

it('coalesces scoped hints into authoritative refetches and ignores malformed frames', async () => {
  const invalidate = vi.fn()
  render(<Harness invalidate={invalidate} />)
  const source = Source.instances[0]
  expect(source.url).toBe('/api/v1/events?scope=mine')
  act(() => { source.onopen?.(); source.hint(); source.hint(); source.hint('all'); source.dispatchEvent(new MessageEvent('jobs-changed', { data: 'invalid' })) })
  expect(screen.getByText('events')).toBeInTheDocument()
  await act(async () => { await vi.advanceTimersByTimeAsync(100) })
  expect(invalidate).toHaveBeenCalledTimes(1)
})

it('uses bounded reconnect backoff and resyncs after recovery', async () => {
  const invalidate = vi.fn()
  render(<Harness invalidate={invalidate} />)
  act(() => { Source.instances[0].onerror?.() })
  expect(screen.getByText('polling')).toBeInTheDocument()
  await act(async () => { await vi.advanceTimersByTimeAsync(2000) })
  expect(Source.instances).toHaveLength(2)
  act(() => { Source.instances[1].onerror?.() })
  await act(async () => { await vi.advanceTimersByTimeAsync(3999) })
  expect(Source.instances).toHaveLength(2)
  await act(async () => { await vi.advanceTimersByTimeAsync(1); Source.instances[2].onopen?.(); Source.instances[2].hint() })
  await act(async () => { await vi.advanceTimersByTimeAsync(100) })
  expect(invalidate).toHaveBeenCalledTimes(1)
  expect(screen.getByText('events')).toBeInTheDocument()
})

it('discards old-scope and closed-connection callbacks and cleans retry timers', async () => {
  const invalidate = vi.fn()
  const view = render(<Harness invalidate={invalidate} />)
  const old = Source.instances[0]
  view.rerender(<Harness scope="all" invalidate={invalidate} />)
  act(() => { old.onopen?.(); old.hint(); Source.instances[1].onerror?.(); Source.instances[1].hint('all') })
  expect(screen.getByText('polling')).toBeInTheDocument()
  view.unmount()
  await act(async () => { await vi.advanceTimersByTimeAsync(60000) })
  expect(invalidate).not.toHaveBeenCalled()
  expect(Source.instances).toHaveLength(2)
  expect(old.close).toHaveBeenCalled()
})

it('closes revoked sessions, clears pending hints and refreshes session state', async () => {
  const invalidate = vi.fn(); const changed = vi.fn()
  window.addEventListener(sessionChangedEvent, changed)
  render(<Harness invalidate={invalidate} />)
  const source = Source.instances[0]
  act(() => { source.onopen?.(); source.hint(); source.dispatchEvent(new MessageEvent('access-revoked', { data: '{"code":"AUTHENTICATION_REQUIRED"}' })); source.onerror?.() })
  await act(async () => { await vi.advanceTimersByTimeAsync(60000) })
  expect(invalidate).toHaveBeenCalledTimes(1)
  expect(changed).toHaveBeenCalledTimes(1)
  expect(Source.instances).toHaveLength(1)
  expect(source.close).toHaveBeenCalled()
  window.removeEventListener(sessionChangedEvent, changed)
})
