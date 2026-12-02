import { useEffect, useState } from 'react'
import { api } from '../api/client'
import type { components } from '../api/generated'
import { ReassignmentReceiptDetails } from './DeviceReassignmentConfirmation'

type Recent = components['schemas']['RecentDeviceReassignmentCommands']
type Result = { revision: number; items?: Recent['items']; failed: boolean }

export default function DeviceReassignmentRecent({ deviceId }: { deviceId: string }) {
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<Result | null>(null)
  const loading = result?.revision !== revision

  useEffect(() => {
    const controller = new AbortController()
    const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(10000)])
    const path = '/devices/' + encodeURIComponent(deviceId) + '/reassignment-commands'
    void api<Recent>(path, { signal }).then(response => {
      if (!controller.signal.aborted) setResult({ revision, items: response.items, failed: false })
    }).catch(() => {
      if (!controller.signal.aborted) {
        setResult(previous => ({ revision, items: previous?.items, failed: true }))
      }
    })
    return () => controller.abort()
  }, [deviceId, revision])

  return <div>
    <button type="button" className="secondary" disabled={loading}
      onClick={() => setRevision(value => value + 1)}>
      Обновить команды
    </button>
    {loading && <p role="status">Загружаем команды переназначения…</p>}
    {!loading && result?.failed && <p role="alert" className="alert error">Не удалось загрузить команды переназначения.</p>}
    {!loading && result?.items?.length === 0 && <p>Команд переназначения пока нет.</p>}
    {!!result?.items?.length && <ul>
      {result.items.map(receipt => <li key={receipt.id}><ReassignmentReceiptDetails receipt={receipt} /></li>)}
    </ul>}
  </div>
}
