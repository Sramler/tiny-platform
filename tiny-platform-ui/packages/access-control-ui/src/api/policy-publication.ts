import request from '@tiny-platform/ui-infrastructure/utils/request'

export interface PolicyProposal {
  id: string
  baseEpoch: string
  digest: string
  proposedBy: string
  status: 'PENDING' | 'APPLIED'
  createdAt: string
  expiresAt: string
  document: string | null
  approvedEpoch: string | null
  allowedActions: ('view' | 'approve')[]
  policyEpoch: string
}
export interface PolicyProposalPage {
  items: PolicyProposal[]
  page: number
  size: number
  allowedActions: 'propose'[]
  policyEpoch: string
  configurationDocument?: string | null
}
const base = '/platform/policies/proposals'
export const policyPublicationApi = {
  list: (page: number, size = 20) => request.get<PolicyProposalPage>(base, { params: { page, size }, policyPublicationReadErrorsLocally: true }),
  detail: (id: string) => request.get<PolicyProposal>(`${base}/${encodeURIComponent(id)}`),
  propose: (expectedEpoch: string, document: string) => request.post<PolicyProposal>(base, { expectedEpoch, document }, { policyPublicationWriteErrorsLocally: true }),
  approve: (id: string, reviewedDigest: string) => request.post<void>(`${base}/${encodeURIComponent(id)}/approve`, { reviewedDigest }, { policyPublicationWriteErrorsLocally: true }),
}

/** Schema-v2 configuration changes use the existing independently approved proposal flow. */
export interface OperationDefinitionChange {
  fieldCapabilities?: { readable: string[]; writable: string[] } | null
  action: string
  resourceType: string
  tenantTemplateAllowed: boolean
  attributes: { namespace: 'SUBJECT' | 'RESOURCE' | 'ENVIRONMENT'; name: string; type: 'TEXT' | 'FLAG' | 'INTEGER' }[]
}
export interface OperationConfigurationChange {
  baseRevision: number
  baseDigest: string
  definitions: OperationDefinitionChange[]
  bindings: { executionPoint: string; action: string }[]
}
export interface AccountBaselineConfigurationChange {
  family: 'SELF_SERVICE' | 'NAVIGATION'
  scopeType: 'PLATFORM' | 'TENANT'
  baseRevision: number
  baseDigest: string
  enabled: boolean
  rules: { action: string; resourceType: string; condition: Record<string, unknown> }[]
}
export interface PolicyConfigurationChanges {
  operations: OperationConfigurationChange[]
  baselines: AccountBaselineConfigurationChange[]
}
export interface PolicyReleaseDocumentV2 {
  schemaVersion: 2
  release: {
    epoch: number
    policies: Record<string, unknown>[]
    platformConstraints: Record<string, unknown>[]
    configurationChanges: PolicyConfigurationChanges
  }
}
