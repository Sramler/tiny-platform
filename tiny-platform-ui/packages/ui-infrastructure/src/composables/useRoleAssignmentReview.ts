import { h } from 'vue'
import { Modal, message } from 'ant-design-vue'

export interface RoleAssignmentReport {
  digest: string
  targetUserId: number
  roleIds: number[]
  policyEpoch: number
  canConfirm: boolean
  requestedEndTime?: string | null
  workflowCandidates?: { roleId: number; processKey: string; definitionId: string }[]
  entries: { targetUserId: number; roleId: number; sourceId: number; action: string; resourceType: string; status: string }[]
}
const labels: Record<string, string> = {
  AVAILABLE: '来源已生效，执行时仍检查对象与策略', CONDITIONAL: '受对象条件限制',
  UNACTIVATED: '来源未激活', UNREGISTERED: '业务操作未注册', INVALID_SOURCE: '来源条件与业务操作不一致', SUBJECT_EXCLUDED: '该用户不在来源允许范围', DENIED: '当前策略拒绝',
}
/** Confirmation records only a digest. It never retries the request or submits a form. */
export function useRoleAssignmentReview() {
  let intent = '', confirmed: string | undefined
  return {
    digestFor(key: unknown) {
      const next = JSON.stringify(key)
      if (next !== intent) { intent = next; confirmed = undefined }
      return confirmed
    },
    clear() { intent = ''; confirmed = undefined },
    handle(error: any, key: unknown): boolean {
      const report: RoleAssignmentReport | undefined = error?.response?.data?.roleAssignmentReview
      if (error?.response?.status !== 409 || !report || !/^[a-f0-9]{64}$/.test(report.digest) || !Array.isArray(report.entries)) return false
      const next = JSON.stringify(key)
      if (next !== intent) { intent = next; confirmed = undefined }
      const captured = intent
      const workflowCandidates = report.workflowCandidates ?? []
      const content = h('div', [
        h('p', report.requestedEndTime ? `授权到期时间：${new Date(report.requestedEndTime).toLocaleString()}（本地时间）；批准不能延长。` : '本次申请不设授权到期时间。'),
        h('p', report.canConfirm ? '角色关系可保存，但以下能力并非全部可用。原表单已保留；确认后请手动再次提交。' : '没有可生效的能力，不能确认本次分配。请先处理角色来源，原表单已保留。'),
        ...workflowCandidates.map(candidate => h('p', { key: candidate.definitionId },
          `流程候选角色：${candidate.processKey}。仅在流程将待办交给该角色时可办理。`)),
        h('div', { style: 'max-height:360px;overflow:auto' }, report.entries.map(entry => h('p', { key: `${entry.targetUserId}:${entry.roleId}:${entry.sourceId}` }, `用户 ${entry.targetUserId} · 角色 ${entry.roleId} · ${entry.action}：${labels[entry.status] ?? entry.status}`))),
      ])
      if (!report.canConfirm) Modal.info({ title: '角色能力尚不可用', content, okText: '返回修改' })
      else Modal.confirm({ title: '确认角色能力生效范围', content, okText: '确认范围', cancelText: '返回修改', onOk() {
        if (captured !== intent) return
        const values = new Set(confirmed?.split(',') ?? [])
        values.add(report.digest)
        if (values.size > 50) { confirmed = undefined; message.info('状态多次变化，请重新核验'); return }
        confirmed = [...values].join(',')
        message.info('已确认范围，请在原表单手动再次提交')
      } })
      return true
    },
  }
}
