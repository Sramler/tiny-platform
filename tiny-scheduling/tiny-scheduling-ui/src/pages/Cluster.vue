<template>
  <section class="cluster-monitor">
    <a-space wrap>
      <h3>集群监控</h3>
      <a-button :loading="loading" @click="refresh">刷新</a-button>
      <a-switch v-model:checked="autoRefresh" checked-children="自动刷新" un-checked-children="手动刷新" />
      <span>数据时间：{{ data?.observedAt || '尚未加载' }}</span>
    </a-space>
    <a-alert v-if="error" type="error" :message="error" show-icon />
    <a-alert v-if="Number(data?.legacyTaskPolicyCount) > 0" type="warning" :message="`${data?.legacyTaskPolicyCount} 个历史任务尚未统一为跨节点互斥策略，不应视为已具备全局串行保障。`" show-icon />
    <a-alert v-if="suspectCount" type="warning" :message="`${suspectCount} 个节点心跳超时，疑似失联；不代表进程已经退出。`" show-icon />
    <a-alert v-if="data && !data.workerNodes?.length" type="warning" message="没有已注册的 Worker，任务可能无法执行。" show-icon />
    <h4>应用实例与调度中心（最多 200 条）</h4>
    <p v-if="data?.platformBacklog">平台独立任务到期计划：{{ data.platformBacklog.dueSchedules }}；最久到期等待：{{ data.platformBacklog.oldestDueSeconds }} 秒；平台待执行实例：{{ data.platformBacklog.pendingExecutions }}（含依赖、重试等待）。</p>
    <p>应用实例通过同一行关联调度角色与 Worker。扫描完成时间仅表示到期扫描完成，不保证每个任务派发成功；失败计数为本次进程累计。</p>
    <a-table size="small" :columns="runtimeColumns" :data-source="data?.runtimeNodes || []" row-key="applicationId" :pagination="{ pageSize: 10 }" :scroll="{ x: 1200 }" />
    <h4>Quartz 调度节点（最多 200 条）</h4>
    <a-table size="small" :columns="schedulerColumns" :data-source="data?.schedulerNodes || []" row-key="instanceId" :pagination="{ pageSize: 10 }" />
    <h4>Worker 执行节点（最多 200 条）</h4>
    <a-table size="small" :columns="workerColumns" :data-source="data?.workerNodes || []" row-key="workerId" :pagination="{ pageSize: 10 }" :scroll="{ x: 1200 }" />
    <h4>Worker 能力与容量</h4>
    <p>线程池数据为最后一次心跳采样，不是容量预留。CallerRuns 会在提交线程执行任务，因此线程池最大线程数不是严格业务并发上限。失联节点的接单能力未知。</p>
    <a-table size="small" :columns="capacityColumns" :data-source="workerRuntimeNodes" row-key="applicationId" :pagination="{ pageSize: 10 }" :scroll="{ x: 1200 }" />
    <h4>平台任务告警</h4>
    <p>最近 24 小时终态失败及执行退出未确认；各最多 100 条。此处为只读页面告警，未接入邮件或短信通知。</p>
    <a-table size="small" :columns="alertColumns" :data-source="alerts" row-key="instanceId" :pagination="{ pageSize: 10 }" />
  </section>
</template>

<script setup lang="ts">
import { computed, h, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { getSchedulingCluster, type QuartzClusterStatus, type SchedulingRuntimeNode, type WorkerPoolStatus } from '../api/scheduling'
import { useSchedulingHost } from '../host'
const host = useSchedulingHost()
const context = computed(() => {
  const user = host.getCurrentUser()
  return JSON.stringify([user?.id, user?.activeScopeType, user?.activeScopeId, host.getActiveTenantId(), user?.permissionsVersion, [...host.getAuthorities()].sort()])
})
const platform = computed(() => {
  const user = host.getCurrentUser()
  return user?.id != null && user.activeScopeType === 'PLATFORM' && user.activeScopeId == null && user.activeTenantId == null
})
let generation = 0
const data = ref<QuartzClusterStatus>()
const loading = ref(false)
const error = ref('')
const autoRefresh = ref(true)
let timer: ReturnType<typeof setInterval> | undefined
let disposed = false
const status = (value: string) => value === 'ONLINE' ? '心跳正常' : '疑似失联'
const runtimeByWorker = computed(() => new Map((data.value?.runtimeNodes || [])
  .filter(n => n.runtime.worker.enabled).map(n => [n.workerId, n])))
function instanceIdentity(node?: SchedulingRuntimeNode) {
  if (!node) return '未上报所属实例'
  const process = node.runtime.process
  return h('div', { style: 'min-width:260px;max-width:360px;overflow-wrap:anywhere' }, [
    h('div', node.applicationId),
    h('div', process ? `${process.hostName} · PID ${process.pid}` : '主机 / PID 未上报'),
    h('div', process ? `启动：${new Date(process.startedAt).toLocaleString()}` : '启动时间未上报'),
    ...(node.status !== 'ONLINE' ? [h('div', '历史采样（心跳过期）')] : []),
  ])
}
const schedulerColumns = [
  { title: '实例 ID', dataIndex: 'instanceId' },
  { title: '最后心跳', dataIndex: 'lastCheckinEpochMs', customRender: ({ text }: { text: number }) => new Date(Number(text)).toLocaleString() },
  { title: '心跳间隔（ms）', dataIndex: 'checkinIntervalMs' },
  { title: '状态', dataIndex: 'status', customRender: ({ text }: { text: string }) => status(text) },
]
const workerColumns = [
  { title: 'Worker ID', dataIndex: 'workerId' }, { title: '名称', dataIndex: 'nodeName' },
  { title: '所属应用实例 / 进程', customRender: ({ record }: { record: { workerId: string } }) => instanceIdentity(runtimeByWorker.value.get(record.workerId)) },
  { title: '最后心跳', dataIndex: 'heartbeatAt' }, { title: '占用执行实例数', dataIndex: 'activeExecutions' },
  { title: '状态', dataIndex: 'status', customRender: ({ text }: { text: string }) => status(text) },
]
const runtimeColumns = [
  { title: '应用实例 / 进程', customRender: ({ record }: { record: SchedulingRuntimeNode }) => instanceIdentity(record) },
  { title: '角色', customRender: ({ record: n }: { record: SchedulingRuntimeNode }) => [n.runtime.scanner.enabled && '调度中心', n.runtime.worker.enabled && 'Worker'].filter(Boolean).join(' + ') || '未启用' },
  { title: 'Worker ID', customRender: ({ record: n }: { record: SchedulingRuntimeNode }) => n.runtime.worker.enabled ? n.workerId : '未启用' },
  { title: 'Quartz 实例', customRender: ({ record: n }: { record: SchedulingRuntimeNode }) => n.runtime.quartz.instanceId || '—' },
  { title: 'Quartz 采样状态', customRender: ({ record: n }: { record: SchedulingRuntimeNode }) => n.runtime.quartz.state },
  { title: '最近扫描完成', customRender: ({ record: n }: { record: SchedulingRuntimeNode }) => !n.runtime.scanner.enabled ? '未启用' : n.runtime.scanner.lastSuccessAt || '尚未完成' },
  { title: '扫描/派发失败累计', customRender: ({ record: n }: { record: SchedulingRuntimeNode }) => n.runtime.scanner.failureCount },
  { title: '心跳状态', dataIndex: 'status', customRender: ({ text }: { text: string }) => status(text) },
]
function poolText(pool: WorkerPoolStatus) {
  return pool.available ? `活跃 ${pool.active} / 最大 ${pool.max}；排队 ${pool.queued}；队列余量 ${pool.queueRemaining}` : '未上报'
}
const capacityColumns = [
  { title: 'Worker ID', dataIndex: 'workerId' },
  { title: '所属应用实例 / 进程', customRender: ({ record }: { record: SchedulingRuntimeNode }) => instanceIdentity(record) },
  { title: '接单状态', customRender: ({ record: n }: { record: SchedulingRuntimeNode }) => n.status !== 'ONLINE' ? '未知（心跳过期）' : n.runtime.worker.accepting ? '允许接单' : '停止接单' },
  { title: '执行线程池', customRender: ({ record: n }: { record: SchedulingRuntimeNode }) => poolText(n.runtime.worker.executionPool) },
  { title: '派发线程池', customRender: ({ record: n }: { record: SchedulingRuntimeNode }) => poolText(n.runtime.worker.dispatchPool) },
  { title: '执行器标识与允许作用域', customRender: ({ record: n }: { record: SchedulingRuntimeNode }) => Object.entries(n.runtime.capabilities).map(([id, scopes]) => `${id} [${scopes.join(', ')}]`).join('；') || '无已注册能力' },
]
const workerRuntimeNodes = computed(() => (data.value?.runtimeNodes || []).filter(n => n.runtime.worker.enabled))
const alertColumns = [
  { title: '实例 ID', dataIndex: 'instanceId' }, { title: '任务 ID', dataIndex: 'taskId' },
  { title: '批次 ID', dataIndex: 'runId' },
  { title: '类型', dataIndex: 'kind', customRender: ({ text }: { text: string }) => text === 'TASK_FAILED' ? '任务失败' : '退出未确认' },
]
const alerts = computed(() => [...(data.value?.failureAlerts || []), ...(data.value?.blockedAlerts || [])])
const suspectCount = computed(() => [...(data.value?.schedulerNodes || []), ...(data.value?.workerNodes || [])].filter(n => n.status === 'SUSPECT').length)
async function refresh() {
  if (loading.value || disposed || !platform.value) return
  const current = ++generation
  const requestedContext = context.value
  const isCurrent = () => !disposed && current === generation && requestedContext === context.value && platform.value
  loading.value = true
  try {
    const value = await getSchedulingCluster()
    if (isCurrent()) { data.value = value; error.value = '' }
  } catch {
    if (isCurrent()) { data.value = undefined; error.value = '集群状态加载失败，请刷新重试。' }
  } finally { if (isCurrent()) loading.value = false }
}
watch(context, () => {
  generation++
  data.value = undefined
  error.value = ''
  loading.value = false
  if (platform.value) void refresh()
}, { flush: 'sync' })
onMounted(() => { refresh(); timer = setInterval(() => { if (autoRefresh.value && !document.hidden) refresh() }, 10000) })
onBeforeUnmount(() => { disposed = true; generation++; clearInterval(timer) })

</script>

<style scoped>
.cluster-monitor { padding: 20px; overflow: auto; flex: 1; min-height: 0; }
h3 { margin: 0; } h4 { margin: 20px 0 12px; }
</style>
