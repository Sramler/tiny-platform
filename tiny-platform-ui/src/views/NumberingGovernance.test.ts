import { shallowMount, flushPromises, enableAutoUnmount } from '@vue/test-utils'
import { defineComponent, h, reactive } from 'vue'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import Page from '../../../tiny-numbering/tiny-numbering-ui/src/pages/NumberingRuleManagement.vue'
import { configureNumberingUi } from '../../../tiny-numbering/tiny-numbering-ui/src/host'
enableAutoUnmount(afterEach)
const permissions = reactive<string[]>([])
const user = reactive({ id: '7', activeTenantId: '21', activeScopeType: 'TENANT' as const, permissionsVersion: '1' })
const get = vi.fn(), post = vi.fn()
const slot = defineComponent({ setup(_, { slots }) { return () => h('section', [slots.default?.(), slots.extra?.()]) } })
const button = defineComponent({ props: ['disabled'], emits: ['click'], setup(props, { slots, emit }) { return () => h('button', { disabled: props.disabled, onClick: (event: Event) => emit('click', event) }, slots.default?.()) } })
const alert = defineComponent({ props: ['message'], setup(props) { return () => h('aside', props.message) } })
const table = defineComponent({
  props: ['dataSource', 'rowSelection'],
  setup(props, { slots }) { return () => h('div', (props.dataSource || []).map((record: { entryKey: string }) => h('div', [JSON.stringify(record), slots.bodyCell?.({ column: { key: 'action' }, record }), props.rowSelection && h('input', {
    type: 'checkbox', 'data-key': record.entryKey,
    checked: props.rowSelection.selectedRowKeys.includes(record.entryKey),
    disabled: props.rowSelection.getCheckboxProps(record).disabled,
    onChange: (event: Event) => props.rowSelection.onChange((event.target as HTMLInputElement).checked ? [...props.rowSelection.selectedRowKeys, record.entryKey] : props.rowSelection.selectedRowKeys.filter((key: string) => key !== record.entryKey)),
  })]))) },
})
const create = () => shallowMount(Page, { global: { stubs: { ARow: slot, ACol: slot, ACard: slot, ASpace: slot, ADescriptions: slot, ADescriptionsItem: slot, ATag: slot, ATable: table, AButton: button, AAlert: alert, ADrawer: true, AModal: true } } })
const diff = () => ({ tenantId: '21', templateRules: 1, tenantRules: 0, missing: 1, changed: 0, extra: 0, conflicts: 0, entries: [{ entryKey: 'template:9007199254740993', ruleCode: 'VISIBLE_TEMPLATE', type: 'MISSING_IN_TENANT', templateRuleId: '9007199254740993', templateVersionId: '9007199254740995' }] })
const grantDerive = () => permissions.push('numbering:governance:template:diff', 'numbering:governance:template:derive', 'numbering:governance:quota:read')
const deriveButton = (page: ReturnType<typeof create>) => page.findAll('button').find(button => button.text().startsWith('派生选中模板'))!
beforeEach(() => {
  permissions.splice(0); user.activeTenantId = '21'; user.permissionsVersion = '1'
  get.mockReset().mockImplementation(async (url: string) => url.endsWith('/template-diff') ? diff() : url.endsWith('/quota') ? { tenantId: '21', planCode: 'QUOTA_ONLY', ruleLimit: 10, ruleUsage: 0, monthlyAllocationUsage: 0, monthlyAllocationLimit: 100 } : [])
  post.mockReset().mockResolvedValue({ derivedRules: 1 })
  configureNumberingUi({ usePresentation: () => () => true, getCurrentUser: () => user, getAuthorities: () => permissions, request: { get, post, put: vi.fn(), delete: vi.fn() } })
})
it('queries quota independently without inferring template access', async () => {
  permissions.push('numbering:governance:quota:read'); const page = create(); await flushPromises()
  expect(page.text()).toContain('QUOTA_ONLY'); expect(get.mock.calls.map(call => call[0])).toEqual(['/sys/numbering/governance/quota'])
})
it('queries template differences without inferring quota or derivation', async () => {
  permissions.push('numbering:governance:template:diff'); const page = create(); await flushPromises()
  expect(page.text()).toContain('VISIBLE_TEMPLATE'); expect(get.mock.calls.map(call => call[0])).toEqual(['/sys/numbering/governance/template-diff']); expect(deriveButton(page)).toBeUndefined()
})
it('requires an explicit selection and preserves large stable IDs in the command', async () => {
  grantDerive(); const page = create(); await flushPromises(); expect(deriveButton(page).attributes('disabled')).toBeDefined()
  await page.find('input[type=checkbox]').setValue(true); await deriveButton(page).trigger('click'); await flushPromises()
  expect(post).toHaveBeenCalledWith('/sys/numbering/governance/derive-missing', { templates: [{ templateRuleId: '9007199254740993', templateVersionId: '9007199254740995' }] })
})
it('does not offer same-name conflicts as derivable templates', async () => {
  grantDerive(); get.mockResolvedValue({ ...diff(), missing: 0, conflicts: 1, entries: [{ ...diff().entries[0], type: 'CONFLICT' }] })
  const page = create(); await flushPromises(); expect(page.find('input[type=checkbox]').attributes('disabled')).toBeDefined(); expect(deriveButton(page).attributes('disabled')).toBeDefined(); expect(post).not.toHaveBeenCalled()
})
it('discards a pending template response after authorization version changes', async () => {
  grantDerive(); let resolve!: (value: ReturnType<typeof diff>) => void; get.mockImplementation(() => new Promise(done => { resolve = done }))
  const page = create(); await flushPromises(); user.permissionsVersion = '2'; resolve(diff()); await flushPromises()
  expect(page.text()).not.toContain('VISIBLE_TEMPLATE'); expect(page.find('input[type=checkbox]').exists()).toBe(false)
})
it('clears selected templates and hides derivation after permission is revoked', async () => {
  grantDerive(); const page = create(); await flushPromises(); await page.find('input[type=checkbox]').setValue(true)
  permissions.splice(permissions.indexOf('numbering:governance:template:derive'), 1); await flushPromises(); expect(deriveButton(page)).toBeUndefined(); expect(post).not.toHaveBeenCalled()
})
it('does not refresh a new tenant from an old pending derivation result', async () => {
  grantDerive(); let resolve!: (value: { derivedRules: number }) => void; post.mockImplementation(() => new Promise(done => { resolve = done }))
  const page = create(); await flushPromises(); await page.find('input[type=checkbox]').setValue(true); await deriveButton(page).trigger('click')
  user.activeTenantId = '22'; resolve({ derivedRules: 1 }); await flushPromises(); expect(get).toHaveBeenCalledTimes(2); expect(page.text()).not.toContain('VISIBLE_TEMPLATE')
})

it('refreshes governance explicitly and refuses responses for a different tenant', async () => {
  grantDerive(); const page = create(); await flushPromises(); user.activeTenantId = '22'; await flushPromises()
  await page.findAll('button').find(button => button.text() === '刷新')!.trigger('click'); await flushPromises(); expect(page.text()).not.toContain('VISIBLE_TEMPLATE')
  get.mockResolvedValue({ ...diff(), tenantId: '22', entries: [{ ...diff().entries[0], ruleCode: 'CURRENT_TENANT' }] })
  await page.findAll('button').find(button => button.text() === '刷新')!.trigger('click'); await flushPromises(); expect(page.text()).toContain('CURRENT_TENANT')
})

it('keeps independently readable rules and template diff when quota is forbidden and disables dependent writes', async () => {
  grantDerive(); permissions.push('numbering:rule:read', 'numbering:rule:create')
  get.mockImplementation(async (url: string) => {
    if (url.endsWith('/quota')) throw { response: { status: 403 } }
    if (url.endsWith('/template-diff')) return diff()
    return [{ ruleCode: 'READABLE_RULE', currentVersion: 1 }]
  })
  const page = create(); await flushPromises()
  expect(page.text()).toContain('READABLE_RULE'); expect(page.text()).toContain('VISIBLE_TEMPLATE')
  expect(page.text()).toContain('无法取得有效订阅或无配额读取权限')
  expect(page.findAll('button').find(button => button.text() === '新建规则')!.attributes('disabled')).toBeDefined()
  expect(page.findAll('button').find(button => button.text() === '复制草稿')!.attributes('disabled')).toBeDefined()
  expect(deriveButton(page).attributes('disabled')).toBeDefined()
  expect(page.find('input[type=checkbox]').attributes('disabled')).toBeDefined()
  expect(post).not.toHaveBeenCalled()
  expect(get).toHaveBeenCalledWith('/sys/numbering/governance/quota', { numberingGovernanceForbiddenLocally: true })
  expect(get).toHaveBeenCalledWith('/sys/numbering/governance/template-diff', { numberingGovernanceForbiddenLocally: true })
})

it('retains readable quota when template diff is forbidden', async () => {
  grantDerive()
  get.mockImplementation(async (url: string) => {
    if (url.endsWith('/template-diff')) throw { response: { status: 403 } }
    return { tenantId: '21', planCode: 'READABLE_QUOTA', ruleLimit: 10, ruleUsage: 0 }
  })
  const page = create(); await flushPromises()
  expect(page.text()).toContain('READABLE_QUOTA'); expect(page.text()).not.toContain('VISIBLE_TEMPLATE')
  expect(deriveButton(page).attributes('disabled')).toBeDefined()
})

it('requires quota readiness before enabling creation and clears readiness after scope version change', async () => {
  permissions.push('numbering:rule:create', 'numbering:governance:quota:read')
  let resolve!: (value: unknown) => void
  get.mockImplementation(() => new Promise(done => { resolve = done }))
  const page = create(); await flushPromises()
  const createButton = () => page.findAll('button').find(button => button.text() === '新建规则')!
  expect(createButton().attributes('disabled')).toBeDefined()
  resolve({ tenantId: '21', planCode: 'ACTIVE', ruleLimit: 10, ruleUsage: 0 }); await flushPromises()
  expect(createButton().attributes('disabled')).toBeUndefined()
  user.permissionsVersion = '2'; await flushPromises()
  expect(createButton().attributes('disabled')).toBeDefined()
})
