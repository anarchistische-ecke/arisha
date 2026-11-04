import type { OperationalDictionaryEntry, UuteOperationalValues } from '../api/client'

export type OperationalField = keyof UuteOperationalValues
export type FieldKind = 'text' | 'notes' | 'date' | 'dates' | 'number' | 'dictionary'
type Specification = { name: OperationalField; label: string; kind: FieldKind; group: string; maxLength?: number }
export const operationalFields: Specification[] = [
  { name: 'workPrinciple', label: 'Принцип работы узла', kind: 'dictionary', group: 'Состояние и готовность' },
  { name: 'heatSupplySource', label: 'Источник теплоснабжения', kind: 'text', group: 'Состояние и готовность', maxLength: 300 },
  { name: 'primaryAdmissionActDate', label: 'Дата акта первичного допуска', kind: 'date', group: 'Состояние и готовность' },
  { name: 'operationalState', label: 'Состояние УУТЭ', kind: 'dictionary', group: 'Состояние и готовность' },
  { name: 'portalLoaded', label: 'Загружен на портал', kind: 'dictionary', group: 'Состояние и готовность' },
  { name: 'readiness', label: 'Готовность к вводу', kind: 'dictionary', group: 'Состояние и готовность' },
  { name: 'readinessReason', label: 'Причина готовности или неготовности', kind: 'notes', group: 'Состояние и готовность', maxLength: 2000 },
  { name: 'projectState', label: 'Наличие проекта', kind: 'dictionary', group: 'Состояние и готовность' },
  { name: 'accessNotes', label: 'Домофон и доступ', kind: 'notes', group: 'Доступ и условия', maxLength: 4000 },
  { name: 'keysWithTeamNotes', label: 'Ключи у нас', kind: 'notes', group: 'Доступ и условия', maxLength: 2000 },
  { name: 'keysOnSiteNotes', label: 'Ключи на участке', kind: 'notes', group: 'Доступ и условия', maxLength: 2000 },
  { name: 'sanitaryNotes', label: 'Санитарное состояние', kind: 'notes', group: 'Доступ и условия', maxLength: 2000 },
  { name: 'lightingNotes', label: 'Освещение', kind: 'notes', group: 'Доступ и условия', maxLength: 2000 },
  { name: 'signalQualityLabelRaw', label: 'Качество связи · описание', kind: 'text', group: 'Связь', maxLength: 300 },
  { name: 'signalValue', label: 'Уровень сигнала, дБ', kind: 'number', group: 'Связь' },
  { name: 'communicationState', label: 'Состояние связи', kind: 'dictionary', group: 'Связь' },
  { name: 'rsoOutputApplicationNumber', label: 'Номер заявки на вывод', kind: 'text', group: 'Заявки и инспекции РСО', maxLength: 200 },
  { name: 'rsoOutputApplicationDate', label: 'Дата заявки на вывод', kind: 'date', group: 'Заявки и инспекции РСО' },
  { name: 'rsoInputApplicationNumber', label: 'Номер заявки на ввод', kind: 'text', group: 'Заявки и инспекции РСО', maxLength: 200 },
  { name: 'rsoInputApplicationDate', label: 'Дата заявки на ввод', kind: 'date', group: 'Заявки и инспекции РСО' },
  { name: 'rsoInspectionDates', label: 'Даты выхода инспектора РСО', kind: 'dates', group: 'Заявки и инспекции РСО' },
  { name: 'commissioningComment', label: 'Комментарий к вводу и выводу', kind: 'notes', group: 'Заявки и инспекции РСО', maxLength: 4000 },
]
export const operationalFieldLabels = Object.fromEntries(operationalFields.map(field => [field.name, field.label]))
export const operationalGroups = [...new Set(operationalFields.map(field => field.group))]
export const dateComparisonLabels: Record<string, string> = { UNKNOWN: 'Для сравнения нужны обе даты заявок', SAME_DATE: 'Заявки датированы одним днём', INPUT_AFTER_OUTPUT: 'Заявка на ввод позже заявки на вывод', OUTPUT_AFTER_INPUT: 'Заявка на вывод позже заявки на ввод' }
export function fieldText(value: UuteOperationalValues[OperationalField]): string {
  return value == null ? '' : Array.isArray(value) ? value.join('\n') : String(value)
}
export function draftOf(fields: UuteOperationalValues): Record<OperationalField, string> {
  return Object.fromEntries(operationalFields.map(field => [field.name, fieldText(fields[field.name])])) as Record<OperationalField, string>
}
export function parseDraft(draft: Record<OperationalField, string>): UuteOperationalValues {
  const values: Record<string, string | number | string[] | null> = {}
  for (const field of operationalFields) {
    const raw = draft[field.name]
    if (!raw.trim()) { values[field.name] = field.name === 'portalLoaded' ? 'UNKNOWN' : null; continue }
    if (field.kind === 'number') {
      const normalized = raw.trim().replace('−', '-').replace(',', '.')
      if (!/^-?\d+(?:\.\d+)?$/.test(normalized) || !Number.isFinite(Number(normalized))) throw new Error(`${field.label}: введите число, например −72,5.`)
      values[field.name] = Number(normalized)
    } else if (field.kind === 'dates') {
      const dates = raw.split('\n').map(value => value.trim()).filter(Boolean)
      if (dates.some(value => !/^\d{4}-\d{2}-\d{2}$/.test(value)) || dates.length > 100 || new Set(dates).size !== dates.length) throw new Error(`${field.label}: укажите до 100 разных дат ГГГГ-ММ-ДД, каждую с новой строки.`)
      values[field.name] = dates.sort()
    } else values[field.name] = raw
  }
  return values as UuteOperationalValues
}
export function sameValue(left: unknown, right: unknown) { return JSON.stringify(left ?? null) === JSON.stringify(right ?? null) }
export function changedValues(base: UuteOperationalValues, next: UuteOperationalValues): UuteOperationalValues {
  return Object.fromEntries(operationalFields.filter(field => !sameValue(base[field.name], next[field.name])).map(field => [field.name, next[field.name] ?? null])) as UuteOperationalValues
}
export function displayField(name: OperationalField, value: UuteOperationalValues[OperationalField], dictionaries: OperationalDictionaryEntry[]): string {
  if (value == null || value === '') return 'Не указано'
  return dictionaries.find(entry => entry.dictionary === name && entry.code === value)?.label ?? fieldText(value)
}
