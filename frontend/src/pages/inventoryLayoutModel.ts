import type { SavedViewSettings } from '../api/client'

export const inventoryColumns = {
  UUTES: [['ordinal', '№', 80], ['zhes', 'ЖЭС', 120], ['rso', 'РСО', 120], ['deviceCount', 'Приборы', 100], ['reviewState', 'Сопоставление', 170]],
  DEVICES: [['serial', 'Серийный номер', 160], ['type', 'Тип / модификация', 180], ['address', 'Текущее размещение', 250], ['verification', 'Следующая поверка', 160], ['attachmentCount', 'Привязки', 100]],
} as const
export type InventoryResource = keyof typeof inventoryColumns
export type InventoryLayout = {
  density: 'COMPACT' | 'COMFORTABLE'
  hiddenColumns: NonNullable<SavedViewSettings['hiddenColumns']>
  columnOrder: NonNullable<SavedViewSettings['columnOrder']>
  columnWidths: NonNullable<SavedViewSettings['columnWidths']>
}
export const defaultInventoryLayout: InventoryLayout = { density: 'COMPACT', hiddenColumns: [], columnOrder: [], columnWidths: {} }
export function layoutFromSettings(settings: SavedViewSettings): InventoryLayout {
  return { density: settings.density ?? 'COMPACT', hiddenColumns: settings.hiddenColumns ?? [], columnOrder: settings.columnOrder ?? [], columnWidths: settings.columnWidths ?? {} }
}
export function orderedColumns<R extends InventoryResource>(resource: R, layout: InventoryLayout): Array<(typeof inventoryColumns)[R][number]> {
  const defaults = inventoryColumns[resource]
  return [...defaults].sort((a, b) => layout.columnOrder.indexOf(a[0]) - layout.columnOrder.indexOf(b[0]))
}
export function visibleColumns<R extends InventoryResource>(resource: R, layout: InventoryLayout) {
  return orderedColumns(resource, layout).filter(([id]) => !layout.hiddenColumns.includes(id))
}
export function tableWidth(resource: InventoryResource, layout: InventoryLayout) {
  return (resource === 'UUTES' ? 704 : 344) + visibleColumns(resource, layout).reduce((sum, [id, , width]) => sum + (layout.columnWidths[id] ?? width), 0)
}
