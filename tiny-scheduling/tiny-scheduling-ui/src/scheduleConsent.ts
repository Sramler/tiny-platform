/** Explicit user-selected deadline; no default or silent renewal of automatic execution authority. */
export function deadlineInput(instant: string | null | undefined): string {
  if (!instant) return ''
  const date = new Date(instant)
  if (!Number.isFinite(date.getTime())) throw new Error('自动执行授权截止时间无效')
  return new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16)
}
export function deadlineInstant(input: string): string {
  const date = new Date(input)
  const remaining = date.getTime() - Date.now()
  if (!input || !Number.isFinite(remaining) || remaining <= 0 || remaining > 30 * 86400000)
    throw new Error('请选择未来 30 天内的自动执行授权截止时间')
  return date.toISOString()
}
