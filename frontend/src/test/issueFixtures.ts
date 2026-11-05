import type { Issue, IssueSummary, IssueRollup, Session } from '../api/client'
export const issueFixture: Issue = {
  id: '00000000-0000-4000-8000-000000000001', number: 204,
  uuteId: '00000000-0000-4000-8000-000000000002', deviceId: null,
  state: 'OPEN', assigneeId: null, assigneeName: null, fields: { description: 'Synthetic fault', priority: 'HIGH', dueDate: '2026-11-10' },
  version: 0, detectedAt: '2026-11-04T00:00:00Z', resolvedAt: null, origin: 'APPLICATION',
  createdBy: '00000000-0000-4000-8000-000000000003', updatedBy: '00000000-0000-4000-8000-000000000003',
  createdAt: '2026-11-04T00:00:00Z', updatedAt: '2026-11-04T00:00:00Z', allowedTransitions: ['PLANNED', 'IN_PROGRESS', 'BLOCKED', 'CANCELLED'],
}
export const summaryFixture: IssueSummary = {
  id: issueFixture.id, number: 204, uuteId: issueFixture.uuteId, deviceId: null,
  address: 'Synthetic address', nodeName: 'Synthetic node', schemeName: null, deviceName: null, deviceSerial: null,
  description: 'Synthetic fault', state: 'OPEN', priority: 'HIGH', categoryCode: null, categoryLabel: null,
  assigneeId: null, assigneeName: null, dueDate: '2026-11-10', overdue: false, version: 0, createdAt: issueFixture.createdAt,
}
export const issueSession: Session = { authenticated: true, roles: ['ADMINISTRATOR'], permissions: ['inventory.read', 'issues.edit', 'issues.assign'], forcePasswordChange: false }

export function rollupFixture(entityId: string, fields: Partial<IssueRollup> = {}): IssueRollup {
  return { entityId, totalCount: 0, openCount: 0, resolvedCount: 0, cancelledCount: 0, overdueCount: 0,
    highestOpenPriority: null, earliestDueDate: null, lastUpdatedAt: null, previewedActiveCount: 0, activeHasMore: false,
    faultSummary: null, requiredAction: null, verificationResult: null, materialNeed: null, requiredEquipment: null,
    procurementStatus: null, workDateSummary: null, lastResolved: null, ...fields }
}
