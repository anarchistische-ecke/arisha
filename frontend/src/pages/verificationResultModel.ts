import type { components } from '../api/generated'

export type VerificationReceipt = components['schemas']['BulkVerificationConfirmation']

export function verificationProblem(error: unknown, fallback: string) {
  return typeof error === 'object' && error !== null && 'detail' in error && typeof error.detail === 'string'
    ? error.detail : fallback
}
