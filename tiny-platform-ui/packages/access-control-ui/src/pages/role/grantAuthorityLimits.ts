export type GrantLimitFields = { readable: string[]; writable: string[] }
export type GrantLimitEntry = { action: string; resourceType: string; condition: Record<string, unknown>; fieldRules?: GrantLimitFields }
export type GrantLimits = { mode: 'UNRESTRICTED' | 'BOUNDED'; limits: GrantLimitEntry[] }
/** UI shape validation only; schemas, implication and authority are always checked by the server. */
export function parseGrantLimits(document: string): GrantLimits {
  if (!document || new TextEncoder().encode(document).length > 65536) throw new Error('请明确选择并完善授予上限')
  const value = JSON.parse(document)
  if (!value || Object.keys(value).sort().join(',') !== 'limits,mode'
    || !['UNRESTRICTED', 'BOUNDED'].includes(value.mode) || !Array.isArray(value.limits) || value.limits.length > 64
    || value.mode === 'UNRESTRICTED' && value.limits.length) throw new Error('授予上限格式不正确')
  const seen = new Set<string>()
  for (const row of value.limits) {
    if (!row || Object.keys(row).sort().join(',') !== (Object.hasOwn(row, 'fieldRules') ? 'action,condition,fieldRules,resourceType' : 'action,condition,resourceType')
      || typeof row.action !== 'string' || !/^[a-z][a-z0-9-]*(:[a-z][a-z0-9-]*){2,3}$/.test(row.action)
      || typeof row.resourceType !== 'string' || !row.resourceType.trim() || !row.condition
      || typeof row.condition !== 'object' || Array.isArray(row.condition) || typeof row.condition.kind !== 'string'
      || seen.has(row.action)) throw new Error('请逐行选择业务操作并填写完整的上限条件')
    if (Object.hasOwn(row, 'fieldRules')) {
      const fields = row.fieldRules
      if (!fields || Object.keys(fields).sort().join(',') !== 'readable,writable'
        || !['readable', 'writable'].every(kind => Array.isArray(fields[kind]) && fields[kind].length <= 1024
          && fields[kind].every((name: unknown) => typeof name === 'string' && /^[a-zA-Z][a-zA-Z0-9_]{0,99}$/.test(name))
          && new Set(fields[kind]).size === fields[kind].length)) throw new Error('请明确选择允许授予的字段')
    }
    seen.add(row.action)
  }
  return value
}
