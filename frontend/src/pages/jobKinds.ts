import type { Session } from '../api/client'

const kinds = [
  { key: 'readings', permission: 'readings.read', path: '/jobs', label: 'Показания' },
  { key: 'inventory', permission: 'inventory.read', path: '/inventory-export-jobs', label: 'Реестр приборов' },
  { key: 'reports', permission: 'reports.run', path: '/report-runs/jobs', label: 'Сравнения TGK01' },
] as const

export function jobKinds(session: Session) {
  return kinds.filter(kind => session.permissions.includes(kind.permission))
}
