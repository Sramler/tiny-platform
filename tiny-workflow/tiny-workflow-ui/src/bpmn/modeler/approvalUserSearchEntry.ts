/**
 * 「按姓名/账号搜索审批人」自定义属性面板 entry。
 *
 * 背景：官方 Camunda Platform provider 只给一个裸文本框，设计者得自己知道平台用户
 * 的数字 ID 才能填。可交付的单据产品不能要求人背 ID，所以这里补一个远程搜索入口：
 * 输关键词 -> 调宿主注入的 searchApprovalUsers -> 从结果里点一个人 -> 把该人的
 * 数字 ID 写进 camunda:assignee。
 *
 * 关键边界（见设计文档 13.5）：后端 GET /platform/users/reference-options 要求非空
 * keyword、最多返回 20 条，所以不能做成「全量下拉」，只能做成搜索选择器。它只是
 * 把姓名/账号映射成 ID 的辅助入口；审批人的真源仍然是 *.bpmn 里的数字 ID，
 * 「处理用户」文本框保留作为直接编辑/离线降级的入口，两者写的是同一个属性。
 *
 * 组件使用 properties-panel 自带的 Preact 运行时（与官方 provider 同一套 hooks），
 * 不引入额外依赖；所有 UI 样式内联，避免依赖宿主 CSS，便于其它宿主复用本包。
 */
import { h } from '@bpmn-io/properties-panel/preact'
import { useRef, useState } from '@bpmn-io/properties-panel/preact/hooks'

import { selectApprovalUser, type ApprovalAssignmentCommandStack } from './approvalAssignmentWrite'
import type { ApprovalUserOption } from './modelerTypes'

/**
 * 组件只声明自己需要的服务（接口隔离），不回引 provider 的完整 services 类型，
 * 避免 approvalAssignmentProvider <-> approvalUserSearchEntry 的循环引用。
 * provider 传入的 services 结构上天然兼容这个接口。
 */
export interface ApprovalUserSearchServices {
  commandStack: ApprovalAssignmentCommandStack
  searchApprovalUsers?: (keyword: string) => Promise<ApprovalUserOption[]>
}

const MAX_KEYWORD = 128
const VALID_ID = /^[1-9][0-9]{0,18}$/
export const APPROVAL_USER_SEARCH_ENTRY_ID = 'tinyApprovalUserSearch'

const ROW_STYLE = { display: 'flex', gap: '4px', alignItems: 'center' }
const INPUT_STYLE = { flex: '1 1 auto', minWidth: '0' }
const BUTTON_STYLE = { flex: '0 0 auto', padding: '4px 8px', cursor: 'pointer' }
const LIST_STYLE = {
  listStyle: 'none', margin: '6px 0 0', padding: '0',
  maxHeight: '180px', overflowY: 'auto',
}
const RESULT_STYLE = {
  display: 'block', width: '100%', textAlign: 'left', padding: '4px 8px',
  cursor: 'pointer', background: 'transparent', border: '1px solid #d9d9d9',
  borderRadius: '4px', marginBottom: '4px',
}
const DESC_STYLE = { marginTop: '4px', fontSize: '11px', color: '#666' }
const ERROR_STYLE = { marginTop: '4px', fontSize: '11px', color: '#b42318' }

export function ApprovalUserSearch(props: {
  element: unknown
  services: ApprovalUserSearchServices
}) {
  const { element, services } = props
  const [keyword, setKeyword] = useState('')
  const [results, setResults] = useState<ApprovalUserOption[]>([])
  const [message, setMessage] = useState<string | null>(null)
  const [searching, setSearching] = useState(false)
  // 丢弃过期响应：连续搜索时只认最后一次请求的结果。
  const requestSeq = useRef(0)

  const runSearch = () => {
    const trimmed = keyword.trim()
    if (!services.searchApprovalUsers) {
      setMessage('当前未接入人员搜索，请直接在「处理用户」里填写数字 ID。')
      setResults([])
      return
    }
    if (!trimmed || trimmed.length > MAX_KEYWORD) {
      setMessage('请输入 1–128 个字符的姓名或账号后再搜索。')
      setResults([])
      return
    }
    const seq = ++requestSeq.current
    setSearching(true)
    setMessage(null)
    Promise.resolve(services.searchApprovalUsers(trimmed))
      .then((users) => {
        if (seq !== requestSeq.current) return
        setSearching(false)
        const valid = (Array.isArray(users) ? users : []).filter(
          (user) => typeof user?.value === 'string' && VALID_ID.test(user.value),
        )
        setResults(valid)
        if (!valid.length) setMessage('没有找到可用的人员，请换个关键词。')
      })
      .catch(() => {
        if (seq !== requestSeq.current) return
        setSearching(false)
        setResults([])
        setMessage('人员搜索失败，请重试，或直接在「处理用户」里填写数字 ID。')
      })
  }

  const choose = (user: ApprovalUserOption) => {
    if (!selectApprovalUser(services.commandStack, element, user)) {
      setMessage('该人员的 ID 不合法，未写入模型。')
      return
    }
    setKeyword('')
    setResults([])
    setMessage(null)
  }

  return h('div', { class: 'bio-properties-panel-user-search' },
    h('label', { class: 'bio-properties-panel-label' }, '按姓名/账号搜索审批人'),
    h('div', { style: ROW_STYLE },
      h('input', {
        class: 'bio-properties-panel-input',
        style: INPUT_STYLE,
        type: 'text',
        value: keyword,
        placeholder: '姓名或账号',
        maxLength: MAX_KEYWORD,
        onInput: (event: { target: { value: string } }) => setKeyword(event.target.value),
        onKeyDown: (event: { key: string; preventDefault: () => void }) => {
          if (event.key === 'Enter') {
            event.preventDefault()
            runSearch()
          }
        },
      }),
      h('button', {
        type: 'button', style: BUTTON_STYLE, disabled: searching, onClick: runSearch,
      }, searching ? '搜索中…' : '搜索'),
    ),
    h('div', { class: 'bio-properties-panel-description', style: DESC_STYLE },
      '搜索只把姓名/账号映射成平台用户 ID；选中后写入「处理用户」的仍是纯数字 ID，' +
      '审批人真源始终是 *.bpmn。人员接口每次最多返回 20 条，请尽量输入完整关键词。'),
    message ? h('div', { class: 'bio-properties-panel-error', style: ERROR_STYLE }, message) : null,
    results.length
      ? h('ul', { style: LIST_STYLE }, results.map((user) =>
          h('li', { key: user.value },
            h('button', {
              type: 'button', style: RESULT_STYLE, onClick: () => choose(user),
            }, user.label))))
      : null,
  )
}

export function createUserSearchEntry(services: ApprovalUserSearchServices) {
  return {
    id: APPROVAL_USER_SEARCH_ENTRY_ID,
    component: (props: { element: unknown }) =>
      h(ApprovalUserSearch, { element: props.element, services }),
    // 搜索框不是模型字段，不参与分组的「已编辑」标记；真正编辑的是 camunda:assignee。
    isEdited: () => false,
  }
}
