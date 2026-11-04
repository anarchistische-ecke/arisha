import type { Issue, IssueEditableFields, IssueState, IssuePriority, OperationalDictionaryEntry } from '../api/client'

export const issueStateLabels: Record<IssueState, string> = { OPEN: 'Открыта', PLANNED: 'Запланирована', IN_PROGRESS: 'В работе', BLOCKED: 'Заблокирована', RESOLVED: 'Устранена', CANCELLED: 'Отменена' }
export const issuePriorityLabels: Record<IssuePriority, string> = { LOW: 'Низкий', NORMAL: 'Обычный', HIGH: 'Высокий', CRITICAL: 'Критический' }
export const issueDictionaryLabels = { issueCategory: 'Категории неисправностей', issueProcurement: 'Состояния закупки' }
export const issueFields = [
  { name: 'description', label: 'Описание неисправности', kind: 'notes', limit: 10000 },
  { name: 'categoryCode', label: 'Категория', kind: 'dictionary', dictionary: 'issueCategory' },
  { name: 'priority', label: 'Приоритет', kind: 'priority' },
  { name: 'requiredAction', label: 'Требуемые работы', kind: 'notes', limit: 4000 },
  { name: 'workResult', label: 'Результат работ', kind: 'notes', limit: 4000 },
  { name: 'dueDate', label: 'Срок выполнения', kind: 'date' },
  { name: 'plannedWorkDate', label: 'Плановая дата работ', kind: 'date' },
  { name: 'actualWorkDate', label: 'Фактическая дата работ', kind: 'date' },
  { name: 'materialRequirement', label: 'Потребность в материалах', kind: 'notes', limit: 4000 },
  { name: 'equipmentName', label: 'Оборудование или материал', kind: 'text', limit: 300 },
  { name: 'equipmentQuantity', label: 'Количество', kind: 'quantity' },
  { name: 'procurementCode', label: 'Состояние закупки', kind: 'dictionary', dictionary: 'issueProcurement' },
] as const
export type IssueField = typeof issueFields[number]['name']
export type IssueDraft = Record<IssueField | 'assigneeId', string>
export const issueFieldLabels: Record<string, string> = {
  ...Object.fromEntries(issueFields.map(field => [field.name, field.label])),
  uuteId: 'УУТЭ', deviceId: 'Прибор', assigneeId: 'Ответственный', detectedAt: 'Обнаружена', resolvedAt: 'Устранена',
  resolutionSummary: 'Результат устранения', verificationResult: 'Проверка результата', commentId: 'Запись журнала', commentBody: 'Текст записи', workLog: 'Запись о работе', issueNumber: 'Номер неисправности',
}
export function issueDraft(issue?: Issue): IssueDraft {
  return { ...Object.fromEntries(issueFields.map(field => [field.name, String(issue?.fields[field.name] ?? (field.name === 'priority' ? 'NORMAL' : ''))])), assigneeId: issue?.assigneeId ?? '' } as IssueDraft
}
export function parseIssueDraft(draft: IssueDraft): IssueEditableFields {
  const values: IssueEditableFields = {}
  for (const field of issueFields) {
    const raw = draft[field.name]
    if (field.name === 'priority') {
      if (!(raw in issuePriorityLabels)) throw new Error('Выберите приоритет.')
      values.priority = raw as IssuePriority
    } else if (field.name === 'equipmentQuantity') {
      if (!raw.trim()) { values.equipmentQuantity = null; continue }
      const number = raw.trim().replace(',', '.')
      if (!/^\d+(?:\.\d{1,6})?$/.test(number) || !Number.isFinite(Number(number)) || Number(number) <= 0 || number.replace('.', '').replace(/^0+/, '').length > 16 || number.split('.')[0].replace(/^0+/, '').length > 16) throw new Error('Количество: укажите положительное число, до 16 цифр и до 6 знаков после запятой.')
      const canonical = number.replace(/^0+(?=\d)/, '').replace(/(\.\d*?)0+$/, '$1').replace(/\.$/, '')
      if (String(Number(number)) !== canonical) throw new Error('Количество не может быть точно передано. Уменьшите число значащих цифр.')
      values.equipmentQuantity = Number(number)
    } else if (field.kind === 'date') {
      if (raw && (!/^\d{4}-\d{2}-\d{2}$/.test(raw) || raw.startsWith('0000') || !Number.isFinite(new Date(`${raw}T00:00:00Z`).getTime()) || new Date(`${raw}T00:00:00Z`).toISOString().slice(0, 10) !== raw)) throw new Error(`${field.label}: укажите существующую календарную дату.`)
      values[field.name] = raw || null
    } else values[field.name] = raw.trim() ? raw : null
  }
  if (!values.description) throw new Error('Опишите неисправность.')
  if (values.equipmentQuantity && !values.equipmentName) throw new Error('Для количества укажите оборудование или материал.')
  return values
}
export function issueChanges(base: Issue, draft: IssueDraft): IssueEditableFields {
  const parsed = parseIssueDraft(draft)
  return Object.fromEntries(issueFields.filter(field => (base.fields[field.name] ?? null) !== (parsed[field.name] ?? null)).map(field => [field.name, parsed[field.name] ?? null])) as IssueEditableFields
}
export function conflictingIssueFields(base: Issue, draft: IssueDraft, current: Issue): (keyof IssueDraft)[] {
  const before = issueDraft(base), latest = issueDraft(current)
  return (Object.keys(draft) as (keyof IssueDraft)[]).filter(key => draft[key] !== before[key] && latest[key] !== before[key] && latest[key] !== draft[key])
}
export function mergeIssueDraft(base: Issue, draft: IssueDraft, current: Issue, choices: Partial<Record<keyof IssueDraft, 'mine' | 'current'>>): IssueDraft {
  const conflicts = conflictingIssueFields(base, draft, current)
  if (conflicts.some(key => !choices[key])) throw new Error('Выберите вариант для каждого конфликтующего поля.')
  const before = issueDraft(base), latest = issueDraft(current)
  return Object.fromEntries((Object.keys(draft) as (keyof IssueDraft)[]).map(key => [key,
    choices[key] === 'current' || draft[key] === before[key] ? latest[key] : draft[key],
  ])) as IssueDraft
}
export function issueValue(key: string, value: unknown, dictionaries: OperationalDictionaryEntry[] = []): string {
  if (value == null || value === '') return 'Не указано'
  if (key === 'priority') return issuePriorityLabels[value as IssuePriority] ?? String(value)
  if (key === 'state') return issueStateLabels[value as IssueState] ?? String(value)
  const dict = key === 'categoryCode' ? 'issueCategory' : key === 'procurementCode' ? 'issueProcurement' : null
  return dictionaries.find(entry => entry.dictionary === dict && entry.code === value)?.label ?? String(value)
}
export function currentIssue(value: unknown, id: string): Issue | null {
  if (!value || typeof value !== 'object') return null
  const issue = value as Partial<Issue>
  return issue.id === id && typeof issue.version === 'number' && typeof issue.state === 'string' && issue.state in issueStateLabels && !!issue.fields && typeof issue.fields === 'object' && Array.isArray(issue.allowedTransitions) ? issue as Issue : null
}
export const issueTime = (value: string) => new Intl.DateTimeFormat('ru-RU', { dateStyle: 'short', timeStyle: 'short', timeZone: 'Europe/Moscow' }).format(new Date(value))
