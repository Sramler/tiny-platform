export const OPERATION_VERIFICATION_EVENT = 'tiny:operation-verification-required'
export function requestOperationVerification(data: unknown): boolean {
  if (!data || typeof data !== 'object') return false
  const value = data as Record<string, unknown>
  if (value.code !== 'OPERATION_VERIFICATION_REQUIRED' || typeof value.action !== 'string' || !/^[a-z][a-z0-9-]*(:[a-z][a-z0-9-]*){2,3}$/.test(value.action)) return false
  window.dispatchEvent(new CustomEvent(OPERATION_VERIFICATION_EVENT, { detail: { action: value.action } }))
  return true
}

/** Only the server's structured pre-execution challenge is safe to retain for manual resubmission. */
export function isOperationVerificationRequired(error: unknown): boolean {
  if (!error || typeof error !== 'object') return false
  const response = (error as { response?: { status?: number; data?: unknown } }).response
  if (response?.status !== 428 || !response.data || typeof response.data !== 'object') return false
  const data = response.data as Record<string, unknown>
  return data.code === 'OPERATION_VERIFICATION_REQUIRED' && typeof data.action === 'string'
    && /^[a-z][a-z0-9-]*(:[a-z][a-z0-9-]*){2,3}$/.test(data.action)
}
