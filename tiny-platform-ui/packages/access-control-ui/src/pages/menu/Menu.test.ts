import { mount } from '@vue/test-utils'
import { Table } from 'ant-design-vue'
import { defineComponent, nextTick } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const apiMocks = vi.hoisted(() => ({
  menuList: vi.fn(),
  menuTreeAll:vi.fn(),
  getMenuForEdit:vi.fn(),
  getMenuDetail:vi.fn(),
  getMenusByParentId: vi.fn(),
  getRuntimeUiActions: vi.fn(),
  actionVisible: vi.fn((key: string) => ['edit','create','delete'].includes(key)),
}))

const authMocks = vi.hoisted(() => ({
  authUser: { value: null as Record<string, unknown> | null },
}))

vi.mock('../../composables/useUiActionProjection', () => ({ useUiActionProjection: () => ({ visible: apiMocks.actionVisible }) }))

vi.mock('@tiny-platform/access-control-ui/api/menu', () => ({
  menuList: apiMocks.menuList,
  menuTree: vi.fn(),
  menuTreeAll: apiMocks.menuTreeAll,
  getMenuForEdit: apiMocks.getMenuForEdit,
  getMenuDetail: apiMocks.getMenuDetail,
  createMenu: vi.fn(),
  updateMenu: vi.fn(),
  deleteMenu: vi.fn(),
  batchDeleteMenus: vi.fn(),
  getMenusByParentId: apiMocks.getMenusByParentId,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/debounce', () => ({
  useThrottle: (fn: (...args: unknown[]) => unknown) => fn,
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: authMocks.authUser,
    isAuthenticated: { value: true },
    login: vi.fn(),
    logout: vi.fn(),
    getAccessToken: vi.fn(),
    fetchWithAuth: vi.fn(),
  }),
  initPromise: Promise.resolve(),
}))

vi.mock('@tiny-platform/access-control-ui/api/resource', () => ({
  getRuntimeUiActions: apiMocks.getRuntimeUiActions,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/logger', () => {
  const logger = {
    debug: vi.fn(),
    info: vi.fn(),
    warn: vi.fn(),
    error: vi.fn(),
    log: vi.fn(),
    group: vi.fn(),
    groupEnd: vi.fn(),
    table: vi.fn(),
  }
  return {
    logger,
    persistentLogger: logger,
    default: logger,
  }
})

const PassThrough = defineComponent({
  template: '<div><slot /></div>',
})

const TableStub = defineComponent({
  name: 'TableStub',
  props: [
    'dataSource',
    'columns',
    'scroll',
    'indentSize',
    'childrenColumnName',
    'expandIconColumnIndex',
    'expandIcon',
    'rowExpandable',
    'expandedRowKeys',
    'onExpand',
    'onExpandedRowsChange',
  ],
  template: `
    <div class="menu-table-stub ant-table">
      <div class="ant-table-header"></div>
      <table>
        <thead class="ant-table-thead">
          <tr><th>标题</th></tr>
        </thead>
        <tbody class="ant-table-tbody">
          <tr v-for="record in (dataSource || [])" :key="record.id">
            <td>{{ record.title || record.name || record.id }}</td>
          </tr>
        </tbody>
      </table>
      <div v-if="!(dataSource || []).length" class="ant-table-placeholder"></div>
    </div>
  `,
})

const globalStubs = {
  'a-table': TableStub,
  'a-form': PassThrough,
  'a-form-item': PassThrough,
  'a-input': PassThrough,
  'a-select': PassThrough,
  'a-select-option': PassThrough,
  'a-button': PassThrough,
  'a-tooltip': PassThrough,
  'a-popover': PassThrough,
  'a-checkbox': PassThrough,
  'a-tag': PassThrough,
  'a-modal': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
  'a-drawer': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
  VueDraggable: PassThrough,
  PlusOutlined: PassThrough,
  MinusOutlined: PassThrough,
  ReloadOutlined: PassThrough,
  EditOutlined: PassThrough,
  DeleteOutlined: PassThrough,
  SettingOutlined: PassThrough,
  HolderOutlined: PassThrough,
}

function firstItem<T>(items: T[] | undefined, label = 'item'): T {
  if (!items || items.length === 0) {
    throw new Error(`Expected at least one ${label}`)
  }
  return items[0]!
}

import { ACTIVE_SCOPE_CHANGED_EVENT } from '@tiny-platform/ui-infrastructure/utils/activeScopeEvents'
import Menu from '@tiny-platform/access-control-ui/pages/menu/Menu.vue'

function createSessionPrincipal(authorities: string[]) {
  return { authorities, userId: 7, activeScopeType: 'TENANT', activeTenantId: 21, activeScopeId: 21, permissionsVersion: 'v1' }
}

async function flushPromises() {
  for (let index = 0; index < 6; index += 1) {
    await Promise.resolve()
    await nextTick()
  }
}

describe('Menu.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    apiMocks.menuList.mockResolvedValue([
      { id: 1, name: 'sys', title: '系统', type: 0, parentId: null, enabled: true },
    ])
    apiMocks.getMenusByParentId.mockResolvedValue([])
    apiMocks.getRuntimeUiActions.mockResolvedValue([])
    authMocks.authUser.value = {
      ...createSessionPrincipal(['access:menu:list','access:menu:view']),
    }
    window.history.replaceState({}, '', '/system/menu')
  })

  it('shows module ownership beside the resource name on the unfiltered first render', async () => {
    const module = { code: 'tenant-user-management', name: '租户用户管理', reference: false }
    apiMocks.menuList.mockResolvedValue([
      { id: 1, name: 'folder', title: '系统管理', type: 0 },
      { id: 2, name: 'native', title: '用户管理', type: 1, functionModule: module },
      { id: 3, name: 'bridge', title: '租户用户代管', type: 1, presentation: 'TAB', functionModule: { ...module, reference: true } },
      { id: 4, name: 'plain', title: '其他页面', type: 1 },
      { id: 5, name: 'ancestor', title: '层级', type: 0, projectionKind: 'STRUCTURAL_ANCESTOR' },
      { id: 6, name: 'tab', title: '管理页签', type: 1, presentation: 'TAB', contentPage: { title: '角色管理' } },
    ])
    const grid = defineComponent({
      props: ['columns', 'dataSource', 'scroll'],
      template: `<table><thead><tr><th v-for="c in columns" :key="c.dataIndex">{{c.title}}</th></tr></thead>
        <tbody><tr v-for="r in dataSource" :key="r.id" :data-id="r.id">
          <td v-for="c in columns.filter(c => ['title','entryType','functionModule'].includes(c.dataIndex))" :key="c.dataIndex">
            <slot name="bodyCell" :column="c" :record="r" />
          </td>
        </tr></tbody></table>`,
    })
    const wrapper = mount(Menu, { global: { stubs: { ...globalStubs, 'a-table': grid } } })
    await flushPromises()
    const titles = wrapper.findAll('th').map(cell => cell.text())
    expect(titles.slice(titles.indexOf('资源名称'), titles.indexOf('资源名称') + 3)).toEqual(['资源名称', '入口类型', '所属功能'])
    const values = (id: number) => wrapper.get(`[data-id="${id}"]`).findAll('td').map(cell => cell.text())
    expect(values(1)).toEqual(['系统管理', '目录', '—'])
    expect(values(2)).toEqual(['用户管理', '独立页面', '租户用户管理'])
    expect(values(3)).toEqual(['租户用户代管', '路由页签 · 引用功能', '租户用户管理'])
    expect(values(4)).toEqual(['其他页面', '独立页面', '—'])
    expect(values(5)).toEqual(['层级', '仅展示层级', '—'])
    expect(values(6)[1]).toMatch(/路由页签 · 引用页面\s*角色管理/)
    expect(titles).not.toContain('资源类型')
    expect(titles).not.toContain('呈现方式')
    expect(wrapper.getComponent(grid).props('scroll')).toEqual({ x: 'max-content' })
    wrapper.unmount()
  })

  it('should display menu list title and load data on mount', async () => {
    const wrapper = mount(Menu, {
      global: {
        stubs: globalStubs,
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('菜单列表')
    expect(apiMocks.menuList).toHaveBeenCalled()
    const firstCallParams = apiMocks.menuList.mock.calls[0]?.[0] as Record<string, unknown>
    expect(firstCallParams).toBeTruthy()
    expect(firstCallParams).not.toHaveProperty('permission')
  })

  it('should refetch menu list when active scope changes', async () => {
    const wrapper = mount(Menu, {
      global: {
        stubs: globalStubs,
      },
    })
    await flushPromises()
    const callsAfterMount = apiMocks.menuList.mock.calls.length
    expect(callsAfterMount).toBeGreaterThanOrEqual(1)
    window.dispatchEvent(new CustomEvent(ACTIVE_SCOPE_CHANGED_EVENT))
    await flushPromises()
    expect(apiMocks.menuList.mock.calls.length).toBeGreaterThan(callsAfterMount)
    wrapper.unmount()
  })

  it('should not request menu list without menu management authority', async () => {
    authMocks.authUser.value = {
      ...createSessionPrincipal(['ROLE_USER']),
    }

    const wrapper = mount(Menu, {
      global: {
        stubs: globalStubs,
      },
    })
    await flushPromises()

    expect(apiMocks.menuList).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('菜单管理需要额外授权')
  })

  it('does not accept old menu authorities or call legacy UI action projection', async () => {
    apiMocks.getRuntimeUiActions.mockResolvedValue([])
    authMocks.authUser.value = {
      ...createSessionPrincipal([
        'system:menu:list',
        'system:menu:create',
        'system:menu:edit',
        'system:menu:delete',
        'system:menu:batch-delete',
      ]),
    }

    const wrapper = mount(Menu, {
      global: {
        stubs: globalStubs,
      },
    })
    await flushPromises()

    expect(apiMocks.getRuntimeUiActions).not.toHaveBeenCalled()
    expect(wrapper.text()).not.toContain('新建菜单')
    expect(wrapper.text()).not.toContain('批量删除')
    expect(wrapper.text()).not.toContain('编辑')
    expect(wrapper.text()).not.toContain('删除')
  })

  it('should not force vertical table scroll for small datasets', async () => {
    apiMocks.menuList.mockResolvedValue(
      Array.from({ length: 5 }, (_, index) => ({
        id: index + 1,
        name: `menu-${index + 1}`,
        title: `菜单${index + 1}`,
        type: 1,
        parentId: null,
        enabled: true,
      })),
    )

    const wrapper = mount(Menu, {
      global: {
        stubs: globalStubs,
      },
    })
    await flushPromises()

    expect(wrapper.findComponent(TableStub).props('scroll')).toEqual({ x: 'max-content' })
  })

  it('should configure the table as a tree hierarchy', async () => {
    const wrapper = mount(Menu, {
      global: {
        stubs: globalStubs,
      },
    })
    await flushPromises()

    const table = wrapper.findComponent(TableStub)
    expect(table.props('childrenColumnName')).toBe('children')
    expect(table.props('indentSize')).toBe(24)
    expect(table.props('expandIconColumnIndex')).toBe(3)
    expect(table.props('columns').filter((column: { dataIndex: string }) => ['title', 'name'].includes(column.dataIndex)).map((column: { title: string }) => column.title)).toEqual(['资源名称', '资源标识'])
    expect(typeof table.props('expandIcon')).toBe('function')
    expect(typeof table.props('rowExpandable')).toBe('function')
  })

  it.each([true, false])('keeps the tree control and indentation in the resource name cell (embedded = %s)', async (dataAreaScroll) => {
    apiMocks.menuList.mockResolvedValue([
      { id: 1, name: 'system', title: '系统管理', type: 0, leaf: false },
    ])
    apiMocks.getMenusByParentId.mockResolvedValue([
      { id: 2, name: 'roles', title: '角色管理', type: 1, parentId: 1, leaf: true },
    ])
    const wrapper = mount(Menu, { props: { dataAreaScroll }, global: { stubs: { ...globalStubs, 'a-table': Table } } })
    try {
      await flushPromises()
      const parent = wrapper.get('tr[data-row-key="1"]')
      const nameCell = parent.findAll('td').find(cell => cell.text() === '系统管理')!
      const expand = nameCell.get('button[aria-label="展开子菜单"]')
      expect(expand.classes()).toContain('ant-table-row-expand-icon-collapsed')
      expect(expand.element.childElementCount).toBe(0)
      await expand.trigger('click')
      await flushPromises()
      const child = wrapper.get('tr[data-row-key="2"]')
      const childName = child.findAll('td').find(cell => cell.text() === '角色管理')!
      expect(childName.get('.ant-table-row-indent').element.getAttribute('style')).toContain('24px')
      expect(child.find('button[aria-expanded]').exists()).toBe(false)
      const collapse = nameCell.get('button[aria-label="收起子菜单"]')
      expect(collapse.classes()).toContain('ant-table-row-expand-icon-expanded')
      expect(collapse.element.childElementCount).toBe(0)
      await collapse.trigger('click')
      await flushPromises()
      expect(wrapper.find('tr[data-row-key="2"]').exists()).toBe(false)
      expect(nameCell.find('button[aria-label="展开子菜单"]').exists()).toBe(true)
    } finally {
      wrapper.unmount()
    }
  })

  it('should not preload direct child menus for top-level directories on mount', async () => {
    apiMocks.menuList.mockResolvedValue([
      { id: 1, name: 'sys', title: '系统管理', type: 0, parentId: null, enabled: true, leaf: false, children: [] },
    ])
    apiMocks.getMenusByParentId.mockResolvedValue([
      { id: 2, name: 'sys-user', title: '用户管理', type: 1, parentId: 1, enabled: true, leaf: true },
    ])

    const wrapper = mount(Menu, {
      global: {
        stubs: globalStubs,
      },
    })
    await flushPromises()

    const table = wrapper.findComponent(TableStub)
    const data = table.props('dataSource') as Array<Record<string, any>>
    const firstNode = firstItem(data, 'menu row')
    expect(apiMocks.getMenusByParentId).not.toHaveBeenCalled()
    expect(data).toHaveLength(1)
    expect(firstNode.children).toEqual([])
  })

  it('should lazy load direct children when a top-level directory is expanded', async () => {
    apiMocks.menuList.mockResolvedValue([
      { id: 1, name: 'sys', title: '系统管理', type: 0, parentId: null, enabled: true, leaf: false, children: [] },
    ])
    apiMocks.getMenusByParentId.mockResolvedValue([
      { id: 2, name: 'sys-user', title: '用户管理', type: 1, parentId: 1, enabled: true, leaf: true },
    ])

    const wrapper = mount(Menu, {
      global: {
        stubs: globalStubs,
      },
    })
    await flushPromises()

    const table = wrapper.findComponent(TableStub)
    const beforeExpandData = table.props('dataSource') as Array<Record<string, any>>
    const onExpand = table.props('onExpand') as (expanded: boolean, record: Record<string, any>) => void
    expect(apiMocks.getMenusByParentId).not.toHaveBeenCalled()

    onExpand(true, firstItem(beforeExpandData, 'menu row'))
    await flushPromises()

    const afterExpandData = wrapper.findComponent(TableStub).props('dataSource') as Array<Record<string, any>>
    const firstNode = firstItem(afterExpandData, 'expanded menu row')
    const firstChild = firstItem(firstNode.children as Array<Record<string, any>>, 'child menu row')
    expect(apiMocks.getMenusByParentId).toHaveBeenCalledWith(1)
    expect(firstNode.children).toHaveLength(1)
    expect(firstChild.title).toBe('用户管理')
  })

  it('should keep a lazily loaded node expanded when expanded row keys are cleared before children mount', async () => {
    apiMocks.menuList.mockResolvedValue([
      { id: 1, name: 'sys', title: '系统管理', type: 0, parentId: null, enabled: true, leaf: false, children: [] },
    ])
    apiMocks.getMenusByParentId.mockResolvedValue([
      { id: 2, name: 'sys-user', title: '用户管理', type: 1, parentId: 1, enabled: true, leaf: true },
    ])

    const wrapper = mount(Menu, {
      global: {
        stubs: globalStubs,
      },
    })
    await flushPromises()

    const table = wrapper.findComponent(TableStub)
    const beforeExpandData = table.props('dataSource') as Array<Record<string, any>>
    const onExpand = table.props('onExpand') as (expanded: boolean, record: Record<string, any>) => void
    const onExpandedRowsChange = table.props('onExpandedRowsChange') as (expandedKeys: Array<string | number>) => void

    onExpand(true, firstItem(beforeExpandData, 'menu row'))
    onExpandedRowsChange([])
    await flushPromises()

    const afterExpandData = wrapper.findComponent(TableStub).props('dataSource') as Array<Record<string, any>>
    const afterExpandedRowKeys = wrapper.findComponent(TableStub).props('expandedRowKeys') as string[]
    const firstNode = firstItem(afterExpandData, 'expanded menu row')

    expect(apiMocks.getMenusByParentId).toHaveBeenCalledWith(1)
    expect(firstNode.children).toHaveLength(1)
    expect(afterExpandedRowKeys).toEqual(['1'])
  })

  it('should lazy load direct children even when non-leaf rows are returned with empty children arrays', async () => {
    apiMocks.menuList.mockResolvedValue([
      { id: 2, name: 'system', title: '系统管理', type: 0, parentId: null, enabled: true, leaf: false, children: [] },
    ])
    apiMocks.getMenusByParentId.mockResolvedValue([
      { id: 21, name: 'role', title: '角色管理', type: 1, parentId: 2, enabled: true, leaf: true },
    ])

    const wrapper = mount(Menu, {
      global: {
        stubs: globalStubs,
      },
    })
    await flushPromises()

    const table = wrapper.findComponent(TableStub)
    const beforeExpandData = table.props('dataSource') as Array<Record<string, any>>
    const onExpand = table.props('onExpand') as (expanded: boolean, record: Record<string, any>) => void

    onExpand(true, firstItem(beforeExpandData, 'menu row'))
    await flushPromises()

    const afterExpandData = wrapper.findComponent(TableStub).props('dataSource') as Array<Record<string, any>>
    const firstNode = firstItem(afterExpandData, 'expanded menu row')
    const firstChild = firstItem(firstNode.children as Array<Record<string, any>>, 'child menu row')
    expect(apiMocks.getMenusByParentId).toHaveBeenCalledWith(2)
    expect(firstNode.children).toHaveLength(1)
    expect(firstChild.title).toBe('角色管理')
  })

  it('should attach lazy-loaded children when menu ids are returned as strings', async () => {
    apiMocks.menuList.mockResolvedValue([
      { id: '2', name: 'system', title: '系统管理', type: 0, parentId: null, enabled: true, leaf: false, children: [] },
    ])
    apiMocks.getMenusByParentId.mockResolvedValue([
      { id: '21', name: 'role', title: '角色管理', type: 1, parentId: '2', enabled: true, leaf: true },
    ])

    const wrapper = mount(Menu, {
      global: {
        stubs: globalStubs,
      },
    })
    await flushPromises()

    const table = wrapper.findComponent(TableStub)
    const beforeExpandData = table.props('dataSource') as Array<Record<string, any>>
    const onExpand = table.props('onExpand') as (expanded: boolean, record: Record<string, any>) => void

    onExpand(true, firstItem(beforeExpandData, 'menu row'))
    await flushPromises()

    const afterExpandData = wrapper.findComponent(TableStub).props('dataSource') as Array<Record<string, any>>
    const firstNode = firstItem(afterExpandData, 'expanded menu row')
    const firstChild = firstItem(firstNode.children as Array<Record<string, any>>, 'child menu row')
    expect(apiMocks.getMenusByParentId).toHaveBeenCalledWith(2)
    expect(firstNode.children).toHaveLength(1)
    expect(firstChild.id).toBe('21')
    expect(firstChild.parentId).toBe('2')
  })

  it('should normalize non-leaf rows without real children into leaf rows after lazy loading', async () => {
    apiMocks.menuList.mockResolvedValue([
      { id: 1, name: 'workbench', title: '工作台', type: 0, parentId: null, enabled: true, leaf: false },
    ])
    apiMocks.getMenusByParentId.mockResolvedValue([])

    const wrapper = mount(Menu, {
      global: {
        stubs: globalStubs,
      },
    })
    await flushPromises()

    const table = wrapper.findComponent(TableStub)
    const beforeExpandData = table.props('dataSource') as Array<Record<string, any>>
    const onExpand = table.props('onExpand') as (expanded: boolean, record: Record<string, any>) => void

    onExpand(true, firstItem(beforeExpandData, 'menu row'))
    await flushPromises()

    const afterPreloadData = wrapper.findComponent(TableStub).props('dataSource') as Array<Record<string, any>>
    const afterExpandedRowKeys = wrapper.findComponent(TableStub).props('expandedRowKeys') as string[]
    const firstNode = firstItem(afterPreloadData, 'expanded menu row')
    expect(apiMocks.getMenusByParentId).toHaveBeenCalledWith(1)
    expect(firstNode.leaf).toBe(true)
    expect(firstNode.children).toBeUndefined()
    expect(afterExpandedRowKeys).toEqual([])
  })

  it('should keep expanded medium datasets using native container height', async () => {
    apiMocks.menuList.mockResolvedValue(
      Array.from({ length: 7 }, (_, index) => ({
        id: index + 1,
        name: `menu-${index + 1}`,
        title: `菜单${index + 1}`,
        type: 1,
        parentId: null,
        enabled: true,
      })),
    )

    const wrapper = mount(Menu, {
      global: {
        stubs: globalStubs,
      },
    })
    await flushPromises()

    expect(wrapper.findComponent(TableStub).props('scroll')).toEqual({ x: 'max-content' })
  })

  it('should keep larger datasets free of internal y scroll', async () => {
    apiMocks.menuList.mockResolvedValue(
      Array.from({ length: 10 }, (_, index) => ({
        id: index + 1,
        name: `menu-${index + 1}`,
        title: `菜单${index + 1}`,
        type: 1,
        parentId: null,
        enabled: true,
      })),
    )

    const wrapper = mount(Menu, {
      global: {
        stubs: globalStubs,
      },
    })
    await flushPromises()

    expect(wrapper.findComponent(TableStub).props('scroll')).toEqual({ x: 'max-content' })
  })
})

it('switches browse to edit using freshly authorized resource data',async()=>{
 authMocks.authUser.value=createSessionPrincipal(['access:menu:list','access:menu:view','access:menu:edit'])
 const original={id:1,name:'sys',title:'旧名称',type:0,enabled:true};apiMocks.menuList.mockResolvedValue([original]);apiMocks.menuTreeAll.mockResolvedValue([original]);apiMocks.getMenuForEdit.mockResolvedValue({...original,title:'最新名称'});apiMocks.getMenuDetail.mockResolvedValue(original)
 const wrapper=mount(Menu,{global:{stubs:globalStubs}});await flushPromises();const state=(wrapper.vm.$ as any).setupState;state.viewMenu(original);await flushPromises();const formBefore=wrapper.findComponent({name:'MenuForm'}).vm.$.uid;await state.switchViewToEdit();await flushPromises();expect(wrapper.findComponent({name:'MenuForm'}).vm.$.uid).toBe(formBefore);expect(state.readonlyMode).toBe(false)
 expect(state.drawerVisible).toBe(true);expect(state.currentMenu.title).toBe('最新名称');expect(state.viewTarget).toBe(null);wrapper.unmount()
})
it('cannot switch browse to edit without independent update permission',async()=>{
 authMocks.authUser.value=createSessionPrincipal(['access:menu:list','access:menu:view']);apiMocks.menuList.mockResolvedValue([]);apiMocks.getMenuDetail.mockResolvedValue({id:1,name:'sys',title:'系统'});apiMocks.menuTreeAll.mockClear()
 const wrapper=mount(Menu,{global:{stubs:globalStubs}});await flushPromises();const state=(wrapper.vm.$ as any).setupState;state.viewMenu({id:1,name:'sys',title:'系统'});await flushPromises();const reads=apiMocks.menuTreeAll.mock.calls.length;await state.switchViewToEdit()
 expect(state.drawerVisible).toBe(true);expect(state.readonlyMode).toBe(true);expect(apiMocks.menuTreeAll).toHaveBeenCalledTimes(reads);wrapper.unmount()
})


it('requires the standalone menu edit selection even when the user holds update permission', async () => {
  authMocks.authUser.value = createSessionPrincipal(['access:menu:list','access:menu:view', 'access:menu:edit'])
  apiMocks.actionVisible.mockReturnValue(false)
  const wrapper = mount(Menu, { global: { stubs: globalStubs } })
  try {
    await flushPromises()
    const state = (wrapper.vm.$ as any).setupState
    expect(state.canUpdateMenuManagement).toBe(false)
    expect(apiMocks.actionVisible).toHaveBeenCalledWith('edit')
    expect(state.canReadMenuManagement).toBe(true)
  } finally {
    wrapper.unmount()
    apiMocks.actionVisible.mockImplementation(key => ['edit', 'create', 'delete'].includes(key))
  }
})
