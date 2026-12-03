import { DOMWrapper, flushPromises, mount } from '@vue/test-utils'
import { Select } from 'ant-design-vue'
import { ref } from 'vue'
import { beforeEach, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({ read: vi.fn(), search: vi.fn(), write: vi.fn() }))
const context = ref('v1'), identityScopeKey = ref('platform-1')
const authorization = () => ({
  context, identityScopeKey, allows: () => true,
  capture: () => { const original = context.value; return () => original === context.value },
})
vi.mock('../../composables/useCarrierAuthorization', () => ({ useCarrierAuthorization: () => authorization() }))
vi.mock('../../composables/useMenuAuthorization', () => ({ useMenuAuthorization: () => authorization() }))
vi.mock('@tiny-platform/access-control-ui/api/carrier', () => ({ getCarrierRequirements: api.read, replaceCarrierRequirements: api.write }))
vi.mock('@tiny-platform/access-control-ui/api/menu', () => ({ getMenuRequirements: api.read, replaceMenuRequirements: api.write }))
vi.mock('@tiny-platform/access-control-ui/api/permission', () => ({ getPermissionOptions: api.search }))
import Editor from './ResourceBusinessPermissions.vue'

const values = [
  { requiredPermissionId: 21928, group: 0, negated: false, permissionName: '重置账号密码', permissionCode: 'platform:identity:password:reset' },
  { requiredPermissionId: 21927, group: 0, negated: false, permissionName: '读取密码状态', permissionCode: 'platform:identity:password:read' },
]
const initialLabels = values.map(row => `${row.permissionName} (${row.permissionCode})`)
const addedOption = { id: 20733, permissionName: '编辑后端接口', permissionCode: 'access:api-endpoint:edit' }
const addedLabel = `${addedOption.permissionName} (${addedOption.permissionCode})`
const slot = { template: '<div><slot /></div>' }
const stubs = {
  'a-spin': slot, 'a-space': slot, 'a-alert': true,
  'a-button': { props: ['disabled'], emits: ['click'], template: '<button :disabled="disabled" @click="$emit(\'click\')"><slot /></button>' },
  'a-input-number': true, 'a-checkbox': true, 'a-textarea': true, HttpResourceAttributesPanel: true,
}
beforeEach(() => {
  vi.clearAllMocks(); context.value = 'v1'; identityScopeKey.value = 'platform-1'
  api.read.mockResolvedValue({ revision: '7', values })
  api.search.mockResolvedValue([addedOption])
  api.write.mockRejectedValue(Object.assign(new Error('测试配置拒绝'), { response: { status: 400 } }))
})

it.each(['MENU', 'UI_ACTION', 'API_ENDPOINT'] as const)('preserves selected %s permission labels across real select search and revalidation', async kind => {
  const wrapper = mount(Editor, { attachTo: document.body, props: { kind, resourceId: 9 }, global: { components: { ASelect: Select }, stubs } })
  try {
    await flushPromises()
    const selectedLabels = () => wrapper.findAll('.ant-select-selection-item').map(node => node.text())
    expect(selectedLabels()).toEqual(initialLabels)
    await wrapper.findAll('button').find(button => button.text() === '增行')!.trigger('click'); await flushPromises()
    const input = wrapper.findAll('.ant-select-selection-search-input')[2]!
    await input.trigger('focus')
    await input.setValue('access:api-endpoint:edit'); await flushPromises()
    expect(api.search).toHaveBeenLastCalledWith('access:api-endpoint:edit')
    expect(selectedLabels()).toEqual(initialLabels)
    expect(wrapper.findAllComponents(Select).slice(0, 2).map(select => select.props('value'))).toEqual([21928, 21927])
    expect(wrapper.findComponent(Select).props('options')).toEqual([
      { value: 21928, label: initialLabels[0] }, { value: 21927, label: initialLabels[1] },
      { value: 20733, label: addedLabel },
    ])

    const option = [...document.querySelectorAll('.ant-select-item-option')].find(node => node.textContent === addedLabel)
    expect(option).toBeDefined()
    await new DOMWrapper(option!).trigger('click'); await flushPromises()
    const command = { expectedRevision: '7', values: [
      { requiredPermissionId: 21928, group: 0, negated: false },
      { requiredPermissionId: 21927, group: 0, negated: false },
      { requiredPermissionId: 20733, group: 0, negated: false },
    ] }
    expect(selectedLabels()).toEqual([...initialLabels, addedLabel])

    // An unrelated later candidate must not replace selected labels or alter the permission draft.
    api.search.mockResolvedValueOnce([{ id: 21928, permissionName: '搜索同 ID 的候选名称', permissionCode: 'other:item:read' }])
    await input.setValue('another'); await flushPromises()
    expect(wrapper.findAllComponents(Select).map(select => select.props('value'))).toEqual([21928, 21927, 20733])
    expect(wrapper.findComponent(Select).props('options')).toEqual([
      { value: 21928, label: initialLabels[0] }, { value: 21927, label: initialLabels[1] },
      { value: 20733, label: addedLabel },
    ])
    // Single Select hides the current label while its search input has text. Clear and close it
    // before checking the displayed selection, without selecting another permission.
    await input.setValue('')
    input.element.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true }))
    await flushPromises()
    expect(selectedLabels()).toEqual([...initialLabels, addedLabel])
    context.value = 'v2'; await flushPromises()
    expect(selectedLabels()).toEqual([...initialLabels, addedLabel])
    expect(api.write).not.toHaveBeenCalled()
    await wrapper.findAll('button').find(button => button.text() === '保存业务权限')!.trigger('click'); await flushPromises()
    expect(api.write).toHaveBeenCalledTimes(1)
    expect(api.write).toHaveBeenCalledWith(...(kind === 'MENU' ? [9, command] : [kind, 9, command]))
    expect(api.read).toHaveBeenCalledTimes(2)
    expect(selectedLabels()).toEqual([...initialLabels, addedLabel])
  } finally { wrapper.unmount() }
})
