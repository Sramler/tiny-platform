import request from '@tiny-platform/ui-infrastructure/utils/request'
import type { Attribute } from '../pages/platform/policies/policyDocument'
export interface WorkloadGrant { scopeType: 'PLATFORM' | 'TENANT'; scopeId: number | null; action: string; resourceType: string; conditionDocument: string }
export interface WorkloadProposal { proposalId: string; sourceId: string; principalId: string; expectedHeadRevision: number; policyEpoch: number; proposerId: number; definitionSha256: string; startsAt: string; endsAt: string | null; expiresAt: string; status: string; grants: WorkloadGrant[]; allowedActions: string[] }
export interface WorkloadCandidate { principalId: string; headRevision: number; sourceId: string | null; generation: number | null; revision: number | null; status: string | null; startsAt: string | null; endsAt: string | null; allowedActions: string[]; conditionalActions: string[] }
export interface WorkloadAction { action: string; resourceType: string; attributes: Attribute[] }
export type WorkloadCatalogueScope = { targetScopeType: 'PLATFORM'; targetScopeId?: never } | { targetScopeType: 'TENANT'; targetScopeId: number }
export interface WorkloadCatalogue { items: WorkloadCandidate[]; actions: WorkloadAction[] }
export interface WorkloadReceipt { receiptId: string; sourceId: string; principalId: string; generation: number; definitionSha256: string; recordedAt: string }
export interface WorkloadDraft { principalId: string; expectedHeadRevision: number; startsAt: string; endsAt: string | null; untilRevoked?: boolean; grants: WorkloadGrant[] }
const base = '/platform/workload-sources'
const local = { policyPublicationWriteErrorsLocally: true }
export const workloadSourcesApi = {
  list: () => request.get<WorkloadProposal[]>(base),
  workloads: (scope: WorkloadCatalogueScope) => request.get<{ items: { principalId: string; headRevision: number; currentSource: Omit<WorkloadCandidate, 'principalId' | 'headRevision' | 'allowedActions' | 'conditionalActions'> | null; allowedActions: string[]; conditionalActions: string[] }[]; actions: WorkloadAction[] }>(`${base}/workloads`, { params: scope }).then(value => ({ actions: value.actions, items: value.items.map(item => ({ sourceId: null, generation: null, revision: null, status: null, startsAt: null, endsAt: null, ...item.currentSource, principalId: item.principalId, headRevision: item.headRevision, allowedActions: item.allowedActions, conditionalActions: item.conditionalActions || [] })) })),
  detail: (id: string) => request.get<WorkloadProposal>(`${base}/proposals/${encodeURIComponent(id)}`),
  propose: (draft: WorkloadDraft) => request.post<WorkloadProposal>(`${base}/proposals`, draft, local),
  approve: (proposal: WorkloadProposal) => request.post<WorkloadReceipt>(`${base}/proposals/${encodeURIComponent(proposal.proposalId)}/approve`, { definitionSha256: proposal.definitionSha256, expectedHeadRevision: proposal.expectedHeadRevision }, local),
  revoke: (candidate: WorkloadCandidate, reason: string) => request.post<WorkloadReceipt>(`${base}/revoke`, { sourceId: candidate.sourceId, generation: candidate.generation, expectedRevision: candidate.revision, reason }, local),
}
