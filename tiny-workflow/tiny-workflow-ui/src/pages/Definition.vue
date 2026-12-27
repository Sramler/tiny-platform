<template>
  <div class="content-container" style="position: relative">
    <div class="content-card">
      <div class="form-container">
        <a-form layout="inline" :model="query">
          <a-form-item label="流程名称">
            <a-input v-model:value="query.name" placeholder="请输入流程名称" />
          </a-form-item>
          <a-form-item label="流程Key">
            <a-input v-model:value="query.key" placeholder="请输入流程Key" />
          </a-form-item>
          <a-form-item>
            <a-button type="primary" @click="throttledSearch">搜索</a-button>
            <a-button class="ml-2" @click="throttledReset">重置</a-button>
          </a-form-item>
        </a-form>
      </div>

      <div class="toolbar-container">
        <div class="table-title">流程定义列表</div>
        <div class="table-actions">
          <div v-if="selectedRowKeys.length > 0" class="batch-actions">
            <a-button v-if="presentation.visible('process-definition-batch-delete')" type="primary" danger @click="throttledBatchDelete" class="toolbar-btn">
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

          <a-button v-if="modelPresentation.visible('process-model-create')" type="link" @click="goToDesigner" class="toolbar-btn">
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
            :scroll="{ x: 1500, y: tableBodyHeight }"
            :locale="tableLocale"
            :show-sorter-tooltip="showSortTooltip"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.dataIndex === 'name'">
                <a-typography-text strong>{{ record.name }}</a-typography-text>
              </template>
              <template v-else-if="column.dataIndex === 'description'">
                <a-typography-text type="secondary" style="font-size: 12px">
                  {{ record.description || '无描述' }}
                </a-typography-text>
              </template>
              <template v-else-if="column.dataIndex === 'key'">
                <a-typography-text code>{{ record.key }}</a-typography-text>
              </template>
              <template v-else-if="column.dataIndex === 'version'">
                <a-tag color="blue">v{{ record.version }}</a-tag>
              </template>
              <template v-else-if="column.dataIndex === 'suspended'">
                <a-tag :color="record.suspended ? 'red' : 'green'">
                  {{ record.suspended ? '已暂停' : '活跃' }}
                </a-tag>
              </template>
              <template v-else-if="column.dataIndex === 'created'">
                {{ formatDate(record.created) }}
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
                    v-if="hasDefinitionAction(record, 'read-xml')"
                    @click.stop="throttledPreview(record)"
                    class="action-btn"
                  >
                    <template #icon>
                      <FileImageOutlined />
                    </template>
                    预览
                  </a-button>

                  <a-button
                    type="link"
                    size="small"
                    v-if="hasDefinitionAction(record, 'start')"
                    @click.stop="throttledStart(record)"
                    class="action-btn"
                  >
                    <template #icon>
                      <PlayCircleOutlined />
                    </template>
                    启动最新版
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

    <!-- 流程保存结果弹窗（组件化） -->
    <ProcessDeployResultModal
      v-model:open="showSaveResult"
      :result="{
        deploymentId: processInfo.deploymentId,
        deploymentName: processInfo.name,
        description: processInfo.description,
      }"
      @go-deployment="goToManagement"
      @go-definition="goToDesigner"
    />

    <!-- 查看流程详情抽屉 -->
    <a-drawer
      v-model:open="viewOpen"
      title="流程详情"
      width="50%"
      :destroyOnClose="true"
      :zIndex="1200"
    >
      <a-descriptions bordered :column="1" size="middle">
        <a-descriptions-item label="流程名称">
          {{ viewRecord?.name || '-' }}
        </a-descriptions-item>
        <a-descriptions-item label="流程Key">
          <a-typography-text code>{{ viewRecord?.key || '-' }}</a-typography-text>
        </a-descriptions-item>
        <a-descriptions-item label="版本">
          <a-tag color="blue" v-if="viewRecord?.version">v{{ viewRecord?.version }}</a-tag>
          <span v-else>-</span>
        </a-descriptions-item>
        <a-descriptions-item label="状态">
          <a-tag :color="viewRecord?.suspended ? 'red' : 'green'">
            {{ viewRecord?.suspended ? '已暂停' : '活跃' }}
          </a-tag>
        </a-descriptions-item>
        <a-descriptions-item label="记录所属租户ID">
          <a-tag v-if="viewRecord?.recordTenantId" color="green">{{
            viewRecord?.recordTenantId
          }}</a-tag>
          <a-tag v-else color="default">默认</a-tag>
        </a-descriptions-item>
        <a-descriptions-item label="创建时间">
          {{ viewRecord?.created ? formatDate(viewRecord.created) : '-' }}
        </a-descriptions-item>
        <a-descriptions-item label="部署ID">
          <a-typography-text code>{{ viewRecord?.deploymentId || '-' }}</a-typography-text>
        </a-descriptions-item>
        <a-descriptions-item label="描述">
          {{ viewRecord?.description || '无描述' }}
        </a-descriptions-item>
      </a-descriptions>
      <template #footer>
        <a-space>
          <a-button v-if="viewRecord && hasDefinitionAction(viewRecord, 'read-xml')" type="primary" @click="() => viewRecord && throttledPreview(viewRecord)"
            >预览流程</a-button
          >
          <a-button @click="closeView">关闭</a-button>
        </a-space>
      </template>
    </a-drawer>

    <WorkflowBusinessStartDialog :open="businessStart !== null" :definition="businessStart?.process ?? null" :submitting="businessSubmitting"
      @cancel="businessStart = null" @submit="submitBusinessStart" />
    <!-- 流程预览抽屉组件 -->
    <ProcessPreviewDrawer
      v-model:open="previewOpen"
      :record="previewRecord"
      :zIndex="1300"
      width="70%"
      @start="startProcess"
      @close="
        () => {
          /* no-op */
        }
      "
    />
  </div>
</template>

<script setup lang="ts" name="ProcessDefinition">
import { ref, computed, onMounted, watch, onBeforeUnmount, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { message, Modal } from 'ant-design-vue'
import type { ColumnsType } from 'ant-design-vue/es/table'
import {
  PlusOutlined,
  ReloadOutlined,
  EyeOutlined,
  PlayCircleOutlined,
  DeleteOutlined,
  SettingOutlined,
  HolderOutlined,
  CloseOutlined,
  PoweroffOutlined,
  FileImageOutlined,
} from '@ant-design/icons-vue'
import VueDraggable from 'vuedraggable'
import { processApi } from '../api/process'
import type { ProcessDefinition } from '../api/process'
import { useThrottle } from '../utils/debounce'
import { buildProcessPreviewHtml } from '../utils/processPreviewHtml'
import ProcessPreviewDrawer from '../components/ProcessPreviewDrawer.vue'
import ProcessDeployResultModal from '../components/ProcessDeployResultModal.vue'
import WorkflowBusinessStartDialog from '../components/WorkflowBusinessStartDialog.vue'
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

import { useWorkflowHost } from '../host'

const route = useRoute()
const workflowHost = useWorkflowHost()
const presentation = workflowHost.usePresentation?.(() => workflowHost.getCurrentPrincipal()?.activeScopeType === 'PLATFORM' ? '/platform/process' : '/process/definition') ?? {visible: () => false}
const modelPresentation = workflowHost.usePresentation?.(() => workflowHost.getCurrentPrincipal()?.activeScopeType === 'PLATFORM' ? '/platform/process' : '/process/modeling') ?? {visible: () => false}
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

function buildProcessTabQuery(_tab: string) {
  return isPlatformRuntimePath(route.path, 'process')
    ? buildPlatformProcessRouteQuery(route.query)
    : buildNavigationQuery()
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
  name: '',
  key: '',
  recordTenantId: resolveInitialRecordTenantFilter(),
})

const tableData = ref<ProcessDefinition[]>([])
const loading = ref(false)
const refreshing = ref(false)
const selectedRowKeys = ref<string[]>([])
const showSaveResult = ref(false)
const showSortTooltip = ref(true)

const businessFamilies = new Set(['platform_tenant_onboarding', 'platform_tenant_plan_change', 'platform_tenant_suspend_restore', 'platform_permission_publish', 'platform_role_baseline_change', 'platform_connector_publish', 'platform_template_publish', 'platform_config_change'])
const businessStart = ref<{ process: ProcessDefinition; generation: number } | null>(null)
const businessSubmitting = ref(false)
let definitionRequestGeneration = 0
let disposed = false

// 流程信息
const processInfo = ref({
  name: '',
  key: '',
  description: '',
  deploymentId: '',
})

// 查看详情相关状态
const viewOpen = ref(false)
const viewRecord = ref<ProcessDefinition | null>(null)

// 预览相关状态
const previewOpen = ref(false)
const previewRecord = ref<ProcessDefinition | null>(null)
// 由子组件负责渲染与销毁预览视图

// 后续操作列表
const nextActions = ref([
  {
    icon: '🚀',
    color: '#52c41a',
    title: '启动流程实例',
    description: '立即启动一个流程实例进行测试',
    action: () => startProcessInstance(),
  },
  {
    icon: '👥',
    color: '#1890ff',
    title: '分配任务处理人',
    description: '为流程中的用户任务分配具体的处理人',
    action: () => assignTaskUsers(),
  },
  {
    icon: '📊',
    color: '#722ed1',
    title: '查看流程监控',
    description: '监控流程实例的执行状态和性能指标',
    action: () => viewProcessMonitoring(),
  },
  {
    icon: '⚙️',
    color: '#fa8c16',
    title: '配置流程参数',
    description: '设置流程的全局参数和业务规则',
    action: () => configureProcessParams(),
  },
])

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
  { title: 'ID', dataIndex: 'id', sorter: true, width: 80 },
  { title: '流程名称', dataIndex: 'name', sorter: true, width: 200 },
  { title: '描述', dataIndex: 'description', width: 200, ellipsis: true },
  { title: '流程Key', dataIndex: 'key', sorter: true, width: 150 },
  { title: '版本', dataIndex: 'version', sorter: true, width: 80 },
  { title: '状态', dataIndex: 'suspended', sorter: true, width: 100 },
  { title: '创建时间', dataIndex: 'created', sorter: true, width: 150 },
  { title: '记录所属租户ID', dataIndex: 'recordTenantId', width: 120 },
  {
    title: '操作',
    dataIndex: 'action',
    width: 250,
    fixed: 'right' as const,
    align: 'center' as const,
  },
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

function onDragEnd(_event: unknown) {
  console.log(
    '拖拽结束，新顺序:',
    draggableColumns.value.map((col) => col.title),
  )
}

function columnItemKey(item: { dataIndex?: string }) {
  return item?.dataIndex || 'col_' + Math.random()
}

const columns = computed<ColumnsType<ProcessDefinition>>(() => {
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
  onChange: (selectedKeys: Array<string | number>, selectedRows: ProcessDefinition[]) => {
    selectedRowKeys.value = selectedKeys.map(String)
  },
  getCheckboxProps: (record: ProcessDefinition) => ({disabled: !presentation.visible('process-definition-batch-delete') || !allowedDefinitionAction(record, 'delete')}),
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
async function loadData() {
  if (disposed) return
  const generation = ++definitionRequestGeneration
  loading.value = true
  try {
    const result = await processApi.getProcessDefinitions({
      name: query.value.name.trim() || undefined,
      processKey: query.value.key.trim() || undefined,
      page: Math.max(0, Number(pagination.value.current) - 1),
      size: Number(pagination.value.pageSize) || 10,
    })
    if (disposed || generation !== definitionRequestGeneration) return
    tableData.value = result.content
    pagination.value.total = result.totalElements
  } catch (error: unknown) {
    if (disposed || generation !== definitionRequestGeneration) return
    message.error('加载流程定义失败：' + (error instanceof Error ? error.message : '未知错误'))
    tableData.value = []
    pagination.value.total = 0
  } finally {
    if (!disposed && generation === definitionRequestGeneration) loading.value = false
  }
}

async function handleSearch() {
  pagination.value.current = 1
  loadData()
}

const throttledSearch = useThrottle(handleSearch, 1000)

async function handleReset() {
  query.value.name = ''
  query.value.key = ''
  query.value.recordTenantId = resolveActiveTenantFilter()
  pagination.value.current = 1
  loadData()
}

const throttledReset = useThrottle(handleReset, 1000)

function handleTableChange(
  pag: { current?: number; pageSize?: number },
  _filters: unknown,
  _sorter: unknown,
) {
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

function getRowClassName(record: ProcessDefinition) {
  if (selectedRowKeys.value.includes(record.id)) {
    return 'checkbox-selected-row'
  }
  return ''
}

function onCustomRow(record: ProcessDefinition) {
  return {
    onClick: (event: MouseEvent) => {
      if ((event.target as HTMLElement).closest('.ant-checkbox-wrapper')) return

      if (!presentation.visible('process-definition-batch-delete') || !allowedDefinitionAction(record, 'delete')) return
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

function hasDefinitionAction(record: ProcessDefinition | Record<string, unknown>, action: 'read-xml' | 'start' | 'delete') {
  return presentation.visible(`process-definition-${action === 'read-xml' ? 'preview' : action}`) && allowedDefinitionAction(record,action)
}
function allowedDefinitionAction(record: ProcessDefinition | Record<string, unknown>, action: 'read-xml' | 'start' | 'delete') {
  if (action === 'delete' && (isPlatformProcessRuntime.value || useWorkflowHost().getCurrentPrincipal()?.activeScopeType === 'PLATFORM')) return false
  return Array.isArray(record.allowedActions) && record.allowedActions.includes(action)
}
function confirmDefinitionDelete(ids: string[], batch = false) {
  const permitted = () => presentation.visible(batch ? 'process-definition-batch-delete' : 'process-definition-delete') && ids.length > 0 && ids.every(id => tableData.value.some(record => record.id === id && allowedDefinitionAction(record, 'delete')))
  if (!permitted()) return
  const generation = definitionRequestGeneration
  Modal.confirm({
    title: '确认删除', content: `确定删除选中的 ${ids.length} 个流程定义吗？存在运行实例时不可删除。`,
    okText: '确认', cancelText: '取消',
    onOk: async () => {
      if (disposed || generation !== definitionRequestGeneration || !permitted()) return
      let succeeded = 0
      try {
        for (const id of ids) {
          if (disposed || generation !== definitionRequestGeneration) throw new Error('授权视图已变化')
          await processApi.deleteProcessDefinition(id)
          succeeded++
        }
        if (!disposed && generation === definitionRequestGeneration) message.success(`已删除 ${succeeded} 个流程定义`)
      } catch {
        if (!disposed) message.error(`操作已停止，${succeeded}/${ids.length} 个定义已删除，请刷新后确认剩余定义`)
      } finally {
        if (!disposed && generation === definitionRequestGeneration) await loadData()
      }
    },
  })
}
const throttledBatchDelete = useThrottle(() => confirmDefinitionDelete([...selectedRowKeys.value], true), 1000)

function handleView(record: ProcessDefinition) {
  viewRecord.value = record || null
  viewOpen.value = true
}

function closeView() {
  viewOpen.value = false
  viewRecord.value = null
}

const throttledView = useThrottle((record: unknown) => handleView(record as ProcessDefinition), 500)

async function handlePreview(record: ProcessDefinition) {
  if (!hasDefinitionAction(record, 'read-xml')) return
  previewRecord.value = (record as ProcessDefinition) || null
  previewOpen.value = true
}

// 已改为在详情抽屉之上直接打开预览抽屉，无需中转函数

const throttledPreview = useThrottle(
  (record: unknown) => handlePreview(record as ProcessDefinition),
  500,
)

function handleStart(record: ProcessDefinition) {
  startProcess(record)
}

const throttledStart = useThrottle(
  (record: unknown) => handleStart(record as ProcessDefinition),
  500,
)

function handleDelete(record: ProcessDefinition) { confirmDefinitionDelete([record.id]) }

const throttledDelete = useThrottle(
  (record: unknown) => handleDelete(record as ProcessDefinition),
  500,
)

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

function closePreview() {
  previewOpen.value = false
  previewRecord.value = null
}

function onPreviewAfterOpenChange(open: boolean) {
  // 预览渲染由子组件负责
}

const formatDate = (dateString: string | Date | undefined) => {
  if (!dateString) return '-'
  const date = typeof dateString === 'string' ? new Date(dateString) : dateString
  return date.toLocaleString('zh-CN')
}

const goToDesigner = () => {
  if (!modelPresentation.visible('process-model-create')) return
  router.push({
    path: isPlatformRuntimePath(route.path, 'process')
      ? buildPlatformProcessTabPath('modeling')
      : '/workflowDesign',
    query: buildProcessTabQuery('modeling'),
  })
}

const goToManagement = () => {
  showSaveResult.value = false
  router.push({
    path: isPlatformRuntimePath(route.path, 'process')
      ? buildPlatformProcessTabPath('deployment')
      : '/deployment',
    query: buildProcessTabQuery('deployment'),
  })
}

const closeSaveResult = () => {
  showSaveResult.value = false
}

const executeConfirmedStart = async (process: ProcessDefinition, variables: Record<string, unknown>, generation: number) => {
  if (disposed || generation !== definitionRequestGeneration || !tableData.value.some(current => current.id === process.id && hasDefinitionAction(current, 'start'))) throw new Error('流程版本或授权视图已变化，请刷新后重新确认')
  const { instanceApi } = await import('../api/process')
  if (disposed || generation !== definitionRequestGeneration) throw new Error('授权视图已变化')
  return instanceApi.startProcess({ processKey: process.key, expectedDefinitionId: process.id, variables })
}
const startProcess = async (process: ProcessDefinition) => {
  if (!tableData.value.some(current => current.id === process.id && hasDefinitionAction(current, 'start'))) return
  const generation = definitionRequestGeneration
  if (businessFamilies.has(process.key)) { businessStart.value = { process, generation }; return }
  Modal.confirm({ title: '确认启动流程', content: `${process.name || process.key} · 版本 ${process.version} · ${process.id}`, async onOk() {
    const result = await executeConfirmedStart(process, {}, generation)
    if (!disposed && generation === definitionRequestGeneration) message.success(`流程实例启动成功！实例ID: ${result.instanceId}`)
  } })
}
const submitBusinessStart = async (variables: Record<string, unknown>) => {
  const pending = businessStart.value
  if (!pending || businessSubmitting.value) return
  businessSubmitting.value = true
  try {
    const result = await executeConfirmedStart(pending.process, variables, pending.generation)
    if (!disposed && pending.generation === definitionRequestGeneration) { businessStart.value = null; message.success(`业务申请已提交！实例ID: ${result.instanceId}`) }
  } catch (error) { message.error(error instanceof Error ? error.message : '业务申请提交失败') }
  finally { businessSubmitting.value = false }
}

const startProcessInstance = async () => {
  const current = tableData.value.find(record => record.key === processInfo.value.key && hasDefinitionAction(record, 'start'))
  if (current) await startProcess(current)
  else message.warning('请刷新定义列表并选择允许启动的最新版')
}

const previewProcess = async (process: ProcessDefinition) => {
  try {
    // 简化预览功能 - 直接跳转到新窗口显示流程信息
    const previewWindow = window.open('', '_blank', 'width=1200,height=800')
    if (previewWindow) {
      previewWindow.document.write(buildProcessPreviewHtml(process))
      previewWindow.document.close()
    }
  } catch (error: unknown) {
    console.error('预览流程失败:', error)
    const errorMessage = error instanceof Error ? error.message : '未知错误'
    message.error('预览流程失败：' + errorMessage)
  }
}

const assignTaskUsers = () => {
  message.info('任务分配功能开发中...')
  // TODO: 实现任务分配功能
}

const viewProcessMonitoring = () => {
  message.info('流程监控功能开发中...')
  // TODO: 实现流程监控功能
}

const configureProcessParams = () => {
  message.info('流程参数配置功能开发中...')
  // TODO: 实现流程参数配置功能
}

const refreshData = () => {
  loadData()
}

// 暴露方法供外部调用
const showProcessSaveResult = (processData: {
  name?: string
  key?: string
  description?: string
  deploymentId?: string
}) => {
  processInfo.value = {
    name: processData.name || '',
    key: processData.key || '',
    description: processData.description || '',
    deploymentId: processData.deploymentId || '',
  }
  showSaveResult.value = true
}

// 供事件监听使用的顶层处理函数，确保在挂载和卸载时均可引用
const handleShowSaveResult = (event: Event) => {
  const customEvent = event as CustomEvent
  console.log('🔍 接收到显示保存结果事件:', customEvent.detail)
  showProcessSaveResult(customEvent.detail)
}

onMounted(async () => {
  const initialRecordTenantId = resolveInitialRecordTenantFilter()
  query.value.recordTenantId = initialRecordTenantId
  await syncActiveTenantContextToRoute(initialRecordTenantId)
  loadData()
  updateTableBodyHeight()
  window.addEventListener('resize', updateTableBodyHeight)

  // 监听来自 WorkflowDesign 的保存结果事件
  window.addEventListener('showProcessSaveResult', handleShowSaveResult as EventListener)
})

onBeforeUnmount(() => {
  disposed = true
  businessStart.value = null
  definitionRequestGeneration++
  window.removeEventListener('resize', updateTableBodyHeight)
  window.removeEventListener('showProcessSaveResult', handleShowSaveResult as EventListener)
})

// 与用户治理一致：值稳定的字符串上下文，避免会话再校验替换 principal 对象时误刷新。
const authorizationContext = computed(() => {
  const principal = useWorkflowHost().getCurrentPrincipal()
  return JSON.stringify([principal?.id, principal?.userId, principal?.activeTenantId, principal?.activeScopeType,
    principal?.permissionsVersion, route.query.activeTenantId])
})
watch(
  authorizationContext,
  () => {
    definitionRequestGeneration++
    businessStart.value = null
    tableData.value = []
    selectedRowKeys.value = []
    viewRecord.value = null
    viewOpen.value = false
    previewRecord.value = null
    previewOpen.value = false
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

// 暴露方法
defineExpose({
  showProcessSaveResult,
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

.save-details-card {
  margin: 24px 0;
}

.next-actions-card {
  margin: 24px 0;
}

.bpmn-preview-canvas {
  height: 60vh;
  min-height: 360px;
}

:deep(.ant-result-title) {
  color: #52c41a;
  font-size: 28px;
  font-weight: 600;
}

:deep(.ant-result-subtitle) {
  color: #666;
  font-size: 16px;
}

:deep(.ant-descriptions-item-label) {
  font-weight: 600;
  color: #262626;
}

:deep(.ant-list-item-meta-title) {
  margin-bottom: 4px;
}

:deep(.ant-list-item-meta-description) {
  color: #666;
  font-size: 14px;
}
:deep(.ant-table-thead > tr > th),
:deep(.ant-table-tbody > tr > td) {
  white-space: nowrap;
}
</style>
