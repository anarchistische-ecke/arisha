import { expect, it } from 'vitest'
import { issueFixture } from '../test/issueFixtures'
import { conflictingIssueFields, issueChanges, issueDraft, mergeIssueDraft, parseIssueDraft } from './issueModel'

it('keeps local calendar dates and sends only changed fields, including explicit clears', () => {
  const draft = { ...issueDraft(issueFixture), dueDate: '', equipmentName: 'Synthetic seal', equipmentQuantity: '001,2500' }
  expect(issueChanges(issueFixture, draft)).toEqual({ dueDate: null, equipmentName: 'Synthetic seal', equipmentQuantity: 1.25 })
  expect(parseIssueDraft(issueDraft(issueFixture)).dueDate).toBe('2026-11-10')
})
it('rejects nonexistent dates and quantities that would be rounded in transport', () => {
  for (const dueDate of ['2026-02-30', '0000-01-01', 'invalid']) expect(() => parseIssueDraft({ ...issueDraft(issueFixture), dueDate })).toThrow()
  for (const equipmentQuantity of ['-1', '0', '1e2', '9999999999999999', '0.1234567']) expect(() => parseIssueDraft({ ...issueDraft(issueFixture), equipmentName: 'Synthetic part', equipmentQuantity })).toThrow()
})
it('preserves unrelated server edits and requires a decision for conflicting changes', () => {
  const current = { ...issueFixture, version: 2, fields: { ...issueFixture.fields, description: 'Colleague', materialRequirement: 'New part' } }
  const draft = { ...issueDraft(issueFixture), description: 'Mine', workResult: 'Checked' }
  expect(conflictingIssueFields(issueFixture, draft, current)).toEqual(['description'])
  expect(() => mergeIssueDraft(issueFixture, draft, current, {})).toThrow()
  const merged = mergeIssueDraft(issueFixture, draft, current, { description: 'mine' })
  expect(merged).toMatchObject({ description: 'Mine', materialRequirement: 'New part', workResult: 'Checked' })
  expect(issueChanges(current, merged)).toEqual({ description: 'Mine', workResult: 'Checked' })
})
it('does not overwrite an assignment changed by a colleague when only work notes changed', () => {
  const current = { ...issueFixture, version: 1, assigneeId: 'colleague' }
  const merged = mergeIssueDraft(issueFixture, { ...issueDraft(issueFixture), workResult: 'Checked' }, current, {})
  expect(merged.assigneeId).toBe('colleague')
})
