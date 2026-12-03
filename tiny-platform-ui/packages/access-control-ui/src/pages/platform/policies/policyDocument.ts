import type { OperationDefinitionChange } from '../../../api/policy-publication'
export type Rule = Record<string, unknown>
export type Attribute = OperationDefinitionChange['attributes'][number]
export interface Document { schemaVersion: number; release: { epoch: number; policies: Rule[]; platformConstraints: Rule[]; configurationChanges?: { operations: Array<{ baseRevision: number; baseDigest: string; definitions: OperationDefinitionChange[]; bindings: Array<{ executionPoint: string; action: string }> }>; baselines: Array<{ family: string; scopeType: string; baseRevision: number; baseDigest: string; enabled: boolean; rules: Rule[] }> } } }
export const copy = <T>(value: T): T => JSON.parse(JSON.stringify(value)) as T
export function readDocument(text: string): Document | null {
  try {
    const d = JSON.parse(text) as Document
    const object = (v: unknown): v is Rule => !!v && typeof v === 'object' && !Array.isArray(v)
    const condition = (v: unknown, depth = 0): boolean => object(v) && depth <= 24
      && (v.kind === 'not' ? condition(v.condition, depth + 1) : ['all', 'any'].includes(String(v.kind))
        ? Array.isArray(v.conditions) && v.conditions.every(c => condition(c, depth + 1)) : true)
    const rule = (v: unknown) => object(v) && condition(v.condition)
    if (![1, 2].includes(d.schemaVersion) || !Number.isSafeInteger(d.release?.epoch) || d.release.epoch <= 0
      || !Array.isArray(d.release.policies) || !d.release.policies.every(rule)
      || !Array.isArray(d.release.platformConstraints) || !d.release.platformConstraints.every(rule)) return null
    const changes = d.release.configurationChanges
    if (changes && (!Array.isArray(changes.operations) || !Array.isArray(changes.baselines)
      || changes.operations.some(g => !object(g) || !Array.isArray(g.definitions) || !Array.isArray(g.bindings)
        || g.definitions.some(a => !object(a) || typeof a.action !== 'string' || typeof a.resourceType !== 'string'
          || !Array.isArray(a.attributes) || a.attributes.some(t => !object(t) || typeof t.name !== 'string'
            || !['SUBJECT', 'RESOURCE', 'ENVIRONMENT'].includes(t.namespace) || !['TEXT', 'FLAG', 'INTEGER'].includes(t.type))))
      || changes.baselines.some(g => !object(g) || !Array.isArray(g.rules) || !g.rules.every(rule)))) return null
    return d
  } catch { return null }
}
export function definitions(text: string): OperationDefinitionChange[] { return readDocument(text)?.release.configurationChanges?.operations[0]?.definitions ?? [] }
export function attributesFor(action: unknown, catalogue: OperationDefinitionChange[]): Attribute[] { return catalogue.find(d => d.action === action)?.attributes ?? [] }
export function candidateForSubmit(draft: string, current: string): string {
  const d = readDocument(draft), base = readDocument(current)
  if (!d || !base) return draft
  const result = copy(d), changes = result.release.configurationChanges, previous = base.release.configurationChanges
  if (changes && previous) {
    changes.operations = changes.operations.filter(c => !previous.operations.some(p => JSON.stringify(p) === JSON.stringify(c)))
    changes.baselines = changes.baselines.filter(c => !previous.baselines.some(p => JSON.stringify(p) === JSON.stringify(c)))
    if (!changes.operations.length && !changes.baselines.length) { delete result.release.configurationChanges; result.schemaVersion = 1 }
  }
  return JSON.stringify(result)
}
export function baseEpoch(draft: string, fallback: string): string { const d = readDocument(draft); return d ? String(d.release.epoch - 1) : fallback }
export function conditionSummary(value: unknown, depth = 0): string {
  if (depth > 24) return '条件层级超出编辑范围'
  if (!value || typeof value !== 'object') return '条件未配置'
  const c = value as Rule, attr = (v: unknown) => { const a = v as { namespace?: string; name?: string }; return `${({ SUBJECT: '操作者', RESOURCE: '目标对象', ENVIRONMENT: '环境' } as Record<string, string>)[a?.namespace ?? ''] ?? '属性'}.${a?.name ?? ''}` }
  switch (c.kind) {
    case 'constant': return c.value === true ? '始终满足' : '始终不满足'
    case 'equal': return `${attr(c.attribute)} = ${String((c.expected as Rule)?.value ?? '')}`
    case 'same': return `${attr(c.left)} = ${attr(c.right)}`
    case 'compare': return `${attr(c.attribute)} ${{ LT: '<', LTE: '≤', GT: '>', GTE: '≥' }[String(c.operator) as 'LT']} ${String((c.expected as Rule)?.value ?? '')}`
    case 'compareAttributes': return `${attr(c.left)} ${String(c.operator)} ${attr(c.right)}`
    case 'not': return `不满足（${conditionSummary(c.condition, depth + 1)}）`
    case 'all': case 'any': return `${c.kind === 'all' ? '全部' : '任一'}满足：${(Array.isArray(c.conditions) ? c.conditions : []).map(item => conditionSummary(item, depth + 1)).join('；')}`
    default: return '当前版本不支持编辑的条件（原值保留）'
  }
}
export function defaultCondition(kind: string, attrs: Attribute[]): Rule {
  const attribute = attrs[0] ? { namespace: attrs[0].namespace, name: attrs[0].name } : { namespace: 'RESOURCE', name: '' }
  if (kind === 'all' || kind === 'any') return { kind, conditions: [{ kind: 'constant', value: false }] }
  if (kind === 'not') return { kind, condition: { kind: 'constant', value: false } }
  if (kind === 'same' || kind === 'compareAttributes') return { kind, left: attribute, right: copy(attribute), ...(kind === 'compareAttributes' ? { operator: 'LTE' } : {}) }
  if (kind === 'equal' || kind === 'compare') return { kind, attribute, ...(kind === 'compare' ? { operator: 'LTE' } : {}), expected: literal(kind === 'compare' ? 'INTEGER' : attrs[0]?.type ?? 'TEXT') }
  return { kind: 'constant', value: false }
}
export function literal(type: string): Rule { return type === 'FLAG' ? { kind: 'flag', value: false } : type === 'INTEGER' ? { kind: 'integer', value: '0' } : { kind: 'text', value: '' } }
export function conditionError(value: unknown, attrs: Attribute[], depth = 0): string {
  if (depth > 24 || !value || typeof value !== 'object') return '条件层级或格式无效'
  const c = value as Rule
  const type = (v: unknown) => { const a = v as Rule; return attrs.find(x => x.namespace === a?.namespace && x.name === a?.name)?.type }
  if (c.kind === 'constant') return typeof c.value === 'boolean' ? '' : '请选择条件结果'
  if (c.kind === 'all' || c.kind === 'any') { if (!Array.isArray(c.conditions) || !c.conditions.length) return '条件组至少保留一项'; return c.conditions.map(x => conditionError(x, attrs, depth + 1)).find(Boolean) ?? '' }
  if (c.kind === 'not') return conditionError(c.condition, attrs, depth + 1)
  if (c.kind === 'same' || c.kind === 'compareAttributes') { const l = type(c.left), r = type(c.right); if (!l || l !== r) return '请选择类型相同的已登记属性'; if (c.kind === 'compareAttributes' && l !== 'INTEGER') return '大小比较仅支持整数属性' }
  else if (c.kind === 'equal' || c.kind === 'compare') {
    const t = type(c.attribute), expected = c.expected as Rule
    if (!t || !expected || expected.kind !== ({ TEXT: 'text', FLAG: 'flag', INTEGER: 'integer' } as const)[t]) return '属性与比较值类型不一致'
    if (c.kind === 'compare' && t !== 'INTEGER') return '大小比较仅支持整数属性'
    if (t === 'FLAG' && typeof expected.value !== 'boolean' || t === 'TEXT' && (typeof expected.value !== 'string' || !expected.value.trim())) return '请填写有效比较值'
    if (t === 'INTEGER') { try { if (typeof expected.value !== 'string' || !/^-?(0|[1-9]\d*)$/.test(expected.value)) return '整数需使用完整十进制数'; const n = BigInt(expected.value); if (n < -(2n ** 63n) || n > 2n ** 63n - 1n) return '整数超出64位范围' } catch { return '整数格式无效' } }
  } else return '暂不支持编辑此条件类型；原配置已保留'
  if (['compare', 'compareAttributes'].includes(String(c.kind)) && !['LT', 'LTE', 'GT', 'GTE'].includes(String(c.operator))) return '请选择比较方式'
  return ''
}
