import request from '@tiny-platform/ui-infrastructure/utils/request'
import type { SessionPrincipal } from '@tiny-platform/ui-infrastructure/auth/auth'

export type IdentityScope = 'TENANT' | 'PLATFORM'
export type IdentityContext = {
  subjectId: string
  scopeType: IdentityScope
  tenantId: string | null
  permissionsVersion: string
}
export type ScopeProfile = { displayName: string; email: string; phone: string }
export type ProfileView = IdentityContext & {
  userId: string
  revision: string
  profile: { displayName: string | null; email: string | null; phone: string | null }
}
export type CredentialView = IdentityContext & {
  userId: string
  credentialId: string | null
  generation: string
  realmKey: string
  state: 'ABSENT' | 'ACTIVE' | 'DISABLED' | 'EXPIRED'
  sharedAcrossScopes: boolean
}
export type SelfPasswordView = CredentialView & {
  canChangePassword: boolean
  newPasswordRules: { minLength: number; maxUtf8Bytes: number }
}
export type ProfileCommand = {
  commandId: string
  expectedRevision: string
  profile: ScopeProfile
}
export type ProvisionCommand = {
  commandId: string
  username: string
  userCode: string
  profile: ScopeProfile
  initialPassword: string
}
export type GlobalIdentityDefinition = {
  username: string; userCode: string; enabled: boolean; accountNonExpired: boolean
  accountNonLocked: boolean; credentialsNonExpired: boolean
}
export type GlobalIdentityView = IdentityContext & {
  userId: string; revision: string; builtin: boolean; deleted?: boolean; definition: GlobalIdentityDefinition
  editPresentation?: { state: 'UNAVAILABLE' | 'CONDITIONAL' | 'AVAILABLE'; editableFields: string[] }
}

const decimalId = (id: string) => {
  if (typeof id !== 'string' || !/^[1-9]\d*$/.test(id) || BigInt(id) > 9223372036854775807n) throw new Error('Invalid identity ID')
  return id
}

export function identityContext(principal: SessionPrincipal | null): IdentityContext {
  if (!principal || !['TENANT', 'PLATFORM'].includes(principal.activeScopeType ?? '')
    || !principal.permissionsVersion) throw new Error('Current native identity context required')
  const canonical = (value: unknown): string => {
    if (typeof value === 'number' && !Number.isSafeInteger(value)) throw new Error('Unsafe identity ID')
    return decimalId(String(value))
  }
  const scopeType = principal.activeScopeType as IdentityScope
  return { subjectId: canonical(principal.userId ?? principal.id), scopeType,
    tenantId: scopeType === 'TENANT' ? canonical(principal.activeTenantId) : null,
    permissionsVersion: principal.permissionsVersion }
}

/** Reject an asynchronous result produced for another principal or authorization snapshot. */
export function requireIdentityContext<T extends IdentityContext>(view: T, current: IdentityContext): T {
  if (view.subjectId !== current.subjectId || view.scopeType !== current.scopeType
    || (view.tenantId ?? null) !== current.tenantId || view.permissionsVersion !== current.permissionsVersion
    || !current.permissionsVersion) {
    throw new Error('Identity authorization context changed; reload the controlled view')
  }
  // Null JSON properties are omitted by the server; normalize only nullable fields.
  view.tenantId ??= null
  return view
}

/** Validate controlled credential state before constructing a generation-bound command. */
export function requireCredentialView<T extends Omit<CredentialView, keyof IdentityContext>>(view: T): T {
  decimalId(view.userId)
  if (!['ABSENT', 'ACTIVE', 'DISABLED', 'EXPIRED'].includes(view.state)
    || typeof view.sharedAcrossScopes !== 'boolean'
    || view.realmKey !== 'GLOBAL'
    || view.sharedAcrossScopes !== (view.realmKey === 'GLOBAL')) throw new Error('Invalid controlled credential state')
  if (view.state === 'ABSENT') {
    if (view.credentialId != null || view.generation !== '0') throw new Error('Invalid absent credential generation')
    view.credentialId = null
  } else {
    decimalId(view.credentialId as string)
    decimalId(view.generation)
  }
  return view
}

export const readUserProfile = (id: string) =>
  request.get<ProfileView>(`/sys/users/${decimalId(id)}/profile`)
export const readUserProfileForEdit = (id: string) =>
  request.get<ProfileView>(`/sys/users/${decimalId(id)}/profile/edit`)
export const writeUserProfile = (id: string, command: ProfileCommand) =>
  request.put<ProfileView>(`/sys/users/${decimalId(id)}/profile`, command)
export const provisionUser = (command: ProvisionCommand) =>
  request.post<ProfileView>('/sys/user-provisions', command)
export const provisionPlatformUser = (command: ProvisionCommand) =>
  request.post<ProfileView>('/platform/user-provisions', command)
export const readSelfProfile = () => request.get<ProfileView>('/self/identity/profile')
export const writeSelfProfile = (command: ProfileCommand) =>
  request.put<ProfileView>('/self/identity/profile', command)
export function requireSelfPasswordView(view: SelfPasswordView): SelfPasswordView {
  requireCredentialView(view)
  const rules = view.newPasswordRules
  if (view.userId !== view.subjectId || typeof view.canChangePassword !== 'boolean' || (view.canChangePassword && view.state !== 'ACTIVE')
    || !rules || !Number.isSafeInteger(rules.minLength) || !Number.isSafeInteger(rules.maxUtf8Bytes)
    || rules.minLength < 1 || rules.maxUtf8Bytes < rules.minLength) throw new Error('Invalid password change capability')
  return view
}
export const readSelfCredential = () => request.get<SelfPasswordView>('/self/identity/credential').then(requireSelfPasswordView)
export const changeSelfPassword = (command: {
  commandId: string; expectedCredentialId: string; expectedGeneration: string
  oldPassword: string; newPassword: string; confirmAccountChange: boolean
}) => request.post<IdentityContext & { requiresRelogin: true; affectedRealm: string }>(
  '/self/identity/password', command)

export const reauthenticateTargetScope = (command: {
  scopeType: IdentityScope; scopeId: string | null; password: string
}) => request.post('/sys/users/current/active-scope/reauthenticate', command)

export const readGlobalIdentity = (id: string) =>
  request.get<GlobalIdentityView>(`/platform/identities/${decimalId(id)}`)
export const readGlobalIdentityForEdit = (id: string) =>
  request.get<GlobalIdentityView>(`/platform/identities/${decimalId(id)}/edit`)
export const createGlobalIdentity = (command: { commandId: string; definition: GlobalIdentityDefinition }) =>
  request.post<GlobalIdentityView>('/platform/identities', command)
export const writeGlobalIdentity = (id: string, command: {
  commandId: string; expectedRevision: string; definition: GlobalIdentityDefinition
}) => request.put<GlobalIdentityView>(`/platform/identities/${decimalId(id)}`, command)

export type TotpEnrollment = {
  enrollmentId: string | null; revision: string
  state: 'ABSENT' | 'PENDING' | 'EXPIRED' | 'ACTIVATED' | 'CANCELLED'
  expiresAt: string | null; baseCredentialId: string | null; baseCredentialGeneration: string
}
export type TotpView = IdentityContext & { credential: Omit<CredentialView, keyof IdentityContext>; enrollment: TotpEnrollment }
export type TotpSetupResult = IdentityContext & { view: { credential: Omit<CredentialView, keyof IdentityContext>; enrollment: TotpEnrollment }; otpauthUri: string }
const uuid = (value: string) => {
  if (typeof value !== 'string' || !/^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(value)) throw new Error('Invalid enrollment ID')
  return value
}
export function requireTotpView<T extends { credential: Omit<CredentialView, keyof IdentityContext>; enrollment: TotpEnrollment }>(view: T): T {
  requireCredentialView(view.credential)
  const enrollment = view.enrollment
  if (!enrollment || !['ABSENT','PENDING','EXPIRED','ACTIVATED','CANCELLED'].includes(enrollment.state)) throw new Error('Invalid TOTP enrollment')
  if (enrollment.state === 'ABSENT') {
    if (enrollment.enrollmentId != null || enrollment.revision !== '0' || enrollment.expiresAt != null
      || enrollment.baseCredentialId != null || enrollment.baseCredentialGeneration !== '0') throw new Error('Invalid absent enrollment')
  } else {
    uuid(enrollment.enrollmentId as string); decimalId(enrollment.revision)
    if (!enrollment.expiresAt || !Number.isFinite(Date.parse(enrollment.expiresAt))) throw new Error('Invalid enrollment expiry')
    if (enrollment.baseCredentialId == null) {
      if (enrollment.baseCredentialGeneration !== '0') throw new Error('Invalid enrollment base')
    } else { decimalId(enrollment.baseCredentialId); decimalId(enrollment.baseCredentialGeneration) }
  }
  enrollment.enrollmentId ??= null
  enrollment.expiresAt ??= null
  enrollment.baseCredentialId ??= null
  return view
}
export const readSelfTotp = () => request.get<TotpView>('/self/identity/totp').then(requireTotpView)
export const setupSelfTotp = (command: {
  commandId: string; expectedCredentialGeneration: string; expectedEnrollmentId: string | null; expectedEnrollmentRevision: string
}) => request.post<TotpSetupResult>('/self/identity/totp/enrollments', command).then(result => {
  requireTotpView(result.view)
  if (typeof result.otpauthUri !== 'string' || result.otpauthUri.length > 4096
    || !result.otpauthUri.startsWith('otpauth://totp/')) throw new Error('Invalid private TOTP setup response')
  return result
})
export const activateSelfTotp = (id: string, command: {
  commandId: string; expectedEnrollmentRevision: string; expectedCredentialGeneration: string; totpCode: string
}) => request.post<IdentityContext & { requiresRelogin: true }>(`/self/identity/totp/enrollments/${uuid(id)}/activate`, command)
export const revokeSelfTotp = (command: {
  commandId: string; expectedCredentialId: string; expectedCredentialGeneration: string; confirmAccountRevocation: boolean
}) => request.post<IdentityContext & { requiresRelogin: true }>('/self/identity/totp/revoke', command)

export type PlatformPasswordResetCommand = { commandId: string; expectedCredentialId: string | null; expectedGeneration: string; newPassword: string; confirmAccountChange: true }
export type PlatformPasswordResetResult = IdentityContext & { targetUserId: string; affectedRealm: 'GLOBAL'; targetRequiresRelogin: boolean }
export const readPlatformPasswordReset = (id: string) => request.get<CredentialView>(`/platform/identities/${decimalId(id)}/password-reset`)
export const resetPlatformPassword = (id: string, command: PlatformPasswordResetCommand) => request.post<PlatformPasswordResetResult>(`/platform/identities/${decimalId(id)}/password-reset`, command)

export const deleteGlobalIdentity = (id: string, command: { commandId: string; expectedRevision: string }) =>
  request.post<GlobalIdentityView>(`/platform/identities/${decimalId(id)}/deletion`, command)
