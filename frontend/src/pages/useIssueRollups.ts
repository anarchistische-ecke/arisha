import { useCallback, useEffect, useState } from 'react'
import { api, type IssueRollup, type IssueRollupBatch } from '../api/client'

export function useIssueRollups(entityType: 'UUTE' | 'DEVICE', ids: string[]) {
  const idList = [...new Set(ids)].sort().join(',')
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<{ key: string; items?: Map<string, IssueRollup>; error?: string } | null>(null)
  const path = `/issues/rollups?${new URLSearchParams({ entityType, ids: idList })}`
  const key = `${path}#${revision}`
  useEffect(() => {
    if (!idList) return
    const expected = idList.split(',')
    const controller = new AbortController()
    const timeout = setTimeout(() => controller.abort(), 15000)
    let active = true
    api<IssueRollupBatch>(path, { signal: controller.signal }).then(value => {
      const counters = ['totalCount', 'openCount', 'resolvedCount', 'cancelledCount', 'overdueCount'] as const
      if (!value || value.entityType !== entityType || !Array.isArray(value.items) || value.items.length !== expected.length || value.previewLimit !== 5 ||
        new Set(value.items.map(item => item.entityId)).size !== expected.length || value.items.some(item => !expected.includes(item.entityId) ||
          counters.some(name => !Number.isSafeInteger(item[name]) || item[name] < 0) || item.totalCount !== item.openCount + item.resolvedCount + item.cancelledCount)) throw new Error('Invalid rollup batch')
      if (active && !controller.signal.aborted) setResult({ key, items: new Map(value.items.map(item => [item.entityId, item])) })
    }).catch(() => { if (active) setResult({ key, error: 'Сводка неисправностей недоступна. Повторите загрузку.' }) }).finally(() => clearTimeout(timeout))
    return () => { active = false; clearTimeout(timeout); controller.abort() }
  }, [path, key, idList, entityType])
  const current = result?.key === key ? result : null
  const retry = useCallback(() => setRevision(value => value + 1), [setRevision])
  return { items: current?.items, error: current?.error, loading: !!idList && !current, retry }
}
