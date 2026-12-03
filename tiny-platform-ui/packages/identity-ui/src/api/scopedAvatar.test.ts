import { beforeEach, expect, it, vi } from 'vitest'
import { deleteOwnAvatar, type ScopedAvatar } from './scopedAvatar'
import type { SessionPrincipal } from '@tiny-platform/ui-infrastructure/auth/auth'
const { request } = vi.hoisted(() => ({ request: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/utils/correlationId', () => ({ fetchWithCorrelationId: request }))
const principal = { id: '1481', activeScopeType: 'PLATFORM', activeTenantId: undefined, permissionsVersion: '7' } as SessionPrincipal
const preview = { subjectId: '1481', scopeType: 'PLATFORM', tenantId: null, permissionsVersion: '7', revision: '1', profileRevision: '1', present: true, blob: null } as ScopedAvatar
beforeEach(() => request.mockReset())
function preparation() {
  request.mockImplementationOnce(async (_url, options) => ({ ok: true, json: async () => ({
    commandId: JSON.parse(options.body).commandId, previewId: '11111111-1111-4111-8111-111111111111', sourceHash: 'a'.repeat(64), releaseEpoch: '7',
  }) }))
}
it('deletes only after a server-bound preview, retaining subject and revision', async () => {
  preparation()
  request.mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, present: false, scopeType: 'PLATFORM', scopeId: 'PLATFORM', userId: '1481' }) })
  await deleteOwnAvatar(preview, () => principal)
  expect(request.mock.calls[0][0]).toContain('/avatar/delete-prepare')
  expect(JSON.parse(request.mock.calls[0][1].body)).toMatchObject({ expectedActorId: '1481', expectedRevision: '1', expectedScopeType: 'PLATFORM' })
  expect(request.mock.calls[1][1].method).toBe('DELETE')
  expect(JSON.parse(request.mock.calls[1][1].body).previewId).toBe('11111111-1111-4111-8111-111111111111')
})
it('never submits deletion after a rejected preview', async () => {
  request.mockResolvedValueOnce({ ok: false })
  await expect(deleteOwnAvatar(preview, () => principal)).rejects.toThrow()
  expect(request).toHaveBeenCalledTimes(1)
})
it('rejects a changed identity between preview and submission', async () => {
  preparation()
  let calls = 0
  await expect(deleteOwnAvatar(preview, () => ++calls === 1 ? principal : { ...principal, id: '3287' })).rejects.toThrow()
  expect(request).toHaveBeenCalledTimes(1)
})
