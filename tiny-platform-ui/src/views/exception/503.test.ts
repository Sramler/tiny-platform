import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const routerMocks = vi.hoisted(() => ({
  bootstrap: vi.fn(async () => ({ status: 'auth_error', message: '服务仍不可用' })),
  push: vi.fn(() => Promise.resolve()),
  go: vi.fn(),
  route: {
    path: '/exception/503',
    query: {} as Record<string, unknown>,
  },
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: routerMocks.push, go: routerMocks.go }),
  useRoute: () => routerMocks.route,
}))

vi.mock('@/bootstrap/appBootstrap', () => ({ runAppBootstrap: routerMocks.bootstrap }))

const PassThrough = defineComponent({ template: '<div><slot /></div>' })
const ButtonStub = defineComponent({
  emits: ['click'],
  template: '<button @click="$emit(\'click\')"><slot /></button>',
})

import Page503 from '@/views/exception/503.vue'

describe('503.vue', () => {
  beforeEach(() => {
    routerMocks.bootstrap.mockClear()
    routerMocks.push.mockClear()
    routerMocks.go.mockClear()
    routerMocks.route.path = '/exception/503'
    routerMocks.route.query = {}
  })

  it('should render 503 page', () => {
    const wrapper = mount(Page503, {
      global: {
        stubs: {
          'a-card': PassThrough,
          'a-divider': PassThrough,
          'a-descriptions': PassThrough,
          'a-descriptions-item': PassThrough,
          'a-typography-text': PassThrough,
          'a-tooltip': PassThrough,
          'a-button': ButtonStub,
          ThunderboltOutlined: PassThrough,
          HomeOutlined: PassThrough,
          ArrowLeftOutlined: PassThrough,
          InfoCircleOutlined: PassThrough,
        },
      },
    })
    expect(wrapper.text()).toContain('503')
    expect(wrapper.text()).toContain('服务不可用')
  })

  it('reserves the status row for a client timeout without displaying an HTTP status', () => {
    routerMocks.route.query = { reason: 'timeout', redirect: '/system/role' }
    const wrapper = mount(Page503, {
      global: { stubs: { 'a-card': PassThrough, 'a-descriptions': PassThrough, 'a-button': ButtonStub } },
    })
    expect(wrapper.get('h2').text()).toBe('请求超时')
    expect(wrapper.get('.error-code-space').text()).toBe('')
    expect(wrapper.find('.error-code').exists()).toBe(false)
  })

  it('should show backend unavailable message from query', () => {
    routerMocks.route.query = {
      message: '当前运行环境未启用流程引擎，流程管理接口不可用',
      path: '/process/definitions',
    }

    const wrapper = mount(Page503, {
      global: {
        stubs: {
          'a-card': PassThrough,
          'a-divider': PassThrough,
          'a-descriptions': PassThrough,
          'a-descriptions-item': PassThrough,
          'a-typography-text': PassThrough,
          'a-tooltip': PassThrough,
          'a-button': ButtonStub,
          ThunderboltOutlined: PassThrough,
          HomeOutlined: PassThrough,
          ArrowLeftOutlined: PassThrough,
          InfoCircleOutlined: PassThrough,
        },
      },
    })

    expect(wrapper.text()).toContain('当前运行环境未启用流程引擎，流程管理接口不可用')
    expect(wrapper.text()).toContain('/process/definitions')
  })

  it('should sanitize unsafe from query before returning', async () => {
    routerMocks.route.query = { from: 'https://evil.example/phish' }

    const wrapper = mount(Page503, {
      global: {
        stubs: {
          'a-card': PassThrough,
          'a-divider': PassThrough,
          'a-descriptions': PassThrough,
          'a-descriptions-item': PassThrough,
          'a-typography-text': PassThrough,
          'a-tooltip': PassThrough,
          'a-button': ButtonStub,
          ThunderboltOutlined: PassThrough,
          HomeOutlined: PassThrough,
          ArrowLeftOutlined: PassThrough,
          InfoCircleOutlined: PassThrough,
        },
      },
    })

    await wrapper.findAll('button')[0]?.trigger('click')
    await flushPromises()

    expect(routerMocks.bootstrap).toHaveBeenCalledWith(expect.anything(), '/')
    expect(routerMocks.push).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('服务仍不可用')
    expect(routerMocks.push).not.toHaveBeenCalledWith('https://evil.example/phish')
  })
})
