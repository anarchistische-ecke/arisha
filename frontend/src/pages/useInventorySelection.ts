import { useState } from 'react'

export const MAX_INVENTORY_SELECTION = 500
export type SelectedRecord = { id: string; label: string }

export function useInventorySelection(scope: string) {
  const [state, setState] = useState<{ scope: string; items: Map<string, SelectedRecord> }>({ scope, items: new Map() })
  if (state.scope !== scope) setState({ scope, items: new Map() })
  const items = state.scope === scope ? state.items : new Map<string, SelectedRecord>()

  function toggle(record: SelectedRecord) {
    setState(current => {
      const next = new Map(current.scope === scope ? current.items : [])
      if (next.has(record.id)) next.delete(record.id)
      else if (next.size < MAX_INVENTORY_SELECTION) next.set(record.id, record)
      return { scope, items: next }
    })
  }

  function togglePage(records: SelectedRecord[]) {
    setState(current => {
      const next = new Map(current.scope === scope ? current.items : [])
      if (records.length && records.every(record => next.has(record.id))) records.forEach(record => next.delete(record.id))
      else {
        const additions = new Map(records.filter(record => !next.has(record.id)).map(record => [record.id, record]))
        if (next.size + additions.size <= MAX_INVENTORY_SELECTION) additions.forEach((record, id) => next.set(id, record))
      }
      return { scope, items: next }
    })
  }

  return { items, toggle, togglePage, clear: () => setState({ scope, items: new Map() }) }
}

export type InventorySelection = ReturnType<typeof useInventorySelection>
