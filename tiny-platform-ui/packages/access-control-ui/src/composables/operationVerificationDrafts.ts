import type { OperationVerificationRequirement } from '../api/carrier'

type Draft = { draft: OperationVerificationRequirement; baseline: string }
// Memory only: never persist security configuration drafts in browser storage.
const drafts = new Map<string, Draft>()
const guards = new Set<() => boolean>()
const resourceGuards = new Set<() => boolean>()
export function registerResourceDraftGuard(guard: () => boolean) { resourceGuards.add(guard); return () => { resourceGuards.delete(guard) } }
export function hasResourceDraft() { return [...resourceGuards].some(guard => guard()) }
export function rememberVerificationDraft(key: string, value?: Draft) {
  if (!value) { drafts.delete(key); return }
  if (drafts.size >= 20 && !drafts.has(key)) drafts.delete(drafts.keys().next().value!)
  drafts.set(key, structuredClone(value))
}
export function recallVerificationDraft(key: string) { const value = drafts.get(key); return value ? structuredClone(value) : undefined }
export function registerVerificationDraftGuard(guard: () => boolean) { guards.add(guard); return () => { guards.delete(guard) } }
export function hasVerificationDraft() { return hasResourceDraft() || [...guards].some(guard => guard()) }
export function confirmVerificationDraftLeave() {
  if (hasResourceDraft()) return window.confirm('资源关联或编辑尚未保存，离开将放弃当前草稿。是否离开？')
  return !hasVerificationDraft() || window.confirm('二次验证配置尚未保存。离开后草稿仅在本次页面会话中保留，返回相同资源可继续；是否离开？')
}

