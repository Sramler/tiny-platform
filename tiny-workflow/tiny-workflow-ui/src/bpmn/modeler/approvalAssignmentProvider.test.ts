/**
 * 回归测试：审批分配 provider 的 TextFieldEntry 必须传 debounce。
 *
 * 背景：@bpmn-io/properties-panel 的 Textfield 无条件调用
 * `useDebounce(onInput, debounce)`，debounce 漏传时浏览器报
 * `debounceFn is not a function`，并连带 Preact `insertBefore ... not a child`
 * DOM 异常（该分组里每个文本域各报一次）。官方 entry 用
 * `useService('debounceInput')` 从 DI 容器取这个工厂函数。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const textFieldEntry = vi.hoisted(() => vi.fn(() => 'vnode'))
const selectEntry = vi.hoisted(() => vi.fn(() => 'vnode'))
const useService = vi.hoisted(() => vi.fn())
const createUserSearchEntry = vi.hoisted(() =>
  vi.fn(() => ({ id: 'tinyApprovalUserSearch', component: vi.fn(), isEdited: vi.fn() })),
)

vi.mock('@bpmn-io/properties-panel', () => ({
  TextFieldEntry: textFieldEntry,
  SelectEntry: selectEntry,
  isTextFieldEntryEdited: vi.fn(),
  isSelectEntryEdited: vi.fn(),
}))
vi.mock('bpmn-js-properties-panel', () => ({ useService }))
vi.mock('./approvalUserSearchEntry', () => ({ createUserSearchEntry }))

import { createApprovalAssignmentProvider } from './approvalAssignmentProvider'

const services = {
  commandStack: { execute: vi.fn() },
  roles: [] as Array<{ label: string; value: string }>,
}

interface TestEntry {
  id: string
  component: (props: { element: unknown }) => unknown
}

function userTaskEntries(): TestEntry[] {
  const provider = createApprovalAssignmentProvider(services)
  const updater = provider.getGroups({ type: 'bpmn:UserTask' })
  const groups = updater([
    { id: 'CamundaPlatform__UserAssignment', label: '用户分配', entries: [] },
  ]) as Array<{ entries: TestEntry[] }>
  return groups[0].entries
}

const TEXT_FIELD_IDS = ['tinyApprovalAssignee', 'tinyApprovalCandidateUsers']

describe('approvalAssignmentProvider debounce', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('两个 TextFieldEntry 都从 DI 取 debounceInput 并传给组件', () => {
    const debounceInput = vi.fn()
    useService.mockReturnValue(debounceInput)

    const textFields = userTaskEntries().filter((entry) => TEXT_FIELD_IDS.includes(entry.id))
    expect(textFields).toHaveLength(2)
    for (const entry of textFields) {
      entry.component({ element: {} })
    }

    expect(useService).toHaveBeenCalledTimes(2)
    expect(useService).toHaveBeenCalledWith('debounceInput')
    expect(textFieldEntry).toHaveBeenCalledTimes(2)
    for (const [props] of textFieldEntry.mock.calls) {
      expect((props as { debounce: unknown }).debounce).toBe(debounceInput)
    }
  })

  it.each([null, undefined, {}, 'not-a-function'])(
    'DI 取不到服务时降级为恒等函数，不抛错（useService 返回 %s）',
    (value) => {
      useService.mockReturnValue(value)

      const entry = userTaskEntries().find((candidate) => candidate.id === 'tinyApprovalAssignee')
      expect(entry).toBeDefined()
      expect(() => entry!.component({ element: {} })).not.toThrow()

      const props = textFieldEntry.mock.calls[0][0] as {
        debounce: (callback: unknown) => unknown
      }
      const callback = () => 'ok'
      expect(props.debounce(callback)).toBe(callback)
    },
  )

  it('SelectEntry 不受 debounce 改动影响，仍按原契约渲染', () => {
    useService.mockReturnValue(vi.fn())
    const group = userTaskEntries().find((entry) => entry.id === 'tinyApprovalCandidateGroup')
    expect(group).toBeDefined()
    group!.component({ element: {} })
    expect(selectEntry).toHaveBeenCalledTimes(1)
  })
})
