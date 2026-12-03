/** Reject unsafe BIGINT values rather than silently rounding identifiers. */
export function resourceId(value: unknown): number {
  if (typeof value !== 'number' && (typeof value !== 'string' || !/^[1-9]\d*$/.test(value))) throw new Error('无效资源标识')
  const id = Number(value)
  if (!Number.isSafeInteger(id) || id <= 0) throw new Error('资源标识超出安全范围')
  return id
}
export function optionalResourceId(value: unknown): number | null {
  return value == null ? null : resourceId(value)
}
