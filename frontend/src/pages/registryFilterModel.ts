export type UuteReferenceFilters = { zhes: string; rso: string }
export type DeviceReferenceFilters = { type: string; verificationFrom: string; verificationTo: string; verificationState: '' | 'DATED' | 'MISSING' }
export const emptyUuteFilters: UuteReferenceFilters = { zhes: '', rso: '' }
export const emptyDeviceFilters: DeviceReferenceFilters = { type: '', verificationFrom: '', verificationTo: '', verificationState: '' }
export function activeReferenceFilters(value: UuteReferenceFilters | DeviceReferenceFilters) {
  return Object.fromEntries(Object.entries(value).filter(([, value]) => value.trim()).map(([key, value]) => [key, value.trim()]))
}
