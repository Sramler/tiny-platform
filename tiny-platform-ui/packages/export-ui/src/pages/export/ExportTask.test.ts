import { mount } from '@vue/test-utils'
import { defineComponent, nextTick, ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const identity = vi.hoisted(() => ({ user: null as any }))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => identity }))

const listTasksMock = vi.hoisted(() => vi.fn())
const getTaskMock = vi.hoisted(() => vi.fn())

vi.mock('@tiny-platform/export-ui/api/export', async importOriginal => ({
  ...await importOriginal<typeof import('@tiny-platform/export-ui/api/export')>(),
  exportApi: {
    listTasks: listTasksMock,
    getTask: getTaskMock,
  },
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/debounce', () => ({
  useThrottle: (fn: (...args: unknown[]) => unknown) => fn,
}))

vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>()
  return {
    ...actual,
    useRoute: () => ({ query: {} }),
  }
})

const PassThrough = defineComponent({
  template: '<div><slot /></div>',
})

import ExportTask from '@tiny-platform/export-ui/pages/export/ExportTask.vue'
import { ACTIVE_SCOPE_CHANGED_EVENT } from '@tiny-platform/ui-infrastructure/utils/activeScopeEvents'

async function flushPromises() {
  await Promise.resolve()
  await nextTick()
}

describe('ExportTask.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    identity.user = ref({ id: '7', activeScopeType: 'TENANT', activeTenantId: '21', activeScopeId: '21', authorities: ['export:task:list', 'export:task:read'] })
    listTasksMock.mockResolvedValue([])
  })

  it('should reload tasks when active scope changes', async () => {
    const wrapper = mount(ExportTask, {
      global: {
        stubs: {
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': PassThrough,
          'a-select': PassThrough,
          'a-select-option': PassThrough,
          'a-button': PassThrough,
          'a-tooltip': PassThrough,
          'a-popover': PassThrough,
          'a-checkbox': PassThrough,
          'a-table': defineComponent({
            template: '<div class="export-table-stub" />',
          }),
          'a-progress': PassThrough,
          'a-drawer': defineComponent({ props: ['open'], template: '<div v-if="open"><slot /></div>' }),
          VueDraggable: PassThrough,
          ExportTaskExamples: PassThrough,
          PlusOutlined: PassThrough,
          ReloadOutlined: PassThrough,
          PoweroffOutlined: PassThrough,
          SettingOutlined: PassThrough,
          HolderOutlined: PassThrough,
          EyeOutlined: PassThrough,
          DownloadOutlined: PassThrough,
        },
      },
    })
    await flushPromises()
    const afterMount = listTasksMock.mock.calls.length
    expect(afterMount).toBeGreaterThan(0)

    window.dispatchEvent(new CustomEvent(ACTIVE_SCOPE_CHANGED_EVENT))
    await flushPromises()

    expect(listTasksMock.mock.calls.length).toBeGreaterThan(afterMount)

    const taskId = '12345678-1234-1234-1234-123456789abc'
    getTaskMock.mockResolvedValue({
      id: taskId, taskId, tenantId: '21', status: 'PENDING',
      dispatchReason: 'ORIGINAL_DELEGATION_NOT_FOUND',
      retentionReason: 'TRANSIENT_EXECUTION_FAILURE', retentionNextAt: '2026-11-17T15:25:00',
    })
    await (wrapper.vm as any).$.setupState.handleView({ taskId })
    await flushPromises()
    expect(wrapper.text()).toContain('原委托不存在，不会自动重试')
    expect(wrapper.text()).toContain('暂态故障，下次检测时间')
    wrapper.unmount()
  })
})
