import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { identityContext } from './nativeIdentity'
import { AUTHORIZATION_RUNTIME_RESET_EVENT } from '@tiny-platform/ui-infrastructure/runtime/authorizationRuntimeEvents'

// UI reminder only: never substitutes for backend MFA or business authorization.
const key = 'tiny-platform:optional-mfa-reminder'
function currentKey(): string {
  return JSON.stringify(identityContext(useAuth().user.value))
}
export function optionalMfaReminderDismissed(): boolean {
  try { return sessionStorage.getItem(key) === currentKey() } catch { return false }
}
export function dismissOptionalMfaReminder(): void {
  sessionStorage.setItem(key, currentKey())
}
export function clearOptionalMfaReminder(): void {
  sessionStorage.removeItem(key)
}
if (typeof window !== 'undefined') {
  window.addEventListener(AUTHORIZATION_RUNTIME_RESET_EVENT, () => sessionStorage.removeItem(key))
}
