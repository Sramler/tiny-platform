import { mount, flushPromises } from '@vue/test-utils'
import { beforeEach, describe, it, expect, vi } from 'vitest'
const mocks = vi.hoisted(() => ({ catalog: vi.fn(), condition: vi.fn() }))
vi.mock('../../api/permission', () => ({ getPermissionList: mocks.catalog }))
vi.mock('../../api/role', () => ({ getGrantCondition: mocks.condition }))
import NavigationBusinessLinks from './NavigationBusinessLinks.vue'
import type { NavigationGrantNode } from '../../api/role'
const node = { key: 'UI_ACTION:1', title: '编辑', kind: 'UI_ACTION' as const, ownPermissionIds: ['9'], independentPermissionIds: [], requirements: [{ group: 0, permissionId: '9', negated: false }] }
const create = (value: NavigationGrantNode = node, selected = true) => mount(NavigationBusinessLinks, { props: { roleId: 1, node: value, selected, writable: true }, global: { stubs: { 'a-drawer': { template: '<div><slot/></div>' }, 'a-button': { template: '<button><slot/></button>' }, 'a-spin': { template: '<div><slot/></div>' }, 'a-alert': true, 'a-select': true, 'a-tag': {template:'<span><slot/></span>'} } } })
beforeEach(() => { vi.clearAllMocks(); mocks.catalog.mockResolvedValue([{ id: 9, permissionName: '编辑数据' }]); mocks.condition.mockResolvedValue({ revision: 'ABSENT', conditionDocument: null }) })
describe('functional authorization guide', () => {
  it('routes the selected action to the single data scope editor without a second condition draft', async () => {
    const wrapper = create(); await flushPromises(); await wrapper.get('button').trigger('click')
    expect(wrapper.emitted('scopeGroup')).toEqual([[{ nodeKey: 'UI_ACTION:1', group: 0 }]]); expect(wrapper.emitted('stage')).toBeUndefined()
    expect(wrapper.find('textarea').exists()).toBe(false); expect(mocks.condition).not.toHaveBeenCalled()
  })
  it('keeps alternative groups explicit and negated requirements ungrantable', async () => {
    const wrapper = create({ ...node, requirements: [...node.requirements, { group: 1, permissionId: '10', negated: true }] }); await flushPromises()
    expect(wrapper.findAll('button')).toHaveLength(0)
    ;(wrapper.vm.$ as any).setupState.selectedGroup = 1; await flushPromises()
    expect(wrapper.text()).toContain('不持有'); expect(wrapper.findAll('button')).toHaveLength(0)
  })
  it('stages fixed prerequisites only when no existing native condition exists', async () => {
    const wrapper = create({ ...node, requirements: [{ ...node.requirements[0]!, fixedGrantCondition: '{"kind":"constant","value":false}' } as any] }); await flushPromises()
    await wrapper.get('button').trigger('click'); await flushPromises()
    expect(wrapper.emitted('stage')).toEqual([[{ permissionId: '9', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":false}' }]])
    mocks.condition.mockResolvedValue({ revision: '4', conditionDocument: '{"kind":"constant","value":true}' })
    await wrapper.get('button').trigger('click'); await flushPromises()
    expect(wrapper.emitted('stage')).toHaveLength(1)
  })
  it('does not configure unselected functions', async () => {
    const wrapper = create(node, false); await flushPromises(); await wrapper.get('button').trigger('click')
    expect(wrapper.emitted('scopeGroup')).toBeUndefined()
  })
  it('separates a required independent read from the function action and never stages it on open', async () => {
    mocks.catalog.mockResolvedValue([{id:9,permissionName:'编辑订单'},{id:10,permissionName:'读取客户参照'}])
    const wrapper=create({...node,independentPermissionIds:['10'],requirements:[...node.requirements,{group:0,permissionId:'10',negated:false}]});await flushPromises()
    expect(wrapper.text()).toContain('本功能业务动作');expect(wrapper.text()).toContain('独立业务前置');expect(wrapper.text()).toContain('待配置')
    expect(wrapper.emitted('stage')).toBeUndefined();expect(mocks.condition).not.toHaveBeenCalled()
    const prerequisite=wrapper.findAll('button').find(button=>button.text()==='配置前置数据范围')!
    await prerequisite.trigger('click');expect(wrapper.emitted('prerequisite')).toEqual([['10']]);expect(wrapper.emitted('scopeGroup')).toBeUndefined()
    wrapper.unmount()
  })
  it('does not stage fixed prerequisite grants in a read-only role editor', async () => {
    const wrapper=create({...node,requirements:[{...node.requirements[0]!,fixedGrantCondition:'{"kind":"constant","value":false}'}]})
    await wrapper.setProps({writable:false});await flushPromises();await wrapper.get('button').trigger('click');await flushPromises()
    expect(wrapper.emitted('stage')).toBeUndefined();expect(mocks.condition).not.toHaveBeenCalled();wrapper.unmount()
  })
})
