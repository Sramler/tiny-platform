<!-- eslint-disable vue/multi-word-component-names -->
<template>
  <div class="content-container" style="position: relative">
    <div class="content-card">
      <!-- 搜索表单 -->
      <div class="form-container">
        <a-form layout="inline" :model="query">
          <a-form-item label="任务名称">
            <a-input v-model:value="query.name" placeholder="请输入任务名称" />
          </a-form-item>
          <a-form-item v-if="!inbox" label="流程实例ID">
            <a-input v-model:value="query.processInstanceId" placeholder="请输入流程实例ID" />
          </a-form-item>
          <a-form-item v-if="!inbox" label="指派人">
            <a-input v-model:value="query.assignee" placeholder="请输入指派人" />
          </a-form-item>
          <a-form-item v-if="!inbox" label="状态">
            <a-select
              v-model:value="query.status"
              placeholder="选择状态"
              allow-clear
              style="width: 120px"
            >
              <a-select-option value="">全部状态</a-select-option>
              <a-select-option value="unassigned">未分配</a-select-option>
              <a-select-option value="assigned">已分配</a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item>
            <a-button type="primary" @click="throttledSearch">搜索</a-button>
            <a-button class="ml-2" @click="throttledReset">重置</a-button>
          </a-form-item>
        </a-form>
      </div>

      <div class="toolbar-container">
        <div class="table-title">{{ inbox ? '我的待办' : '任务列表' }}</div>
        <div class="table-actions">
          <div v-if="selectedRowKeys.length > 0" class="batch-actions">
            <a-button type="primary" v-if="mayShow('batch-claim')" :disabled="!canBatchClaim" @click="throttledBatchClaim" class="toolbar-btn">
              <template #icon>
                <UserAddOutlined />
              </template>
              批量领取 ({{ selectedRowKeys.length }})
            </a-button>
            <a-button type="primary" danger v-if="mayShow('batch-complete')" :disabled="!canBatchComplete" @click="throttledBatchComplete" class="toolbar-btn">
              <template #icon>
                <CheckCircleOutlined />
              </template>
              批量完成 ({{ selectedRowKeys.length }})
            </a-button>
            <a-button @click="clearSelection" class="toolbar-btn">
              <template #icon>
                <CloseOutlined />
              </template>
              取消选择
            </a-button>
          </div>

          <a-button type="link" @click="goToModeling" class="toolbar-btn">
            <template #icon>
              <PlusOutlined />
            </template>
            新建流程
          </a-button>
          <a-tooltip title="刷新">
            <span class="action-icon" @click="throttledRefresh">
              <ReloadOutlined :spin="refreshing" />
            </span>
          </a-tooltip>
        </div>
      </div>

      <!-- 收件箱视图：共享待办（可领取的候选池）/ 我的待办（已指派给我）/ 混合待办（两者并集）。
           选择按用户记住在本地，下次进入沿用；三个视图都按行提供领取、退回、办理。 -->
      <div v-if="inbox" class="view-tabs-container">
        <a-tabs v-model:activeKey="view" size="small">
          <a-tab-pane key="shared" tab="共享待办" />
          <a-tab-pane key="mine" tab="我的待办" />
          <a-tab-pane key="mixed" tab="混合待办" />
        </a-tabs>
      </div>

      <div class="table-container" ref="tableContentRef">
        <div class="table-scroll-container" ref="tableScrollContainerRef">
          <a-table
            :columns="visibleColumns"
            :data-source="dataSource"
            :loading="loading"
            :pagination="false"
            :row-selection="rowSelection"
            :scroll="{ x: 1200, y: tableBodyHeight }"
            :row-key="(record: any) => String(record.id)"
            bordered
            :custom-row="onCustomRow"
            :row-class-name="getRowClassName"
            @change="handleTableChange"
          >
            <template #bodyCell="{ column, record }">
              <!-- 任务名称 -->
              <template v-if="column.key === 'name'">
                <a-button type="link" size="small" @click="viewTaskDetail(record)">
                  {{ record.name }}
                </a-button>
              </template>

              <!-- 状态 -->
              <template v-if="column.key === 'status'">
                <a-tag :color="getStatusColor(record.status)">
                  {{ getStatusText(record.status) }}
                </a-tag>
              </template>

              <!-- 优先级 -->
              <template v-if="column.key === 'priority'">
                <a-tag :color="getPriorityColor(record.priority)">
                  {{ getPriorityText(record.priority) }}
                </a-tag>
              </template>

              <!-- 指派人 -->
              <template v-if="column.key === 'assignee'">
                <span v-if="record.assignee">{{ record.assignee }}</span>
                <a-tag v-else color="orange">未分配</a-tag>
              </template>

              <!-- 持有状态：区分「可领取」「我持有」「他人持有」，退回后行仍留在列表里 -->
              <template v-if="column.key === 'ownership'">
                <a-tag :color="ownershipColor(record)">{{ ownershipText(record) }}</a-tag>
              </template>

              <!-- 创建时间 -->
              <template v-if="column.key === 'createTime'">
                {{ formatDateTime(record.createTime) }}
              </template>

              <!-- 截止时间 -->
              <template v-if="column.key === 'dueDate'">
                <span v-if="record.dueDate" :class="getDueDateClass(record.dueDate)">
                  {{ formatDateTime(record.dueDate) }}
                </span>
                <span v-else class="text-gray-400">无</span>
              </template>

              <!-- 操作列 -->
              <template v-if="column.key === 'action'">
                <a-space>
                  <!-- 领取任务 -->
                  <a-button
                    type="link"
                    size="small"
                    @click="claimTask(record)"
                    v-if="hasTaskAction(record, 'claim')"
                  >
                    领取
                  </a-button>

                  <!-- 退回候选池：只对「我持有」的行出现，后端会再校验一次 -->
                  <a-button
                    type="link"
                    size="small"
                    danger
                    @click="confirmRelease(record)"
                    v-if="hasTaskAction(record, 'release')"
                  >
                    退回
                  </a-button>

                  <!-- 完成任务 -->
                  <a-button
                    type="link"
                    size="small"
                    @click="inbox ? viewTaskDetail(record) : completeTask(record)"
                    v-if="hasTaskAction(record, 'complete')"
                  >
                    {{ inbox ? '办理' : '完成' }}
                  </a-button>

                  <!-- 查看详情 -->
                  <a-button type="link" size="small" @click="viewTaskDetail(record)">
                    详情
                  </a-button>

                  <!-- 查看流程实例 -->
                  <a-button v-if="!inbox" type="link" size="small" @click="viewProcessInstance(record)">
                    流程
                  </a-button>
                </a-space>
              </template>
            </template>
          </a-table>
        </div>
        <div class="pagination-container" ref="paginationRef">
          <a-pagination
            v-model:current="pagination.current"
            :page-size="pagination.pageSize"
            :total="pagination.total"
            :show-size-changer="pagination.showSizeChanger"
            :page-size-options="paginationConfig.pageSizeOptions"
            :show-total="pagination.showTotal"
            @change="handlePageChange"
            @showSizeChange="handlePageSizeChange"
            :locale="{ items_per_page: '条/页' }"
          />
        </div>
      </div>
    </div>

    <!-- 任务详情弹窗 -->
    <a-modal v-model:open="showTaskDetail" title="任务详情" :footer="null" :mask-closable="!inbox" width="800px">
      <div v-if="currentTask">
        <a-descriptions :column="2" bordered>
          <a-descriptions-item v-if="!inbox" label="任务ID">{{ currentTask.id }}</a-descriptions-item>
          <a-descriptions-item label="任务名称">{{ currentTask.name }}</a-descriptions-item>
          <a-descriptions-item v-if="!inbox" label="流程实例ID">{{
            currentTask.processInstanceId
          }}</a-descriptions-item>
          <a-descriptions-item v-if="!inbox" label="指派人">{{
            currentTask.assignee || '未分配'
          }}</a-descriptions-item>
          <a-descriptions-item label="创建时间">{{
            formatDateTime(currentTask.createTime)
          }}</a-descriptions-item>
          <a-descriptions-item v-if="!inbox" label="记录所属租户ID">{{
            currentTask.recordTenantId || '-'
          }}</a-descriptions-item>
        </a-descriptions>

        <!-- 任务表单 -->
        <div v-if="!inbox || hasTaskAction(currentTask, 'complete')" class="mt-4">
          <h4>{{ inbox ? '办理意见' : '任务表单' }}</h4>
          <a-form
            :model="taskForm"
            :label-col="{ span: 6 }"
            :wrapper-col="{ span: 18 }"
            @finish="submitTaskForm"
          >
            <a-form-item label="审批意见">
              <a-textarea v-model:value="taskForm.comment" :rows="4" placeholder="请输入审批意见" />
            </a-form-item>
            <a-form-item label="审批结果">
              <a-radio-group v-model:value="taskForm.result">
                <a-radio v-for="decision in decisionOptions" :key="decision" :value="decision">
                  {{ decisionLabel(decision) }}
                </a-radio>
              </a-radio-group>
            </a-form-item>
            <a-form-item :wrapper-col="{ offset: 6, span: 18 }">
              <a-space>
                <a-button v-if="hasTaskAction(currentTask, 'complete')" type="primary" html-type="submit">提交</a-button>
                <a-button @click="showTaskDetail = false">取消</a-button>
              </a-space>
            </a-form-item>
          </a-form>
        </div>
      </div>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted, onBeforeUnmount, nextTick, watch, computed } from 'vue'
import { useRoute, useRouter, type LocationQueryRaw } from 'vue-router'
import { message, Modal } from 'ant-design-vue'
import type { ColumnsType } from 'ant-design-vue/es/table'
import {
  UserAddOutlined,
  CheckCircleOutlined,
  ReloadOutlined,
  CloseOutlined,
  PlusOutlined,
} from '@ant-design/icons-vue'
import { useThrottle } from '../utils/debounce'
import { taskApi, type Task } from '../api/process'
import { useWorkflowHost } from '../host'
import {
  getActiveTenantId,
  resolveActiveTenantQueryValue,
  withActiveTenantQuery,
} from '@tiny-platform/workflow-ui/tenant-utils'
import {
  buildPlatformProcessRouteQuery,
  buildPlatformProcessTabPath,
  isPlatformRuntimePath,
} from '../utils/platformRuntime'

const route = useRoute()
const router = useRouter()

// 响应式数据
const loading = ref(false)
const dataSource = ref<Task[]>([])
const selectedRowKeys = ref<string[]>([])
const showTaskDetail = ref(false)
const currentTask = ref<Task | null>(null)
const refreshing = ref(false)

function resolveLocalActiveTenantId() {
  if (isPlatformRuntimePath(route.path, 'process')) {
    return ''
  }
  return getActiveTenantId() ?? ''
}

function resolveInitialActiveTenantId() {
  if (isPlatformRuntimePath(route.path, 'process')) {
    return ''
  }
  return resolveActiveTenantQueryValue(route.query) ?? resolveLocalActiveTenantId()
}

async function syncActiveTenantContextToRoute(activeTenantId: string | null | undefined) {
  if (isPlatformRuntimePath(route.path, 'process')) {
    return
  }
  const currentTenant = resolveActiveTenantQueryValue(route.query) ?? ''
  const nextTenant = activeTenantId || ''
  if (currentTenant === nextTenant) {
    return
  }
  await router.replace({
    query: withActiveTenantQuery({ ...route.query }, nextTenant || null),
  })
}

function resolveCurrentActiveTenant() {
  if (isPlatformRuntimePath(route.path, 'process')) {
    return ''
  }
  return resolveActiveTenantQueryValue(route.query) ?? resolveLocalActiveTenantId()
}

function openProcessTab(tab: string, extraQuery: Record<string, unknown> = {}) {
  if (isPlatformRuntimePath(route.path, 'process')) {
    const query = {
      ...buildPlatformProcessRouteQuery(route.query),
      ...extraQuery,
    } as LocationQueryRaw
    const resolved = router.resolve({
      path: buildPlatformProcessTabPath(tab),
      query,
    })
    window.open(resolved.href, '_blank')
    return
  }

  const targetPath = tab === 'instance' ? '/process/instance' : '/process/modeling'
  const queryParams = withActiveTenantQuery(extraQuery, resolveCurrentActiveTenant())
  const search = new URLSearchParams()
  Object.entries(queryParams).forEach(([key, value]) => {
    if (value != null && value !== '') {
      search.append(key, String(value))
    }
  })
  window.open(`${targetPath}?${search.toString()}`, '_blank')
}

// 查询参数
const query = reactive({
  name: '',
  processInstanceId: '',
  assignee: '',
  status: '',
})

// 审批决策的合法值由后端按流程定义下发（task.allowedDecisions），页面不再硬编码决策集。
// 这里只负责把值翻译成中文；未登记的值直接显示原值，新增决策不必改前端。
const DECISION_LABELS: Record<string, string> = { APPROVE: '同意', RETURN: '退回' }
const FALLBACK_DECISIONS = ['APPROVE', 'RETURN']
const decisionLabel = (value: string) => DECISION_LABELS[value] ?? value
const decisionOptions = computed<string[]>(() => {
  const declared = currentTask.value?.allowedDecisions
  return declared && declared.length > 0 ? declared : FALLBACK_DECISIONS
})
const defaultDecision = computed(() => decisionOptions.value[0] ?? 'APPROVE')

// 任务表单。result 的取值只能来自 decisionOptions，即流程定义声明的那套词表。
const taskForm = reactive({
  comment: '',
  result: defaultDecision.value,
})

const presentation = useWorkflowHost().usePresentation?.(() => useWorkflowHost().getCurrentPrincipal()?.activeScopeType === 'PLATFORM' ? '/platform/process' : '/process/task') ?? { visible: () => false }
const props = defineProps<{ inbox?: boolean }>()
// 任务列表页仍按 UI action 判定；收件箱的三个视图按行能力判定，行级授权由后端 allowedActions 给出。
const mayShow = (action: string) => props.inbox
  ? ['claim', 'complete', 'release'].includes(action)
  : presentation.visible(`process-task-${action}`)

// 获取认证状态
const user = computed(() => useWorkflowHost().getCurrentPrincipal())

type InboxView = 'shared' | 'mine' | 'mixed'
type TaskAction = 'claim' | 'complete' | 'release'
const INBOX_VIEWS: readonly InboxView[] = ['shared', 'mine', 'mixed']
const VIEW_STORAGE_KEY = 'tiny-workflow:inbox-view'
const view = ref<InboxView>('mixed')

function viewStorageKey() {
  return `${VIEW_STORAGE_KEY}:${user.value?.id ?? user.value?.userId ?? 'anonymous'}`
}
function isInboxView(value: unknown): value is InboxView {
  return typeof value === 'string' && (INBOX_VIEWS as readonly string[]).includes(value)
}
/** 深链优先，其次是本机记住的偏好，最后落到混合待办。 */
function resolveInitialView(): InboxView {
  if (isInboxView(route.query.view)) return route.query.view
  try {
    const stored = globalThis.localStorage?.getItem(viewStorageKey())
    if (isInboxView(stored)) return stored
  } catch {
    // 隐私模式下 localStorage 不可用，退回默认视图即可
  }
  return 'mixed'
}
function persistView(next: InboxView) {
  try {
    globalThis.localStorage?.setItem(viewStorageKey(), next)
  } catch {
    // 存不下不影响本次使用
  }
}

function hasTaskAction(task: Task | Record<string, any>, action: TaskAction) {
  return mayShow(action) && task.allowedActions?.includes(action) === true
}

/** 退回后行不会消失：它回到候选池，同角色成员都能再看到，所以必须把持有状态摆出来。 */
function ownershipText(record: Task | Record<string, any>) {
  const assignee = record.assignee
  if (!assignee) return '未领取'
  const me = String(user.value?.id ?? user.value?.userId ?? '')
  return String(assignee) === me ? '我持有' : `他人持有（${assignee}）`
}
function ownershipColor(record: Task | Record<string, any>) {
  const assignee = record.assignee
  if (!assignee) return 'orange'
  const me = String(user.value?.id ?? user.value?.userId ?? '')
  return String(assignee) === me ? 'blue' : 'default'
}
/** 每条任务按自己流程声明的首个决策提交，批量完成不跨流程猜词。 */
function firstDecisionOf(taskId: string) {
  return dataSource.value.find(task => task.id === taskId)?.allowedDecisions?.[0] ?? 'APPROVE'
}
const canBatchClaim = computed(() => mayShow('batch-claim') && selectedRowKeys.value.length > 0 && selectedRowKeys.value.every(
  id => dataSource.value.some(task => task.id === id && task.allowedActions?.includes('claim'))))
const canBatchComplete = computed(() => mayShow('batch-complete') && selectedRowKeys.value.length > 0 && selectedRowKeys.value.every(
  id => dataSource.value.some(task => task.id === id && task.allowedActions?.includes('complete'))))

// 表格相关引用
const tableContentRef = ref<HTMLElement | null>(null)
const tableScrollContainerRef = ref<HTMLElement | null>(null)
const paginationRef = ref<HTMLElement | null>(null)
const tableBodyHeight = ref(400)

// 分页配置
const pagination = ref({
  current: 1,
  pageSize: 10,
  total: 0,
  showSizeChanger: true,
  pageSizeOptions: ['10', '20', '30', '40', '50'],
  showTotal: (total: number) => `共 ${total} 条`,
})

const paginationConfig = computed(() => {
  const config = {
    current: Number(pagination.value.current) || 1,
    pageSize: Number(pagination.value.pageSize) || 10,
    showSizeChanger: pagination.value.showSizeChanger,
    pageSizeOptions: pagination.value.pageSizeOptions,
    total: Number(pagination.value.total) || 0,
    showTotal: pagination.value.showTotal,
  }
  return config
})

// 表格列配置
const columns: ColumnsType<Task> = [
  {
    title: '任务名称',
    dataIndex: 'name',
    key: 'name',
    width: 200,
    fixed: 'left' as const,
  },
  {
    title: '优先级',
    dataIndex: 'priority',
    key: 'priority',
    width: 80,
  },
  {
    title: '流程实例ID',
    dataIndex: 'processInstanceId',
    key: 'processInstanceId',
    width: 150,
  },
  {
    title: '指派人',
    dataIndex: 'assignee',
    key: 'assignee',
    width: 120,
  },
  {
    title: '持有状态',
    key: 'ownership',
    width: 130,
  },
  {
    title: '状态',
    dataIndex: 'status',
    key: 'status',
    width: 100,
  },
  {
    title: '创建时间',
    dataIndex: 'createTime',
    key: 'createTime',
    width: 160,
  },
  {
    title: '截止时间',
    dataIndex: 'dueDate',
    key: 'dueDate',
    width: 160,
  },
  {
    title: '记录所属租户ID',
    dataIndex: 'recordTenantId',
    key: 'recordTenantId',
    width: 120,
  },
  {
    title: '操作',
    key: 'action',
    width: 240,
    fixed: 'right' as const,
  },
]

const visibleColumns = computed(() => props.inbox
  ? columns.filter(column => ['name', 'priority', 'ownership', 'createTime', 'dueDate', 'action'].includes(String(column.key)))
  : columns)

// 行选择配置
const rowSelection = computed(() => ({
  selectedRowKeys: selectedRowKeys.value,
  onChange: (keys: Array<string | number>) => {
    selectedRowKeys.value = keys.map(String)
  },
  getCheckboxProps: (record: Task) => ({
    disabled: !(['claim', 'complete'] as const).some(action => mayShow(`batch-${action}`) && record.allowedActions?.includes(action)),
  }),
}))

// Each response belongs to its request generation; stale results cannot restore prior rows.
let taskRequestGeneration = 0
let disposed = false
async function fetchTasks() {
  if (disposed) return
  // 收件箱按视图取行，不再靠 assignee/status 推断；任务列表页保持原有筛选。
  if (props.inbox && (user.value?.id ?? user.value?.userId) == null) return
  const generation = ++taskRequestGeneration
  loading.value = true
  dataSource.value = []
  selectedRowKeys.value = []
  pagination.value.total = 0
  try {
    const result = await taskApi.getTasks({
      name: query.name || undefined,
      processInstanceId: props.inbox ? undefined : query.processInstanceId || undefined,
      assignee: props.inbox ? undefined : query.assignee || undefined,
      status: props.inbox ? undefined : query.status === 'assigned' || query.status === 'unassigned' ? query.status : undefined,
      view: props.inbox ? view.value : undefined,
      page: pagination.value.current - 1,
      size: pagination.value.pageSize,
    })
    if (generation !== taskRequestGeneration) return
    dataSource.value = result.content
    pagination.value.total = result.totalElements
    if (currentTask.value) {
      currentTask.value = result.content.find((task) => task.id === currentTask.value?.id) ?? null
      if (!currentTask.value) showTaskDetail.value = false
    }
  } catch (error) {
    if (generation !== taskRequestGeneration) return
    currentTask.value = null
    showTaskDetail.value = false
    message.error('获取任务列表失败')
  } finally {
    if (generation === taskRequestGeneration) loading.value = false
  }
}

// 搜索
async function handleSearch() {
  pagination.value.current = 1
  await fetchTasks()
}

// 重置
async function handleReset() {
  Object.keys(query).forEach((key) => {
    query[key as keyof typeof query] = ''
  })
  pagination.value.current = 1
  await fetchTasks()
}

/** 后端拒绝时把原因带出来；领取冲突最常见的原因是别人先一步领走了。 */
function taskErrorText(error: unknown, fallback: string) {
  const response = (error as { response?: { data?: { error?: string; message?: string } } })?.response
  const detail = response?.data?.error || response?.data?.message
  return detail ? `${fallback}：${detail}` : fallback
}

// 领取任务
async function claimTask(task: Task | Record<string, any>) {
  if (!hasTaskAction(task, 'claim')) return
  const generation = taskRequestGeneration
  try {
    await taskApi.claimTask(task.id)
    if (disposed || generation !== taskRequestGeneration || !hasTaskAction(task, 'claim')) return
    message.success('任务领取成功')
    await fetchTasks()
  } catch (error) {
    console.error('领取任务失败:', error)
    message.error(taskErrorText(error, '领取任务失败，该任务可能已被他人领取'))
    // 冲突后必须刷新：行上的能力已经变了，继续显示旧按钮只会诱导重复点击。
    if (!disposed) await fetchTasks()
  }
}

// 退回候选池
async function releaseTask(task: Task | Record<string, any>) {
  if (!hasTaskAction(task, 'release')) return
  const generation = taskRequestGeneration
  try {
    await taskApi.releaseTask(task.id)
    if (disposed || generation !== taskRequestGeneration) return
    message.success('任务已放回候选池')
    await fetchTasks()
  } catch (error) {
    console.error('退回任务失败:', error)
    message.error(taskErrorText(error, '退回任务失败'))
    if (!disposed) await fetchTasks()
  }
}

function confirmRelease(task: Task | Record<string, any>) {
  if (!hasTaskAction(task, 'release')) return
  Modal.confirm({
    title: '退回这条待办？',
    content: '退回后任务回到候选池，同角色的其他成员可以领取；弹窗里未提交的办理意见会丢失。',
    okText: '退回',
    okType: 'danger',
    cancelText: '取消',
    onOk: () => releaseTask(task),
  })
}

// 完成任务
async function completeTask(task: Task | Record<string, any>) {
  if (!hasTaskAction(task, 'complete')) return
  const generation = taskRequestGeneration
  try {
    await taskApi.completeTask({
      taskId: task.id,
      variables: {
        result: taskForm.result,
        comment: taskForm.comment,
      },
    })
    if (disposed || generation !== taskRequestGeneration || !hasTaskAction(task, 'complete')) return
    message.success('任务完成成功')
    showTaskDetail.value = false
    await fetchTasks()
  } catch (error) {
    console.error('完成任务失败:', error)
    message.error('完成任务失败')
  }
}

// 查看任务详情
function viewTaskDetail(task: Task | Record<string, any>) {
  currentTask.value = task as Task
  showTaskDetail.value = true
  // 重置表单：默认选中流程声明的首个决策
  taskForm.comment = ''
  taskForm.result = defaultDecision.value
}

// 查看流程实例
function viewProcessInstance(task: Task | Record<string, any>) {
  openProcessTab('instance', { instanceId: task.processInstanceId })
}

// Each selected task is an independently authorized mutation; report partial progress explicitly.
async function runSelectedTasks(action: 'claim' | 'complete') {
  if (!(action === 'claim' ? canBatchClaim.value : canBatchComplete.value)) return
  const ids = [...selectedRowKeys.value]
  const generation = taskRequestGeneration
  let succeeded = 0
  try {
    for (const taskId of ids) {
      if (disposed || generation !== taskRequestGeneration || !mayShow(`batch-${action}`)) throw new Error('授权视图已变化')
      if (action === 'claim') await taskApi.claimTask(taskId)
      else await taskApi.completeTask({ taskId, variables: { result: firstDecisionOf(taskId) } })
      succeeded++
    }
    if (!disposed && generation === taskRequestGeneration) message.success(`已处理 ${succeeded} 个任务`)
  } catch {
    if (!disposed) message.error(`操作已停止，${succeeded}/${ids.length} 个任务已处理，请刷新后确认剩余任务`)
  } finally {
    selectedRowKeys.value = []
    if (!disposed) await fetchTasks()
  }
}
async function batchClaim() { await runSelectedTasks('claim') }
async function batchComplete() { await runSelectedTasks('complete') }

// 刷新
async function refresh() {
  refreshing.value = true
  try {
    await fetchTasks()
  } finally {
    refreshing.value = false
  }
}

// 清除选择
function clearSelection() {
  selectedRowKeys.value = []
}

// 跳转到流程建模
function goToModeling() {
  openProcessTab('modeling')
}

// 表格行选择处理
function getRowClassName(record: { id: string }) {
  if (selectedRowKeys.value.includes(record.id)) {
    return 'checkbox-selected-row'
  }
  return ''
}

function onCustomRow(record: Task) {
  return {
    onClick: (event: MouseEvent) => {
      if ((event.target as HTMLElement).closest('.ant-checkbox-wrapper')) return
      if (!(['claim', 'complete'] as const).some(action => mayShow(`batch-${action}`) && record.allowedActions?.includes(action))) return

      const recordId = String(record.id)
      const isSelected = selectedRowKeys.value.includes(recordId)

      if (isSelected && selectedRowKeys.value.length === 1) {
        selectedRowKeys.value = []
      } else {
        selectedRowKeys.value = [recordId]
      }
    },
  }
}

// 表格变化处理
function handleTableChange(pag: { current?: number; pageSize?: number }) {
  if (pag && typeof pag.current === 'number') {
    pagination.value.current = pag.current
  }
  if (pag && typeof pag.pageSize === 'number') {
    pagination.value.pageSize = pag.pageSize
  }
  fetchTasks()
}

// 分页处理
function handlePageChange(page: number) {
  pagination.value.current = page || 1
  fetchTasks()
}

function handlePageSizeChange(current: number, size: number) {
  pagination.value.pageSize = size || 10
  pagination.value.current = 1
  fetchTasks()
}

// 动态计算表格高度
function updateTableBodyHeight() {
  nextTick(() => {
    if (tableContentRef.value && paginationRef.value) {
      const tableHeader = tableContentRef.value.querySelector('.ant-table-header') as HTMLElement
      const containerHeight = tableContentRef.value.clientHeight
      const paginationHeight = paginationRef.value.clientHeight
      const tableHeaderHeight = tableHeader ? tableHeader.clientHeight : 55
      const bodyHeight = containerHeight - paginationHeight - tableHeaderHeight
      tableBodyHeight.value = Math.max(bodyHeight, 200)
    }
  })
}

// 提交任务表单
async function submitTaskForm() {
  if (!currentTask.value || !hasTaskAction(currentTask.value, 'complete')) return

  const generation = taskRequestGeneration
  const task = currentTask.value
  try {
    await taskApi.completeTask({
      taskId: currentTask.value.id,
      variables: {
        result: taskForm.result,
        comment: taskForm.comment,
      },
    })
    if (disposed || generation !== taskRequestGeneration || !hasTaskAction(task, 'complete')) return
    message.success('任务提交成功')
    showTaskDetail.value = false
    await fetchTasks()
  } catch (error) {
    if (disposed || generation !== taskRequestGeneration) return
    const response = (error as { response?: { status?: number; data?: { code?: string } } })?.response
    if (response?.status === 409 && response.data?.code === 'WORKFLOW_TASK_ENDED') {
      showTaskDetail.value = false
      currentTask.value = null
      message.warning('该待办已结束，列表已刷新')
      await fetchTasks()
      return
    }
    console.error('提交任务失败:', error)
    message.error('提交任务失败')
  }
}

// 工具函数
function formatDateTime(value: string | number | Date) {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return ''
  return new Intl.DateTimeFormat('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: false,
  })
    .format(date)
    .replace(/\//g, '-')
}

function getStatusColor(status: string) {
  const colorMap: Record<string, string> = {
    unassigned: 'orange',
    assigned: 'blue',
    completed: 'green',
  }
  return colorMap[status] || 'default'
}

function getStatusText(status: string) {
  const textMap: Record<string, string> = {
    unassigned: '未分配',
    assigned: '已分配',
    completed: '已完成',
  }
  return textMap[status] || status
}

function getPriorityColor(priority: number | undefined) {
  if (!priority) return 'default'
  if (priority >= 80) return 'red'
  if (priority >= 60) return 'orange'
  if (priority >= 40) return 'blue'
  return 'green'
}

function getPriorityText(priority: number | undefined) {
  if (!priority) return '普通'
  if (priority >= 80) return '紧急'
  if (priority >= 60) return '高'
  if (priority >= 40) return '中'
  return '低'
}

function getDueDateClass(dueDate: string) {
  if (!dueDate) return ''
  const now = new Date()
  const due = new Date(dueDate)
  const diffHours = (due.getTime() - now.getTime()) / (1000 * 60 * 60)

  if (diffHours < 0) return 'text-red-500 font-bold' // 已过期
  if (diffHours < 24) return 'text-orange-500 font-semibold' // 24小时内
  return 'text-gray-600' // 正常
}

// 节流函数
const throttledSearch = useThrottle(handleSearch, 500)
const throttledReset = useThrottle(handleReset, 500)
const throttledRefresh = useThrottle(refresh, 500)
const throttledBatchClaim = useThrottle(batchClaim, 1000)
const throttledBatchComplete = useThrottle(batchComplete, 1000)

// 自动刷新定时器。使用 globalThis 保持与当前类型环境一致。
let autoRefreshTimer: ReturnType<typeof globalThis.setInterval> | null = null

// 启动自动刷新
function startAutoRefresh() {
  if (autoRefreshTimer) return
  autoRefreshTimer = globalThis.setInterval(() => {
    if (props.inbox && showTaskDetail.value) return
    console.log('自动刷新任务列表...')
    fetchTasks()
  }, 30000) // 30秒自动刷新一次
}

// 停止自动刷新
function stopAutoRefresh() {
  if (autoRefreshTimer) {
    clearInterval(autoRefreshTimer)
    autoRefreshTimer = null
  }
}

// 组件挂载
onMounted(async () => {
  console.log('任务页面组件挂载，开始获取任务数据')
  await syncActiveTenantContextToRoute(resolveInitialActiveTenantId())

  // 视图偏好必须在取数前定下来，否则会用默认视图取一次再切。
  if (props.inbox) view.value = resolveInitialView()

  // 先获取用户信息，再获取任务数据
  await fetchTasks()

  if (disposed) return
  // 启动自动刷新
  startAutoRefresh()

  updateTableBodyHeight()
  window.addEventListener('resize', updateTableBodyHeight)
})

onBeforeUnmount(() => {
  disposed = true
  taskRequestGeneration++
  // 停止自动刷新
  stopAutoRefresh()
  window.removeEventListener('resize', updateTableBodyHeight)
})

watch(
  [
    () => props.inbox,
    () => user.value?.id ?? user.value?.userId,
    () => user.value?.activeScopeType,
    () => user.value?.activeTenantId,
    () => user.value?.permissionsVersion,
    resolveCurrentActiveTenant,
  ],
  () => {
    showTaskDetail.value = false
    currentTask.value = null
    pagination.value.current = 1
    void fetchTasks()
  },
)

watch(
  () => pagination.value.pageSize,
  () => {
    updateTableBodyHeight()
  },
)

// 切视图等于换了一整个列表：回到第一页、收起弹窗、清掉勾选，再重新取数。
watch(view, (next) => {
  persistView(next)
  showTaskDetail.value = false
  currentTask.value = null
  selectedRowKeys.value = []
  pagination.value.current = 1
  void fetchTasks()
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
}

.form-container {
  padding: 24px;
  border-bottom: 1px solid #f0f0f0;
  background: transparent;
  border-radius: 0;
  box-shadow: none;
}

.toolbar-container {
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-bottom: 1px solid #f0f0f0;
  background: transparent;
  border-radius: 0;
  box-shadow: none;
  padding: 8px 24px 8px 24px;
}

.table-container {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
}

.view-tabs-container {
  padding: 0 24px;
  border-bottom: 1px solid #f0f0f0;
}

.view-tabs-container :deep(.ant-tabs-nav) {
  margin-bottom: 0;
}

.table-scroll-container {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding-bottom: 12px;
}

.pagination-container {
  position: sticky;
  bottom: 0;
  z-index: 2;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  background: #fff;
  padding: 12px 24px;
  /* 上下留白，确保有足够空间垂直居中 */
  min-height: 56px;
  /* 最小高度，确保有足够的垂直空间 */
  border-top: 1px solid #f0f0f0;
}

.ml-2 {
  margin-left: 8px;
}

.table-title {
  font-size: 16px;
  font-weight: bold;
  color: #222;
}

.table-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.batch-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  background: none;
  border: none;
  border-radius: 0;
  padding: 0;
  margin-right: 0;
}

.toolbar-btn {
  border-radius: 4px;
  height: 32px;
  padding: 0 16px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
}

.action-icon {
  font-size: 18px;
  cursor: pointer;
  color: #595959;
  border-radius: 4px;
  padding: 8px;
  transition:
    color 0.2s,
    background 0.2s;
  display: flex;
  align-items: center;
  justify-content: center;
  min-width: 32px;
  min-height: 32px;
}

.action-icon:hover {
  color: #1890ff;
  background: #f5f5f5;
}

.action-icon.active {
  color: #1890ff;
  background: #e6f7ff;
}

.mt-4 {
  margin-top: 16px;
}

:deep(.ant-table-tbody > tr) {
  cursor: pointer;
  transition: background-color 0.2s ease;
  user-select: none;
}

:deep(.ant-table-tbody > tr:hover) {
  background-color: #f5f5f5 !important;
}

:deep(.ant-table-tbody > tr.checkbox-selected-row) {
  background-color: #e6f7ff !important;
}

:deep(.ant-table-tbody > tr.checkbox-selected-row:hover) {
  background-color: #bae7ff !important;
}

:deep(.ant-table-tbody > tr .ant-checkbox-wrapper) {
  pointer-events: auto;
}

:deep(.ant-table-tbody > tr td) {
  pointer-events: auto;
}

:deep(.ant-table-tbody > tr:nth-child(odd)) {
  background-color: #fafbfc;
}

:deep(.ant-table-tbody > tr:nth-child(even)) {
  background-color: #fff;
}

:deep(.ant-table-body) {
  scrollbar-width: none;
  -ms-overflow-style: none;
}

:deep(.ant-table-body::-webkit-scrollbar) {
  display: none;
}

:deep(.ant-descriptions-item-label) {
  font-weight: 600;
  color: #262626;
}
:deep(.ant-table-thead > tr > th),
:deep(.ant-table-tbody > tr > td) {
  white-space: nowrap;
}
</style>
