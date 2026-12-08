import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, ref } from 'vue'
import { describe, it, expect, vi, beforeEach } from 'vitest'
const session = ref({ id: 1, permissionsVersion: '1' })
const mocks = vi.hoisted(() => ({ condition: vi.fn(), catalog: vi.fn(), read: vi.fn(), write: vi.fn(), permissions: vi.fn(), confirm: vi.fn() }))
vi.mock('../../api/permission', () => ({ getPermissionList: mocks.catalog }))
vi.mock('../../api/role', () => ({ getRoleNavigationGrants: mocks.read, writeRoleNavigationGrants: mocks.write, getRolePermissions: mocks.permissions, getGrantCondition: mocks.condition }))
vi.mock('ant-design-vue', () => ({ Modal: { confirm: mocks.confirm }, message: { success: vi.fn() } }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user: session }) }))
import NavigationGrantEditor from './NavigationGrantEditor.vue'
const nodes = [
  { key: 'menu:1', parentKey: null, title: '目录', kind: 'MENU', ownPermissionIds: [], independentPermissionIds: [], requirements: [] },
  { key: 'menu:2', parentKey: 'menu:1', title: '页面', kind: 'MENU', ownPermissionIds: [], independentPermissionIds: [], requirements: [] },
  { key: 'ui-action:1', parentKey: 'menu:2', title: '查看', kind: 'UI_ACTION', ownPermissionIds: [], independentPermissionIds: [], requirements: [] },
]
const view = (selectedKeys: string[]) => ({ revision: '1', catalogRevision: '3', businessRevision: 'b'.repeat(64), businessPermissionIds: [], standalonePermissionIds: ['99'], nodes, selectedKeys })
const TableStub = defineComponent({ props: ['dataSource', 'rowSelection', 'expandedRowKeys'], emits: ['expand'], template: '<div />' })
const create = () => mount(NavigationGrantEditor, { props: { roleId: 7 }, global: { stubs: { NavigationBusinessLinks: true, 'a-table': TableStub, 'a-button': true, 'a-alert': true, 'a-input-search': true } } })
describe('navigation grants editor', () => {
  it('opens the action’s read-only service declaration without selecting a grant or loading service governance', async () => {
    const action = { ...nodes[2]!, parentKey: null, title: '生成测试数据', workloadDependencies: [
      { executionPoint: 'demo.usage.native.platform.generate.commit', workloadCode: 'demo-generator', displayName: '测试数据生成服务', phase: 'SUBMIT' },
    ] }
    mocks.read.mockResolvedValue({ ...view([]), nodes: [action, { ...nodes[1]!, parentKey: null, title: '读取结果' }] })
    const wrapper = mount(NavigationGrantEditor, { props: { roleId: 7, writable: false }, global: { stubs: {
      NavigationBusinessLinks: true, 'a-alert': true, 'a-input-search': true,
      'a-table': { props: ['dataSource'], template: '<div><div v-for="record in dataSource" class="action-row"><slot name="bodyCell" :column="{key: \'title\'}" :record="record" /></div></div>' },
      'a-popover': { data: () => ({ open: false }), template: '<div><span @click="open = !open"><slot /></span><slot v-if="open" name="content" /></div>' },
      'a-button': { template: '<button><slot /></button>' },
    } } })
    await flushPromises()
    const row = wrapper.findAll('.action-row').find(item => item.text().includes('生成测试数据'))!
    await row.get('button[aria-label="查看生成测试数据的后台服务依赖"]').trigger('click')
    expect(row.get('[aria-label="后台服务依赖"]').text()).toContain('测试数据生成服务（demo-generator）')
    expect(row.text()).toContain('提交任务时')
    expect(row.find('input,select').exists()).toBe(false)
    expect(wrapper.findAll('.action-row').find(item => item.text().includes('读取结果'))!.find('button').exists()).toBe(false)
    expect(mocks.read).toHaveBeenCalledTimes(1)
    expect(mocks.condition).not.toHaveBeenCalled()
    expect(mocks.write).not.toHaveBeenCalled()
    mocks.read.mockResolvedValue({ ...view([]), nodes: [{ ...action, workloadDependencies: [] }] })
    session.value = { id: 1, permissionsVersion: 'updated-services' }
    await flushPromises()
    expect(wrapper.text()).not.toContain('后台服务依赖')
    wrapper.unmount()
  })
  it('allows repeated alternating expand and collapse clicks from the single shared toolbar', async () => {
    mocks.read.mockResolvedValue(view([])); mocks.permissions.mockResolvedValue([])
    const wrapper = mount(NavigationGrantEditor, { props: { roleId: 7 }, global: { stubs: {
      NavigationBusinessLinks: true, 'a-table': TableStub, 'a-alert': true, 'a-input-search': true,
      'a-tooltip': { template: '<span><slot /></span>' },
      'a-button': { template: '<button><slot name="icon" /><slot /></button>' },
    } } })
    await flushPromises()
    const source = wrapper.findAllComponents(TableStub)[0]!.props('dataSource')
    for (let index = 0; index < 8; index++) {
      const label = index % 2 === 0 ? '全部收起' : '全部展开'
      const buttons = wrapper.findAll(`button[aria-label="${label}"]`)
      expect(buttons).toHaveLength(1)
      await buttons[0]!.trigger('click')
      expect(wrapper.findAll(`button[aria-label="${index % 2 === 0 ? '全部展开' : '全部收起'}"]`)).toHaveLength(1)
      await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))
      await flushPromises()
      const tables = wrapper.findAllComponents(TableStub)
      expect(tables[0]!.props('dataSource')).toBe(source)
      expect(tables[1]!.props('dataSource')).toBe(source)
      expect(tables[0]!.props('expandedRowKeys')).toEqual(index % 2 === 0 ? [] : ['menu:1', 'menu:2'])
      expect(tables[1]!.props('expandedRowKeys')).toEqual(tables[0]!.props('expandedRowKeys'))
    }
    await wrapper.get('button[aria-label="全部收起"]').trigger('click')
    await wrapper.get('button[aria-label="全部展开"]').trigger('click')
    await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))
    await flushPromises()
    expect(wrapper.findAllComponents(TableStub)[0]!.props('expandedRowKeys')).toEqual(['menu:1', 'menu:2'])
    expect(mocks.write).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  beforeEach(() => { vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} }); vi.clearAllMocks(); mocks.catalog.mockResolvedValue([]); mocks.condition.mockResolvedValue({ revision: 'ABSENT', conditionDocument: null, resourceType: 'test', attributes: [] }); mocks.read.mockResolvedValue(view([])); mocks.permissions.mockResolvedValue([]); mocks.write.mockImplementation(async (_id, command) => view(command.addKeys)) })
  it('preserves rejected selections and identifies their business requirements without granting them', async () => {
    const button = { ...nodes[2]!, title: '重置密码', ownPermissionIds: ['21999'], independentPermissionIds: [], requirements: [{ group: 0, permissionId: '21999', negated: false }] }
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
  it('preserves an all-object draft on policy refusal without inferring a TOTP challenge from legacy text', async () => {
    const button = { ...nodes[2]!, title: '修改账号', ownPermissionIds: ['21512'], independentPermissionIds: [], requirements: [{ group: 0, permissionId: '21512', negated: false }] }
    mocks.read.mockResolvedValue({ ...view(['menu:1', 'menu:2']), nodes: [nodes[0], nodes[1], button] })
    mocks.write.mockRejectedValue({ response: { status: 403, data: { detail: 'Recent TOTP required for atomic source predicate governance' } } })
    const wrapper = create(); await flushPromises()
    wrapper.findAllComponents(TableStub)[1]!.props('rowSelection').onSelect(button, true); await flushPromises()
    const addition = { permissionId: '21512', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":true}' }
    wrapper.findComponent({ name: 'NavigationBusinessLinks' }).vm.$emit('stage', addition); await flushPromises()
    await (wrapper.vm as unknown as { save(): Promise<void> }).save(); await flushPromises()
    expect(mocks.write).toHaveBeenCalledWith(7, expect.objectContaining({ businessConditions: [addition] }))
    const message = wrapper.findComponent({ name: 'a-alert' }).attributes('message')
    expect(message).toContain('保存被拒绝')
    expect(message).not.toContain('请完成两步验证')
    expect(message).not.toContain('未绑定')
    expect(wrapper.findComponent({ name: 'NavigationBusinessLinks' }).props('staged')).toEqual([addition])
    wrapper.unmount()
  })
  it('retains navigation selections and range on structured step-up and retries only after another manual save', async () => {
    const button = { ...nodes[2]!, title: '编辑资源', ownPermissionIds: ['21512'], independentPermissionIds: [], requirements: [{ group: 0, permissionId: '21512', negated: false }] }
    mocks.read.mockResolvedValue({ ...view(['menu:1', 'menu:2']), nodes: [nodes[0], nodes[1], button] })
    mocks.write.mockRejectedValueOnce({ response: { status: 428, data: { code: 'OPERATION_VERIFICATION_REQUIRED', action: 'access:grant-condition:write' } } })
    const wrapper = create(); await flushPromises()
    wrapper.findAllComponents(TableStub)[1]!.props('rowSelection').onSelect(button, true); await flushPromises()
    const addition = { permissionId: '21512', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":true}' }
    wrapper.findComponent({ name: 'NavigationBusinessLinks' }).vm.$emit('stage', addition); await flushPromises()
    await (wrapper.vm as unknown as { save(): Promise<void> }).save(); await flushPromises()
    const firstCommand = mocks.write.mock.calls[0]![1]
    expect(wrapper.findComponent({ name: 'a-alert' }).attributes('message')).toContain('再次手动保存')
    expect(wrapper.findComponent({ name: 'NavigationBusinessLinks' }).props('staged')).toEqual([addition])
    expect(wrapper.findAllComponents(TableStub)[1]!.props('rowSelection').selectedRowKeys).toContain(button.key)
    window.dispatchEvent(new CustomEvent('tiny:operation-verification-completed')); await flushPromises()
    expect(mocks.write).toHaveBeenCalledTimes(1)
    expect(mocks.read).toHaveBeenCalledTimes(1)
    await (wrapper.vm as unknown as { save(): Promise<void> }).save(); await flushPromises()
    expect(mocks.write).toHaveBeenCalledTimes(2)
    expect(mocks.write.mock.calls[1]![1]).toEqual(firstCommand)
    expect(wrapper.findComponent({ name: 'NavigationBusinessLinks' }).props('staged')).toEqual([])
    wrapper.unmount()
  })
  it('retains staged range through a same-identity permission refresh and blocks a revoked write', async () => {
    const button = { ...nodes[2]!, ownPermissionIds: ['21512'], independentPermissionIds: [], requirements: [{ group: 0, permissionId: '21512', negated: false }] }
    mocks.read.mockResolvedValue({ ...view(['menu:1', 'menu:2']), nodes: [nodes[0], nodes[1], button] })
    const wrapper = mount(NavigationGrantEditor, { props: { roleId: 7 }, global: { stubs: {
      NavigationBusinessLinks: true, 'a-table': TableStub, 'a-input-search': true,
      'a-alert': { template: '<div><slot name="action" /></div>' },
      'a-button': { template: '<button><slot /></button>' },
    } } }); await flushPromises()
    wrapper.findAllComponents(TableStub)[1]!.props('rowSelection').onSelect(button, true); await flushPromises()
    const addition = { permissionId: '21512', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":true}' }
    wrapper.findComponent({ name: 'NavigationBusinessLinks' }).vm.$emit('stage', addition); await flushPromises()
    mocks.read.mockRejectedValueOnce({ response: { status: 503 } })
    session.value = { id: 1, permissionsVersion: '2' }; await flushPromises()
    await (wrapper.vm as unknown as { save(): Promise<void> }).save()
    expect(mocks.write).not.toHaveBeenCalled()
    await wrapper.findAll('button').find(button => button.text() === '重试授权复核')!.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('button').some(button => button.text() === '重试授权复核')).toBe(false)
    expect(wrapper.findComponent({ name: 'NavigationBusinessLinks' }).props('staged')).toEqual([addition])
    expect(wrapper.findAllComponents(TableStub)[1]!.props('rowSelection').selectedRowKeys).toContain(button.key)
    await wrapper.setProps({ writable: false })
    await (wrapper.vm as unknown as { save(): Promise<void> }).save()
    expect(mocks.write).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('clears sensitive drafts on a denial while the other refresh is pending', async () => {
    const button = { ...nodes[2]!, ownPermissionIds: ['21512'], independentPermissionIds: [], requirements: [{ group: 0, permissionId: '21512', negated: false }] }
    mocks.read.mockResolvedValue({ ...view(['menu:1', 'menu:2']), nodes: [nodes[0], nodes[1], button] })
    const wrapper = create(); await flushPromises()
    wrapper.findAllComponents(TableStub)[1]!.props('rowSelection').onSelect(button, true); await flushPromises()
    wrapper.findComponent({ name: 'NavigationBusinessLinks' }).vm.$emit('stage', { permissionId: '21512', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":true}' }); await flushPromises()
    let failSlowRead!: (reason: unknown) => void
    mocks.read.mockReturnValueOnce(new Promise((_, reject) => { failSlowRead = reject }))
    mocks.permissions.mockRejectedValueOnce({ response: { status: 403 } })
    session.value = { id: 1, permissionsVersion: 'revoked' }; await flushPromises()
    expect(wrapper.findComponent({ name: 'NavigationBusinessLinks' }).props('staged')).toEqual([])
    expect((wrapper.vm as unknown as { snapshot: unknown }).snapshot).toBeUndefined()
    failSlowRead({ response: { status: 503 } }); await flushPromises()
    expect((wrapper.vm as unknown as { snapshot: unknown }).snapshot).toBeUndefined()
    await (wrapper.vm as unknown as { save(): Promise<void> }).save()
    expect(mocks.write).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('checks added parents, keeps staged conditions visible, and prunes unreferenced changes', async () => {
    const parent = { ...nodes[1]!, ownPermissionIds: ['55'], independentPermissionIds: [], requirements: [{ group: 0, permissionId: '55', negated: false }] }
    mocks.read.mockResolvedValue({ ...view([]), nodes: [nodes[0], parent, nodes[2]] })
    const wrapper = create(); await flushPromises()
    const draft = wrapper.findAllComponents(TableStub)[1]!
    draft.props('rowSelection').onSelect(nodes[2], true); await flushPromises()
    const links = wrapper.findComponent({ name: 'NavigationBusinessLinks' })
    expect(links.props('node')).toBeUndefined()
    expect(mocks.condition).toHaveBeenCalledWith(7, '55', true)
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
    const button = { ...nodes[2]!, ownPermissionIds: ['55', '77'], independentPermissionIds: [], requirements: [{ group: 0, permissionId: '55', negated: false }, { group: 0, permissionId: '66', negated: true }, { group: 1, permissionId: '77', negated: false }] }
    mocks.permissions.mockResolvedValue(['66'])
    mocks.read.mockResolvedValue({ ...view(['menu:1', 'menu:2']), businessPermissionIds: ['66'], nodes: [nodes[0], nodes[1], button] })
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
    const home = { key: 'MENU:307', parentKey: null, title: '工作台', kind: 'MENU', path: '/', enabled: true, accountBaseline: true, ownPermissionIds: [], independentPermissionIds: [], requirements: [] }
    mocks.read.mockResolvedValue({ ...view([]), nodes: [home, { key: 'MENU:317', title: '个人页', kind: 'DIRECTORY', path: '/profile', enabled: true, ownPermissionIds: [], independentPermissionIds: [], requirements: [] }, ...nodes] })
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
      { key: 'MENU:294', title: '系统管理', kind: 'DIRECTORY', ownPermissionIds: [], independentPermissionIds: [], requirements: [] },
      { key: 'MENU:295', parentKey: 'MENU:294', title: '用户治理', kind: 'MENU', ownPermissionIds: [], independentPermissionIds: [], requirements: [] },
      { key: 'UI_ACTION:5752', parentKey: 'MENU:295', title: '平台用户', kind: 'TAB', ownPermissionIds: [], independentPermissionIds: [], requirements: [] },
      { key: 'UI_ACTION:5804', parentKey: 'UI_ACTION:5752', title: '批量删除', kind: 'UI_ACTION', ownPermissionIds: ['21913'], independentPermissionIds: [], requirements: [{ group: 0, permissionId: '21913', negated: false }] },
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
  it('keeps drafts locked when a successful recheck returns a different version', async () => {
    const wrapper = create()
    await flushPromises()
    const state = (wrapper.vm.$ as any).setupState
    state.onCheck(null, { checked: true, node: { key: 'menu:1' } })
    mocks.read.mockResolvedValueOnce({ ...view([]), businessRevision: 'c'.repeat(64) })
    session.value = { id: 1, permissionsVersion: 'recheck-drift' }
    await flushPromises()
    expect(state.selected).toEqual(['menu:1'])
    expect(state.snapshot.businessRevision).toBe('b'.repeat(64))
    expect(state.saveReady).toBe(false)
    await state.save()
    expect(mocks.write).not.toHaveBeenCalled()
    wrapper.unmount()
  })
  it('does not install a save response from before an authorization refresh', async () => {
    let complete!: (response: ReturnType<typeof view>) => void
    mocks.write.mockReturnValueOnce(new Promise(resolve => { complete = resolve }))
    const wrapper = create()
    await flushPromises()
    const state = (wrapper.vm.$ as any).setupState
    state.onCheck(null, { checked: true, node: { key: 'menu:1' } })
    const pending = state.save()
    await flushPromises()
    expect(mocks.write).toHaveBeenCalledTimes(1)
    session.value = { id: 1, permissionsVersion: 'save-race' }
    await flushPromises()
    complete({ ...view(['menu:1']), revision: '99' })
    await pending
    expect(state.snapshot.revision).not.toBe('99')
    expect(state.selected).toEqual(['menu:1'])
    expect(state.saveReady).toBe(false)
    await state.save()
    expect(mocks.write).toHaveBeenCalledTimes(1)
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
  it('stages explicit business revocation together with the entry while retaining independent view', async () => {
    const edit = { ...nodes[2]!, title: '编辑', ownPermissionIds: ['5'], independentPermissionIds: ['6'], requirements: [{ group: 0, permissionId: '5', negated: false }, { group: 0, permissionId: '6', negated: false }] }
    const viewNode = { ...nodes[2]!, key: 'ui-action:2', title: '独立查看', ownPermissionIds: ['6'], independentPermissionIds: [], requirements: [{ group: 0, permissionId: '6', negated: false }] }
    mocks.read.mockResolvedValue({ ...view(['menu:1','menu:2',edit.key,viewNode.key]), businessPermissionIds: ['5','6'], nodes: [nodes[0],nodes[1],edit,viewNode] })
    mocks.permissions.mockResolvedValue(['5','6'])
    mocks.catalog.mockResolvedValue([{ id: '5', permissionName: '编辑', permissionCode: 'object:edit' }, { id: '6', permissionName: '查看', permissionCode: 'object:read' }])
    const wrapper = create(); await flushPromises()
    const vm = wrapper.vm as unknown as { openRevoke(key: string): Promise<void>; revokeIds: string[]; stageRevoke(): void; save(): Promise<void> }
    await vm.openRevoke(edit.key); await flushPromises()
    expect((wrapper.vm.$ as any).setupState.revokeOptions.map((row: {value:string})=>row.value)).toEqual(['5'])
    vm.revokeIds = ['5']; vm.stageRevoke(); await flushPromises()
    expect(mocks.write).not.toHaveBeenCalled()
    expect(wrapper.findAllComponents(TableStub)[1]!.props('rowSelection').selectedRowKeys).toContain(viewNode.key)
    await vm.save(); await flushPromises()
    expect(mocks.write).toHaveBeenCalledWith(7, expect.objectContaining({ removeKeys: [edit.key], removeBusinessPermissionIds: ['5'] }))
    expect(mocks.write.mock.calls[0]![1].removeBusinessPermissionIds).not.toContain('6')
    wrapper.unmount()
  })
  it('requires an independent prerequisite to be explicitly configured and never copies the function range into it', async () => {
    const edit = { ...nodes[2]!, title: '编辑', ownPermissionIds: ['5'], independentPermissionIds: ['6'], requirements: [{ group: 0, permissionId: '5', negated: false }, { group: 0, permissionId: '6', negated: false }] }
    mocks.read.mockResolvedValue({ ...view(['menu:1','menu:2']), nodes: [nodes[0],nodes[1],edit] })
    mocks.condition.mockImplementation(async (_role,id)=>({ revision:'ABSENT',conditionDocument:null,resourceType:id==='5'?'order':'reference',attributes:[] }))
    const wrapper=create();await flushPromises();const state=(wrapper.vm.$ as any).setupState
    wrapper.findAllComponents(TableStub)[1]!.props('rowSelection').onSelect(edit,true);await flushPromises()
    expect(wrapper.findComponent({name:'NavigationBusinessLinks'}).props('node')).toEqual(edit)
    expect(mocks.condition).not.toHaveBeenCalled()
    wrapper.findComponent({name:'NavigationBusinessLinks'}).vm.$emit('scopeGroup',{nodeKey:edit.key,group:0});await flushPromises()
    expect(state.activeSharedScope.permissionIds).toEqual(['5']);expect(mocks.condition).not.toHaveBeenCalledWith(7, '6', true)
    state.updateSharedScope('{"kind":"constant","value":false}');await flushPromises()
    expect(state.businessConditions.map((row:{permissionId:string})=>row.permissionId)).toEqual(['5'])
    await state.save();expect(mocks.write).not.toHaveBeenCalled();expect(state.selected).toContain(edit.key)
    wrapper.findComponent({name:'NavigationBusinessLinks'}).vm.$emit('prerequisite','6');await flushPromises()
    state.updateScope('6','{"kind":"constant","value":false}');await state.save();await flushPromises()
    expect(mocks.write).toHaveBeenCalledWith(7,expect.objectContaining({businessConditions:expect.arrayContaining([expect.objectContaining({permissionId:'5'}),expect.objectContaining({permissionId:'6'})]),sharedScopes:[]}))
    wrapper.unmount()
  })
  it('presents one data-range choice for different buttons sharing the same business action', async () => {
    const edit = { ...nodes[2]!, title:'订单编辑', ownPermissionIds:['5'], independentPermissionIds:[],requirements:[{group:0,permissionId:'5',negated:false}] }
    const other = { ...edit, key:'ui-action:2', title:'参照内编辑' }
    mocks.read.mockResolvedValue({...view(['menu:1','menu:2',edit.key,other.key]),nodes:[nodes[0],nodes[1],edit,other]})
    const wrapper=create();await flushPromises();const state=(wrapper.vm.$ as any).setupState
    const options=state.dataScopeOptions.filter((row:{value:string})=>row.value.startsWith('function:'))
    expect(options).toHaveLength(1);expect(options[0].label).toContain('订单编辑');expect(options[0].label).toContain('参照内编辑')
    await state.openSharedScope({nodeKey:edit.key,group:0});state.updateSharedScope('{"kind":"constant","value":false}')
    await state.openSharedScope({nodeKey:other.key,group:0});await flushPromises()
    expect(mocks.condition).toHaveBeenCalledTimes(1);expect(state.businessConditions).toHaveLength(1)
    wrapper.unmount()
  })
  it('checkbox removal only hides the entry and does not infer business revocation', async () => {
    mocks.read.mockResolvedValue(view(['menu:1','menu:2','ui-action:1']))
    const wrapper = create(); await flushPromises()
    wrapper.findAllComponents(TableStub)[1]!.props('rowSelection').onSelect(nodes[2], false)
    await (wrapper.vm as unknown as { save(): Promise<void> }).save(); await flushPromises()
    expect(mocks.write).toHaveBeenCalledWith(7, expect.not.objectContaining({ removeBusinessPermissionIds: expect.anything() }))
    wrapper.unmount()
  })

  it('loads an explicit fixed parent prerequisite without asking for a second data range', async () => {
    const fixed = '{"kind":"equal","attribute":{"namespace":"RESOURCE","name":"id"},"expected":{"kind":"text","value":"dataset"}}'
    const page = { ...nodes[1]!, ownPermissionIds: ['6'], independentPermissionIds: [], requirements: [{ group: 1, permissionId: '6', negated: false, fixedGrantCondition: fixed }] }
    const edit = { ...nodes[2]!, title: '编辑', ownPermissionIds: ['5'], independentPermissionIds: [], requirements: [{ group: 0, permissionId: '5', negated: false }] }
    mocks.read.mockResolvedValue({ ...view([]), nodes: [nodes[0],page,edit] })
    mocks.condition.mockResolvedValue({ revision: 'ABSENT', conditionDocument: null, resourceType: 'test', attributes: [] })
    const wrapper = create(); await flushPromises()
    wrapper.findAllComponents(TableStub)[1]!.props('rowSelection').onSelect(edit, true)
    await flushPromises()
    expect(mocks.condition).toHaveBeenCalledWith(7, '6', true)
    const drawer = wrapper.findComponent({ name: 'NavigationBusinessLinks' })
    expect(drawer.props('node')).toBeUndefined()
    expect(mocks.condition).toHaveBeenCalledWith(7, '5', true)
    expect(drawer.props('staged')).toEqual([{ permissionId: '6', expectedRevision: 'ABSENT', conditionDocument: fixed }])
    drawer.vm.$emit('stage', { permissionId: '5', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":false}' })
    await (wrapper.vm as unknown as { save(): Promise<void> }).save(); await flushPromises()
    expect(mocks.write).toHaveBeenCalledWith(7, expect.objectContaining({ businessConditions: [
      { permissionId: '6', expectedRevision: 'ABSENT', conditionDocument: fixed },
      { permissionId: '5', expectedRevision: 'ABSENT', conditionDocument: '{"kind":"constant","value":false}' },
    ] }))
    wrapper.unmount()
  })
  it('never replaces existing source conditions with a fixed prerequisite template', async () => {
    const page = { ...nodes[1]!, ownPermissionIds: ['6'], independentPermissionIds: [], requirements: [{ group: 1, permissionId: '6', negated: false, fixedGrantCondition: '{"kind":"constant","value":true}' }] }
    mocks.read.mockResolvedValue({ ...view([]), nodes: [nodes[0],page,nodes[2]] })
    mocks.condition.mockResolvedValue({ revision: '9', conditionDocument: '{"kind":"constant","value":false}' })
    const wrapper = create(); await flushPromises()
    wrapper.findAllComponents(TableStub)[1]!.props('rowSelection').onSelect(nodes[2], true)
    await flushPromises()
    expect(wrapper.findComponent({ name: 'NavigationBusinessLinks' }).props('staged')).toEqual([])
    expect(mocks.write).not.toHaveBeenCalled()
    wrapper.unmount()
  })

})


describe('shared authorization draft', () => {
  beforeEach(() => { vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} }); vi.clearAllMocks(); mocks.catalog.mockResolvedValue([{ id: 99, permissionName: '后台生成', permissionCode: 'demo:generate', enabled: true }]); mocks.read.mockResolvedValue({ ...view([]), businessPermissionIds: ['99'] }); mocks.condition.mockResolvedValue({ roleId: '7', permissionId: '99', revision: '1', conditionDocument: null, attributes: [] }); mocks.write.mockImplementation(async (_id, command) => ({ ...view(command.addKeys), businessPermissionIds: ['99'] })) })
  it('retains invalid and conflicting range drafts and never submits the previous valid value', async () => {
    const wrapper = create(); await flushPromises(); const state = (wrapper.vm.$ as any).setupState
    await state.openScope('99'); await flushPromises()
    state.updateScope('99', '{"kind":"constant","value":false}')
    state.updateScope('99', '')
    await state.save(); expect(mocks.write).not.toHaveBeenCalled(); expect(state.changed).toBe(true)
    state.updateScope('99', '{"kind":"constant","value":false}')
    mocks.write.mockRejectedValue({ response: { status: 409, data: { code: 'ROLE_AUTHORIZATION_VERSION_CONFLICT' } } })
    await state.save(); expect(state.scopeDrafts['99']).toContain('false'); expect(state.businessConditions).toHaveLength(1)
    expect(state.saveReady).toBe(false)
    await state.save(); expect(mocks.write).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })
  it('keeps the same draft after second-factor challenge and only saves again on manual request', async () => {
    const wrapper = create(); await flushPromises(); const state = (wrapper.vm.$ as any).setupState
    await state.openScope('99'); await flushPromises(); state.updateScope('99', '{"kind":"constant","value":false}')
    mocks.write.mockRejectedValueOnce({ response: { status: 428, data: { code: 'OPERATION_VERIFICATION_REQUIRED', action: 'access:role:permissions:change' } } })
    await state.save(); await flushPromises()
    expect(mocks.write).toHaveBeenCalledTimes(1); expect(state.businessConditions).toHaveLength(1)
    await state.save(); expect(mocks.write).toHaveBeenCalledTimes(2); wrapper.unmount()
  })
  it('requires explicit field selection and saves field rules in the same business addition', async () => {
    mocks.condition.mockResolvedValue({ roleId: '7', permissionId: '99', revision: '1', conditionDocument: null, attributes: [], readableFields: ['title', 'amount'], writableFields: ['title'] })
    const wrapper = create(); await flushPromises(); const state = (wrapper.vm.$ as any).setupState
    await state.openScope('99'); await flushPromises(); state.updateScope('99', '{"kind":"constant","value":false}')
    await state.save(); expect(mocks.write).not.toHaveBeenCalled()
    state.updateFields('99', 'readable', ['title'])
    state.updateFields('99', 'writable', [])
    await state.save()
    expect(mocks.write.mock.calls[0]![1].businessConditions[0].fieldRulesDocument).toBe('{"readable":["title"],"writable":[]}')
    wrapper.unmount()
  })

})
