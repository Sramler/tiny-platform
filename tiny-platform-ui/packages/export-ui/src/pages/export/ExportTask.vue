<template>
    <div class="content-container" style="position: relative;">
        <div v-if="!canList" class="content-card">需要当前作用域的导出任务列表权限。</div>
        <div v-else class="content-card">
            <div class="form-container">
                <a-form layout="inline" :model="query">
                    <a-form-item label="任务ID">
                        <a-input v-model:value="query.taskId" placeholder="请输入任务ID" allow-clear />
                    </a-form-item>
                    <a-form-item label="发起记录">
                        <a-input v-model:value="query.requester" placeholder="请输入发起记录" allow-clear />
                    </a-form-item>
                    <a-form-item label="状态">
                        <a-select v-model:value="query.status" allow-clear placeholder="全部状态" style="width: 160px">
                            <a-select-option v-for="item in statusOptions" :key="item.value" :value="item.value">
                                {{ item.label }}
                            </a-select-option>
                        </a-select>
                    </a-form-item>
                    <a-form-item>
                        <a-button type="primary" @click="throttledSearch">搜索</a-button>
                        <a-button class="ml-2" @click="throttledReset">重置</a-button>
                    </a-form-item>
                </a-form>
            </div>

            <div class="toolbar-container">
                <div class="table-title">
                    导出任务
                </div>
                <div class="table-actions">
                    <a-button v-if="canSubmit" type="link" @click="throttledCreate" class="toolbar-btn">
                        <template #icon>
                            <PlusOutlined />
                        </template>
                        示例
                    </a-button>
                    <a-tooltip title="刷新">
                        <span class="action-icon" @click="throttledRefresh">
                            <ReloadOutlined :spin="loading" />
                        </span>
                    </a-tooltip>
                    <a-tooltip :title="showSortTooltip ? '关闭排序提示' : '开启排序提示'">
                        <PoweroffOutlined :class="['action-icon', { active: showSortTooltip }]"
                            @click="showSortTooltip = !showSortTooltip" />
                    </a-tooltip>
                    <a-popover placement="bottomRight" trigger="click" :destroyTooltipOnHide="false">
                        <template #content>
                            <div
                                style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 8px;">
                                <div style="display: flex; align-items: center;">
                                    <a-checkbox :checked="showColumnKeys.length === allColumns.length"
                                        :indeterminate="showColumnKeys.length > 0 && showColumnKeys.length < allColumns.length"
                                        @change="onCheckAllChange" />
                                    <span style="font-weight: bold; margin-left: 8px;">列展示/排序</span>
                                </div>
                                <span style="font-weight: bold; color: var(--color-link, #0958d9); cursor: pointer;"
                                    @click="resetColumnOrder">
                                    重置
                                </span>
                            </div>
                            <VueDraggable v-model="draggableColumns"
                                :item-key="columnItemKey"
                                handle=".drag-handle" @end="onDragEnd" class="draggable-columns"
                                ghost-class="sortable-ghost" chosen-class="sortable-chosen" tag="div">
                                <template #item="{ element: col }">
                                    <div class="draggable-column-item">
                                        <HolderOutlined class="drag-handle" />
                                        <a-checkbox :checked="showColumnKeys.includes(col.dataIndex)"
                                            @change="onColumnCheckboxChange(col.dataIndex, $event)">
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

            <a-alert v-if="listError" type="warning" show-icon :message="listError" />
            <div v-else class="table-container" ref="tableContentRef">
                <div class="table-scroll-container" ref="tableScrollContainerRef">
                    <a-table :columns="columns" :data-source="pagedTasks" :pagination="false" :row-key="rowKey" bordered
                        :loading="loading" @change="handleTableChange" :scroll="{ x: 1700, y: tableBodyHeight }"
                        :locale="tableLocale" :show-sorter-tooltip="showSortTooltip">
                        <template #bodyCell="{ column, record }">
                            <template v-if="column.dataIndex === 'status'">
                                <a-tag :color="statusColorMap[record.status] || 'default'">
                                    {{ statusLabel(record.status) }}
                                </a-tag>
                            </template>
                            <template v-else-if="column.dataIndex === 'progress'">
                                <a-progress v-if="record.progress != null" :percent="record.progress" size="small"
                                    :status="taskProgressStatus(record.status)" />
                                <span v-else>{{ progressText(record) }}</span>
                            </template>
                            <template v-else-if="isDateColumn(column.dataIndex)">
                                {{ formatDateTime(getRecordDateValue(record, column.dataIndex)) }}
                            </template>
                            <template v-else-if="isActionColumn(column.dataIndex)">
                                <div class="action-buttons">
                                    <a-button v-if="canRead" type="link" size="small" @click.stop="throttledView(record)"
                                        class="action-btn">
                                        <template #icon>
                                            <EyeOutlined />
                                        </template>
                                        详情
                                    </a-button>
                                    <a-button v-if="canDownload" type="link" size="small" :disabled="record.status !== 'PUBLISHED' || downloading.has(record.taskId)"
                                        @click.stop="handleDownload(record)" class="action-btn">
                                        <template #icon>
                                            <DownloadOutlined />
                                        </template>
                                        下载
                                    </a-button>
                                </div>
                            </template>
                        </template>
                    </a-table>
                </div>
                <div class="pagination-container" ref="paginationRef">
                    <a-pagination v-model:current="pagination.current" :page-size="pagination.pageSize"
                        :total="pagination.total" :show-size-changer="pagination.showSizeChanger"
                        :page-size-options="paginationConfig.pageSizeOptions" :show-total="pagination.showTotal"
                        @change="handlePageChange" @showSizeChange="handlePageSizeChange"
                        :locale="{ items_per_page: '条/页' }" />
                </div>
            </div>
        </div>

        <a-drawer v-model:open="drawerVisible" title="任务详情" width="50%" :get-container="false"
            :style="{ position: 'absolute' }" @close="handleDrawerClose">
            <a-descriptions v-if="currentTask" bordered :column="2" size="middle">
                <a-descriptions-item label="任务ID">{{ currentTask.taskId }}</a-descriptions-item>
                <a-descriptions-item label="发起记录">{{ currentTask.recordedRequester || '-' }}</a-descriptions-item>
                <a-descriptions-item label="状态" :span="2">
                    <a-tag :color="statusColorMap[currentTask.status] || 'default'">
                        {{ statusLabel(currentTask.status) }}
                    </a-tag>
                </a-descriptions-item>
                <a-descriptions-item v-if="currentTask.dispatchReason" label="派发诊断" :span="2">
                    {{ exportPhaseLabel(currentTask.dispatchReason, currentTask.dispatchNextAt) }}
                </a-descriptions-item>
                <a-descriptions-item v-if="currentTask.retentionReason" label="清理诊断" :span="2">
                    {{ exportPhaseLabel(currentTask.retentionReason, currentTask.retentionNextAt) }}
                </a-descriptions-item>
                <a-descriptions-item label="进度" :span="2">
                    <a-progress v-if="currentTask.progress != null" :percent="currentTask.progress"
                        :status="taskProgressStatus(currentTask.status)" />
                    <span v-else>{{ progressText(currentTask) }}</span>
                </a-descriptions-item>
                <a-descriptions-item label="总行数">{{ currentTask.totalRows ?? '-' }}</a-descriptions-item>
                <a-descriptions-item label="已处理行">{{ currentTask.processedRows ?? '-' }}</a-descriptions-item>
                <a-descriptions-item label="Sheet 数">{{ currentTask.sheetCount ?? '-' }}</a-descriptions-item>
                <a-descriptions-item label="过期时间">{{ formatDateTime(currentTask.expireAt) }}</a-descriptions-item>
                <a-descriptions-item label="创建时间">{{ formatDateTime(currentTask.createdAt) }}</a-descriptions-item>
                <a-descriptions-item label="更新时间">{{ formatDateTime(currentTask.updatedAt) }}</a-descriptions-item>
            </a-descriptions>
        </a-drawer>
        <a-drawer v-model:open="createDrawerVisible" title="导出任务示例" width="50%" :get-container="false"
            :style="{ position: 'absolute' }" @close="handleCreateDrawerClose">
            <ExportTaskExamples v-if="createDrawerVisible && canSubmit" />
        </a-drawer>
    </div>
</template>

<script setup lang="ts">
import { downloadExportFile } from './downloadExportFile'
import { ref, computed, onMounted, onBeforeUnmount, watch, nextTick } from 'vue'
import { useRoute } from 'vue-router'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { exportApi, exportDownload, isExportTaskId, type ExportTask } from '@tiny-platform/export-ui/api/export'
import { ReloadOutlined, SettingOutlined, HolderOutlined, EyeOutlined, DownloadOutlined, PoweroffOutlined, PlusOutlined } from '@ant-design/icons-vue'
import VueDraggable from 'vuedraggable'
import { message } from 'ant-design-vue'
import { useThrottle } from '@tiny-platform/ui-infrastructure/utils/debounce'
import ExportTaskExamples from './ExportTaskExamples.vue'
import type { ColumnsType } from 'ant-design-vue/es/table'
import type { CheckboxChangeEvent } from 'ant-design-vue/es/checkbox/interface'
import {
    exportTaskRowKey,
    filterTasks,
    formatDateTime,
    paginateTasks,
    statusLabel,
    taskProgressStatus
} from './taskUtils'
import { ACTIVE_SCOPE_CHANGED_EVENT } from '@tiny-platform/ui-infrastructure/utils/activeScopeEvents'

const route = useRoute()
const { user } = useAuth()
const authorities = computed(() => new Set(runtimeAuthorities(user.value)))
const platform = computed(() => user.value?.activeScopeType === 'PLATFORM')
const exactScope = computed(() => platform.value
  ? user.value?.activeTenantId == null && user.value?.activeScopeId == null
  : user.value?.activeScopeType === 'TENANT' && Number(user.value?.activeTenantId) > 0 && String(user.value?.activeTenantId) === String(user.value?.activeScopeId))
const canList = computed(() => exactScope.value && authorities.value.has(`${platform.value ? 'platform:' : ''}export:task:list`))
const canRead = computed(() => exactScope.value && authorities.value.has(`${platform.value ? 'platform:' : ''}export:task:read`))
const canSubmit = computed(() => exactScope.value && authorities.value.has(`${platform.value ? 'platform' : 'tenant'}:export:submit`))
const canDownload = computed(() => exactScope.value && authorities.value.has(`${platform.value ? 'platform' : 'tenant'}:export:download`))
const downloading = ref(new Set<string>())
const downloadControllers = new Map<string, AbortController>()
function cancelDownloads() { downloadControllers.forEach(controller => controller.abort()); downloadControllers.clear(); downloading.value = new Set() }
const context = computed(() => JSON.stringify([user.value?.userId ?? user.value?.id, user.value?.activeTenantId, user.value?.activeScopeType, user.value?.activeScopeId, user.value?.permissionsVersion, [...authorities.value].sort()]))
let generation = 0, detailGeneration = 0, disposed = false
const current = (captured: string, request: number) => !disposed && captured === context.value && request === generation

const statusOptions = [
    { label: '准备中', value: 'PREPARING' },
    { label: '排队中', value: 'PENDING' },
    { label: '运行中', value: 'RUNNING' },
    { label: '已发布', value: 'PUBLISHED' },
    { label: '已下载', value: 'DELIVERED' },
    { label: '失败', value: 'FAILED' },
    { label: '已过期', value: 'EXPIRED' }
]

const statusColorMap: Record<string, string> = {
    PREPARING: 'default',
    PENDING: 'blue',
    RUNNING: 'geekblue',
    PUBLISHED: 'green',
    DELIVERED: 'green',
    FAILED: 'red',
    EXPIRED: 'orange'
}

const query = ref({
    taskId: '',
    requester: '',
    status: undefined as string | undefined
})

const rawTasks = ref<ExportTask[]>([])
const listError = ref('')
const loading = ref(false)
const showSortTooltip = ref(true)
const createDrawerVisible = ref(false)

const tableLocale = computed(() => ({
    ...(loading.value ? { emptyText: '正在加载导出任务…' } : {}),
    ...(showSortTooltip.value ? { triggerDesc: '点击降序', triggerAsc: '点击升序', cancelSort: '取消排序' } : {})
}))

const pagination = ref({
    current: 1,
    pageSize: 10,
    showSizeChanger: true,
    pageSizeOptions: ['10', '20', '30', '40', '50'],
    total: 0,
    showTotal: (total: number) => `共 ${total} 条`
})

const paginationConfig = computed(() => {
    const current = Number(pagination.value.current) || 1
    const pageSize = Number(pagination.value.pageSize) || 10
    return {
        ...pagination.value,
        current,
        pageSize,
        total: Number(pagination.value.total) || 0
    }
})

type ExportTaskRow = ExportTask & Record<string, unknown>
type ColumnConfig = { title: string; dataIndex: string; sorter?: boolean; width?: number; fixed?: 'left' | 'right'; align?: 'left' | 'right' | 'center' }

const INITIAL_COLUMNS: ColumnConfig[] = [
    { title: '任务ID', dataIndex: 'taskId', sorter: true, width: 220 },
    { title: '发起记录', dataIndex: 'recordedRequester', width: 160 },
    { title: '状态', dataIndex: 'status', sorter: true, width: 120 },
    { title: '进度', dataIndex: 'progress', width: 160 },
    { title: '总行数', dataIndex: 'totalRows', width: 120 },
    { title: '已处理行', dataIndex: 'processedRows', width: 120 },
    { title: 'Sheet 数', dataIndex: 'sheetCount', width: 120 },
    { title: '过期时间', dataIndex: 'expireAt', width: 180 },
    { title: '创建时间', dataIndex: 'createdAt', sorter: true, width: 180 },
    { title: '更新时间', dataIndex: 'updatedAt', sorter: true, width: 180 },
    { title: '操作', dataIndex: 'action', width: 180, fixed: 'right', align: 'center' }
]

const allColumns = ref<ColumnConfig[]>([...INITIAL_COLUMNS])
const draggableColumns = ref<ColumnConfig[]>([...INITIAL_COLUMNS])
const showColumnKeys = ref(
    INITIAL_COLUMNS.map(col => col.dataIndex).filter(key => typeof key === 'string' && key)
)

function columnItemKey(item: ColumnConfig) {
    return item?.dataIndex || `col_${Math.random()}`
}

watch(allColumns, (val) => {
    showColumnKeys.value = showColumnKeys.value.filter(key =>
        val.some(col => col.dataIndex === key)
    )
})

watch(draggableColumns, (val) => {
    allColumns.value = val.filter(col => col && typeof col.dataIndex === 'string')
    showColumnKeys.value = showColumnKeys.value.filter(key =>
        allColumns.value.some(col => col.dataIndex === key)
    )
})

const filteredTasks = computed(() => {
    return filterTasks(rawTasks.value, query.value)
})

const pagedTasks = computed(() => {
    return paginateTasks(filteredTasks.value, pagination.value.current, pagination.value.pageSize)
})

watch(
    filteredTasks,
    (val) => {
        pagination.value.total = val.length
        const maxPage = Math.max(1, Math.ceil(val.length / (pagination.value.pageSize || 10)))
        if (pagination.value.current > maxPage) {
            pagination.value.current = maxPage
        }
    },
    { immediate: true }
)

function onCheckboxChange(dataIndex: string, checked: boolean) {
    if (!dataIndex || typeof dataIndex !== 'string') {
        return
    }
    if (checked) {
        if (!showColumnKeys.value.includes(dataIndex)) {
            showColumnKeys.value.push(dataIndex)
        }
    } else {
        showColumnKeys.value = showColumnKeys.value.filter(key => key !== dataIndex)
    }
}

const columns = computed<ColumnsType<ExportTaskRow>>(() => {
    const filtered = allColumns.value.filter(
        col =>
            col &&
            typeof col.dataIndex === 'string' &&
            col.dataIndex &&
            showColumnKeys.value.includes(col.dataIndex)
    )
    return [
        {
            title: '序号',
            dataIndex: 'index',
            width: 80,
            align: 'center',
            fixed: 'left',
            customRender: ({ index }: { index?: number }) => {
                const safeIndex = typeof index === 'number' && !isNaN(index) ? index : 0
                const current = Number(pagination.value.current) || 1
                const pageSize = Number(pagination.value.pageSize) || 10
                return (current - 1) * pageSize + safeIndex + 1
            }
        },
        ...filtered
    ]
})

function onCheckAllChange(e: CheckboxChangeEvent) {
    if (e.target.checked) {
        showColumnKeys.value = INITIAL_COLUMNS.map(col => col.dataIndex)
    } else {
        showColumnKeys.value = []
    }
}

function onColumnCheckboxChange(dataIndex: string, e: CheckboxChangeEvent) {
    onCheckboxChange(dataIndex, Boolean(e.target?.checked))
}

function isDateColumn(dataIndex: unknown): dataIndex is string {
    return typeof dataIndex === 'string' && ['createdAt', 'updatedAt', 'expireAt'].includes(dataIndex)
}

function isActionColumn(dataIndex: unknown): boolean {
    return dataIndex === 'action'
}

function getRecordDateValue(record: Record<string, any>, dataIndex: unknown) {
    if (typeof dataIndex !== 'string') return undefined
    const value = record[dataIndex] as string | null | undefined
    return value ?? undefined
}

function progressText(task: { processedRows?: string | null }) {
    return task.processedRows == null ? '—' : `已处理 ${task.processedRows} 行`
}

function resetColumnOrder() {
    allColumns.value = [...INITIAL_COLUMNS]
    draggableColumns.value = [...INITIAL_COLUMNS]
    showColumnKeys.value = INITIAL_COLUMNS
        .filter(col => typeof col.dataIndex === 'string' && col.dataIndex)
        .map(col => col.dataIndex)
}

function onDragEnd() {
    // 拖拽后 columns/checkbox 会自动通过 watch 同步
}

async function loadData() {
    if (!canList.value) return
    const captured = context.value, request = ++generation
    loading.value = true
    try {
        const rows = await exportApi.listTasks(platform.value)
        if (!current(captured, request)) return
        if (!Array.isArray(rows)) throw new Error('任务列表响应格式错误')
        if (rows.some(row => platform.value ? row.tenantId != null : String(row.tenantId) !== String(user.value?.activeTenantId))) throw new Error('任务上下文已变化')
        const delivered = new Set(rawTasks.value.filter(row => row.status === 'DELIVERED').map(row => row.taskId))
        rawTasks.value = rows.map(row => row.status === 'PUBLISHED' && delivered.has(row.taskId)
            ? { ...row, status: 'DELIVERED' }
            : row)
        pagination.value.total = rawTasks.value.length
        listError.value = ''
        if (currentTask.value && !rows.some(row => row.taskId === currentTask.value?.taskId)) handleDrawerClose()
    } catch (error: any) {
        if (!current(captured, request)) return
        rawTasks.value = []
        pagination.value.total = 0
        handleDrawerClose()
        if (error?.response?.status === 409) {
            listError.value = '导出任务状态已变化，请刷新列表'
        } else if (error?.response?.status === 403) {
            listError.value = '当前无权查看导出任务列表'
        } else {
            listError.value = '导出任务列表加载失败，请刷新重试'
        }
    } finally {
        if (current(captured, request)) loading.value = false
    }
}

function handleSearch() {
    pagination.value.current = 1
}

const throttledSearch = useThrottle(handleSearch, 800)

function handleReset() {
    query.value.taskId = ''
    query.value.requester = ''
    query.value.status = undefined
    pagination.value.current = 1
}

const throttledReset = useThrottle(handleReset, 800)

const throttledRefresh = useThrottle(loadData, 1000)

function handleCreate() {
    createDrawerVisible.value = true
}

function handleCreateDrawerClose() {
    createDrawerVisible.value = false
}

const throttledCreate = useThrottle(handleCreate, 500)

function handleTableChange(pag: any) {
    if (pag && typeof pag.current === 'number') {
        pagination.value.current = pag.current
    }
    if (pag && typeof pag.pageSize === 'number') {
        pagination.value.pageSize = pag.pageSize
    }
}

function handlePageChange(page: number) {
    pagination.value.current = page || 1
}

function handlePageSizeChange(_current: number, size: number) {
    pagination.value.pageSize = size || 10
    pagination.value.current = 1
}

const drawerVisible = ref(false)
const currentTask = ref<ExportTask | null>(null)
function exportPhaseLabel(reason: string, nextAt?: string | null) {
    if (nextAt) return `暂态故障，下次检测时间 ${formatDateTime(nextAt)}`
    const rejected: Record<string, string> = {
        ORIGINAL_DELEGATION_EXPIRED: '原委托已到期',
        ORIGINAL_DELEGATION_NOT_FOUND: '原委托不存在',
        ORIGINAL_DELEGATION_BINDING_CHANGED: '原委托绑定已变化',
        CURRENT_AUTHORIZATION_REJECTED: '当前授权拒绝',
    }
    return `${rejected[reason] ?? '此阶段已阻断'}，不会自动重试`
}

async function handleView(record: ExportTask | unknown) {
    if (!canRead.value || !record || typeof record !== 'object' || !('taskId' in record) || typeof record.taskId !== 'string') return
    const captured = context.value, request = generation, detail = ++detailGeneration
    currentTask.value = null; drawerVisible.value = false
    try {
        const result = await exportApi.getTask(platform.value, record.taskId)
        if (!current(captured, request) || detail !== detailGeneration || !canRead.value) return
        if (platform.value ? result.tenantId != null : String(result.tenantId) !== String(user.value?.activeTenantId)) throw new Error('任务上下文已变化')
        currentTask.value = result; drawerVisible.value = true
    } catch (error: any) {
        if (!current(captured, request) || detail !== detailGeneration) return
        if (error?.response?.status === 409) {
            message.warning('导出任务状态已变化，请重新查看')
        } else {
            message.error('加载任务详情失败: ' + (error?.message || '未知错误'))
        }
    }
}

const throttledView = useThrottle((record: ExportTask | unknown) => handleView(record), 400)

function handleDrawerClose() {
    detailGeneration++
    drawerVisible.value = false
    currentTask.value = null
}

function rowKey(record: ExportTask & { id?: string }) {
    return exportTaskRowKey(record)
}

async function handleDownload(record: ExportTask | Record<string, unknown>) {
    const taskId = record.taskId
    if (typeof taskId !== 'string' || (platform.value ? record.tenantId != null : String(record.tenantId) !== String(user.value?.activeScopeId))) return
    if (!canDownload.value || record.status !== 'PUBLISHED' || downloading.value.has(taskId)) return
    const captured = context.value, controller = new AbortController()
    const principal = { ...user.value }
    const live = () => !disposed && captured === context.value && canDownload.value
        && downloadControllers.get(taskId) === controller
    downloading.value = new Set([...downloading.value, taskId]); downloadControllers.set(taskId, controller)
    try {
        const blob = await exportDownload(taskId, principal, live, controller.signal)
        if (!live() || controller.signal.aborted) return
        downloadExportFile(blob, `export-${taskId}.xlsx`)
        rawTasks.value = rawTasks.value.map(task => task.taskId === taskId
            ? { ...task, status: 'DELIVERED' }
            : task)
        const selected = currentTask.value
        if (selected?.taskId === taskId) currentTask.value = { ...selected, status: 'DELIVERED' }
    } catch (error: unknown) {
        if (live() && !controller.signal.aborted) message.error('下载导出结果失败: ' + (error instanceof Error ? error.message : '未知错误'))
    } finally {
        if (downloadControllers.get(taskId) === controller) { downloadControllers.delete(taskId); downloading.value = new Set([...downloading.value].filter(id => id !== taskId)) }
    }
}

const tableContentRef = ref<HTMLElement | null>(null)
const paginationRef = ref<HTMLElement | null>(null)
const tableBodyHeight = ref(400)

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

function handleActiveScopeChanged() {
    cancelDownloads()
    listError.value = ''
    generation++; detailGeneration++; rawTasks.value = []; currentTask.value = null; drawerVisible.value = false; createDrawerVisible.value = false
    loading.value = false; pagination.value.current = 1; pagination.value.total = 0
    if (canList.value) void loadData()
}
watch(context, handleActiveScopeChanged, { immediate: true, flush: 'sync' })

onMounted(() => {
    updateTableBodyHeight()
    window.addEventListener('resize', updateTableBodyHeight)
    window.addEventListener(ACTIVE_SCOPE_CHANGED_EVENT, handleActiveScopeChanged)
})

onBeforeUnmount(() => {
    disposed = true; generation++; cancelDownloads();
    window.removeEventListener('resize', updateTableBodyHeight)
    window.removeEventListener(ACTIVE_SCOPE_CHANGED_EVENT, handleActiveScopeChanged)
})

const taskIdFromRoute = computed(() => isExportTaskId(route.query.taskId) ? route.query.taskId : undefined)
watch(taskIdFromRoute, (taskId, previousTaskId) => {
    if (taskId) {
        query.value = { taskId, requester: '', status: undefined }
    } else if (previousTaskId && query.value.taskId === previousTaskId) {
        query.value.taskId = ''
    } else {
        return
    }
    pagination.value.current = 1
}, { immediate: true })

watch(taskIdFromRoute, taskId => {
    if (taskId && canList.value) void loadData()
})

watch(() => pagination.value.pageSize, () => {
    updateTableBodyHeight()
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
    /* 隐藏自身滚动条（含横向），但保留滚动能力，统一与 user.vue 体验 */
    scrollbar-width: none;
    -ms-overflow-style: none;
}

.table-scroll-container::-webkit-scrollbar {
    display: none;
}

/* 数据为空时，AntD 会通过 ant-table-content/placeholder 渲染，占用的仍是内容区域滚动条，继续隐藏 */
:deep(.ant-table-content) {
    scrollbar-width: none;
    -ms-overflow-style: none;
}

:deep(.ant-table-content::-webkit-scrollbar) {
    display: none;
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

:deep(.ant-pagination) {
    display: flex !important;
    flex-direction: row !important;
    align-items: center !important;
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
    transition: color 0.2s, background 0.2s;
    display: flex;
    align-items: center;
    justify-content: center;
    min-width: 32px;
    min-height: 32px;
}

.action-icon:hover {
    color: var(--color-link, #0958d9);
    background: #f5f5f5;
}

.action-icon.active {
    color: var(--color-link, #0958d9);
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
    color: var(--color-text-secondary, #595959);
    font-size: 16px;
    cursor: move;
    transition: color 0.2s;
}

.drag-handle:hover {
    color: var(--color-link, #0958d9);
}

.sortable-ghost .drag-handle {
    color: var(--color-link, #0958d9);
}

:deep(.ant-table-tbody > tr) {
    cursor: pointer;
    transition: background-color 0.2s ease;
    user-select: none;
}

:deep(.ant-table-tbody > tr:hover) {
    background-color: #f5f5f5 !important;
}

:deep(.ant-table-tbody > tr .ant-checkbox-wrapper) {
    pointer-events: auto;
}

:deep(.ant-table-tbody > tr td) {
    pointer-events: auto;
}

.cell-content {
    width: 100%;
    height: 100%;
    cursor: pointer;
    padding: 4px 0;
    transition: background-color 0.2s ease;
}

.cell-content:hover {
    background-color: rgba(24, 144, 255, 0.1);
    border-radius: 4px;
}

:deep(.ant-pagination),
:deep(.ant-pagination-item),
:deep(.ant-pagination-item-link) {
    height: 32px !important;
    line-height: 32px !important;
    min-width: 32px;
    box-sizing: border-box;
    vertical-align: middle;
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

:deep(.ant-modal-header) {
    border-bottom: 1px solid #f0f0f0;
    padding: 16px 24px;
}

:deep(.ant-modal-body) {
    padding: 24px;
}

:deep(.ant-modal-footer) {
    border-top: 1px solid #f0f0f0;
    padding: 16px 24px;
}

:deep(.ant-form-item-label > label) {
    font-weight: 500;
    color: #262626;
}

:deep(.ant-switch) {
    min-width: 44px;
}

:deep(.ant-descriptions-item-label) {
    font-weight: 500;
    color: #262626;
    background-color: #fafafa;
}

:deep(.ant-descriptions-item-content) {
    color: #595959;
}

:deep(.ant-table-thead > tr > th) {
    white-space: nowrap;
    text-overflow: clip;
    overflow: visible;
}

.toolbar-switch {
    margin-left: 8px;
    vertical-align: middle;
}

:deep(.ant-pagination-item-container) {
    margin-right: 8px;
}

:deep(.ant-pagination-item-ellipsis) {
    line-height: 32px !important;
    vertical-align: middle !important;
    display: inline-block !important;
    font-size: 16px !important;
}

:deep(.ant-pagination) {
    min-height: 32px !important;
    height: 32px !important;
    line-height: 32px !important;
}

:deep(.ant-pagination-item),
:deep(.ant-pagination-item-link),
:deep(.ant-pagination-prev),
:deep(.ant-pagination-next),
:deep(.ant-pagination-jump-next),
:deep(.ant-pagination-jump-prev) {
    height: 32px !important;
    min-width: 32px !important;
    line-height: 32px !important;
    box-sizing: border-box;
    display: flex !important;
    align-items: center !important;
    justify-content: center !important;
    padding: 0 !important;
}

:deep(.ant-pagination-item-ellipsis) {
    line-height: 32px !important;
    vertical-align: middle !important;
    display: inline-block !important;
    font-size: 16px !important;
}

.ellipsis-text {
    display: inline-block;
    max-width: 220px;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
}
:deep(.ant-table-tbody > tr > td) {
    white-space: nowrap;
}
</style>
