import { beforeEach, expect, it, vi } from 'vitest'
const request = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({ default: request }))
import { policyPublicationApi as api } from './policy-publication'
beforeEach(() => vi.clearAllMocks())
it('preserves exact epochs and reviewed digests without response-cache replay', async () => {
  await api.propose('9007199254740993', '{"candidate":"exact"}')
  await api.approve('proposal', 'a'.repeat(64))
  expect(request.post.mock.calls).toEqual([
    ['/platform/policies/proposals', { expectedEpoch: '9007199254740993', document: '{"candidate":"exact"}' }, { policyPublicationWriteErrorsLocally: true }],
    ['/platform/policies/proposals/proposal/approve', { reviewedDigest: 'a'.repeat(64) }, { policyPublicationWriteErrorsLocally: true }],
  ])
})
it('propagates a changed-policy rejection without retrying the approval', async () => {
  const conflict = new Error('Policy changed')
  request.post.mockRejectedValueOnce(conflict)
  await expect(api.approve('proposal', 'b'.repeat(64))).rejects.toBe(conflict)
  expect(request.post).toHaveBeenCalledTimes(1)
})

it('keeps signed 64-bit integer literals exact in the policy document', async () => {
  const document = '{"kind":"compare","operator":"GT","expected":{"kind":"integer","value":"9007199254740993"}}'
  await api.propose('1', document)
  expect(request.post).toHaveBeenCalledWith('/platform/policies/proposals', { expectedEpoch: '1', document }, { policyPublicationWriteErrorsLocally: true })
})

it('passes schema-v2 configuration drafts through without submitting or replaying on read', async () => {
  const document = JSON.stringify({ schemaVersion: 2, release: { epoch: 16, policies: [], platformConstraints: [], configurationChanges: { operations: [], baselines: [{ family: 'NAVIGATION', scopeType: 'PLATFORM', baseRevision: 1, baseDigest: 'a'.repeat(64), enabled: false, rules: [] }] } } })
  request.get.mockResolvedValueOnce({ items: [], page: 0, size: 20, allowedActions: ['propose'], policyEpoch: '15', configurationDocument: document })
  const page = await api.list(0)
  expect(page.configurationDocument).toBe(document)
  expect(request.post).not.toHaveBeenCalled()
  await api.propose('15', document)
  expect(request.post).toHaveBeenCalledTimes(1)
  expect(request.post).toHaveBeenCalledWith('/platform/policies/proposals', { expectedEpoch: '15', document }, { policyPublicationWriteErrorsLocally: true })
})
