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
 *   - 搜索人员 -> 自定义远程搜索 entry，把姓名/账号映射成上面那个数字 ID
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
import { useService } from 'bpmn-js-properties-panel'

import { ASSIGNEE_ID, setModelProperty, type ApprovalAssignmentCommandStack } from './approvalAssignmentWrite'
import { createUserSearchEntry } from './approvalUserSearchEntry'
import type { ApprovalRoleOption, ApprovalUserOption } from './modelerTypes'

// 保持原有单测/宿主的 import 路径不变：写入原语已抽到独立模块便于脱离 Preact 单测。
export { setModelProperty, selectApprovalUser } from './approvalAssignmentWrite'

export interface ApprovalAssignmentServices {
  commandStack: ApprovalAssignmentCommandStack
  /** 可变数组：宿主异步拉到角色后 push 进来，下拉每次渲染重新读取。 */
  roles: ApprovalRoleOption[]
  /**
   * 宿主注入的远程人员搜索。GET /platform/users/reference-options 要求非空 keyword、
   * 最多返回 20 条，所以这里做成搜索选择器而非全量下拉。未注入时搜索框给出降级提示，
   * 「处理用户」仍可直接填数字 ID。
   */
  searchApprovalUsers?: (keyword: string) => Promise<ApprovalUserOption[]>
}

/** 小于官方 CamundaPlatform provider 的 500，保证本 updater 最后执行、能覆盖它的分组。 */
export const APPROVAL_ASSIGNMENT_PROVIDER_PRIORITY = 400

const OFFICIAL_GROUP_ID = 'CamundaPlatform__UserAssignment'
const LEGACY_ENTRY_IDS = new Set(['assignee', 'candidateGroups', 'candidateUsers'])
const ROLE_REF = /^platform-role:[1-9][0-9]{0,18}$/

/**
 * canonical 资源里的示例默认审批人。它不是配置锚点：审批人仍只由 *.bpmn 声明，
 * 且部署期校验要求 assignee / candidateGroups 至少其一，运行态也按模型解析，
 * 所以这个声明必须保留。这里只让设计者一眼看出「该换人了」。
 */
export const SAMPLE_ASSIGNEE = '3513'
const ASSIGNEE_HINT =
  '指定审批人的平台用户 ID（纯数字）。不能用 ${...} 表达式或账号名；' +
  '提交人不能同时是审批人。留空表示按「候选组」的角色审批。' +
  '不知道 ID 时，用下面的「按姓名/账号搜索审批人」自动填入。'
const SAMPLE_ASSIGNEE_HINT =
  '当前是仓库示例默认审批人（3513），交付到新环境前请在这里替换为实际人员 id。'

const NO_ROLE = { label: '不指定（用「处理用户」指定人员）', value: '' }

/**
 * 官方 TextFieldEntry 内部的 Textfield 会无条件调用
 * `useDebounce(onInput, debounce)`，`debounce` 必须由调用方传入；
 * bpmn-js-properties-panel 的官方 entry 都是用
 * `useService('debounceInput')` 从 DI 容器取的。
 *
 * 漏传时运行时报 `debounceFn is not a function`，并连带 Preact
 * `insertBefore ... not a child` DOM 异常（该分组每个文本域各报一次）。
 * 这里沿用同一个 DI 服务，保证与官方字段的防抖行为、延迟配置完全一致。
 *
 * 若宿主未注册 BpmnPropertiesPanelModule 导致取不到服务，降级为恒等函数：
 * 输入即时提交而不是崩溃，本包在其它宿主里也能安全渲染。
 * 注意这是 Preact hook，只能在 entry 的 component 顶层无条件调用。
 */
function approvalDebounce(): (callback: unknown) => unknown {
  const debounce = useService('debounceInput')
  return typeof debounce === 'function' ? debounce : (callback: unknown) => callback
}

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
              createUserSearchEntry(services),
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

function assigneeEntry(services: ApprovalAssignmentServices) {
  return {
    id: 'tinyApprovalAssignee',
    component: (props: { element: unknown }) => {
      const debounce = approvalDebounce()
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
        debounce,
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
    component: (props: { element: unknown }) => {
      const debounce = approvalDebounce()
      return TextFieldEntry({
        element: props.element,
        id: 'tinyApprovalCandidateUsers',
        label: '候选用户',
        description:
          '第一版不支持「候选用户」：部署校验会直接判 error。请改用「处理用户」或「候选组」。若旧模型里已有值，请清空。',
        getValue: () => read(props.element, 'camunda:candidateUsers') ?? '',
        setValue: (value: string) =>
          setModelProperty(services.commandStack, props.element, 'camunda:candidateUsers', value),
        disabled: true,
        debounce,
      })
    },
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
