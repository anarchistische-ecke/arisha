import { issueFields, issuePriorityLabels } from './issueModel'
import { operationalFields } from './operationalProfileModel'
import type { Correction } from './SheetConflictDecisionForm'

export type DecisionCorrection = Correction & { dictionary?: string }

export function correctionFor(conflict: { targetKind: 'UUTE' | 'ISSUE'; fieldCode: string }): DecisionCorrection | null {
  if (conflict.targetKind === 'UUTE') {
    const field = operationalFields.find(field => field.name === conflict.fieldCode)
    if (!field) return null
    return {
      label: field.label, kind: field.kind === 'dictionary' ? 'options' : field.kind,
      maxLength: field.kind === 'number' ? 64 : field.maxLength,
      dictionary: field.kind === 'dictionary' ? field.name : undefined,
      canClear: true,
    }
  }
  const field = issueFields.find(field => field.name === conflict.fieldCode)
  if (!field) return null
  const base = { label: field.label, canClear: field.name !== 'description' && field.name !== 'priority' }
  if (field.kind === 'dictionary') return { ...base, kind: 'options', dictionary: field.dictionary }
  if (field.kind === 'priority') return { ...base, kind: 'options',
    options: Object.entries(issuePriorityLabels).map(([value, label]) => ({ value, label })) }
  if (field.kind === 'quantity') return { ...base, kind: 'number', maxLength: 64 }
  return { ...base, kind: field.kind, maxLength: 'limit' in field ? field.limit : undefined }
}

export function convertCorrection(kind: Correction['kind'], raw: string | null) {
  if (raw == null) return null
  if (kind === 'dates') return raw.split('\n').map(value => value.trim()).filter(Boolean)
  if (kind !== 'number') return raw
  const decimal = raw.trim().replace('−', '-').replace(',', '.')
  const number = Number(decimal)
  if (!/^-?\d+(?:\.\d+)?$/.test(decimal) || !Number.isFinite(number)
      || decimalKey(decimal) !== decimalKey(String(number))) {
    throw new Error('Введите десятичное число, которое можно передать без округления.')
  }
  return number
}

function decimalKey(value: string) {
  const [mantissa, exponent = '0'] = value.toLowerCase().split('e')
  const [whole, fraction = ''] = mantissa.replace(/^-/, '').split('.')
  const digits = (whole + fraction).replace(/^0+/, '')
  if (!digits) return '0'
  const significant = digits.replace(/0+$/, '')
  return `${mantissa.startsWith('-') ? '-' : ''}${significant}e${Number(exponent) - fraction.length + digits.length - significant.length}`
}
