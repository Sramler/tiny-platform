<template>
  <div class="content-container" style="position: relative;">
    <div class="content-card">
      <div class="form-container">
        <a-form layout="inline" :model="query">
          <a-form-item label="编码">
            <a-input v-model:value="query.code" placeholder="请输入编码" />
          </a-form-item>
          <a-form-item label="名称">
            <a-input v-model:value="query.name" placeholder="请输入名称" />
          </a-form-item>
          <a-form-item>
            <a-button type="primary" @click="handleSearch">搜索</a-button>
            <a-button class="ml-2" @click="handleReset">重置</a-button>
          </a-form-item>
        </a-form>
      </div>

      <div class="toolbar-container">
        <div class="table-title">任务列表</div>
        <div class="table-actions">
          <a-button type="link" v-if="canCreateTask" @click="handleCreate" class="toolbar-btn">
            <template #icon>
              <PlusOutlined />
            </template>
            新建
          </a-button>
          <a-tooltip title="刷新">
            <span class="action-icon" @click="handleRefresh">
              <ReloadOutlined :spin="refreshing" />
            </span>
          </a-tooltip>
        </div>
      </div>

      <div class="table-container">
        <div class="table-scroll-container">
          <a-table
            class="bottom-pagination-table"
            :columns="columns"
            :data-source="dataSource"
            :loading="loading"
            :pagination="false"
            :row-selection="{ selectedRowKeys, onChange: onSelectChange }"
            :scroll="{ x: 'max-content' }"
            row-key="id"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'enabled'">
                <a-tag :color="record.enabled ? 'green' : 'red'">
                  {{ record.enabled ? '启用' : '禁用' }}
                </a-tag>
              </template>
              <template v-if="column.key === 'blockStrategy'">
                <a-tag>{{ blockingLabel(record) }}</a-tag>
              </template>
              <template v-if="column.key === 'action'">
                <a-space>
                  <a-popconfirm v-if="canOperateRun" title="按当前保存的配置执行一次？不会触发所属任务链。" @confirm="handleTrigger(record)">
                    <a-button type="link" size="small" :disabled="!record.enabled || triggeringId != null" :loading="triggeringId === record.id">执行一次</a-button>
                  </a-popconfirm>
                  <a-button type="link" size="small" v-if="visible('scheduling-task-runs')" @click="handleRuns(record)">执行记录</a-button>
                  <a-button type="link" size="small" v-if="canReadTask && canUpdateTask" @click="handleEdit(record)">编辑</a-button>
                  <a-button type="link" size="small" v-if="canViewTask" @click="handleView(record)">查看</a-button>
                  <a-popconfirm v-if="canDeleteTask" title="确定要删除吗？" @confirm="handleDelete(record)">
                    <a-button type="link" danger size="small">删除</a-button>
                  </a-popconfirm>
                </a-space>
              </template>
            </template>
          </a-table>
        </div>
        <div class="pagination-container">
          <a-pagination
            v-model:current="pagination.current"
            :page-size="pagination.pageSize"
            :total="pagination.total"
            :show-size-changer="pagination.showSizeChanger"
            :page-size-options="pagination.pageSizeOptions"
            :show-total="pagination.showTotal"
            :locale="{ items_per_page: '条/页' }"
            @change="handlePageChange"
            @showSizeChange="handlePageSizeChange"
          />
        </div>
      </div>
    </div>

    <!-- 任务表单弹窗 -->
    <a-modal
      v-model:open="formVisible"
      :title="formTitle"
      :width="1000"
      class="task-editor-modal"
      :style="{ top: '24px', maxWidth: 'calc(100vw - 32px)' }"
      :body-style="{ maxHeight: 'calc(100dvh - 160px)', overflowY: 'auto', paddingRight: '8px' }"
      ok-text="保存"
      :confirm-loading="saving"
      cancel-text="取消"
      @ok="handleSubmit"
      @cancel="handleCancel"
    >
      <a-form ref="formRef" class="task-editor-form" :model="formData" :label-col="{ flex: '112px' }" :wrapper-col="{ flex: 1 }">
        <a-divider orientation="left">基础配置</a-divider>
        <div class="task-basic-fields">
          <a-form-item label="编码" name="code" :rules="[{ required: true, message: '请输入编码' }]">
            <a-input v-model:value="formData.code" placeholder="请输入任务编码" />
          </a-form-item>
          <a-form-item label="名称" name="name" :rules="[{ required: true, message: '请输入任务名称' }]">
            <a-input v-model:value="formData.name" placeholder="请输入名称" />
          </a-form-item>
          <a-form-item label="描述">
            <a-input v-model:value="formData.description" placeholder="请输入描述" />
          </a-form-item>
          <a-form-item label="负责人" name="owner" :rules="[{ max: 128, message: '负责人长度不能超过128' }]">
            <a-input v-model:value="formData.owner" :maxlength="128" placeholder="请输入负责人（可选）" />
          </a-form-item>
        </div>
        <a-divider orientation="left">调度配置</a-divider>
        <div class="task-config-fields">
          <a-form-item label="调度类型">
            <a-select v-model:value="formData.scheduleType" aria-label="调度类型" @change="onScheduleTypeChange">
              <a-select-option value="NONE">无（仅手动或任务链触发）</a-select-option>
              <a-select-option value="CRON">CRON</a-select-option>
              <a-select-option value="FIX_RATE">固定速率</a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item label="启用自动调度" extra="关闭后仍可执行一次或由任务链触发。">
            <a-switch v-model:checked="formData.autoScheduleEnabled" aria-label="启用自动调度" :disabled="formData.scheduleType === 'NONE' || (!canActivateTask && !formData.autoScheduleEnabled)" />
          </a-form-item>
          <a-form-item v-if="formData.autoScheduleEnabled" label="自动执行授权截止（本地时间）" required extra="仅在选定期限内自动运行；截止后需重新授权，最长 30 天。">
            <a-input type="datetime-local" v-model:value="formData.executionAuthorityUntil" aria-label="自动执行授权截止" />
          </a-form-item>
          <a-form-item v-if="formData.scheduleType !== 'NONE'" :label="formData.scheduleType === 'CRON' ? 'Cron' : '间隔秒数'" :required="formData.autoScheduleEnabled">
            <a-input v-model:value="formData.scheduleConfig" aria-label="调度表达式" :placeholder="formData.scheduleType === 'CRON' ? '例如 0 0 0 * * ?' : '正整数，单位秒'" />
          </a-form-item>
          <a-form-item v-if="formData.scheduleType === 'CRON'" label="调度时区">
            <a-input v-model:value="formData.scheduleTimezone" aria-label="调度时区" placeholder="Asia/Shanghai" />
          </a-form-item>
        </div>
        <a-divider orientation="left">任务配置</a-divider>
        <div class="task-config-fields">
          <a-form-item label="运行模式">
            <a-select v-model:value="runMode" aria-label="运行模式">
              <a-select-option value="BEAN">BEAN</a-select-option>
              <a-select-option value="SHELL">Shell（白名单脚本）</a-select-option>
              <a-select-option value="HTTP" :disabled="!handlerCapabilities.some(c => c.mode === 'HTTP')">HTTP</a-select-option>
              <a-select-option value="GRPC" :disabled="!handlerCapabilities.some(c => c.mode === 'GRPC')">gRPC</a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item :label="runMode === 'SHELL' ? '白名单脚本' : 'JobHandler'" required
            :extra="runMode === 'SHELL' ? '仅显示当前运行域获授权的预部署脚本；不支持路径或命令输入。JSON 字段须与脚本登记参数一致。' : '选择本地已注册的任务处理器。'">
            <a-select v-model:value="formData.executor" aria-label="JobHandler" :placeholder="runMode === 'SHELL' ? '请选择白名单脚本' : '请选择执行器'" show-search>
              <a-select-option v-for="executor in modeExecutors" :key="executor" :value="executor">
                {{ executor.startsWith('shell:') && executor.split(':')[2] ? `${executor.split(':')[1]} (${executor.split(':')[2]?.slice(0, 8)})` : executor }}
              </a-select-option>
            </a-select>
          </a-form-item>
        </div>
        <a-form-item label="结果方式" v-if="selectedCapability">
          <span>{{ ({ SYNC: '同步返回', CALLBACK: '异步回调', POLL: '异步轮询' })[selectedCapability.resultMode] }}</span>
          <span> · 状态查询：{{ selectedCapability.queryable ? '支持' : '不支持' }} · 远端取消：{{ selectedCapability.cancellable ? '支持' : '不支持' }}</span>
        </a-form-item>
        <a-alert v-if="runMode === 'SHELL' && modeExecutors.length === 0" type="warning" show-icon
          message="Shell 尚未启用，或当前运行域未配置白名单脚本；请由运维登记后使用。" />
        <a-form-item label="任务参数" name="params" :rules="paramsRules">
          <JsonParameterEditor :key="`${formVisible}-${formData.id ?? 'new'}`" ref="paramsEditor" v-model:value="formData.params" :schema="formData.paramSchema" />
        </a-form-item>
        <details class="task-schema-options" :open="Boolean(formData.paramSchema)">
        <summary>参数校验（可选）</summary>
        <a-form-item label="参数 Schema" extra="约束任务参数，执行前也会校验。">
          <a-textarea v-model:value="formData.paramSchema" :rows="3" placeholder="可选 JSON Schema" />
        </a-form-item>
        </details>
        <a-divider orientation="left">高级配置</a-divider>
        <p class="task-config-note">任务定时触发与任务链独立，请避免重复配置。计划修改从当前时间重新计算；已有执行实例保留原快照。</p>
        <div class="task-advanced-fields">
        <a-form-item label="路由策略" extra="在在线且具备当前任务执行能力的节点中选择执行节点。">
          <a-select v-model:value="formData.routeStrategy" aria-label="路由策略">
            <a-select-option v-for="route in routeOptions" :key="route.value" :value="route.value">{{ route.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="调度过期策略" extra="计划延迟超过 5 秒视为过期。忽略：跳过错过的调度；立即执行一次：合并补触发一次。两者均从当前时间计算下次调度，补触发仍遵循阻塞处理策略。">
          <a-select v-model:value="formData.misfireStrategy" aria-label="调度过期策略" :disabled="!formData.autoScheduleEnabled">
            <a-select-option value="DO_NOTHING">忽略</a-select-option>
            <a-select-option value="FIRE_ONCE_NOW">立即执行一次</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="任务超时时间" :label-col="{ flex: '112px' }" :wrapper-col="{ flex: 1 }">
          <a-input-number v-model:value="formData.timeoutSec" :min="0" :max="86400" placeholder="单位：秒" style="width: 100%" />
        </a-form-item>
        <a-form-item label="失败重试次数" :label-col="{ flex: '112px' }" :wrapper-col="{ flex: 1 }" extra="不含首次执行；0 表示不重试，1 表示失败后最多再执行一次。">
          <a-input-number v-model:value="formData.maxRetry" :min="0" :max="100" style="width: 100%" />
        </a-form-item>
        <a-form-item label="阻塞处理策略" :label-col="{ flex: '112px' }" :wrapper-col="{ flex: 1 }" extra="同一任务互斥时按就绪实例 ID 串行；覆盖请求需要独立覆盖授权，一次最多覆盖 16 个旧实例。新的运行须等待旧执行确认退出；超过上限或任一实例无授权时整批拒绝，保留旧执行。作用域为任务所属平台/租户，不是单机。">
          <a-select v-model:value="formData.blockStrategy" aria-label="阻塞处理策略">
            <a-select-option value="WAIT">串行排队</a-select-option>
            <a-select-option value="DISCARD">丢弃后续调度</a-select-option>
            <a-select-option value="COVER">覆盖请求（独立控制授权）</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="是否启用" :label-col="{ flex: '112px' }" :wrapper-col="{ flex: 1 }">
          <a-switch v-model:checked="formData.enabled" />
        </a-form-item>
        <a-form-item label="重试间隔" :label-col="{ flex: '112px' }" :wrapper-col="{ flex: 1 }" extra="单位：秒；未配置时默认 60 秒。">
          <a-input-number v-model:value="retryDelaySec" :min="1" :max="86400" :precision="0" aria-label="重试间隔" style="width: 100%" />
        </a-form-item>
        </div>
        <a-alert v-if="legacyConcurrency" type="warning" show-icon
          :message="`该任务仍使用旧配置 ${legacyConcurrency}；保存后将按所选阻塞策略跨 Worker 互斥执行。已入队快照不变。`" />
      </a-form>
    </a-modal>


    <!-- 任务详情弹窗 -->
    <a-modal
      v-model:open="detailVisible"
      title="任务详情"
      :width="800"
      :footer="null"
    >
      <a-descriptions :column="2" bordered v-if="currentRecord">
        <a-descriptions-item label="ID">{{ currentRecord.id }}</a-descriptions-item>
        <a-descriptions-item label="编码">{{ currentRecord.code || '-' }}</a-descriptions-item>
        <a-descriptions-item label="名称">{{ currentRecord.name }}</a-descriptions-item>
        <a-descriptions-item label="负责人">{{ currentRecord.owner || '-' }}</a-descriptions-item>
        <a-descriptions-item label="执行器">{{ currentRecord.executor || '-' }}</a-descriptions-item>
        <a-descriptions-item label="描述" :span="2">{{ currentRecord.description || '-' }}</a-descriptions-item>
        <a-descriptions-item label="超时(秒)">{{ currentRecord.timeoutSec || '-' }}</a-descriptions-item>
        <a-descriptions-item label="最大重试">{{ currentRecord.maxRetry || 0 }}</a-descriptions-item>
        <a-descriptions-item label="路由策略">{{ routeOptions.find(route => route.value === (currentRecord.routeStrategy || 'FIRST'))?.label || currentRecord.routeStrategy }}</a-descriptions-item>
        <a-descriptions-item label="阻塞处理策略">{{ blockingLabel(currentRecord) }}</a-descriptions-item>
        <a-descriptions-item label="调度类型">{{ currentRecord.scheduleType === 'NONE' ? '无（仅手动或任务链触发）' : currentRecord.scheduleType === 'FIX_RATE' ? '固定速率' : 'CRON' }}</a-descriptions-item>
        <a-descriptions-item label="自动调度">{{ currentRecord.autoScheduleEnabled ? '开启' : '关闭（仍可手动或任务链触发）' }}</a-descriptions-item>
        <a-descriptions-item label="调度配置">{{ currentRecord.scheduleConfig || '-' }}</a-descriptions-item>
        <a-descriptions-item label="调度时区">{{ currentRecord.scheduleTimezone || 'Asia/Shanghai' }}</a-descriptions-item>
        <a-descriptions-item label="调度过期策略">{{ currentRecord.misfireStrategy === 'FIRE_ONCE_NOW' ? '立即执行一次' : '忽略' }}</a-descriptions-item>
        <a-descriptions-item label="下次调度时间">{{ currentRecord.nextTriggerAt || '-' }}</a-descriptions-item>
        <a-descriptions-item label="状态">
          <a-tag :color="currentRecord.enabled ? 'green' : 'red'">
            {{ currentRecord.enabled ? '启用' : '禁用' }}
          </a-tag>
        </a-descriptions-item>
        <a-descriptions-item label="参数" :span="2">
          <pre style="max-height: 200px; overflow: auto;">{{ formatJson(currentRecord.params) }}</pre>
        </a-descriptions-item>
        <a-descriptions-item label="重试策略" :span="2">
          <pre style="max-height: 200px; overflow: auto;">{{ formatJson(currentRecord.retryPolicy) }}</pre>
        </a-descriptions-item>
      </a-descriptions>
    </a-modal>
  </div>
    <a-modal v-model:open="runsVisible" :title="`独立执行记录：${runsTask?.name || ''}`" :width="950" :footer="null">
      <a-alert type="info" message="这里只显示单任务执行记录；任务链节点记录请在任务链运行历史中查看。" />
      <a-button class="my-2" :loading="runsLoading" @click="loadRuns">刷新状态</a-button>
      <a-table :columns="runColumns" :data-source="runs" :loading="runsLoading" row-key="id"
        :pagination="{ current: runsPage, pageSize: 10, total: runsTotal }" @change="onRunsPageChange">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'log'">
            <a-button type="link" v-if="visible('scheduling-task-run-log')" @click="handleRunLog(record.id)">执行日志</a-button>
          </template>
        </template>
      </a-table>
    </a-modal>
    <a-modal v-model:open="logVisible" title="执行日志" :width="800" :footer="null">
      <pre style="white-space: pre-wrap; overflow-wrap: anywhere">{{ runLog }}</pre>
    </a-modal>
</template>

<script setup lang="ts">
import { deadlineInput, deadlineInstant } from '../scheduleConsent'
import { ref, reactive, onMounted, onBeforeUnmount, watch, computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import type { ColumnsType } from 'ant-design-vue/es/table'
import type { Key } from 'ant-design-vue/es/_util/type'
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons-vue'
import Ajv from 'ajv'
import JsonParameterEditor from '../components/JsonParameterEditor.vue'
import { taskList, createTask, updateTask, deleteTask, getTask, getExecutors, triggerTask, listTaskRuns, getTaskInstanceLog } from '@tiny-platform/scheduling-ui/api'
import { throttle } from '../utils'
import { useSchedulingHost } from '../host'

const schedulingHost = useSchedulingHost()
const routeOptions = [
  { value: 'FIRST', label: '第一个' }, { value: 'LAST', label: '最后一个' },
  { value: 'ROUND', label: '轮询' }, { value: 'RANDOM', label: '随机' },
  { value: 'CONSISTENT_HASH', label: '一致性 HASH' },
  { value: 'LEAST_FREQUENTLY_USED', label: '最不经常使用' },
  { value: 'LEAST_RECENTLY_USED', label: '最近最久未使用' },
  { value: 'FAILOVER', label: '故障转移' }, { value: 'BUSYOVER', label: '忙碌转移' },
]
const hasTaskAction = (verb: string) => {
  const user = schedulingHost.getCurrentUser()
  const platform = user?.activeScopeType === 'PLATFORM'
  const tenant = schedulingHost.getActiveTenantId()
  const exact = platform ? user?.activeScopeId == null && user?.activeTenantId == null && tenant == null
    : user?.activeScopeType === 'TENANT' && tenant != null && String(user.activeScopeId) === String(tenant) && String(user.activeTenantId) === String(tenant)
  return exact && schedulingHost.getAuthorities().includes(`${platform ? 'platform:' : ''}scheduling:task:${verb}`)
}
const visible = schedulingHost.usePresentation?.(() => schedulingHost.getCurrentUser()?.activeScopeType === 'PLATFORM' ? '/platform/scheduling' : '/scheduling/task') ?? (() => false)
const canViewTask = computed(() => visible('scheduling-task-read') && hasTaskAction('read'))
const canReadTask = computed(() => hasTaskAction('read'))
const canCreateTask = computed(() => visible('scheduling-task-create') && hasTaskAction('create'))
const canUpdateTask = computed(() => visible('scheduling-task-update') && hasTaskAction('edit'))
const canDeleteTask = computed(() => visible('scheduling-task-delete') && hasTaskAction('delete'))
const canActivateTask = computed(() => hasTaskAction('activate'))

const loading = ref(false)
const canOperateRun = computed(() => visible('scheduling-task-execute') && hasTaskAction('execute'))
const triggeringId = ref<number | null>(null)
const runsVisible = ref(false)
const logRoute = useRoute()
const logRouter = useRouter()
const runsLoading = ref(false)
const runsTask = ref<any>(null)
const runs = ref<any[]>([])
const runsPage = ref(1)
const runsTotal = ref(0)
const logVisible = ref(false)
const runLog = ref('')
const runColumns = [
  { title: '实例 ID', dataIndex: 'id' },
  { title: '状态', dataIndex: 'status' },
  { title: '执行节点', dataIndex: 'routedWorkerId' },
  { title: '等待/失败原因', dataIndex: 'errorMessage' },
  { title: '尝试次数', dataIndex: 'attemptNo' },
  { title: '入队时间', dataIndex: 'scheduledAt' },
  { title: '更新时间', dataIndex: 'updatedAt' },
  { title: '操作', key: 'log' },
]
let runsRequest = 0
async function loadRuns() {
  if (!runsTask.value || !visible('scheduling-task-runs')) return
  const request = ++runsRequest
  runsLoading.value = true
  try {
    const response: any = await listTaskRuns(runsTask.value.id, runsPage.value - 1)
    if (request !== runsRequest) return
    runs.value = response.content || []
    runsTotal.value = Number(response.totalElements) || 0
  } catch (error: any) {
    if (request === runsRequest) message.error(error?.message || '读取执行记录失败')
  } finally {
    if (request === runsRequest) runsLoading.value = false
  }
}
function handleRuns(record: any) {
  if (!visible('scheduling-task-runs')) return
  runsVisible.value=false
  void logRouter.push({ path:logRoute.path.startsWith('/platform/')?'/platform/scheduling/task':'/scheduling/log',
    query:{...logRoute.query,panel:logRoute.path.startsWith('/platform/')?'logs':undefined,taskId:String(record.id)} })
}
async function handleQuickRuns(record: any) {
  if (!visible('scheduling-task-runs')) return
  runsTask.value = record
  runsPage.value = 1
  runs.value = []
  runsTotal.value = 0
  runsVisible.value = true
  await loadRuns()
}
function onRunsPageChange(page: { current?: number }) {
  runsPage.value = page.current || 1
  void loadRuns()
}
async function handleTrigger(record: any) {
  if (!canOperateRun.value || !record.enabled || triggeringId.value != null) return
  triggeringId.value = record.id
  try {
    const instance: any = await triggerTask(record.id)
    message.success(`任务已入队，实例 ${instance.id}；执行结果请查看执行记录`)
    await handleQuickRuns(record)
  } catch (error: any) {
    message.error(error?.message || '任务触发失败')
  } finally {
    triggeringId.value = null
  }
}
async function handleRunLog(id: number) {
  if (!visible('scheduling-task-run-log')) return
  const generation=executorGeneration
  try {
    const response = await getTaskInstanceLog(id)
    if (disposed || generation!==executorGeneration || !visible('scheduling-task-run-log')) return
    runLog.value = typeof response === 'string' ? response : JSON.stringify(response, null, 2)
    logVisible.value = true
  } catch (error: any) {
    message.error(error?.message || '读取执行日志失败')
  }
}
const refreshing = ref(false)
const formVisible = ref(false)
const saving = ref(false)
let writeIntent: {key: string; commandId: string} | undefined
const deleteIntents = new Map<string, string>()
const detailVisible = ref(false)
const formTitle = ref('新建任务')
const selectedRowKeys = ref<string[]>([])
const dataSource = ref<any[]>([])
const executors = ref<string[]>([])
const handlerCapabilities = ref<import('../api/scheduling').JobHandlerCapability[]>([])
const selectedCapability = computed(() => handlerCapabilities.value.find(c => c.id === formData.executor))
const currentRecord = ref<any>(null)
const formRef = ref<any>(null)
const paramsEditor = ref<InstanceType<typeof JsonParameterEditor> | null>(null)

const query = reactive({
  code: '',
  name: '',
})

const legacyConcurrency = ref('')
const blockLabels: Record<string, string> = { WAIT: '串行排队', DISCARD: '丢弃后续调度', COVER: '覆盖请求（独立控制授权）' }
const blockingLabel = (record: any) => record.concurrencyPolicy !== 'SINGLETON'
  ? `旧配置 ${record.concurrencyPolicy || 'PARALLEL'}（待转换）`
  : (blockLabels[record.blockStrategy] || '串行排队')
const formData = reactive({
  id: undefined as string | undefined,
  revision: '',
  executor: '',
  paramSchema: '',
  code: '',
  name: '',
  description: '',
  owner: '',
  params: '',
  timeoutSec: 0,
  maxRetry: 0,
  retryPolicy: '',
  blockStrategy: 'WAIT' as 'WAIT' | 'DISCARD' | 'COVER',
  routeStrategy: 'FIRST',
  scheduleType: 'NONE' as 'NONE' | 'CRON' | 'FIX_RATE',
  autoScheduleEnabled: false,
  executionAuthorityUntil: '',
  scheduleConfig: '',
  scheduleTimezone: 'Asia/Shanghai',
  misfireStrategy: 'DO_NOTHING' as 'DO_NOTHING' | 'FIRE_ONCE_NOW',
  enabled: true,
})

function onScheduleTypeChange(value: unknown) {
  if (value === 'NONE') { formData.autoScheduleEnabled = false; formData.scheduleConfig = ''; formData.executionAuthorityUntil = '' }
}

// Persist the registered execution identifier; no second, potentially inconsistent mode field.
const retryDelaySec = computed({
  get: () => {
    try {
      const value = JSON.parse(formData.retryPolicy || '{}').delaySec
      return Number.isInteger(value) && value > 0 && value <= 86400 ? value : 60
    } catch { return 60 }
  },
  set: (value: number | null) => {
    if (value == null || !Number.isInteger(value) || value < 1 || value > 86400) return
    let policy: Record<string, unknown> = {}
    try {
      const parsed = JSON.parse(formData.retryPolicy || '{}')
      if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) policy = parsed
    } catch { /* User explicitly replaces an invalid legacy policy with an interval. */ }
    formData.retryPolicy = JSON.stringify({ ...policy, delaySec: value })
  },
})

const runMode = computed({
  get: () => selectedCapability.value?.mode || (formData.executor.startsWith('http:') ? 'HTTP' : formData.executor.startsWith('grpc:') ? 'GRPC' : formData.executor.startsWith('shell:') ? 'SHELL' : 'BEAN'),
  set: (mode: string) => { formData.executor = mode === 'BEAN' ? '' : mode.toLowerCase() + ':' },
})
const modeExecutors = computed(() => handlerCapabilities.value.filter(c => c.mode === runMode.value).map(c => c.id))

const pagination = reactive({
  current: 1,
  pageSize: 10,
  total: 0,
  showSizeChanger: true,
  pageSizeOptions: ['10', '20', '50', '100'],
  showTotal: (total: number) => `共 ${total} 条`,
})

const columns: ColumnsType<any> = [
  { title: 'ID', dataIndex: 'id', key: 'id', width: 80 },
  { title: '编码', dataIndex: 'code', key: 'code', width: 150 },
  { title: '名称', dataIndex: 'name', key: 'name' },
  { title: 'JobHandler', dataIndex: 'executor', key: 'executor', width: 200 },
  { title: '超时(秒)', dataIndex: 'timeoutSec', key: 'timeoutSec', width: 100 },
  { title: '最大重试', dataIndex: 'maxRetry', key: 'maxRetry', width: 100 },
  { title: '阻塞处理策略', key: 'blockStrategy', width: 180 },
  { title: '状态', key: 'enabled', width: 100 },
  { title: '创建时间', dataIndex: 'createdAt', key: 'createdAt', width: 180 },
  { title: '操作', key: 'action', width: 380, fixed: 'right' as const },
]

const formatJson = (str: string | null | undefined) => {
  if (!str) return '-'
  try {
    return JSON.stringify(JSON.parse(str), null, 2)
  } catch {
    return str
  }
}

/** 当前任务独立持有参数约束。 */
const validateParamsBySchema = (_rule: unknown, value: string) => {
  const v = value == null ? '' : String(value).trim()
  let parsed: unknown
  try {
    parsed = v === '' ? {} : JSON.parse(v)
  } catch {
    return Promise.reject(new Error('请输入合法的 JSON'))
  }
  const schemaRaw = formData.paramSchema
  if (schemaRaw == null || String(schemaRaw).trim() === '') return Promise.resolve()
  let schema: object
  try {
    schema = typeof schemaRaw === 'object' ? schemaRaw : JSON.parse(schemaRaw)
  } catch {
    return Promise.reject(new Error('执行能力的参数 Schema 无效，请联系配置管理员'))
  }
  const ajv = new Ajv()
  try {
    const valid = ajv.validate(schema, parsed)
    if (!valid) return Promise.reject(new Error(ajv.errorsText() ?? '参数不符合任务类型的 Schema'))
  } catch {
    return Promise.reject(new Error('执行能力的参数 Schema 无效，请联系配置管理员'))
  }
  return Promise.resolve()
}

const paramsRules = [{ validator: validateParamsBySchema }]

let executorGeneration = 0
let detailGeneration = 0
let disposed = false
const loadExecutors = async () => {
  const generation = ++executorGeneration
  executors.value = []
  handlerCapabilities.value = []
  try {
    const catalogue = await getExecutors(true)
    if (disposed || generation !== executorGeneration) return
    handlerCapabilities.value = catalogue
    executors.value = handlerCapabilities.value.map(c => c.id)
  } catch (error: any) {
    if (disposed || generation !== executorGeneration) return
    executors.value = []
    handlerCapabilities.value = []
    message.error(error.message || '加载执行器失败')
  }
}

let listSequence = 0
const loadData = async () => {
  const generation = executorGeneration, sequence = ++listSequence
  loading.value = true
  try {
    const params = {
      current: pagination.current,
      pageSize: pagination.pageSize,
      ...query,
    }
    const res = await taskList(params)
    if (disposed || generation !== executorGeneration || sequence !== listSequence) return
    dataSource.value = res.records
    pagination.total = res.total
  } catch (error: any) {
    if (disposed || generation !== executorGeneration || sequence !== listSequence) return
    message.error(error.message || '加载数据失败')
  } finally {
    if (!disposed && generation === executorGeneration && sequence === listSequence) loading.value = false
  }
}

const handleSearch = throttle(() => {
  pagination.current = 1
  loadData()
}, 500)

const handleReset = throttle(() => {
  query.code = ''
  query.name = ''
  pagination.current = 1
  loadData()
}, 500)

const handleRefresh = throttle(() => {
  refreshing.value = true
  loadData().finally(() => {
    refreshing.value = false
  })
}, 500)

const handlePageChange = (page: number) => {
  pagination.current = page || 1
  loadData()
}

const handlePageSizeChange = (_current: number, size: number) => {
  pagination.pageSize = size || 10
  pagination.current = 1
  loadData()
}

const onSelectChange = (keys: Key[]) => {
  selectedRowKeys.value = keys.map(String)
}

const handleCreate = () => {
  ++detailGeneration
  legacyConcurrency.value = ''
  if (!canCreateTask.value) {
    message.warning('当前账户没有调度配置管理权限')
    return
  }
  writeIntent = undefined
  formTitle.value = '新建任务'
  Object.assign(formData, {
    id: undefined,
    revision: '',
    executor: '',
    paramSchema: '',
    code: '',
    name: '',
    description: '',
    owner: '',
    params: '',
    timeoutSec: 0,
    maxRetry: 0,
    retryPolicy: '',
    blockStrategy: 'WAIT',
    routeStrategy: 'FIRST',
    scheduleType: 'NONE',
    autoScheduleEnabled: false,
  executionAuthorityUntil: '',
    scheduleConfig: '',
    scheduleTimezone: 'Asia/Shanghai',
    misfireStrategy: 'DO_NOTHING',
    enabled: true,
  })
  formVisible.value = true
}

const handleEdit = async (selected: any) => {
  if (!canReadTask.value || !canUpdateTask.value) return
  const detail = ++detailGeneration
  const generation = executorGeneration
  let record: any
  try { record = await getTask(selected.id) } catch (error: any) {
    if (!disposed && generation === executorGeneration && detail === detailGeneration) message.error(error.message || '获取详情失败')
    return
  }
  if (disposed || generation !== executorGeneration || detail !== detailGeneration) return
  legacyConcurrency.value = record.concurrencyPolicy === 'SINGLETON' ? '' : (record.concurrencyPolicy || 'PARALLEL')
  if (!canUpdateTask.value) {
    message.warning('当前账户没有调度配置管理权限')
    return
  }
  writeIntent = undefined
  formTitle.value = '编辑任务'
  Object.assign(formData, {
    id: String(record.id),
    revision: String(record.revision),
    executor: record.executor || '',
    paramSchema: record.paramSchema || '',
    code: record.code || '',
    name: record.name || '',
    description: record.description || '',
    owner: record.owner || '',
    params: record.params || '',
    timeoutSec: record.timeoutSec,
    maxRetry: record.maxRetry || 0,
    retryPolicy: record.retryPolicy || '',
    blockStrategy: record.blockStrategy || 'WAIT',
    routeStrategy: record.routeStrategy || 'FIRST',
    scheduleType: record.scheduleType || 'CRON',
    autoScheduleEnabled: record.autoScheduleEnabled,
    executionAuthorityUntil: deadlineInput(record.executionAuthorityUntil),
    scheduleConfig: record.scheduleConfig || '',
    scheduleTimezone: record.scheduleTimezone || 'Asia/Shanghai',
    misfireStrategy: record.misfireStrategy || 'DO_NOTHING',
    enabled: record.enabled !== undefined ? record.enabled : true,
  })
  formVisible.value = true
}

const handleView = async (record: any) => {
  if (!canViewTask.value) return
  const detail = ++detailGeneration
  const generation = executorGeneration
  try {
    const res = await getTask(record.id)
    if (disposed || generation !== executorGeneration || detail !== detailGeneration) return
    currentRecord.value = res
    detailVisible.value = true
  } catch (error: any) {
    if (disposed || generation !== executorGeneration || detail !== detailGeneration) return
    message.error(error.message || '获取详情失败')
  }
}

const buildTaskPayload = () => ({
  executor: formData.executor,
  paramSchema: formData.paramSchema.trim() || null,
  code: String(formData.code ?? '').trim(),
  name: String(formData.name ?? '').trim(),
  description: formData.description || null,
  owner: formData.owner.trim() || null,
  params: formData.params.trim() || '{}',
  timeoutSec: formData.timeoutSec,
  maxRetry: formData.maxRetry,
  retryPolicy: formData.retryPolicy.trim() || null,
  blockStrategy: formData.blockStrategy,
  routeStrategy: formData.routeStrategy,
  scheduleType: formData.scheduleType,
  autoScheduleEnabled: formData.autoScheduleEnabled,
  executionAuthorityUntil: formData.autoScheduleEnabled ? deadlineInstant(formData.executionAuthorityUntil) : null,
  scheduleConfig: formData.scheduleConfig,
  scheduleTimezone: formData.scheduleTimezone,
  misfireStrategy: formData.misfireStrategy,
  enabled: Boolean(formData.enabled),
})

const handleSubmit = async () => {
  if (saving.value || !(formData.id ? canUpdateTask.value : canCreateTask.value)) return
  const generation = executorGeneration, editor = detailGeneration
  saving.value = true
  try {
    if (paramsEditor.value && !paramsEditor.value.validate()) return
    await formRef.value?.validate()
    if (disposed || generation !== executorGeneration || editor !== detailGeneration) return
    if (!formData.executor || !executors.value.includes(formData.executor)) { message.error('请选择已注册的执行器'); return }
    if (!formData.code.trim()) { message.error('请输入任务编码'); return }
    const definition = buildTaskPayload()
    const id = formData.id, revision = formData.revision
    const key = JSON.stringify([id, revision, definition])
    if (writeIntent?.key !== key) writeIntent = {key, commandId:crypto.randomUUID()}
    const command = {commandId:writeIntent.commandId,definition}
    if (id) await updateTask(id,{...command,expectedRevision:revision})
    else await createTask(command)
    if (disposed || generation !== executorGeneration || editor !== detailGeneration) return
    message.success(id ? '更新成功' : '创建成功')
    writeIntent = undefined
    formVisible.value = false
    void loadData()
  } catch (error: any) {
    if (!disposed && generation === executorGeneration && editor === detailGeneration) message.error(error.message || '操作失败')
  } finally { if (generation === executorGeneration) saving.value = false }
}

const handleCancel = () => { ++detailGeneration; formVisible.value = false; writeIntent = undefined }

const handleDelete = async (record: any) => {
  if (!canDeleteTask.value) return
  const generation = executorGeneration
  const id = String(record.id), revision = String(record.revision)
  const key = JSON.stringify([id,revision])
  if (!deleteIntents.has(key)) deleteIntents.set(key,crypto.randomUUID())
  try {
    await deleteTask(id,{commandId:deleteIntents.get(key)!,expectedRevision:revision})
    if (disposed || generation !== executorGeneration) return
    deleteIntents.delete(key)
    message.success('删除成功')
    void loadData()
  } catch (error: any) {
    if (!disposed && generation === executorGeneration) message.error(error.message || '删除失败')
  }
}

watch(() => {
  const user = schedulingHost.getCurrentUser()
  return JSON.stringify([user?.id, user?.userId, user?.activeScopeType, user?.activeScopeId,
    user?.activeTenantId, schedulingHost.getActiveTenantId(), user?.permissionsVersion, [...schedulingHost.getAuthorities()].sort(),['read','create','update','delete','execute','runs','run-log'].map(key=>visible(`scheduling-task-${key}`))])
}, () => {
  ++detailGeneration
  ++runsRequest
  runsVisible.value=false
  logVisible.value=false
  runs.value=[]
  runLog.value=''
  ++executorGeneration
  writeIntent = undefined
  deleteIntents.clear()
  saving.value = false
  executors.value = []
  handlerCapabilities.value = []
  Object.assign(formData, {id:undefined,executor:'',paramSchema:'',params:'',description:'',retryPolicy:'',owner:'',code:'',name:''})
  formVisible.value = false
  detailVisible.value = false
  currentRecord.value = null
  dataSource.value = []
  pagination.total = 0
  loading.value = false
  void loadExecutors()
  void loadData()
}, { flush: 'sync' })
onBeforeUnmount(() => { disposed = true; ++executorGeneration })
onMounted(async () => {
  await loadExecutors()
  if (disposed) return
  loadData()
})
</script>

<style scoped>
.content-container {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: #fff;
}

.content-card {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
  background: #fff;
}

.form-container {
  padding: 24px;
  border-bottom: 1px solid #f0f0f0;
}

.toolbar-container {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 8px 24px;
  border-bottom: 1px solid #f0f0f0;
}

.table-container {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.table-scroll-container {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding-bottom: 12px;
}

:deep(.bottom-pagination-table) {
  min-width: 0;
  width: 100%;
}

:deep(.bottom-pagination-table .ant-table-thead > tr > th),
:deep(.bottom-pagination-table .ant-table-tbody > tr > td) {
  white-space: nowrap;
}

.pagination-container {
  position: sticky;
  bottom: 0;
  z-index: 2;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  min-height: 56px;
  padding: 12px 24px;
  border-top: 1px solid #f0f0f0;
  background: #fff;
}

.table-title {
  font-size: 16px;
  font-weight: 500;
}

.table-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.toolbar-btn {
  padding: 0;
}

.action-icon {
  cursor: pointer;
  font-size: 16px;
  color: #666;
  transition: color 0.3s;
}

.action-icon:hover {
  color: #1677ff;
}

.ml-2 {
  margin-left: 8px;
}

.task-basic-fields,
.task-config-fields,
.task-advanced-fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  column-gap: 24px;
}

.task-editor-form :deep(.ant-form-item-row) {
  flex-wrap: nowrap;
}

.task-editor-form :deep(.ant-form-item-label) {
  flex: 0 0 112px !important;
  max-width: 112px;
}

.task-editor-form :deep(.ant-form-item-control) {
  flex: 1 1 0 !important;
  min-width: 0;
  max-width: none;
}

.task-editor-form :deep(.ant-form-item) {
  margin-bottom: 20px;
}

.task-editor-form :deep(.ant-divider) {
  margin: 16px 0 20px;
}

.task-editor-form :deep(.ant-form-item-extra),
.task-config-note {
  color: #8c8c8c;
  font-size: 12px;
  line-height: 1.6;
}

.task-config-note { margin: 0 0 16px; }
:global(.task-editor-modal .ant-modal-body) {
  scrollbar-width: none;
}

:global(.task-editor-modal .ant-modal-body::-webkit-scrollbar) {
  display: none;
  width: 0;
}

.task-schema-options { margin: 0 0 12px 112px; }
.task-schema-options summary { cursor: pointer; color: #595959; margin-bottom: 12px; }
.task-schema-options :deep(.ant-form-item-label) { display: none; }

@media (max-width: 600px) {
  .task-basic-fields,
  .task-config-fields,
  .task-advanced-fields {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
