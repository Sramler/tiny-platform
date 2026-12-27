/**
 * 审批分配字段的写入原语。
 *
 * 抽成独立模块是为了让「搜索结果选中 -> 写入 camunda:assignee」这条规则可以脱离
 * properties-panel 的 Preact 运行时单独单测；UI 组件只是薄薄一层壳。
 * 所有写入都经过 modeling 的 commandStack，因此撤销/重做与 dirty 状态和设计器
 * 其它字段完全一致，绝不直接改 businessObject。
 */

/** 平台用户 ID 必须是非零开头的纯数字；表达式、账号名、0 都不接受。 */
export const ASSIGNEE_ID = /^[1-9][0-9]{0,18}$/

export interface ApprovalAssignmentCommandStack {
  execute(command: string, context: Record<string, unknown>): void
}

/** 供单测直接验证：写入必须经过 commandStack，且空值要从 XML 移除属性。 */
export function setModelProperty(
  commandStack: ApprovalAssignmentCommandStack,
  element: unknown,
  property: string,
  value: string,
): void {
  const moddleElement = (element as { businessObject?: unknown } | undefined)?.businessObject ?? element
  const trimmed = typeof value === 'string' ? value.trim() : value
  commandStack.execute('element.updateModdleProperties', {
    element,
    moddleElement,
    properties: { [property]: trimmed || undefined },
  })
}

/**
 * 把远程搜索选中的人员写进 camunda:assignee。
 * 模型里最终只落纯数字 ID —— 后端部署期校验与运行态 readReviewerDeclaration()
 * 都只认这个格式，所以这里再挡一道，避免后端返回脏值污染模型。
 * 返回 false 表示拒绝写入（调用方据此给用户提示）。
 */
export function selectApprovalUser(
  commandStack: ApprovalAssignmentCommandStack,
  element: unknown,
  user: { label?: string; value?: unknown } | null | undefined,
): boolean {
  const value = typeof user?.value === 'string' ? user.value.trim() : ''
  if (!ASSIGNEE_ID.test(value)) return false
  setModelProperty(commandStack, element, 'camunda:assignee', value)
  return true
}
