// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api } from '../api/client'
import { DeviceHistory } from './DeviceHistory'

vi.mock('../api/client', () => ({ api: vi.fn() }))
const mockApi = vi.mocked(api)
beforeEach(() => mockApi.mockReset())
afterEach(cleanup)

it('loads history only when opened and labels observation precision and changed fields', async () => {
  mockApi.mockResolvedValue({ items: [{ id: 'event', eventType: 'SOURCE_CHANGED', observedAt: '2026-09-29T14:00:00Z',
    beforeValues: { externalDeviceId: 413, name: 'Pilot', serial: 'OLD', externalTypeId: 1, typeName: 'СПТ940', active: true, attachments: [] },
    afterValues: { externalDeviceId: 413, name: 'Pilot', serial: 'NEW', externalTypeId: 1, typeName: 'СПТ940', active: true, attachments: [] },
    metadata: { scope: 'PILOT_INVENTORY', installationId: 'source', actorKnown: false, sourceChangeTimeKnown: false, previousObservedAt: '' },
  }], hasMore: false, precision: 'OBSERVATION_ONLY' })
  render(<DeviceHistory deviceId="device-1" />)
  expect(mockApi).not.toHaveBeenCalled()
  fireEvent.click(screen.getByRole('button', { name: 'Показать историю' }))
  expect(await screen.findByText(/Было: OLD/)).toBeInTheDocument()
  expect(screen.getByText(/Стало: NEW/)).toBeInTheDocument()
  expect(screen.getByText(/Точное время изменения и автор/)).toBeInTheDocument()
  expect(mockApi).toHaveBeenCalledWith('/devices/device-1/history', expect.anything())
})
