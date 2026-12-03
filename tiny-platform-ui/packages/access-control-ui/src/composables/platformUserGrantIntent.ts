import type { ApprovalTargetUser, RoleApprovalId } from '../api/platform-role-approval'

export function isExactRoleApprovalId(value: unknown): value is RoleApprovalId {
  if (typeof value === 'number') return Number.isSafeInteger(value) && value > 0
  return typeof value === 'string' && /^[1-9]\d{0,18}$/.test(value)
    && (value.length < 19 || value <= '9223372036854775807')
}

type SelectedUser = Omit<ApprovalTargetUser, 'userId'> & { userId: string }
let pending: { key: string; actorId: string; target: SelectedUser } | undefined

// Only the current tab's selected row supplies the label. A bookmarked URL cannot recreate a draft.
export function preparePlatformUserGrantIntent(actorId: unknown, target: {
  userId: RoleApprovalId; username: string; displayName?: string | null
}): string | undefined {
  pending = undefined
  if (!isExactRoleApprovalId(actorId) || !isExactRoleApprovalId(target.userId) || !target.username?.trim()) return
  const key = crypto.randomUUID()
  pending = { key, actorId: String(actorId), target: {
    userId: String(target.userId), username: target.username, displayName: target.displayName ?? undefined,
  } }
  return key
}

export function clearPlatformUserGrantIntent(key: unknown) {
  if (pending?.key === key) pending = undefined
}

export function takePlatformUserGrantIntent(key: unknown, targetUserId: unknown, actorId: unknown): SelectedUser | undefined {
  if (!pending || pending.key !== key) return
  const intent = pending
  pending = undefined
  if (!isExactRoleApprovalId(actorId) || String(actorId) !== intent.actorId
      || !isExactRoleApprovalId(targetUserId) || String(targetUserId) !== intent.target.userId) return
  return intent.target
}
