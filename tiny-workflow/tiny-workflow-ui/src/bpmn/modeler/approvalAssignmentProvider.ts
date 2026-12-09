/**
 * 单据审批「审批分配」属性面板 provider。
 *
 * 背景：官方 CamundaPlatformPropertiesProviderModule 在 UserTask 上给出三个裸文本框
 * （Assignee / Candidate groups / Candidate users），用户可以随便写 ${starter}、
 * ROLE_XXX 或多个逗号分隔值，后端部署校验与运行态解析都不认，属于「看着能配、其实配不生效」。
 *
 * 这里用低优先级 provider 在官方分组之后执行（getGroups 返回的是 groups updater，
 * 见 @bpmn-io/properties-panel 5.65 的行为），把三个裸文本框换成产品化字段：
 *   - 处理用户 -> camunda:assignee，只接受具体人员数字 ID
 *   - 候选组   -> camunda:candidateGroups，只接受 platform-role:<id>，选项来自 /sys/roles/all
 *   - 候选用户 -> 置灰，明确第一版不支持（部署期判 error）
 * 其余官方条目（到期日期 / 跟进日期 / 权重）保留。
 *
 * 所有写入走 commandStack 的 element.updateModdleProperties，
 * 因此撤销/重做与 dirty 状态和设计器其它字段完全一致。
 */
import {
  SelectEntry,
  TextFieldEntry,
  isSelectEntryEdited,
  isTextFieldEntryEdited,
} from '@bpmn-io/properties-panel'

import type { ApprovalRoleOption } from './modelerTypes'

export interface ApprovalAssignmentServices {
  commandStack: { execute(command: string, context: Record<string, unknown>): void }
  /** 可变数组：宿主异步拉到角色后 push 进来，下拉每次渲染重新读取。 */
  roles: ApprovalRoleOption[]
}

/** 小于官方 CamundaPlatform provider 的 500，保证本 updater 最后执行、能覆盖它的分组。 */
export const APPROVAL_ASSIGNMENT_PROVIDER_PRIORITY = 400

const OFFICIAL_GROUP_ID = 'CamundaPlatform__UserAssignment'
const LEGACY_ENTRY_IDS = new Set(['assignee', 'candidateGroups', 'candidateUsers'])
const ASSIGNEE_ID = /^[1-9][0-9]{0,18}$/
const ROLE_REF = /^platform-role:[1-9][0-9]{0,18}$/

/**
 * canonical 资源里的示例默认审批人。它不是配置锚点：审批人仍只由 *.bpmn 声明，
 * 且部署期校验要求 assignee / candidateGroups 至少其一，运行态也按模型解析，
 * 所以这个声明必须保留。这里只让设计者一眼看出「该换人了」。
 */
export const SAMPLE_ASSIGNEE = '3513'
const ASSIGNEE_HINT =
  '指定审批人的平台用户 ID（纯数字）。不能用 ${...} 表达式或账号名；' +
  '提交人不能同时是审批人。留空表示按「候选组」的角色审批。'
const SAMPLE_ASSIGNEE_HINT =
  '当前是仓库示例默认审批人（3513），交付到新环境前请在这里替换为实际人员 id。'

const NO_ROLE = { label: '不指定（用「处理用户」指定人员）', value: '' }

export function createApprovalAssignmentProvider(services: ApprovalAssignmentServices) {
  return {
    getGroups(element: unknown) {
      return (groups: Array<Record<string, any>>) => {
        if (!isUserTask(element)) {
          return groups
        }
        return groups.map((group) => {
          if (!group || group.id !== OFFICIAL_GROUP_ID) {
            return group
          }
          const kept = (group.entries ?? []).filter(
            (entry: { id?: string }) => !LEGACY_ENTRY_IDS.has(entry.id ?? ''),
          )
          return {
            ...group,
            label: '审批分配',
            entries: [
              assigneeEntry(services),
              candidateGroupEntry(services),
              candidateUsersEntry(services),
              ...kept,
            ],
          }
        })
      }
    },
  }
}

/** 供单测直接验证：写入必须经过 commandStack，且空值要从 XML 移除属性。 */
export function setModelProperty(
  commandStack: ApprovalAssignmentServices['commandStack'],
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

function assigneeEntry(services: ApprovalAssignmentServices) {
  return {
    id: 'tinyApprovalAssignee',
    component: (props: { element: unknown }) => {
      const current = read(props.element, 'camunda:assignee') ?? ''
      const description =
        current.trim() === SAMPLE_ASSIGNEE ? SAMPLE_ASSIGNEE_HINT + ASSIGNEE_HINT : ASSIGNEE_HINT
      return TextFieldEntry({
        element: props.element,
        id: 'tinyApprovalAssignee',
        label: '处理用户',
        description,
        getValue: () => current,
        setValue: (value: string) =>
          setModelProperty(services.commandStack, props.element, 'camunda:assignee', value),
        validate: (value: string) => {
          if (!value) return null
          return ASSIGNEE_ID.test(value.trim())
            ? null
            : '请填具体人员的数字 ID，不支持表达式或账号名。'
        },
      })
    },
    isEdited: isTextFieldEntryEdited,
  }
}

function candidateGroupEntry(services: ApprovalAssignmentServices) {
  return {
    id: 'tinyApprovalCandidateGroup',
    component: (props: { element: unknown }) =>
      SelectEntry({
        element: props.element,
        id: 'tinyApprovalCandidateGroup',
        label: '候选组',
        description:
          '按角色审批：选中后写入 platform-role:<角色ID>。角色列表来自当前范围下已启用的角色。与「处理用户」同时填写时，后端以「处理用户」优先。',
        getValue: () => read(props.element, 'camunda:candidateGroups') ?? '',
        setValue: (value: string) =>
          setModelProperty(services.commandStack, props.element, 'camunda:candidateGroups', value),
        getOptions: () => [NO_ROLE, ...services.roles],
        validate: (value: string) => {
          if (!value) return null
          return ROLE_REF.test(value) ? null : '请从下拉里选择一个角色。'
        },
      }),
    isEdited: isSelectEntryEdited,
  }
}

function candidateUsersEntry(services: ApprovalAssignmentServices) {
  return {
    id: 'tinyApprovalCandidateUsers',
    component: (props: { element: unknown }) =>
      TextFieldEntry({
        element: props.element,
        id: 'tinyApprovalCandidateUsers',
        label: '候选用户',
        description:
          '第一版不支持「候选用户」：部署校验会直接判 error。请改用「处理用户」或「候选组」。若旧模型里已有值，请清空。',
        getValue: () => read(props.element, 'camunda:candidateUsers') ?? '',
        setValue: (value: string) =>
          setModelProperty(services.commandStack, props.element, 'camunda:candidateUsers', value),
        disabled: true,
      }),
    isEdited: isTextFieldEntryEdited,
  }
}

function read(element: unknown, property: string): string | undefined {
  const businessObject = (element as { businessObject?: { get?: (key: string) => unknown } } | undefined)
    ?.businessObject
  if (!businessObject || typeof businessObject.get !== 'function') {
    return undefined
  }
  const value = businessObject.get(property)
  return typeof value === 'string' ? value : undefined
}

function isUserTask(element: unknown): boolean {
  const target = element as { type?: string; businessObject?: { $type?: string } } | undefined
  return target?.type === 'bpmn:UserTask' || target?.businessObject?.$type === 'bpmn:UserTask'
}
