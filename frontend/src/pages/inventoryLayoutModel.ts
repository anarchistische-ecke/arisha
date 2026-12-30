import type { SavedViewSettings } from '../api/client'

export const uuteGroups = [
  ['calculator', 'Вычислитель'], ['operations', 'Состояние и связь'], ['reference', 'Справочные данные'],
  ['topology', 'Узел и схема'], ['issues', 'Неисправности'], ['provenance', 'Источники и сопоставление'],
] as const
export const frozenUuteColumns = [
  ['ordinal', '№', 52], ['zhes', 'ЖЭС', 76], ['rso', 'РСО', 100],
  ['identity', 'Адрес', 250], ['uute', 'УУТЭ', 110],
] as const
export const inventoryColumns = {
  UUTES: [
    ['calculatorNumber', '№ Вычислителя на УУТЭ', 180, 'calculator'],
    ['calculatorType', 'Тип тепловычислителя', 180, 'calculator'], ['siCode', 'СИ', 100, 'calculator'],
    ['operationalState', 'Состояние УУТЭ', 165, 'operations'],
    ['readiness', 'Готовность к вводу', 158, 'operations'],
    ['communicationState', 'Состояние связи', 156, 'operations'],
    ['contractNumber', '№ договора', 160, 'reference'], ['settlementCenter', 'расчетный центр', 180, 'reference'],
    ['rawSheetAddress', 'адрес (исходный)', 250, 'reference'], ['gupTekAddress', 'Для сверки с ГУП ТЭК', 250, 'reference'],
    ['twoKAddress', 'Адрес по 2К', 250, 'reference'], ['twoKHeatCenterType', 'Тип ТЦ по 2К', 160, 'reference'],
    ['eircErpAddress', 'Адрес в ЕИРЦ/ERP', 250, 'reference'],
    ['node', 'Узел Vzljot', 180, 'topology'], ['scheme', 'Схема измерения', 180, 'topology'],
    ['deviceCount', 'Приборы', 100, 'topology'],
    ['issueFaultSummary', 'Общие неисправности', 260, 'issues'],
    ['issueRequiredAction', 'Требуется выполнить для восстановления работы', 260, 'issues'],
    ['issueVerificationResult', 'Результаты проверки', 260, 'issues'],
    ['issueMaterialNeed', 'Потребность в ТМЦ или ДВ на него', 240, 'issues'],
    ['issueRequiredEquipment', 'Марка требуемого оборудования и количество', 240, 'issues'],
    ['issueProcurementStatus', 'Статус закупки', 200, 'issues'],
    ['issueWorkDateSummary', 'Дата выполнения работ по графику/факт', 220, 'issues'], ['reviewState', 'Сопоставление', 170, 'provenance'],
    ['mappingSource', 'Источник сопоставления', 170, 'provenance'], ['reviewedAt', 'Сопоставление проверено', 180, 'provenance'],
    ['sourceUpdatedAt', 'Обновление Vzljot', 180, 'provenance'], ['sheetSource', 'Исходная строка', 220, 'provenance'],
    ['version', 'Версия привязки', 100, 'provenance'],
  ],
  DEVICES: [['serial', 'Серийный номер', 160], ['type', 'Тип / модификация', 180], ['address', 'Текущее размещение', 250], ['verification', 'Следующая поверка', 160], ['attachmentCount', 'Привязки', 100]],
} as const
export type InventoryResource = keyof typeof inventoryColumns
export type InventoryLayout = {
  density: 'COMPACT' | 'COMFORTABLE'
  hiddenColumns: NonNullable<SavedViewSettings['hiddenColumns']>
  columnOrder: NonNullable<SavedViewSettings['columnOrder']>
  columnWidths: NonNullable<SavedViewSettings['columnWidths']>
  collapsedGroups?: SavedViewSettings['collapsedGroups']
}
export const defaultInventoryLayout: InventoryLayout = { density: 'COMPACT', hiddenColumns: [], columnOrder: [], columnWidths: {} }
export const defaultUuteCollapsed = ['reference', 'topology', 'issues', 'provenance'] as const
export function layoutFromSettings(settings: SavedViewSettings, resource: InventoryResource = 'DEVICES'): InventoryLayout {
  const fixed = new Set<string>(resource === 'UUTES' ? frozenUuteColumns.map(([id]) => id) : [])
  return { density: settings.density ?? 'COMPACT', hiddenColumns: (settings.hiddenColumns ?? []).filter(id => !fixed.has(id)),
    columnOrder: (settings.columnOrder ?? []).filter(id => !fixed.has(id)),
    columnWidths: Object.fromEntries(Object.entries(settings.columnWidths ?? {}).filter(([id]) => !fixed.has(id))),
    ...(resource === 'UUTES' && settings.collapsedGroups ? { collapsedGroups: settings.collapsedGroups } : {}) }
}
export function orderedColumns<R extends InventoryResource>(resource: R, layout: InventoryLayout): Array<(typeof inventoryColumns)[R][number]> {
  const defaults = inventoryColumns[resource]
  const rank = (id: string) => { const index = layout.columnOrder.indexOf(id as NonNullable<SavedViewSettings['columnOrder']>[number]); return index < 0 ? layout.columnOrder.length + defaults.findIndex(column => column[0] === id) : index }
  return [...defaults].sort((a, b) => {
    if (resource === 'UUTES') {
      const group = (column: typeof a) => uuteGroups.findIndex(([id]) => id === column[3])
      const difference = group(a) - group(b)
      if (difference) return difference
    }
    return rank(a[0]) - rank(b[0])
  })
}
export function visibleColumns<R extends InventoryResource>(resource: R, layout: InventoryLayout) {
  const collapsed = layout.collapsedGroups ?? defaultUuteCollapsed
  return orderedColumns(resource, layout).filter(column => !layout.hiddenColumns.includes(column[0]) &&
    (resource !== 'UUTES' || !collapsed.some(group => group === column[3])))
}
export function tableWidth(resource: InventoryResource, layout: InventoryLayout) {
  return (resource === 'UUTES' ? 44 + frozenUuteColumns.reduce((sum, [, , width]) => sum + width, 0) : 344) +
    visibleColumns(resource, layout).reduce((sum, [id, , width]) => sum + (layout.columnWidths[id] ?? width), 0)
}
