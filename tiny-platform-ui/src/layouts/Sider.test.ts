import { mount, flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  routerPush: vi.fn(),
  route: { path: '/' },
  messageWarning: vi.fn(),
  messageError: vi.fn(),
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({
    push: mocks.routerPush,
  }),
  useRoute: () => mocks.route,
}))

vi.mock('@tiny-platform/access-control-ui/api/menu', () => ({
  menuTree: vi.fn(),
}))

vi.mock('ant-design-vue', () => ({
  message: {
    warning: mocks.messageWarning,
    error: mocks.messageError,
  },
}))

import Sider from '@/layouts/Sider.vue'
import { updateMenuRouteState } from '@/router/menuState'

describe('Sider.vue', () => {
  it.each([
    ['/scheduling/chain/history', '运行历史'],
    ['/scheduling/chain/history/42', '运行历史'],
    ['/scheduling/chain/42', 'CHAIN 管理'],
    ['/scheduling/chain', 'CHAIN 管理'],
  ])('selects exactly one leaf for direct navigation to %s', async (path, title) => {
    mocks.route.path = path
    updateMenuRouteState({ loaded: true, menus: [{
      id: 700, name: 'tools', title: '高级工具', url: '/tools', children: [{
        id: 701, name: 'scheduling', title: '调度管理', url: '/scheduling', children: [
          { id: 702, name: 'chain', title: 'CHAIN 管理', url: '/scheduling/chain' },
          { id: 703, name: 'history', title: '运行历史', url: '/scheduling/chain/history' },
        ],
      }],
    }] })
    const wrapper = mount(Sider, { global: { stubs: { Icon: true } } })
    await flushPromises()
    expect(wrapper.findAll('li.active').map(item => item.text())).toEqual([title])
    expect(wrapper.find('.submenu.third').exists()).toBe(true)
    wrapper.unmount()
  })
  beforeEach(() => {
    vi.clearAllMocks()
    window.localStorage.clear()
    mocks.route.path = '/'
    updateMenuRouteState({ menus: [], loaded: false, loading: false, error: null })
  })

  it('should fallback to first visible child when directory redirect points to a missing menu', async () => {
    updateMenuRouteState({
      loaded: true,
      menus: [
      {
        id: 1,
        title: '系统管理',
        name: 'system',
        url: '/system',
        redirect: '/system/role',
        children: [
          {
            id: 2,
            title: '用户管理',
            name: 'user',
            url: '/system/user',
          },
        ],
      },
      ],
    })

    const wrapper = mount(Sider, {
      global: {
        stubs: {
          Icon: {
            template: '<i />',
          },
        },
      },
    })

    await flushPromises()
    await wrapper.get('.menu-item').trigger('click')

    expect(mocks.routerPush).toHaveBeenCalledWith('/system/user')
  })

  it('should keep using directory redirect when it still points to a visible descendant', async () => {
    updateMenuRouteState({
      loaded: true,
      menus: [
      {
        id: 1,
        title: '系统管理',
        name: 'system',
        url: '/system',
        redirect: '/system/role',
        children: [
          {
            id: 2,
            title: '角色管理',
            name: 'role',
            url: '/system/role',
          },
          {
            id: 3,
            title: '用户管理',
            name: 'user',
            url: '/system/user',
          },
        ],
      },
      ],
    })

    const wrapper = mount(Sider, {
      global: {
        stubs: {
          Icon: {
            template: '<i />',
          },
        },
      },
    })

    await flushPromises()
    await wrapper.get('.menu-item').trigger('click')

    expect(mocks.routerPush).toHaveBeenCalledWith('/system/role')
  })
})
