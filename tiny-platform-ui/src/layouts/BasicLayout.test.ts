import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import { nextTick } from 'vue'
const mocks = vi.hoisted(() => ({ retry: vi.fn(), router: {}, route: { path: '/system/audit/authorization', fullPath: '/system/audit/authorization', query: {} } }))
vi.mock('vue-router', () => ({ useRoute: () => mocks.route, useRouter: () => mocks.router }))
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
})
