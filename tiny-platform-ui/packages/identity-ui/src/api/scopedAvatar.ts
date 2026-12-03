import { fetchWithCorrelationId } from '@tiny-platform/ui-infrastructure/utils/correlationId'
import { identityContext, type IdentityContext } from './nativeIdentity'
import type { SessionPrincipal } from '@tiny-platform/ui-infrastructure/auth/auth'
export type ScopedAvatar = IdentityContext & { revision: string; profileRevision: string; present: boolean; blob: Blob | null }
const base = () => (import.meta.env.VITE_API_BASE_URL || '').replace(/\/$/, '')
const same = (a: IdentityContext, b: IdentityContext) => a.subjectId === b.subjectId && a.scopeType === b.scopeType && a.tenantId === b.tenantId && a.permissionsVersion === b.permissionsVersion
const unchanged = (held: IdentityContext, current: () => SessionPrincipal | null) => { if (!same(held, identityContext(current()))) throw new Error('Avatar identity or scope changed') }
export async function readOwnAvatar(current: () => SessionPrincipal | null): Promise<ScopedAvatar> {
  const held = identityContext(current())
  const response = await fetchWithCorrelationId(`${base()}/sys/users/current/avatar`, { credentials: 'include', cache: 'no-store' })
  if (![200, 204].includes(response.status)) throw new Error('Current avatar read denied or unavailable')
  const expected = `${held.scopeType}:${held.tenantId ?? 'PLATFORM'}`
  if (response.headers.get('X-Avatar-Scope') !== expected || response.headers.get('X-Avatar-User-Id') !== held.subjectId) throw new Error('Scoped avatar response mismatch')
  const revision = response.headers.get('X-Avatar-Revision'), profileRevision = response.headers.get('X-Avatar-Profile-Revision')
  if (!revision || !/^(0|[1-9]\d*)$/.test(revision) || !profileRevision || !/^[1-9]\d*$/.test(profileRevision)) throw new Error('Avatar revision required')
  const blob = response.status === 204 ? null : await response.blob()
  if (blob && (blob.size < 1 || blob.size > 1048576 || blob.type !== 'image/png')) throw new Error('Bounded avatar response required')
  unchanged(held, current)
  return { ...held, revision, profileRevision, present: blob !== null, blob }
}
export async function uploadOwnAvatar(file: File, preview: ScopedAvatar, current: () => SessionPrincipal | null): Promise<void> {
  unchanged(preview, current)
  const commandId = crypto.randomUUID()
  const preparation = new FormData(); preparation.append('commandId', commandId); preparation.append('expectedRevision', preview.revision); preparation.append('expectedActorId', preview.subjectId); preparation.append('expectedScopeType', preview.scopeType); if (preview.tenantId !== null) preparation.append('expectedScopeId', preview.tenantId); preparation.append('file', file)
  const preparedResponse = await fetchWithCorrelationId(`${base()}/sys/users/current/avatar/prepare`, { method: 'POST', credentials: 'include', body: preparation })
  unchanged(preview, current)
  if (!preparedResponse.ok) throw new Error('Avatar preparation denied or scope changed')
  const prepared = await preparedResponse.json()
  if (prepared.commandId !== commandId || typeof prepared.previewId !== 'string' || !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(prepared.previewId) || typeof prepared.sourceHash !== 'string' || !/^[0-9a-f]{64}$/.test(prepared.sourceHash) || typeof prepared.releaseEpoch !== 'string' || !/^[1-9]\d*$/.test(prepared.releaseEpoch)) throw new Error('Server-fixed avatar confirmation required')
  unchanged(preview, current)
  const data = new FormData(); data.append('commandId', commandId); data.append('previewId', prepared.previewId); data.append('file', file)
  const response = await fetchWithCorrelationId(`${base()}/sys/users/current/avatar`, { method: 'POST', credentials: 'include', body: data })
  unchanged(preview, current)
  if (!response.ok) throw new Error('Avatar write denied, revision changed or unavailable')
  const result = await response.json()
  if (!result.success || result.scopeType !== preview.scopeType || result.scopeId !== (preview.tenantId ?? 'PLATFORM') || result.userId !== preview.subjectId) throw new Error('Scoped avatar command result mismatch')
}

export async function deleteOwnAvatar(preview: ScopedAvatar, current: () => SessionPrincipal | null): Promise<void> {
  unchanged(preview, current)
  const commandId = crypto.randomUUID()
  const preparedResponse = await fetchWithCorrelationId(`${base()}/sys/users/current/avatar/delete-prepare`, {
    method: 'POST', credentials: 'include', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ commandId, expectedRevision: preview.revision, expectedActorId: preview.subjectId,
      expectedScopeType: preview.scopeType, expectedScopeId: preview.tenantId }),
  })
  unchanged(preview, current)
  if (!preparedResponse.ok) throw new Error('头像删除预检失败，请刷新后重试')
  const prepared = await preparedResponse.json()
  if (prepared.commandId !== commandId || typeof prepared.previewId !== 'string' || !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(prepared.previewId) || typeof prepared.sourceHash !== 'string' || !/^[0-9a-f]{64}$/.test(prepared.sourceHash) || typeof prepared.releaseEpoch !== 'string' || !/^[1-9]\d*$/.test(prepared.releaseEpoch)) throw new Error('Server-fixed avatar confirmation required')
  unchanged(preview, current)
  const response = await fetchWithCorrelationId(`${base()}/sys/users/current/avatar`, {
    method: 'DELETE', credentials: 'include', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ commandId, previewId: prepared.previewId }),
  })
  unchanged(preview, current)
  if (!response.ok) throw new Error('头像删除失败，请刷新后重试')
  const result = await response.json()
  if (!result.success || result.present !== false || result.scopeType !== preview.scopeType || result.scopeId !== (preview.tenantId ?? 'PLATFORM') || result.userId !== preview.subjectId) throw new Error('Scoped avatar command result mismatch')
}
