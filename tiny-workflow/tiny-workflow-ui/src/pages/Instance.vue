<!-- eslint-disable vue/multi-word-component-names -->
<template>
  <div class="content-container" style="position: relative">
    <div class="content-card">
      <div class="form-container">
        <a-form layout="inline" :model="query">
          <a-form-item label="流程实例ID">
            <a-input v-model:value="query.instanceId" placeholder="请输入流程实例ID" />
          </a-form-item>
          <a-form-item label="流程定义Key">
            <a-input v-model:value="query.processKey" placeholder="请输入流程定义Key" />
          </a-form-item>
          <a-form-item label="状态">
            <a-select
              v-model:value="query.state"
              placeholder="选择状态"
              allow-clear
              style="width: 120px"
            >
              <a-select-option value="">全部状态</a-select-option>
              <a-select-option value="active">活跃</a-select-option>
              <a-select-option value="suspended">暂停</a-select-option>
              <a-select-option value="completed">已结束</a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item>
            <a-button type="primary" @click="throttledSearch">搜索</a-button>
            <a-button class="ml-2" @click="throttledReset">重置</a-button>
          </a-form-item>
        </a-form>
      </div>

      <div class="toolbar-container">
        <div class="table-title">流程实例列表</div>
        <div class="table-actions">
          <div v-if="selectedRowKeys.length > 0" class="batch-actions">
            <a-button type="primary" danger v-if="mayShow('batch-suspend')" :disabled="!canSelectAction('suspend')" @click="throttledBatchSuspend" class="toolbar-btn">
              <template #icon>
                <PauseCircleOutlined />
              </template>
              批量暂停 ({{ selectedRowKeys.length }})
            </a-button>
            <a-button type="primary" v-if="mayShow('batch-activate')" :disabled="!canSelectAction('activate')" @click="throttledBatchActivate" class="toolbar-btn">
              <template #icon>
                <PlayCircleOutlined />
              </template>
              批量激活 ({{ selectedRowKeys.length }})
            </a-button>
            <a-button type="primary" danger v-if="mayShow('batch-delete')" :disabled="!canSelectAction('delete')" @click="throttledBatchDelete" class="toolbar-btn">
              <template #icon>
                <DeleteOutlined />
              </template>
              批量删除 ({{ selectedRowKeys.length }})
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
          <a-tooltip :title="showSortTooltip ? '关闭排序提示' : '开启排序提示'">
            <PoweroffOutlined
              :class="['action-icon', { active: showSortTooltip }]"
              @click="showSortTooltip = !showSortTooltip"
            />
          </a-tooltip>
          <a-popover placement="bottomRight" trigger="click" :destroyTooltipOnHide="false">
            <template #content>
              <div
                style="
                  display: flex;
                  align-items: center;
                  justify-content: space-between;
                  margin-bottom: 8px;
                "
              >
                <div style="display: flex; align-items: center">
                  <a-checkbox
                    :checked="showColumnKeys.length === allColumns.length"
                    :indeterminate="
                      showColumnKeys.length > 0 && showColumnKeys.length < allColumns.length
                    "
                    @change="onCheckAllChange"
                  />
                  <span style="font-weight: bold; margin-left: 8px">列展示/排序</span>
                </div>
                <span
                  style="font-weight: bold; color: #1677ff; cursor: pointer"
                  @click="resetColumnOrder"
                >
                  重置
                </span>
              </div>
              <VueDraggable
                v-model="draggableColumns"
                :item-key="columnItemKey"
                handle=".drag-handle"
                @end="onDragEnd"
                class="draggable-columns"
                ghost-class="sortable-ghost"
                chosen-class="sortable-chosen"
                tag="div"
              >
                <template #item="{ element: col }">
                  <div class="draggable-column-item">
                    <HolderOutlined class="drag-handle" />
                    <a-checkbox
                      :checked="showColumnKeys.includes(col.dataIndex)"
                      @change="(e: { target: { checked: boolean } }) => onCheckboxChange(col.dataIndex, e.target.checked)"
                    >
                      {{ col.title }}
                    </a-checkbox>
                  </div>
                </template>
              </VueDraggable>
            </template>
            <a-tooltip title="列设置">
              <SettingOutlined class="action-icon" />
            </a-tooltip>
          </a-popover>
        </div>
      </div>
      <div class="table-container" ref="tableContentRef">
        <div class="table-scroll-container" ref="tableScrollContainerRef">
          <a-table
            :columns="columns"
            :data-source="tableData"
            :pagination="false"
            :row-key="(record: any) => String(record.id)"
            bordered
            :loading="loading"
            @change="handleTableChange"
            :row-selection="rowSelection"
            :custom-row="onCustomRow"
            :row-class-name="getRowClassName"
            :scroll="{ x: 'max-content', y: tableBodyHeight }"
            :locale="tableLocale"
            :show-sorter-tooltip="showSortTooltip"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.dataIndex === 'id'">
                <a-typography-text code class="table-code-text" :title="record.id">
                  {{ record.id }}
                </a-typography-text>
              </template>
              <template v-else-if="column.dataIndex === 'processKey'">
                <a-typography-text code class="table-code-text" :title="record.processKey">
                  {{ record.processKey }}
                </a-typography-text>
              </template>
              <template v-else-if="column.dataIndex === 'processDefinitionId'">
                <a-typography-text
                  code
                  class="table-code-text"
                  :title="record.processDefinitionId"
                >
                  {{ record.processDefinitionId }}
                </a-typography-text>
              </template>
              <template v-else-if="column.dataIndex === 'state'">
                <a-tag :color="getStateColor(record.state)">
                  {{ getStateText(record.state) }}
                </a-tag>
              </template>
              <template v-else-if="column.dataIndex === 'startTime'">
                {{ formatDate(record.startTime) }}
              </template>
              <template v-else-if="column.dataIndex === 'endTime'">
                {{ record.endTime ? formatDate(record.endTime) : '-' }}
              </template>
              <template v-else-if="column.dataIndex === 'duration'">
                {{ getDuration(record.startTime, record.endTime) }}
              </template>
              <template v-else-if="column.dataIndex === 'recordTenantId'">
                <a-tag v-if="record.recordTenantId" color="green">{{
                  record.recordTenantId
                }}</a-tag>
                <a-tag v-else color="default">默认</a-tag>
              </template>
              <template v-else-if="column.dataIndex === 'action'">
                <div class="action-buttons">
                  <a-button
                    type="link"
                    size="small"
                    @click.stop="throttledView(record)"
                    class="action-btn"
                  >
                    <template #icon>
                      <EyeOutlined />
                    </template>
                    查看
                  </a-button>
                  <a-button
                    type="link"
                    size="small"
                    @click.stop="throttledSuspend(record)"
                    v-if="hasInstanceAction(record, 'suspend')"
                    class="action-btn"
                  >
                    <template #icon>
                      <PauseCircleOutlined />
                    </template>
                    暂停
                  </a-button>
                  <a-button
                    type="link"
                    size="small"
                    @click.stop="throttledActivate(record)"
                    v-if="hasInstanceAction(record, 'activate')"
                    class="action-btn"
                  >
                    <template #icon>
                      <PlayCircleOutlined />
                    </template>
                    激活
                  </a-button>
                  <a-button
                    type="link"
                    size="small"
                    v-if="mayShow('tasks')" @click.stop="throttledViewTasks(record)"
                    class="action-btn"
                  >
                    <template #icon>
                      <TagsOutlined />
                    </template>
                    任务
                  </a-button>
                  <a-button
                    type="link"
                    size="small"
                    danger
                    v-if="hasInstanceAction(record, 'delete')"
                    @click.stop="throttledDelete(record)"
                    class="action-btn"
                  >
                    <template #icon>
                      <DeleteOutlined />
                    </template>
                    删除
                  </a-button>
                </div>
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

    <!-- 流程实例详情弹窗 -->
    <a-modal v-model:open="showInstanceDetail" title="流程实例详情" :footer="null" width="800px">
      <a-descriptions :column="2" bordered v-if="selectedInstance">
        <a-descriptions-item label="实例ID">
          <a-typography-text code>{{ selectedInstance.id }}</a-typography-text>
        </a-descriptions-item>
        <a-descriptions-item label="流程定义Key">
          <a-typography-text code>{{ selectedInstance.processKey }}</a-typography-text>
        </a-descriptions-item>
        <a-descriptions-item label="流程定义ID">
          <a-typography-text code>{{ selectedInstance.processDefinitionId }}</a-typography-text>
        </a-descriptions-item>
        <a-descriptions-item label="状态">
          <a-tag :color="getStateColor(selectedInstance.state)">
            {{ getStateText(selectedInstance.state) }}
          </a-tag>
        </a-descriptions-item>
        <a-descriptions-item label="开始时间">
          {{ formatDate(selectedInstance.startTime) }}
        </a-descriptions-item>
        <a-descriptions-item label="结束时间">
          {{ selectedInstance.endTime ? formatDate(selectedInstance.endTime) : '-' }}
        </a-descriptions-item>
        <a-descriptions-item label="持续时间">
          {{ getDuration(selectedInstance.startTime, selectedInstance.endTime) }}
        </a-descriptions-item>
        <a-descriptions-item label="记录所属租户ID">
          <a-tag v-if="selectedInstance.recordTenantId" color="green">{{
            selectedInstance.recordTenantId
          }}</a-tag>
          <a-tag v-else color="default">默认</a-tag>
        </a-descriptions-item>
        <a-descriptions-item label="流程变量" :span="2">
          <a-list
            v-if="selectedInstance.variables && Object.keys(selectedInstance.variables).length > 0"
            :data-source="Object.entries(selectedInstance.variables)"
            size="small"
          >
            <template #renderItem="{ item }">
              <a-list-item>
                <a-list-item-meta>
                  <template #title>
                    <a-typography-text strong>{{ item[0] }}</a-typography-text>
                  </template>
                  <template #description>
                    {{ typeof item[1] === 'object' ? JSON.stringify(item[1]) : String(item[1]) }}
                  </template>
                </a-list-item-meta>
              </a-list-item>
            </template>
          </a-list>
          <a-typography-text v-else type="secondary">无</a-typography-text>
        </a-descriptions-item>
      </a-descriptions>
    </a-modal>

    <!-- 任务列表弹窗 -->
    <a-modal v-model:open="showTaskList" title="任务列表" :footer="null" width="1000px" @cancel="closeTaskList">
      <a-table
        :columns="taskColumns"
        :data-source="taskList"
        :pagination="taskPagination"
        row-key="id"
        @change="changeTaskPage"
        bordered
        :loading="taskLoading"
        :scroll="{ x: 800, y: 400 }"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.dataIndex === 'assignee'">
            <a-tag v-if="record.assignee" color="blue">{{ record.assignee }}</a-tag>
            <a-tag v-else color="default">未分配</a-tag>
          </template>
          <template v-else-if="column.dataIndex === 'createTime'">
            {{ formatDate(record.createTime) }}
          </template>
          <template v-else-if="column.dataIndex === 'action'">
            <div class="action-buttons">
              <a-button
                type="link"
                size="small"
                @click="claimTask(record)"
                v-if="mayShow('claim') && record.allowedActions?.includes('claim')"
                class="action-btn"
              >
                <template #icon>
                  <UserOutlined />
                </template>
                领取
              </a-button>
              <a-button
                type="link"
                size="small"
                @click="completeTask(record)"
                v-if="mayShow('complete') && record.allowedActions?.includes('complete')"
                class="action-btn"
              >
                <template #icon>
                  <CheckOutlined />
                </template>
                完成
              </a-button>
            </div>
          </template>
        </template>
      </a-table>
    </a-modal>
  </div>
</template>

<!-- eslint-disable vue/multi-word-component-names -->
<script setup lang="ts" name="ProcessInstancePage">
import { ref, computed, onMounted, watch, onBeforeUnmount, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { message, Modal } from 'ant-design-vue'
import type { ColumnsType } from 'ant-design-vue/es/table'
import {
  PlusOutlined,
  ReloadOutlined,
  EyeOutlined,
  PauseCircleOutlined,
  PlayCircleOutlined,
  DeleteOutlined,
  SettingOutlined,
  HolderOutlined,
  CloseOutlined,
  PoweroffOutlined,
  TagsOutlined,
  UserOutlined,
  CheckOutlined,
} from '@ant-design/icons-vue'
import VueDraggable from 'vuedraggable'
import { instanceApi, taskApi, historyApi } from '../api/process'
import { useWorkflowHost } from '../host'
import type { ProcessInstance, Task, WorkflowCancellationPreview } from '../api/process'
import { useThrottle } from '../utils/debounce'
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
const isPlatformProcessRuntime = computed(() => isPlatformRuntimePath(route.path, 'process'))

function resolveActiveTenantFilter() {
  if (isPlatformProcessRuntime.value) {
    return ''
  }
  return getActiveTenantId() ?? ''
}

function resolveInitialRecordTenantFilter() {
  if (isPlatformProcessRuntime.value) {
    return ''
  }
  return resolveActiveTenantQueryValue(route.query) ?? resolveActiveTenantFilter()
}

function resolveCurrentActiveTenant() {
  if (isPlatformProcessRuntime.value) {
    return ''
  }
  return resolveActiveTenantQueryValue(route.query) ?? resolveActiveTenantFilter()
}

function buildNavigationQuery() {
  if (isPlatformRuntimePath(route.path, 'process')) {
    return buildPlatformProcessRouteQuery(route.query)
  }
  return withActiveTenantQuery({}, resolveCurrentActiveTenant())
}

async function syncActiveTenantContextToRoute(activeTenantId: string | null | undefined) {
  if (isPlatformProcessRuntime.value) {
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

// 查询条件
const query = ref({
  instanceId: '',
  processKey: '',
  state: 'active',
  recordTenantId: resolveInitialRecordTenantFilter(),
})

const tableData = ref<ProcessInstance[]>([])
const loading = ref(false)
const refreshing = ref(false)
const selectedRowKeys = ref<string[]>([])
const showInstanceDetail = ref(false)
const selectedInstance = ref<ProcessInstance | null>(null)
const showTaskList = ref(false)
const taskList = ref<Task[]>([])
const taskLoading = ref(false)
const taskInstanceId = ref<string | null>(null)
const taskPagination = ref({ current: 1, pageSize: 10, total: 0, showSizeChanger: true })
let taskRequestGeneration = 0
let disposed = false
function closeTaskList() {
  taskRequestGeneration++
  taskInstanceId.value = null
  taskList.value = []
  taskPagination.value.total = 0
  taskLoading.value = false
  showTaskList.value = false
}
async function changeTaskPage(page: { current?: number; pageSize?: number }) {
  taskPagination.value.current = page.pageSize !== taskPagination.value.pageSize ? 1 : page.current ?? 1
  taskPagination.value.pageSize = page.pageSize ?? taskPagination.value.pageSize
  await loadInstanceTasks()
}
const showSortTooltip = ref(true)


// 分页配置
const pagination = ref({
  current: 1,
  pageSize: 10,
  showSizeChanger: true,
  pageSizeOptions: ['10', '20', '30', '40', '50'],
  total: 0,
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

// 定义初始列顺序常量
const INITIAL_COLUMNS = [
  { title: 'ID', dataIndex: 'id', sorter: true, width: 260, ellipsis: true },
  { title: '流程定义Key', dataIndex: 'processKey', sorter: true, width: 180, ellipsis: true },
  { title: '流程定义ID', dataIndex: 'processDefinitionId', sorter: true, width: 360, ellipsis: true },
  { title: '状态', dataIndex: 'state', sorter: true, width: 100 },
  { title: '开始时间', dataIndex: 'startTime', sorter: true, width: 150 },
  { title: '结束时间', dataIndex: 'endTime', sorter: true, width: 150 },
  { title: '持续时间', dataIndex: 'duration', width: 120 },
  { title: '记录所属租户ID', dataIndex: 'recordTenantId', width: 160, ellipsis: true },
  {
    title: '操作',
    dataIndex: 'action',
    width: 300,
    fixed: 'right' as const,
    align: 'center' as const,
  },
]

// 任务列表列配置
const taskColumns: ColumnsType<Task> = [
  { title: '任务ID', dataIndex: 'id', width: 120 },
  { title: '任务名称', dataIndex: 'name', width: 150 },
  { title: '处理人', dataIndex: 'assignee', width: 120 },
  { title: '创建时间', dataIndex: 'createTime', width: 150 },
  { title: '操作', dataIndex: 'action', width: 120, fixed: 'right' as const },
]

// 用初始列顺序初始化
const allColumns = ref([...INITIAL_COLUMNS])
const draggableColumns = ref([...INITIAL_COLUMNS])
const showColumnKeys = ref(
  INITIAL_COLUMNS.map((col) => col.dataIndex).filter((key) => typeof key === 'string' && key),
)

watch(allColumns, (val) => {
  showColumnKeys.value = showColumnKeys.value.filter((key) =>
    val.some((col) => col.dataIndex === key),
  )
})

watch(draggableColumns, (val) => {
  allColumns.value = val.filter((col) => col && typeof col.dataIndex === 'string')
  showColumnKeys.value = showColumnKeys.value.filter((key) =>
    allColumns.value.some((col) => col.dataIndex === key),
  )
})

function onCheckboxChange(dataIndex: string, checked: boolean) {
  if (!dataIndex || typeof dataIndex !== 'string') {
    return
  }
  if (checked) {
    if (!showColumnKeys.value.includes(dataIndex)) {
      showColumnKeys.value.push(dataIndex)
    }
  } else {
    showColumnKeys.value = showColumnKeys.value.filter((key) => key !== dataIndex)
  }
}

function onCheckAllChange(e: { target: { checked: boolean } }) {
  if (e.target.checked) {
    showColumnKeys.value = INITIAL_COLUMNS.map((col) => col.dataIndex)
  } else {
    showColumnKeys.value = []
  }
}

function resetColumnOrder() {
  allColumns.value = [...INITIAL_COLUMNS]
  draggableColumns.value = [...INITIAL_COLUMNS]
  showColumnKeys.value = INITIAL_COLUMNS.filter(
    (col) => typeof col.dataIndex === 'string' && col.dataIndex,
  ).map((col) => col.dataIndex)
}

function onDragEnd() {
  console.log(
    '拖拽结束，新顺序:',
    draggableColumns.value.map((col) => col.title),
  )
}

function columnItemKey(item: { dataIndex?: string }) {
  return item?.dataIndex || 'col_' + Math.random()
}

const columns = computed<ColumnsType<ProcessInstance>>(() => {
  const filtered = allColumns.value.filter(
    (col) =>
      col &&
      typeof col.dataIndex === 'string' &&
      col.dataIndex &&
      showColumnKeys.value.includes(col.dataIndex),
  )
  return [
    {
      title: '序号',
      dataIndex: 'index',
      width: 80,
      align: 'center' as const,
      fixed: 'left' as const,
      customRender: ({ index }: { index?: number }) => {
        const safeIndex = typeof index === 'number' && !isNaN(index) ? index : 0
        const current = Number(pagination.value.current) || 1
        const pageSize = Number(pagination.value.pageSize) || 10
        return (current - 1) * pageSize + safeIndex + 1
      },
    },
    ...filtered,
  ]
})

const rowSelection = computed(() => ({
  selectedRowKeys: selectedRowKeys.value,
  onChange: (selectedKeys: Array<string | number>) => {
    selectedRowKeys.value = selectedKeys.map(String)
  },
  getCheckboxProps: (record: ProcessInstance) => ({disabled: !['suspend', 'activate', 'delete'].some(action => mayShow(`batch-${action}`) && record.allowedActions?.includes(action as InstanceAction))}),
  checkStrictly: true,
  preserveSelectedRowKeys: false,
  fixed: true,
}))

// 表格相关引用
const tableContentRef = ref<HTMLElement | null>(null)
const tableScrollContainerRef = ref<HTMLElement | null>(null)
const paginationRef = ref<HTMLElement | null>(null)
const tableBodyHeight = ref(400)

// 表格 locale 配置的计算属性
const tableLocale = computed(() => {
  if (showSortTooltip.value) {
    return {
      triggerDesc: '点击降序',
      triggerAsc: '点击升序',
      cancelSort: '取消排序',
    }
  }
  return undefined
})

// 方法
let instanceRequestGeneration = 0
async function loadData() {
  if (disposed) return
  const generation = ++instanceRequestGeneration
  loading.value = true
  try {
    const params = {
      instanceId: query.value.instanceId.trim(),
      processKey: query.value.processKey.trim(),
      state: query.value.state,
      current: Number(pagination.value.current) || 1,
      pageSize: Number(pagination.value.pageSize) || 10,
    }
    if (params.state === 'completed') {
      const hist = await historyApi.getHistoricInstances({
        processInstanceId: params.instanceId || undefined, processKey: params.processKey || undefined,
        ended: true, page: params.current - 1, size: params.pageSize,
      })
      if (generation !== instanceRequestGeneration || disposed) return
      tableData.value = hist.content.map(item => ({...item, allowedActions: ['view'] as ProcessInstance['allowedActions'],
        startTime: item.startTime ?? undefined, endTime: item.endTime ?? undefined}))
      pagination.value.total = hist.totalElements
    } else {
      const result = await instanceApi.getProcessInstances({
        instanceId: params.instanceId || undefined, processKey: params.processKey || undefined,
        state: params.state === 'active' || params.state === 'suspended' ? params.state : undefined,
        page: params.current - 1, size: params.pageSize,
      })
      if (generation !== instanceRequestGeneration || disposed) return
      tableData.value = result.content
      pagination.value.total = result.totalElements
    }
    selectedRowKeys.value = []
    selectedInstance.value = null
  } catch (error: unknown) {
    if (generation !== instanceRequestGeneration || disposed) return
    selectedInstance.value = null
    selectedRowKeys.value = []
    console.error('加载流程实例失败:', error)
    const errorMessage = error instanceof Error ? error.message : '未知错误'
    message.error('加载流程实例失败：' + errorMessage)
    tableData.value = []
    pagination.value.total = 0
  } finally {
    if (generation === instanceRequestGeneration && !disposed) loading.value = false
  }
}

async function handleSearch() {
  pagination.value.current = 1
  loadData()
}

const throttledSearch = useThrottle(handleSearch, 1000)

async function handleReset() {
  query.value.instanceId = ''
  query.value.processKey = ''
  query.value.state = 'active'
  query.value.recordTenantId = resolveActiveTenantFilter()
  pagination.value.current = 1
  loadData()
}

const throttledReset = useThrottle(handleReset, 1000)

function handleTableChange(pag: { current?: number; pageSize?: number }) {
  if (pag && typeof pag.current === 'number') {
    pagination.value.current = pag.current
  }
  if (pag && typeof pag.pageSize === 'number') {
    pagination.value.pageSize = pag.pageSize
  }
  loadData()
}

function handlePageChange(page: number) {
  pagination.value.current = page || 1
  loadData()
}

function handlePageSizeChange(current: number, size: number) {
  pagination.value.pageSize = size || 10
  pagination.value.current = 1
  loadData()
}

function clearSelection() {
  selectedRowKeys.value = []
}

function getRowClassName(record: { id: string }) {
  if (selectedRowKeys.value.includes(record.id)) {
    return 'checkbox-selected-row'
  }
  return ''
}

function onCustomRow(record: ProcessInstance) {
  return {
    onClick: (event: MouseEvent) => {
      if ((event.target as HTMLElement).closest('.ant-checkbox-wrapper')) return

      if (!(['suspend', 'activate', 'delete'] as InstanceAction[]).some(action => mayShow(`batch-${action}`) && record.allowedActions?.includes(action))) return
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

async function handleRefresh() {
  refreshing.value = true
  loading.value = true
  await loadData()
    .catch((error) => {
      console.error('刷新数据失败:', error)
    })
    .finally(() => {
      setTimeout(() => {
        refreshing.value = false
      }, 1000)
      loading.value = false
    })
}

const throttledRefresh = useThrottle(handleRefresh, 1000)

const presentation = useWorkflowHost().usePresentation?.(() => useWorkflowHost().getCurrentPrincipal()?.activeScopeType === 'PLATFORM' ? '/platform/process' : '/process/instance') ?? { visible: () => false }
const mayShow = (action: string) => presentation.visible(`process-instance-${action}`)

type InstanceAction = 'suspend' | 'activate' | 'delete'
function hasInstanceAction(record: ProcessInstance | Record<string, unknown>, action: InstanceAction) {
  return mayShow(action) && Array.isArray(record.allowedActions) && record.allowedActions.includes(action)
}
function canSelectAction(action: InstanceAction) {
  return mayShow(`batch-${action}`) && selectedRowKeys.value.length > 0 && selectedRowKeys.value.every(id =>
    tableData.value.some(record => record.id === id && record.allowedActions?.includes(action)))
}
async function confirmInstanceAction(action: InstanceAction, ids: string[], batch = false) {
  const permitted = () => mayShow(batch ? `batch-${action}` : action) && ids.length > 0 && ids.every(id => tableData.value.some(record => record.id === id && record.allowedActions?.includes(action)))
  if (!permitted()) return
  const generation = instanceRequestGeneration
  const label = {suspend:'暂停', activate:'激活', delete:'删除'}[action]
  const execute = action === 'suspend' ? instanceApi.suspendInstance : instanceApi.activateInstance
  const previews = new Map<string, WorkflowCancellationPreview>()
  const commandIds = new Map<string, string>()
  const principal = useWorkflowHost().getCurrentPrincipal()
  const actor = String(principal?.userId ?? principal?.id ?? '')
  const scopeType = principal?.activeScopeType
  const scopeId = scopeType === 'PLATFORM' ? null : String(principal?.activeTenantId ?? '')
  if (action === 'delete') {
    if (ids.length > 20 || !actor || (scopeType !== 'PLATFORM' && scopeType !== 'TENANT')) {
      message.warning('每次最多取消 20 个实例，并须使用明确的当前身份及作用域')
      return
    }
    try {
      for (const id of ids) {
        const preview = await instanceApi.cancellationPreview(id)
        if (disposed || generation !== instanceRequestGeneration || !permitted()
            || preview.instanceId !== id || preview.subjectId !== actor || preview.scopeType !== scopeType || preview.scopeId !== scopeId
            || !/^[a-f0-9]{64}$/.test(preview.authorityStamp) || !(Date.parse(preview.authorityUntil) > Date.now())) {
          throw new Error('取消确认已失效')
        }
        previews.set(id, preview)
        commandIds.set(id, crypto.randomUUID())
      }
    } catch {
      if (!disposed && generation === instanceRequestGeneration) message.error('无法取得当前取消授权，请刷新或重新验证身份')
      return
    }
  }
  Modal.confirm({
    title: `确认${label}`, content: `确定要${label}选中的 ${ids.length} 个流程实例吗？`,
    okText: '确认', cancelText: '取消',
    onOk: async () => {
      if (disposed || generation !== instanceRequestGeneration || !permitted()) {
        message.warning('授权视图已变化，请重新选择')
        return
      }
      let succeeded = 0
      try {
        for (const id of ids) {
          if (disposed || generation !== instanceRequestGeneration || !permitted()) throw new Error('授权视图已变化')
          if (action === 'delete') {
            const preview = previews.get(id)
            if (!preview || !(Date.parse(preview.authorityUntil) > Date.now())) throw new Error('取消确认已过期')
            const commandId = commandIds.get(id)
            if (!commandId) throw new Error('取消命令不存在')
            const receipt = await instanceApi.cancelInstance(id, {
              commandId, expectedDefinitionId: preview.definitionId, expectedEngineRevision: preview.engineRevision,
              expectedRequestRevision: preview.requestRevision, expectedAuthorityStamp: preview.authorityStamp,
              reason: '用户通过流程实例页确认取消',
            })
            if (disposed || generation !== instanceRequestGeneration || receipt.commandId !== commandId || receipt.instanceId !== id
                || receipt.definitionId !== preview.definitionId || receipt.subjectId !== actor || receipt.scopeType !== scopeType || receipt.scopeId !== scopeId
                || receipt.cause !== 'USER_CANCEL') throw new Error('取消结果不属于当前确认')
          } else await execute(id)
          succeeded++
        }
        if (!disposed && generation === instanceRequestGeneration) message.success(`已${label} ${succeeded} 个流程实例`)
      } catch {
        if (!disposed) message.error(`操作已停止，${succeeded}/${ids.length} 个实例已处理，请刷新后确认剩余实例`)
      } finally {
        if (!disposed && generation === instanceRequestGeneration) {
          selectedRowKeys.value = []
          await loadData()
        }
      }
    },
  })
}
const throttledBatchSuspend = useThrottle(() => confirmInstanceAction('suspend', [...selectedRowKeys.value], true), 1000)
const throttledBatchActivate = useThrottle(() => confirmInstanceAction('activate', [...selectedRowKeys.value], true), 1000)
const throttledBatchDelete = useThrottle(() => confirmInstanceAction('delete', [...selectedRowKeys.value], true), 1000)

function handleView(record: ProcessInstance) {
  selectedInstance.value = record as ProcessInstance
  showInstanceDetail.value = true
}

const throttledView = useThrottle((record: unknown) => handleView(record as ProcessInstance), 500)

function handleSuspend(record: ProcessInstance) { confirmInstanceAction('suspend', [record.id]) }

const throttledSuspend = useThrottle(
  (record: unknown) => handleSuspend(record as ProcessInstance),
  500,
)

function handleActivate(record: ProcessInstance) { confirmInstanceAction('activate', [record.id]) }

const throttledActivate = useThrottle(
  (record: unknown) => handleActivate(record as ProcessInstance),
  500,
)

async function handleViewTasks(record: ProcessInstance) {
  if (!mayShow('tasks')) return
  taskInstanceId.value = record.id
  taskPagination.value.current = 1
  showTaskList.value = true
  await loadInstanceTasks()
}

async function loadInstanceTasks() {
  if (!mayShow('tasks')) { closeTaskList(); return }
  if (!taskInstanceId.value || disposed) return
  const generation = ++taskRequestGeneration
  taskList.value = []
  taskPagination.value.total = 0
  taskLoading.value = true
  try {
    const result = await taskApi.getTasks({ processInstanceId: taskInstanceId.value,
      page: taskPagination.value.current - 1, size: taskPagination.value.pageSize })
    if (generation !== taskRequestGeneration || !mayShow('tasks')) return
    taskList.value = result.content
    taskPagination.value.total = result.totalElements
  } catch (error: unknown) {
    if (generation !== taskRequestGeneration || !mayShow('tasks')) return
    closeTaskList()
    message.error('加载任务列表失败')
  } finally {
    if (generation === taskRequestGeneration) taskLoading.value = false
  }
}

const throttledViewTasks = useThrottle(
  (record: unknown) => handleViewTasks(record as ProcessInstance),
  500,
)

function handleDelete(record: ProcessInstance) { confirmInstanceAction('delete', [record.id]) }

const throttledDelete = useThrottle(
  (record: unknown) => handleDelete(record as ProcessInstance),
  500,
)

async function claimTask(task: Task | Record<string, any>) {
  if (!mayShow('claim') || !task.allowedActions?.includes('claim')) return
  const generation = taskRequestGeneration
  try {
    await instanceApi.claimTask(task.id)
    if (generation !== taskRequestGeneration || disposed || !mayShow('claim')) return
    message.success('任务领取成功')
    // 重新加载任务列表
    await handleViewTasks({ id: task.processInstanceId } as ProcessInstance)
  } catch (error: unknown) {
    console.error('领取任务失败:', error)
    const errorMessage = error instanceof Error ? error.message : '未知错误'
    message.error('领取任务失败：' + errorMessage)
  }
}

async function completeTask(task: Task | Record<string, any>) {
  if (!mayShow('complete') || !task.allowedActions?.includes('complete')) return
  const generation = taskRequestGeneration
  try {
    await instanceApi.completeTask(task.id, {})
    if (generation !== taskRequestGeneration || disposed || !mayShow('complete')) return
    message.success('任务完成成功')
    // 重新加载任务列表
    await handleViewTasks({ id: task.processInstanceId } as ProcessInstance)
  } catch (error: unknown) {
    console.error('完成任务失败:', error)
    const errorMessage = error instanceof Error ? error.message : '未知错误'
    message.error('完成任务失败：' + errorMessage)
  }
}

watch(() => mayShow('tasks'), visible => { if (!visible) closeTaskList() })

const formatDate = (dateString: string | Date | undefined) => {
  if (!dateString) return '-'
  const date = typeof dateString === 'string' ? new Date(dateString) : dateString
  return date.toLocaleString('zh-CN')
}

const getStateColor = (state?: string) => {
  const stateColors: Record<string, string> = {
    active: 'green',
    suspended: 'orange',
    completed: 'blue',
    cancelled: 'red',
  }
  return state ? stateColors[state] || 'default' : 'default'
}

const getStateText = (state?: string) => {
  const stateTexts: Record<string, string> = {
    active: '活跃',
    suspended: '暂停',
    completed: '已完成',
    terminated: '已终止',
    cancelled: '已取消',
  }
  return state ? stateTexts[state] || state : '未知'
}

const getDuration = (startTime: string | Date | undefined, endTime?: string | Date) => {
  if (!startTime) return '-'
  const start = typeof startTime === 'string' ? new Date(startTime) : startTime
  const end = endTime ? (typeof endTime === 'string' ? new Date(endTime) : endTime) : new Date()
  const diff = end.getTime() - start.getTime()

  if (diff < 0) return '-'

  const days = Math.floor(diff / (1000 * 60 * 60 * 24))
  const hours = Math.floor((diff % (1000 * 60 * 60 * 24)) / (1000 * 60 * 60))
  const minutes = Math.floor((diff % (1000 * 60 * 60)) / (1000 * 60))

  if (days > 0) {
    return `${days}天${hours}小时`
  } else if (hours > 0) {
    return `${hours}小时${minutes}分钟`
  } else {
    return `${minutes}分钟`
  }
}

const goToModeling = () => {
  router.push({
    path: isPlatformRuntimePath(route.path, 'process')
      ? buildPlatformProcessTabPath('modeling')
      : '/modeling',
    query: isPlatformRuntimePath(route.path, 'process')
      ? buildPlatformProcessRouteQuery(route.query)
      : buildNavigationQuery(),
  })
}

/**
 * 动态计算表格内容区（body）的高度
 */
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

onMounted(async () => {
  const initialRecordTenantId = resolveInitialRecordTenantFilter()
  query.value.recordTenantId = initialRecordTenantId
  await syncActiveTenantContextToRoute(initialRecordTenantId)
  loadData()
  updateTableBodyHeight()
  window.addEventListener('resize', updateTableBodyHeight)
})

onBeforeUnmount(() => {
  disposed = true
  instanceRequestGeneration++
  closeTaskList()
  window.removeEventListener('resize', updateTableBodyHeight)
})

// 与用户治理一致：值稳定的字符串上下文，避免会话再校验替换 principal 对象时误刷新。
const authorizationContext = computed(() => {
  const principal = useWorkflowHost().getCurrentPrincipal()
  return JSON.stringify([principal?.id, principal?.userId, principal?.activeTenantId, principal?.activeScopeType,
    principal?.permissionsVersion, principal?.tokenSecurityVersion, principal?.tokenNotBefore, route.query.activeTenantId])
})
watch(
  authorizationContext,
  () => {
    closeTaskList()
    instanceRequestGeneration++
    tableData.value = []
    selectedInstance.value = null
    selectedRowKeys.value = []
    pagination.value.total = 0
    pagination.value.current = 1
    void loadData()
  },
)

watch(
  () => pagination.value.pageSize,
  () => {
    updateTableBodyHeight()
  },
)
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

.table-scroll-container {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding-bottom: 12px;
}

:deep(.ant-table-thead > tr > th),
:deep(.ant-table-tbody > tr > td) {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

:deep(.table-code-text) {
  display: inline-block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  vertical-align: bottom;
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

.draggable-columns {
  max-height: 300px;
  overflow-y: auto;
  scrollbar-width: none;
  -ms-overflow-style: none;
}

.draggable-columns::-webkit-scrollbar {
  display: none;
}

.draggable-column-item {
  display: flex;
  align-items: center;
  padding: 4px 2px;
  margin-bottom: 4px;
  background: transparent;
  border-radius: 4px;
  transition: background-color 0.2s ease;
  cursor: default;
}

.draggable-column-item:hover {
  background-color: #f5f5f5;
}

.draggable-column-item.sortable-ghost {
  opacity: 0.5;
  background: #e6f7ff;
}

.draggable-column-item.sortable-chosen {
  background: #e6f7ff;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.1);
}

.drag-handle {
  margin-right: 8px;
  color: #bfbfbf;
  font-size: 16px;
  cursor: move;
  transition: color 0.2s;
}

.drag-handle:hover {
  color: #1890ff;
}

.sortable-ghost .drag-handle {
  color: #1890ff;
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

.action-buttons {
  display: flex;
  align-items: center;
  gap: 4px;
  justify-content: center;
}

.action-btn {
  padding: 2px 4px;
  height: auto;
  line-height: 1.2;
  font-size: 12px;
}

.action-btn:hover {
  background-color: #f5f5f5;
  border-radius: 4px;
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
</style>
