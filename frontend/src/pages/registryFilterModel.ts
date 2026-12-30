import type { SavedViewSettings } from '../api/client'

export type UuteReferenceFilters = {
  zhes: string
  rso: string
  operationalState: string
  readiness: string
  communicationState: string
  issueState: '' | NonNullable<SavedViewSettings['issueState']>
}
export function uuteFilters(settings: SavedViewSettings): UuteReferenceFilters {
  return {
    zhes: settings.zhes ?? '', rso: settings.rso ?? '', operationalState: settings.operationalState ?? '',
    readiness: settings.readiness ?? '', communicationState: settings.communicationState ?? '', issueState: settings.issueState ?? '',
  }
}
export type DeviceReferenceFilters = { type: string; verificationFrom: string; verificationTo: string; verificationState: '' | 'DATED' | 'MISSING' }
export const emptyUuteFilters = uuteFilters({})
export const emptyDeviceFilters: DeviceReferenceFilters = { type: '', verificationFrom: '', verificationTo: '', verificationState: '' }
export function activeReferenceFilters(value: UuteReferenceFilters | DeviceReferenceFilters) {
  return Object.fromEntries(Object.entries(value).filter(([, value]) => value.trim()).map(([key, value]) => [key, value.trim()]))
}
