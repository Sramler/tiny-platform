import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, ref } from 'vue'
import { describe, it, expect, vi, beforeEach } from 'vitest'
const session = ref({ id: 1, permissionsVersion: '1' })
const mocks = vi.hoisted(() => ({ read: vi.fn(), write: vi.fn(), permissions: vi.fn(), confirm: vi.fn() }))
vi.mock('../../api/role', () => ({ getRoleNavigationGrants: mocks.read, writeRoleNavigationGrants: mocks.write, getRolePermissions: mocks.permissions }))
vi.mock('ant-design-vue', () => ({ Modal: { confirm: mocks.confirm }, message: { success: vi.fn() } }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user: session }) }))
import NavigationGrantEditor from './NavigationGrantEditor.vue'
const nodes = [
  { key: 'menu:1', parentKey: null, title: '目录', kind: 'MENU', requirements: [] },
  { key: 'menu:2', parentKey: 'menu:1', title: '页面', kind: 'MENU', requirements: [] },
  { key: 'ui-action:1', parentKey: 'menu:2', title: '查看', kind: 'UI_ACTION', requirements: [] },
]
const view = (selectedKeys: string[]) => ({ revision: '1', catalogRevision: '3', nodes, selectedKeys })
const TableStub = defineComponent({ props: ['dataSource', 'rowSelection', 'expandedRowKeys'], emits: ['expand'], template: '<div />' })
const create = () => mount(NavigationGrantEditor, { props: { roleId: 7 }, global: { stubs: { NavigationBusinessLinks: true, 'a-table': TableStub, 'a-button': true, 'a-alert': true, 'a-input-search': true } } })
describe('navigation grants editor', () => {
  beforeEach(() => { vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} }); vi.clearAllMocks(); mocks.read.mockResolvedValue(view([])); mocks.permissions.mockResolvedValue([]); mocks.write.mockImplementation(async (_id, command) => view(command.addKeys)) })
  it('preserves rejected selections and identifies their business requirements without granting them', async () => {
    const button = { ...nodes[2]!, title: '重置密码', requirements: [{ group: 0, permissionId: '21999', negated: false }] }
    mocks.read.mockResolvedValue({ ...view(['menu:1', 'menu:2']), nodes: [nodes[0], nodes[1], button] })
    mocks.write.mockRejectedValue({ response: { status: 403 } })
    const wrapper = create(); await flushPromises()
    const draft = wrapper.findAllComponents(TableStub)[1]!
    draft.props('rowSelection').onSelect(button, true)
    await (wrapper.vm as unknown as { save(): Promise<void> }).save(); await flushPromises()
    expect(draft.props('rowSelection').selectedRowKeys).toContain(button.key)
    const alert = wrapper.findComponent({ name: 'a-alert' })
    expect(alert.attributes('message')).toContain('本次配置已保留')
    expect(alert.attributes('message')).toContain('「重置密码」')
    expect(alert.attributes('message')).toContain('21999')
    expect(mocks.read).toHaveBeenCalledTimes(1)
    expect(mocks.write).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('submits an all-object condition and reports the actual TOTP rejection without inventing a missing binding', async () => {
    const button = { ...nodes[2]!, title: '修改账号', requirements: [{ group: 0, permissionId: '21512', negated: false }] }
    mocks.read.mockResolvedValue({ ...view(['menu:1', 'menu:2']), nodes: [nodes[0], nodes[1], button] })
    mocks.write.mockRejectedValue({ response: { status: 403, data: { detail: 'Recent TOTP required for atomic source predicate governance' } } })
    const wrapper = create(); await flushPromises()
    wrapper.findAllComponents(TableStub)[1]!.props('rowSelection').onSelect(button, true); await flushPromises()
    const addition = { permissionId: '21512', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":true}' }
    wrapper.findComponent({ name: 'NavigationBusinessLinks' }).vm.$emit('stage', addition); await flushPromises()
    await (wrapper.vm as unknown as { save(): Promise<void> }).save(); await flushPromises()
    expect(mocks.write).toHaveBeenCalledWith(7, expect.objectContaining({ businessConditions: [addition] }))
    const message = wrapper.findComponent({ name: 'a-alert' }).attributes('message')
    expect(message).toContain('近期本人验证')
    expect(message).not.toContain('未绑定')
    expect(wrapper.findComponent({ name: 'NavigationBusinessLinks' }).props('staged')).toEqual([addition])
    wrapper.unmount()
  })
  it('retains staged range through a same-identity permission refresh and blocks a revoked write', async () => {
    const button = { ...nodes[2]!, requirements: [{ group: 0, permissionId: '21512', negated: false }] }
    mocks.read.mockResolvedValue({ ...view(['menu:1', 'menu:2']), nodes: [nodes[0], nodes[1], button] })
    const wrapper = create(); await flushPromises()
    wrapper.findAllComponents(TableStub)[1]!.props('rowSelection').onSelect(button, true); await flushPromises()
    const addition = { permissionId: '21512', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":true}' }
    wrapper.findComponent({ name: 'NavigationBusinessLinks' }).vm.$emit('stage', addition); await flushPromises()
    session.value = { id: 1, permissionsVersion: '2' }; await flushPromises()
    expect(wrapper.findComponent({ name: 'NavigationBusinessLinks' }).props('staged')).toEqual([addition])
    expect(wrapper.findAllComponents(TableStub)[1]!.props('rowSelection').selectedRowKeys).toContain(button.key)
    await wrapper.setProps({ writable: false })
    await (wrapper.vm as unknown as { save(): Promise<void> }).save()
    expect(mocks.write).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('clears sensitive drafts when the refreshed read is forbidden', async () => {
    const button = { ...nodes[2]!, requirements: [{ group: 0, permissionId: '21512', negated: false }] }
    mocks.read.mockResolvedValue({ ...view(['menu:1', 'menu:2']), nodes: [nodes[0], nodes[1], button] })
    const wrapper = create(); await flushPromises()
    wrapper.findAllComponents(TableStub)[1]!.props('rowSelection').onSelect(button, true); await flushPromises()
    wrapper.findComponent({ name: 'NavigationBusinessLinks' }).vm.$emit('stage', { permissionId: '21512', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":true}' }); await flushPromises()
    mocks.read.mockRejectedValue({ response: { status: 403 } })
    session.value = { id: 1, permissionsVersion: 'revoked' }; await flushPromises()
    expect(wrapper.findComponent({ name: 'NavigationBusinessLinks' }).props('staged')).toEqual([])
    expect((wrapper.vm as unknown as { snapshot: unknown }).snapshot).toBeUndefined()
    await (wrapper.vm as unknown as { save(): Promise<void> }).save()
    expect(mocks.write).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('checks added parents, keeps staged conditions visible, and prunes unreferenced changes', async () => {
    const parent = { ...nodes[1]!, requirements: [{ group: 0, permissionId: '55', negated: false }] }
    mocks.read.mockResolvedValue({ ...view([]), nodes: [nodes[0], parent, nodes[2]] })
    const wrapper = create(); await flushPromises()
    const draft = wrapper.findAllComponents(TableStub)[1]!
    draft.props('rowSelection').onSelect(nodes[2], true); await flushPromises()
    const links = wrapper.findComponent({ name: 'NavigationBusinessLinks' })
    expect(links.props('node').key).toBe(parent.key)
    await (wrapper.vm as unknown as { save(): Promise<void> }).save()
    expect(mocks.write).not.toHaveBeenCalled()
    links.vm.$emit('stage', { permissionId: '55', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":false}' })
    await flushPromises()
    expect(links.props('staged')).toHaveLength(1)
    draft.props('rowSelection').onSelect(parent, false)
    mocks.confirm.mock.calls[0][0].onOk(); await flushPromises()
    expect(links.props('staged')).toEqual([])
    wrapper.unmount()
  })
  it('accepts an explicitly staged alternative group while preserving negative requirements', async () => {
    const button = { ...nodes[2]!, requirements: [{ group: 0, permissionId: '55', negated: false }, { group: 0, permissionId: '66', negated: true }, { group: 1, permissionId: '77', negated: false }] }
    mocks.permissions.mockResolvedValue(['66'])
    mocks.read.mockResolvedValue({ ...view(['menu:1', 'menu:2']), nodes: [nodes[0], nodes[1], button] })
    const wrapper = create(); await flushPromises()
    wrapper.findAllComponents(TableStub)[1]!.props('rowSelection').onSelect(button, true); await flushPromises()
    const links = wrapper.findComponent({ name: 'NavigationBusinessLinks' })
    links.vm.$emit('stage', { permissionId: '55', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":false}' }); await flushPromises()
    await (wrapper.vm as unknown as { save(): Promise<void> }).save()
    expect(mocks.write).not.toHaveBeenCalled()
    links.vm.$emit('stage', { permissionId: '77', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":false}' }); await flushPromises()
    await (wrapper.vm as unknown as { save(): Promise<void> }).save()
    expect(mocks.write).toHaveBeenCalledWith(7, expect.objectContaining({ businessConditions: expect.arrayContaining([expect.objectContaining({ permissionId: '77' })]) }))
    wrapper.unmount()
  })
  it('requires explicit selection and saves the account workbench grant', async () => {
    const home = { key: 'MENU:307', parentKey: null, title: '工作台', kind: 'MENU', path: '/', enabled: true, accountBaseline: true, requirements: [] }
    mocks.read.mockResolvedValue({ ...view([]), nodes: [home, { key: 'MENU:317', title: '个人页', kind: 'DIRECTORY', path: '/profile', enabled: true, requirements: [] }, ...nodes] })
    const wrapper = create(); await flushPromises()
    const [current, draft] = wrapper.findAllComponents(TableStub)
    expect(current!.props('rowSelection').selectedRowKeys).toEqual([])
    expect(draft!.props('rowSelection').selectedRowKeys).toEqual([])
    expect(draft!.props('rowSelection').getCheckboxProps(home).disabled).toBe(false)
    const state = (wrapper.vm.$ as any).setupState
    expect(state.changed).toBe(false)
    await state.save()
    expect(mocks.write).not.toHaveBeenCalled()
    draft!.props('rowSelection').onSelect(home, true)
    await state.save()
    expect(mocks.write).toHaveBeenCalledWith(7, expect.objectContaining({ addKeys: ['MENU:307'] }))
    wrapper.unmount()
  })
  it('keeps the complete trees aligned while the saved side remains read-only', async () => {
    const wrapper = create(); await flushPromises()
    const [current, draft] = wrapper.findAllComponents(TableStub)
    expect(current!.props('dataSource')).toEqual(draft!.props('dataSource'))
    expect(current!.props('rowSelection').getCheckboxProps().disabled).toBe(true)
    draft!.props('rowSelection').onSelect({ key: 'ui-action:1' }, true)
    await flushPromises()
    expect(current!.props('rowSelection').selectedRowKeys).toEqual([])
    expect(draft!.props('rowSelection').selectedRowKeys).toEqual(['ui-action:1', 'menu:2', 'menu:1'])
    expect(current!.props('dataSource')).toEqual(draft!.props('dataSource'))
    draft!.vm.$emit('expand', false, { key: 'menu:1' }); await flushPromises()
    expect(current!.props('expandedRowKeys')).toEqual(draft!.props('expandedRowKeys'))
    expect(current!.props('expandedRowKeys')).not.toContain('menu:1')
    wrapper.unmount()
  })
  it('renders roots whose null parent is omitted by the HTTP serializer', async () => {
    const { parentKey: _parent, ...root } = nodes[0]!
    mocks.read.mockResolvedValue({ ...view(['menu:1','menu:2']), nodes: [root, ...nodes.slice(1)] })
    const wrapper = create(); await flushPromises(); const state = (wrapper.vm.$ as any).setupState
    expect(state.tree('selected')[0].key).toBe('menu:1')
    expect(state.tree('selected')[0].children[0].key).toBe('menu:2')
    expect(state.tree('available')[0].children[0].children[0].key).toBe('ui-action:1')
    wrapper.unmount()
  })
  it('persists parent closure using an explicit versioned delta', async () => {
    const wrapper = create(); await flushPromises(); const state = (wrapper.vm.$ as any).setupState
    state.rowSelection.onSelect({ key: 'ui-action:1' }, true)
    expect(state.selected).toEqual(['ui-action:1','menu:2','menu:1'])
    await state.save()
    expect(mocks.write).toHaveBeenCalledWith(7, expect.objectContaining({ expectedRevision: '1', catalogRevision: '3', addKeys: ['ui-action:1','menu:2','menu:1'], removeKeys: [] }))
    wrapper.unmount()
  })
  it('saves batch deletion as resource-to-action intent with the full explicit parent chain', async () => {
    const batchNodes = [
      { key: 'MENU:294', title: '系统管理', kind: 'DIRECTORY', requirements: [] },
      { key: 'MENU:295', parentKey: 'MENU:294', title: '用户治理', kind: 'MENU', requirements: [] },
      { key: 'UI_ACTION:5752', parentKey: 'MENU:295', title: '平台用户', kind: 'TAB', requirements: [] },
      { key: 'UI_ACTION:5804', parentKey: 'UI_ACTION:5752', title: '批量删除', kind: 'UI_ACTION', requirements: [{ group: 0, permissionId: '21913', negated: false }] },
    ]
    mocks.read.mockResolvedValue({ ...view([]), nodes: batchNodes })
    const wrapper = create(); await flushPromises(); const state = (wrapper.vm.$ as any).setupState
    state.rowSelection.onSelect({ key: 'UI_ACTION:5804' }, true)
    expect(state.selected).toEqual(['UI_ACTION:5804', 'UI_ACTION:5752', 'MENU:295', 'MENU:294'])
    state.stageBusiness({ permissionId: '21913', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":false}' })
    await state.save()
    expect(mocks.write).toHaveBeenCalledWith(7, expect.objectContaining({
      addKeys: ['UI_ACTION:5804', 'UI_ACTION:5752', 'MENU:295', 'MENU:294'],
      businessConditions: [{ permissionId: '21913', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":false}' }],
    }))
    wrapper.unmount()
  })
  it('does not remove descendants until the impact confirmation is accepted', async () => {
    mocks.read.mockResolvedValue(view(['menu:1','menu:2','ui-action:1']))
    const wrapper = create(); await flushPromises(); const state = (wrapper.vm.$ as any).setupState
    state.rowSelection.onSelect({ key: 'menu:2' }, false)
    expect(state.selected).toHaveLength(3)
    const confirmation = mocks.confirm.mock.calls[0]![0]
    expect(confirmation.content).toContain('查看')
    confirmation.onOk()
    expect(state.selected).toEqual(['menu:1'])
    wrapper.unmount()
  })
  it('retains identical command identity on a failed save retry', async () => {
    mocks.write.mockRejectedValue(new Error('network'))
    const wrapper = create(); await flushPromises(); const state = (wrapper.vm.$ as any).setupState
    state.onCheck(null, { checked: true, node: { key: 'menu:1' } })
    await state.save(); await state.save()
    expect(mocks.write.mock.calls[0]![1].commandId).toBe(mocks.write.mock.calls[1]![1].commandId)
    wrapper.unmount()
  })
  it('ignores an old confirmation after switching roles', async () => {
    mocks.read.mockResolvedValue(view(['menu:1','menu:2','ui-action:1']))
    const wrapper = create(); await flushPromises(); const state = (wrapper.vm.$ as any).setupState
    state.onCheck(null, { checked: false, node: { key: 'menu:1' } })
    await wrapper.setProps({ roleId: 8 }); await flushPromises()
    mocks.confirm.mock.calls[0]![0].onOk()
    expect(state.selected).toHaveLength(3)
    wrapper.unmount()
  })
  it('analysis evidence: successful write followed by denied read is reported as rejected save', async () => {
    const wrapper=create(); await flushPromises(); const state=(wrapper.vm.$ as any).setupState
    state.onCheck(null,{checked:true,node:{key:'menu:1'}})
    mocks.permissions.mockRejectedValueOnce({response:{status:403,data:{detail:'readback denied'}}})
    await state.save(); await flushPromises()
    expect(mocks.write).toHaveBeenCalledTimes(1)
    expect(state.snapshot.selectedKeys).toContain('menu:1')
    expect(state.changed).toBe(false)
    expect(state.error).toContain('保存被拒绝')
    wrapper.unmount()
  })
  it('analysis evidence: re-read clears an unsaved selection before waiting for the server', async () => {
    const wrapper=create();await flushPromises();const state=(wrapper.vm.$ as any).setupState
    state.onCheck(null,{checked:true,node:{key:'menu:1'}})
    expect(state.changed).toBe(true)
    const pending=state.load()
    expect(state.selected).toEqual([])
    await pending;await flushPromises()
    expect(state.changed).toBe(false)
    expect(mocks.write).not.toHaveBeenCalled()
    wrapper.unmount()
  })

})
