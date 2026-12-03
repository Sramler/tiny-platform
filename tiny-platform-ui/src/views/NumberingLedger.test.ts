import { shallowMount, flushPromises, enableAutoUnmount } from '@vue/test-utils'
import { defineComponent, h, reactive } from 'vue'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import Page from '../../../tiny-numbering/tiny-numbering-ui/src/pages/NumberingRuleManagement.vue'
import { configureNumberingUi } from '../../../tiny-numbering/tiny-numbering-ui/src/host'
enableAutoUnmount(afterEach)
const permissions = reactive<string[]>([])
const selectedKeys = reactive(new Set<string>())
const allKeys = ['numbering-rule-create','numbering-rule-update','numbering-rule-delete','numbering-rule-publish','numbering-rule-preview','numbering-rule-retire','numbering-rule-versions','numbering-rule-copy','numbering-detail-definition','numbering-detail-audit','numbering-detail-sequence','numbering-detail-released','numbering-detail-log','numbering-released-export','numbering-log-export','numbering-template-derive']
const user = reactive({ id: '7', activeTenantId: '21', activeScopeType: 'TENANT' as const, permissionsVersion: '1' })
const get = vi.fn(), post = vi.fn(), remove = vi.fn()
const slot = defineComponent({ setup(_, { slots }) { return () => h('section', [slots.default?.(), slots.extra?.()]) } })
const button = defineComponent({ props: ['disabled'], emits: ['click'], setup(props, { slots, emit }) { return () => h('button', { disabled: props.disabled, onClick: (event: Event) => emit('click', event) }, slots.default?.()) } })
const table = defineComponent({ props: ['dataSource'], setup(props, { slots }) { return () => h('div', (props.dataSource || []).map((record: object) => h('div', [JSON.stringify(record), slots.bodyCell?.({ column: { key: 'action' }, record })]))) } })
const pane = defineComponent({ props: ['tab'], setup(props, { slots }) { return () => h('section', { 'data-tab': props.tab }, slots.default?.()) } })
const create = () => shallowMount(Page, { global: { stubs: { ACard: slot, ASpace: slot, ATable: table, ATabs: slot, ATabPane: pane, AButton: button, ADrawer: true, AModal: true } } })
const click = async (wrapper: ReturnType<typeof create>, text: string) => { const target = wrapper.findAll('button').find(button => button.text() === text); expect(target).toBeDefined(); await target!.trigger('click'); await flushPromises() }
beforeEach(() => {
  selectedKeys.clear(); allKeys.forEach(key => selectedKeys.add(key))
  permissions.splice(0, permissions.length, 'numbering:rule:read', 'numbering:allocation:list')
  user.activeTenantId = '21'; user.permissionsVersion = '1'
  get.mockReset().mockImplementation(async (url: string) => url === '/sys/numbering/rules' ? [{ ruleCode: 'RULE', status: 'ACTIVE' }] : [])
  post.mockReset(); remove.mockReset()
  configureNumberingUi({ usePresentation: () => key => selectedKeys.has(key), getCurrentUser: () => user, getAuthorities: () => permissions, request: { get, post, put: vi.fn(), delete: remove } })
})
it('does not infer export or sequence access from list permission', async () => {
  const page = create(); await flushPromises(); await click(page, '版本')
  expect(page.find('[data-tab="编码日志"]').exists()).toBe(true)
  expect(page.find('[data-tab="流水状态"]').exists()).toBe(false)
  expect(page.findAll('button').some(button => button.text() === '导出')).toBe(false)
})
it('discards a pending ledger response when the active tenant changes', async () => {
  let resolve!: (value: unknown[]) => void
  get.mockImplementation((url: string) => url === '/sys/numbering/rules' ? Promise.resolve([{ ruleCode: 'RULE' }]) : url === '/sys/numbering/numbers' ? new Promise(done => { resolve = done }) : Promise.resolve([]))
  const page = create(); await flushPromises(); await click(page, '版本')
  const query = page.find('[data-tab="编码日志"]').findAll('button').find(button => button.text() === '查询')!
  await query.trigger('click'); user.activeTenantId = '22'
  resolve([{ allocationId: 2, documentNumber: 'STALE_SECRET' }]); await flushPromises()
  expect(page.text()).not.toContain('STALE_SECRET')
})
it('discards a pending export after permission version changes', async () => {
  permissions.push('numbering:allocation:export')
  let resolve!: (value: string) => void
  get.mockImplementation((url: string) => url === '/sys/numbering/rules' ? Promise.resolve([{ ruleCode: 'RULE' }]) : url.endsWith('/export') ? new Promise(done => { resolve = done }) : Promise.resolve([]))
  const createUrl = vi.fn(); Object.defineProperty(URL, 'createObjectURL', { value: createUrl, configurable: true })
  const page = create(); await flushPromises(); await click(page, '版本')
  await page.findAll('button').find(button => button.text() === '导出')!.trigger('click')
  user.permissionsVersion = '2'; resolve('SECRET'); await flushPromises()
  expect(createUrl).not.toHaveBeenCalled()
})

afterEach(() => { document.querySelectorAll('[data-numbering-confirm]').forEach(node => node.remove()); vi.restoreAllMocks() })
it('discards a pending rule directory after scope changes', async () => {
  let resolve!: (value: unknown[]) => void
  get.mockImplementation(() => new Promise(done => { resolve = done }))
  const page = create(); await flushPromises(); user.activeTenantId = '22'; resolve([{ ruleCode: 'STALE_DIRECTORY' }]); await flushPromises()
  expect(page.text()).not.toContain('STALE_DIRECTORY')
})
it('does not replace the newly selected rule with an older version response', async () => {
  let resolveA!: (value: unknown[]) => void
  get.mockImplementation((url: string) => url === '/sys/numbering/rules' ? Promise.resolve([{ ruleCode: 'A' }, { ruleCode: 'B' }]) : url.endsWith('/A/versions') ? new Promise(done => { resolveA = done }) : Promise.resolve([{ version: 1, pattern: 'CURRENT_B', status: 'DRAFT' }]))
  const page = create(); await flushPromises(); const choices = page.findAll('button').filter(button => button.text() === '版本')
  await choices[0]!.trigger('click'); await choices[1]!.trigger('click'); await flushPromises(); resolveA([{ version: 1, pattern: 'STALE_A', status: 'DRAFT' }]); await flushPromises()
  expect(page.text()).toContain('CURRENT_B'); expect(page.text()).not.toContain('STALE_A')
})
it('separates rule audit permission and discards pending audit data', async () => {
  let resolve!: (value: unknown[]) => void
  get.mockImplementation((url: string) => url === '/sys/numbering/rules' ? Promise.resolve([{ ruleCode: 'RULE' }]) : url.endsWith('/audit') ? new Promise(done => { resolve = done }) : Promise.resolve([]))
  const page = create(); await flushPromises(); await click(page, '版本'); expect(page.find('[data-tab="规则变更日志"]').exists()).toBe(false)
  permissions.push('numbering:rule:audit:list'); await flushPromises(); await click(page, '刷新'); await click(page, '版本')
  const audit = page.find('[data-tab="规则变更日志"]'); expect(audit.exists()).toBe(true)
  await audit.findAll('button').find(button => button.text() === '查询')!.trigger('click'); user.permissionsVersion = '2'; resolve([{ auditId: 1, reason: 'STALE_AUDIT' }]); await flushPromises(); expect(page.text()).not.toContain('STALE_AUDIT')
})
it('closes an owned deletion confirmation after scope changes without submitting', async () => {
  permissions.push('numbering:rule:delete')
  get.mockImplementation(async (url: string) => url === '/sys/numbering/rules' ? [{ ruleCode: 'RULE' }] : [{ version: 1, versionLock: 0, status: 'DRAFT' }])
  const page = create(); await flushPromises(); await click(page, '版本'); await click(page, '删除')
  await vi.waitFor(() => expect(document.querySelector('.ant-modal-confirm')).not.toBeNull())
  user.activeTenantId = '22'; await flushPromises()
  await vi.waitFor(() => expect(document.querySelector('.ant-modal-confirm')).toBeNull())
  expect(remove).not.toHaveBeenCalled(); expect(post).not.toHaveBeenCalled()
})

it.each(['PLATFORM','TENANT'] as const)('uses an explicitly selected %s action to choose a version without exposing independent browsing or copying', async scope => {
  const selected = reactive(new Set(['numbering-rule-preview']))
  permissions.splice(0, permissions.length, 'numbering:rule:read', 'numbering:rule:create', 'numbering:rule:preview')
  configureNumberingUi({
    usePresentation: () => key => selected.has(key),
    getCurrentUser: () => ({ id: '7', activeScopeType: scope, activeTenantId: scope === 'TENANT' ? '21' : undefined, permissionsVersion: '1' }),
    getAuthorities: () => permissions,
    request: { get, post, put: vi.fn(), delete: remove },
  })
  get.mockImplementation(async (url: string) => url.endsWith('/rules')
    ? [{ ruleCode: 'RULE', currentVersion: 2 }]
    : [{ version: 2, status: 'PUBLISHED', versionLock: 3 }])
  const modal = defineComponent({
    emits: ['ok'], setup(_, {slots, emit}) {
      return () => h('section', [slots.default?.(), h('button', {onClick: () => emit('ok')}, '确认选择')])
    },
  })
  const page = shallowMount(Page, { global: { stubs: { ACard: slot, ASpace: slot, ASpin: slot, ATable: table, AButton: button, ADrawer: true, AModal: modal } } })
  await flushPromises()
  for (const label of ['版本','规则定义','新建规则','复制草稿']) expect(page.findAll('button').some(b => b.text() === label)).toBe(false)
  await click(page, '预览')
  expect(get.mock.calls.filter(([url]) => String(url).endsWith('/RULE/versions'))).toHaveLength(1)
  await click(page, '版本 2 · PUBLISHED')
  expect(post).not.toHaveBeenCalled()
  await click(page, '确认选择')
  expect(post.mock.calls[0]?.[0]).toBe('/sys/numbering/rules/RULE/versions/2/detailed-preview')
  expect(page.find('[data-tab="规则定义"]').exists()).toBe(false)
})


it('does not expose tenant operations from business permissions without presentation', async () => {
  selectedKeys.clear()
  permissions.push('numbering:rule:create','numbering:rule:delete','numbering:rule:preview','numbering:rule:audit:list','numbering:allocation:export','numbering:sequence:read')
  const page = create(); await flushPromises()
  for (const label of ['版本','规则定义','新建规则','复制草稿','删除','预览','导出','编号台账']) expect(page.findAll('button').some(b=>b.text()===label)).toBe(false)
  expect(get.mock.calls.map(call=>call[0])).toEqual(['/sys/numbering/rules'])
  expect(post).not.toHaveBeenCalled(); expect(remove).not.toHaveBeenCalled()
})

it('opens a selected ledger without requiring or fetching independent version browsing', async () => {
  selectedKeys.clear(); selectedKeys.add('numbering-detail-log')
  const page = create(); await flushPromises(); await click(page,'编号台账')
  expect(page.find('[data-tab="编码日志"]').exists()).toBe(true)
  expect(page.find('[data-tab="退号记录"]').exists()).toBe(false)
  expect(get.mock.calls.some(call=>String(call[0]).endsWith('/versions'))).toBe(false)
  expect(get.mock.calls.some(call=>String(call[0])==='/sys/numbering/numbers')).toBe(true)
})

it('discards a pending ledger read after its presentation is revoked', async () => {
  selectedKeys.clear(); selectedKeys.add('numbering-detail-log')
  let release!: (value:unknown[])=>void
  get.mockImplementation((url:string)=>url==='/sys/numbering/rules'?Promise.resolve([{ruleCode:'RULE'}]):new Promise(resolve=>{release=resolve}))
  const page=create(); await flushPromises()
  await page.findAll('button').find(b=>b.text()==='编号台账')!.trigger('click')
  selectedKeys.clear(); await flushPromises(); release([{allocationId:1,documentNumber:'REVOKED_ROW'}]); await flushPromises()
  expect(page.text()).not.toContain('REVOKED_ROW')
  expect(page.find('[data-tab="编码日志"]').exists()).toBe(false)
})
