import { useNumberingHost } from '../host'

const request = new Proxy({} as ReturnType<typeof useNumberingHost>['request'], {
  get(_target, property) {
    const client = useNumberingHost().request as unknown as Record<PropertyKey, unknown>
    const value = client[property]
    return typeof value === 'function' ? value.bind(client) : value
  },
})

export type EncodingMode = 'AUTO' | 'MANUAL' | 'AUTO_OR_MANUAL'
export type DuplicatePolicy = 'REJECT' | 'RETRY_GENERATION' | 'RETURN_EXISTING' | 'ALLOW_WITHIN_SCOPE'
export type GapPolicy = 'ALLOW_WITH_AUDIT' | 'DETECT_AND_ALERT' | 'REGULATED_LEDGER' | 'REUSE_RELEASED'
export type NumberSynchronizationPolicy = 'SNAPSHOT_ON_GENERATE' | 'SYNC_WHILE_DRAFT' | 'EXPLICIT_REGENERATE' | 'NEVER_SYNC'
export type NumberingElementType = 'CONSTANT' | 'DATE_TIME' | 'ATTRIBUTE' | 'SEQUENCE' | 'CHAR_SEQUENCE' | 'GENERATED_ID'

export interface NumberingRuleSummary {
  ruleCode: string
  status: string
  currentVersion?: number
  lockVersion: number
  createdAt: string
  updatedAt: string
}

export interface NumberingRuleVersionSummary {
  version: number
  status: string
  versionLock: number
  compiledPattern: string
  encodingMode: EncodingMode
  publishedAt?: string
  createdAt: string
  updatedAt: string
}

export interface NumberingElementDefinition {
  elementId: string
  order: number
  type: NumberingElementType
  literal?: string
  sourceRef?: string
  format?: string
  length?: number
  separatorBefore?: string
  separatorAfter?: string
  paddingDirection?: 'NONE' | 'LEFT' | 'RIGHT'
  paddingChar?: string
  overflowPolicy?: 'REJECT' | 'TRUNCATE_LEFT' | 'TRUNCATE_RIGHT'
  defaultValue?: string
  includedInSequencePartition: boolean
}

export interface SequenceStateRecord {
  stateId: number
  namespace: string
  ruleCode: string
  periodKey: string
  partitionKey: string
  currentValue: number
  version: number
  updatedAt: string
}

export interface NumberAllocationRecord {
  allocationId: number
  ruleCode: string
  ruleVersion: number
  documentNumber: string
  sequenceValue: number
  periodKey: string
  partitionKey: string
  sourceType: string
  status: string
  businessType: string
  businessId?: string
  requestId: string
  callEntry?: string
  actorId?: string
  correlationId?: string
  nodeId?: string
  createdAt: string
  boundAt?: string
  terminalAt?: string
  terminalReason?: string
}

export interface StructuredRuleDraft {
  ruleCode: string
  encodingMode: EncodingMode
  duplicatePolicy: DuplicatePolicy
  gapPolicy: GapPolicy
  synchronizationPolicy: NumberSynchronizationPolicy
  identifier: boolean
  resetCycle: 'DAY' | 'MONTH' | 'YEAR' | 'NEVER'
  timezone: string
  initialValue: number
  step: number
  maxValue?: number
  elements: NumberingElementDefinition[]
}

export interface StructuredRuleVersion extends StructuredRuleDraft {
  version: number
  lockVersion: number
  versionLock: number
  status: string
  compiledPattern: string
}

export interface RuleDraftResult { ruleCode: string; version: number; lockVersion: number }

export interface RulePreview {
  value: string
  compiledPattern: string
  sampleSequence: number
  at: string
  timezone: string
  length: number
  missingVariables: string[]
  elements: Array<{ elementId: string; type: NumberingElementType; sourceValue: string; renderedValue: string }>
}

export interface RuleAudit {
  auditId: number
  ruleCode: string
  version?: number
  action: string
  reason?: string
  callEntry?: string
  actorId?: string
  correlationId?: string
  nodeId?: string
  createdAt: string
}

export interface NumberingQuotaSnapshot {
  tenantId: string
  planCode: string
  ruleLimit: number
  monthlyAllocationLimit: number
  ruleUsage: number
  monthlyAllocationUsage: number
  usageMonth: string
  ruleLimitExceeded: boolean
  allocationLimitExceeded: boolean
}

export interface NumberingTemplateDiff {
  tenantId: string
  templateRules: number
  tenantRules: number
  missing: number
  changed: number
  extra: number
  conflicts: number
  entries: Array<{
    entryKey: string
    ruleCode: string
    templateRuleId?: string
    templateVersionId?: string
    tenantRuleId?: string
    type: 'MISSING_IN_TENANT' | 'CHANGED' | 'EXTRA_IN_TENANT' | 'CONFLICT' | 'SOURCE_UNAVAILABLE'
    templateVersion?: number
    tenantVersion?: number
  }>
}

export const listNumberingRules = (offset = 0, limit = 50) =>
  request.get<NumberingRuleSummary[]>('/sys/numbering/rules', { params: { offset, limit } })

export const listNumberingRuleVersions = (ruleCode: string) =>
  request.get<NumberingRuleVersionSummary[]>(`/sys/numbering/rules/${encodeURIComponent(ruleCode)}/versions`)

export const getStructuredNumberingRule = (ruleCode: string, version: number) =>
  request.get<StructuredRuleVersion>(`/sys/numbering/rules/${encodeURIComponent(ruleCode)}/versions/${version}/structured`)

export const createStructuredNumberingRule = (data: StructuredRuleDraft) =>
  request.post<RuleDraftResult>('/sys/numbering/rules/structured-drafts', data)

export const updateStructuredNumberingRule = (data: StructuredRuleVersion) =>
  request.put<StructuredRuleVersion>(
    `/sys/numbering/rules/${encodeURIComponent(data.ruleCode)}/versions/${data.version}/structured`,
    data,
    { params: { expectedVersionLock: data.versionLock } },
  )

export const previewNumberingRule = (ruleCode: string, version: number, sampleSequence = 1, variables: Record<string, string> = {}) =>
  request.post<RulePreview>(`/sys/numbering/rules/${encodeURIComponent(ruleCode)}/versions/${version}/detailed-preview`, {
    sampleSequence, variables, at: new Date().toISOString(),
  })

export const publishNumberingRule = (ruleCode: string, version: number, expectedLockVersion: number) =>
  request.post<RuleDraftResult>(`/sys/numbering/rules/${encodeURIComponent(ruleCode)}/versions/${version}/publish`, { expectedLockVersion })

export const copyNumberingRuleVersion = (ruleCode: string, version: number) =>
  request.post<RuleDraftResult>(`/sys/numbering/rules/${encodeURIComponent(ruleCode)}/versions/${version}/copy-to-draft`)

export const retireNumberingRule = (ruleCode: string, version: number, expectedLockVersion: number, reason: string) =>
  request.post(`/sys/numbering/rules/${encodeURIComponent(ruleCode)}/versions/${version}/retire`, { expectedLockVersion, reason })

export const deleteNumberingRuleDraft = (ruleCode: string, version: number, expectedLockVersion: number, reason: string) =>
  request.delete(`/sys/numbering/rules/${encodeURIComponent(ruleCode)}/versions/${version}`, { data: { expectedLockVersion, reason } })

export const listNumberingRuleAudits = (params: { ruleCode?: string; action?: string; limit?: number; afterId?: number }) =>
  request.get<RuleAudit[]>('/sys/numbering/rules/audit', { params })

export const listNumberingSequenceStates = (params: { ruleCode?: string; limit?: number; afterId?: number }) =>
  request.get<SequenceStateRecord[]>('/sys/numbering/numbers/sequence-states', { params })

export interface NumberAllocationQuery {
  ruleCode?: string
  status?: string
  documentNumber?: string
  businessType?: string
  businessId?: string
  createdFrom?: string
  createdTo?: string
  limit?: number
  afterId?: number
}

export const listNumberingAllocations = (params: NumberAllocationQuery) =>
  request.get<NumberAllocationRecord[]>('/sys/numbering/numbers', { params })

export const exportNumberingAllocations = (params: Omit<NumberAllocationQuery, 'limit' | 'afterId'>) =>
  request.get<string>('/sys/numbering/numbers/export', { params, responseType: 'text' })

export const getNumberingQuota = () =>
  request.get<NumberingQuotaSnapshot>('/sys/numbering/governance/quota', { numberingGovernanceForbiddenLocally: true })

export const getNumberingTemplateDiff = () =>
  request.get<NumberingTemplateDiff>('/sys/numbering/governance/template-diff', { numberingGovernanceForbiddenLocally: true })

export const deriveMissingNumberingTemplates = (templates: Array<{ templateRuleId: string; templateVersionId: string }>) =>
  request.post<{ tenantId: string; derivedRules: number; ruleCodes: string[] }>(
    '/sys/numbering/governance/derive-missing', { templates },
  )
