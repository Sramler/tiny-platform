import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, h, reactive, nextTick } from 'vue'
import { configureSchedulingTestHost } from '@/test/schedulingHost'
import { beforeEach, afterEach, expect, it, vi } from 'vitest'
const api = vi.hoisted(() => ({ getSchedulingCluster: vi.fn() }))
vi.mock('@tiny-platform/scheduling-ui/api', () => api)
import Cluster from '@tiny-platform/scheduling-ui/pages/Cluster.vue'

const identity = reactive({ id: '1', activeScopeType: 'PLATFORM', activeScopeId: null as string | null, activeTenantId: null as string | null, permissionsVersion: '1', authorities: ['platform:scheduling:cluster:read'] })
beforeEach(() => {
  Object.assign(identity, { id: '1', activeScopeType: 'PLATFORM', activeScopeId: null, activeTenantId: null, permissionsVersion: '1', authorities: ['platform:scheduling:cluster:read'] })
  configureSchedulingTestHost(() => identity)
})

const table = defineComponent({
  props: ['columns', 'dataSource'],
  setup: props => () => h('div', props.dataSource.map((record: Record<string, unknown>) =>
    h('div', props.columns.map((c: { title: string; dataIndex?: string; customRender?: Function }) =>
      h('span', [c.title + ': ', c.customRender ? c.customRender({ record, text: record[c.dataIndex || ''] }) : String(record[c.dataIndex || ''] ?? '')]))))),
})
const pool = { available: true, active: 2, max: 16, queued: 3, queueRemaining: 197 }
const node = {
  applicationId: 'app-test', workerId: 'worker-test', status: 'ONLINE',
  runtime: { process: {hostName: 'host-a', pid: '1234', startedAt: '2026-09-13T00:00:00Z'}, worker: { enabled: true, accepting: true, executionPool: pool, dispatchPool: pool },
    scanner: { enabled: true, lastSuccessAt: '2026-09-13T00:00:00Z', failureCount: 0 },
    quartz: { state: 'STARTED', instanceId: 'quartz-test' }, capabilities: { reportBean: ['*'] } },
}
let wrapper: ReturnType<typeof mount> | undefined
afterEach(() => { wrapper?.unmount(); vi.clearAllMocks() })
async function render(value: object) {
  api.getSchedulingCluster.mockResolvedValue(value)
  wrapper = mount(Cluster, { global: { stubs: { ATable: table, ASpace: { template: '<div><slot /></div>' }, AButton: { template: '<button><slot /></button>' }, ASwitch: true, AAlert: true } } })
  await flushPromises()
  return wrapper
}
it('shows correlated roles, actual pool metrics and capability scopes', async () => {
  const view = await render({ runtimeNodes: [node] })
  expect(view.text()).toContain('调度中心 + Worker')
  expect(view.text()).toContain('允许接单')
  expect(view.text()).toContain('活跃 2 / 最大 16；排队 3；队列余量 197')
  expect(view.text()).toContain('reportBean [*]')
})
it('does not present stale telemetry as accepting work', async () => {
  const view = await render({ runtimeNodes: [{ ...node, status: 'SUSPECT' }] })
  expect(view.text()).toContain('未知（心跳过期）')
  expect(view.text()).not.toContain('允许接单')
})
it('does not invent capacity for nodes without telemetry', async () => {
  const view = await render({ workerNodes: [{ workerId: 'old-worker', activeExecutions: 0, status: 'ONLINE' }] })
  expect(view.text()).toContain('old-worker')
  expect(view.text()).not.toContain('活跃 0')
  expect(view.text()).toContain('未上报所属实例')
})
it('shows process ownership in both worker tables using the exact Worker ID', async () => {
  const view = await render({ runtimeNodes: [node], workerNodes: [{ workerId: 'worker-test' }, { workerId: 'other-worker' }] })
  expect(view.text().match(/host-a · PID 1234/g)).toHaveLength(3)
  expect(view.text()).toContain('未上报所属实例')
})

it('clears telemetry on failed refresh instead of retaining prior information', async () => {
  const view = await render({ runtimeNodes: [node] })
  api.getSchedulingCluster.mockRejectedValueOnce(new Error('revoked'))
  await view.find('button').trigger('click'); await flushPromises()
  expect(view.text()).not.toContain('host-a')
})
it('clears telemetry and discards a late result after scope changes', async () => {
  let complete!: (value: object) => void
  const view = await render({ runtimeNodes: [node] })
  api.getSchedulingCluster.mockImplementationOnce(() => new Promise(resolve => { complete = resolve }))
  await view.find('button').trigger('click')
  identity.activeScopeType = 'TENANT'
  await nextTick()
  expect(view.text()).not.toContain('host-a')
  complete({ runtimeNodes: [node] }); await flushPromises()
  expect(view.text()).not.toContain('host-a')
})
it('does not let a previous authorization version overwrite a newer response', async () => {
  let complete!: (value: object) => void
  const view = await render({ runtimeNodes: [node] })
  api.getSchedulingCluster.mockImplementationOnce(() => new Promise(resolve => { complete = resolve }))
  await view.find('button').trigger('click')
  api.getSchedulingCluster.mockResolvedValueOnce({ runtimeNodes: [] })
  identity.permissionsVersion = '2'; await flushPromises()
  complete({ runtimeNodes: [node] }); await flushPromises()
  expect(view.text()).not.toContain('host-a')
})
