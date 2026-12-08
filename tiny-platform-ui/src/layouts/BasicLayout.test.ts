import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import { nextTick, reactive } from 'vue'
const mocks = vi.hoisted(() => ({
  retry: vi.fn(),
  router: {},
  route: {
    path: '/system/audit/authorization',
    fullPath: '/system/audit/authorization',
    query: {} as Record<string, string>,
    meta: {} as Record<string, unknown>,
  },
}))
const route = reactive(mocks.route)
vi.mock('vue-router', () => ({ useRoute: () => route, useRouter: () => mocks.router }))
vi.mock('@/bootstrap/appBootstrap', () => ({ runAppBootstrap: mocks.retry }))
vi.mock('./Sider.vue', () => ({ default: { template: '<aside />' } }))
vi.mock('./HeaderBar.vue', () => ({ default: { template: '<header />' } }))
vi.mock('./TagTabs.vue', () => ({ default: { template: '<nav />' } }))
import BasicLayout from './BasicLayout.vue'
import { updateMenuRouteState } from '@/router/menuState'

describe('BasicLayout menu recovery', () => {
  it('ends the spinner on failure, retries authentication and permissions, then displays verified content', async () => {
    updateMenuRouteState({ loading: true, loaded: false, error: null })
    const wrapper = mount(BasicLayout, { global: { stubs: {
      'a-spin': { template: '<div data-test="spinner" />' },
      'a-button': { template: '<button><slot /></button>' },
      'router-view': { template: '<main data-test="business" />' },
    } } })
    expect(wrapper.find('[data-test="spinner"]').exists()).toBe(true)
    updateMenuRouteState({ loading: false, loaded: false, error: 'HTTP 502' })
    await nextTick()
    expect(wrapper.find('[data-test="spinner"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="business"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('页面加载失败，请重试。')
    await wrapper.get('button').trigger('click')
    expect(mocks.retry).toHaveBeenCalledWith(mocks.router, mocks.route.fullPath)
    updateMenuRouteState({ loading: false, loaded: true, error: null })
    await nextTick()
    expect(wrapper.find('[data-test="business"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('keeps the workflow shell on tab changes and remounts it on explicit refresh', async () => {
    route.path = '/platform/process/definition'
    route.meta = { navigationTabGroup: 'platform-process', reusePageShell: true }
    updateMenuRouteState({ loading: false, loaded: true, error: null })
    const wrapper = mount(BasicLayout, { global: { stubs: {
      'router-view': { template: '<main data-test="business" />' },
    } } })
    const shell = () => wrapper.get('[data-test="business"]').element
    const originalShell = shell()

    route.path = '/platform/process/instance'
    await nextTick()
    expect(shell()).toBe(originalShell)

    route.query = { _refresh: '123' }
    await nextTick()
    const refreshedShell = shell()
    expect(refreshedShell).not.toBe(originalShell)

    route.path = '/platform/process/task'
    route.query = {}
    await nextTick()
    expect(shell()).toBe(refreshedShell)
    wrapper.unmount()
  })
})
