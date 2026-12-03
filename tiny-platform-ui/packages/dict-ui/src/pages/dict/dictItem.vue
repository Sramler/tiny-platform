<template>
  <div class="dict-item-container">
    <!-- 阶段7: 查询表单 -->
    <div class="form-container">
      <a-form layout="inline" :model="query">
        <a-form-item label="字典类型">
          <a-select v-if="props.platformMode ? platformAuthorization.allows('type', 'read') : tenantAuthorization.allows('type', 'read')" v-model:value="query.dictTypeId" placeholder="请选择字典类型" style="width: 200px;" allow-clear>
            <a-select-option v-for="type in dictTypeOptions" :key="type.id" :value="type.id">
              {{ type.dictName }} ({{ type.dictCode }})
            </a-select-option>
          </a-select>
          <a-input-number v-else v-model:value="query.dictTypeId" :min="1" :precision="0" placeholder="平台字典类型 ID" />
        </a-form-item>
        <a-form-item label="字典值">
          <a-input v-model:value="query.value" placeholder="请输入字典值" allow-clear />
        </a-form-item>
        <a-form-item label="字典标签">
          <a-input v-model:value="query.label" placeholder="请输入字典标签" allow-clear />
        </a-form-item>
        <a-form-item label="状态">
          <a-select v-model:value="query.enabled" allow-clear placeholder="全部状态" style="width: 160px">
            <a-select-option value="true">启用</a-select-option>
            <a-select-option value="false">禁用</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item>
          <a-button type="primary" @click="throttledSearch">搜索</a-button>
          <a-button class="ml-2" @click="throttledReset">重置</a-button>
        </a-form-item>
      </a-form>
    </div>

    <div class="table-container" ref="tableContentRef">
      <!-- 阶段8: 工具栏 -->
      <div class="toolbar-container">
        <div class="table-title">
          {{ props.platformMode ? '平台字典项管理' : '字典项管理' }}
        </div>
        <div class="table-actions">
          <a-button v-if="canCreateSelected" type="link" @click="openCreateDrawer" class="toolbar-btn" :disabled="!query.dictTypeId">
            <template #icon>
              <PlusOutlined />
            </template>
            新建
          </a-button>
          <a-tooltip title="刷新">
            <span class="action-icon" @click="throttledRefresh">
              <ReloadOutlined :spin="refreshing" />
            </span>
          </a-tooltip>
        </div>
      </div>

      <div class="table-scroll-container">
        <!-- 阶段8: 表格 -->
        <a-table :columns="columns" :data-source="tableData" :pagination="false"
          :row-key="(record: any) => String(record.id)" bordered :loading="loading"
          :scroll="{ x: tableScrollX, y: tableBodyHeight }" :locale="tableLocale" :show-sorter-tooltip="showSortTooltip"
          :row-class-name="getRowClassName" :size="tableSize === 'default' ? undefined : tableSize">
          <template #bodyCell="{ column, record }">
            <!-- 阶段9: 表格自定义渲染 -->
            <template v-if="column && column.dataIndex === 'enabled'">
              <a-tag :color="record.enabled ? 'green' : 'red'">
                {{ record.enabled ? '启用' : '禁用' }}
              </a-tag>
            </template>
            <template v-else-if="column && column.dataIndex === 'isBuiltin'">
              <a-tag :color="record.isBuiltin ? 'blue' : 'default'">
                {{ record.isBuiltin ? '是' : '否' }}
              </a-tag>
            </template>
            <template v-else-if="column && (column.dataIndex === 'description')">
              <a-tooltip v-if="record[column.dataIndex]">
                <template #title>{{ record[column.dataIndex] }}</template>
                <span
                  style="display: block; max-width: 200px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;">
                  {{ record[column.dataIndex] }}
                </span>
              </a-tooltip>
              <span v-else>-</span>
            </template>
            <template v-else-if="column && column.dataIndex === 'action'">
              <div class="action-buttons">
                <a-tooltip v-if="canAct('edit') && isReadonlyItemRecord(record)" :title="getItemReadonlyReason(record)">
                  <a-button type="link" size="small" disabled class="action-btn">
                    <template #icon>
                      <EditOutlined />
                    </template>
                    编辑
                  </a-button>
                </a-tooltip>
                <a-button v-else-if="canMutateRecord(record, 'edit')" type="link" size="small" @click.stop="openEditDrawer(record)" class="action-btn">
                  <template #icon>
                    <EditOutlined />
                  </template>
                  编辑
                </a-button>
                <a-tooltip v-if="canAct('delete') && !props.platformMode && record.ownerKind === 'BASELINE'" :title="getItemReadonlyReason(record)">
                  <a-button type="link" size="small" danger disabled class="action-btn">
                    <template #icon>
                      <DeleteOutlined />
                    </template>
                    删除
                  </a-button>
                </a-tooltip>
                <a-button v-else-if="canMutateRecord(record, 'delete')" type="link" size="small" danger @click.stop="handleDelete(record)" class="action-btn">
                  <template #icon>
                    <DeleteOutlined />
                  </template>
                  删除
                </a-button>
                <a-button type="link" size="small" @click.stop="throttledView(record)" class="action-btn">
                  <template #icon>
                    <EyeOutlined />
                  </template>
                  查看
                </a-button>
              </div>
            </template>
            <template v-else>
              <span v-if="column && column.dataIndex">{{ record[column.dataIndex as string] }}</span>
              <span v-else>-</span>
            </template>
          </template>
        </a-table>
      </div>
      <div class="pagination-container" ref="paginationRef">
        <div class="pagination-left">
          <!-- 导出功能可选 -->
        </div>
        <a-pagination v-model:current="pagination.current" :page-size="pagination.pageSize"
          :total="paginationConfig.total" :show-size-changer="pagination.showSizeChanger"
          :page-size-options="paginationConfig.pageSizeOptions" :show-total="pagination.showTotal"
          @change="handlePageChange" @showSizeChange="handlePageSizeChange" :locale="{ items_per_page: '条/页' }" />
      </div>
    </div>

    <!-- 阶段9: Drawer 表单 -->
    <a-drawer v-model:open="drawerVisible"
      :title="drawerMode === 'create' ? '新建字典项' : drawerMode === 'edit' ? '编辑字典项' : '查看字典项'" width="50%"
      :get-container="false" :style="{ position: 'absolute' }" @close="handleDrawerClose">
      <a-form :model="formState" layout="vertical">
        <a-form-item label="字典类型" name="dictTypeId">
          <a-select v-if="props.platformMode ? platformAuthorization.allows('type', 'read') : tenantAuthorization.allows('type', 'read')" v-model:value="formState.dictTypeId" :disabled="drawerMode !== 'create'" placeholder="请选择字典类型"
            style="width: 100%">
            <a-select-option v-for="type in dictTypeOptions" :key="type.id" :value="type.id">
              {{ type.dictName }} ({{ type.dictCode }})
            </a-select-option>
          </a-select>
          <a-input-number v-else v-model:value="formState.dictTypeId" :min="1" :precision="0" :disabled="drawerMode !== 'create'" placeholder="平台字典类型 ID" />
        </a-form-item>
        <a-form-item v-if="isPlatformOverlayCreate" label="平台基线项" name="baselineItemId">
          <a-select v-model:value="formState.baselineItemId" @change="selectBaseline" placeholder="选择获准读取的基线项">
            <a-select-option v-for="item in overlayCandidates" :key="item.id" :value="item.id">{{item.value}} ({{item.label}})</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="字典值" name="value">
          <a-input
            v-model:value="formState.value"
            :disabled="drawerMode === 'view' || isLabelOnlyOverlayMode"
            placeholder="请输入字典值"
          />
        </a-form-item>
        <a-form-item label="字典标签" name="label">
          <a-input v-model:value="formState.label" :disabled="drawerMode === 'view'" placeholder="请输入字典标签" />
        </a-form-item>
        <a-form-item label="描述" name="description">
          <a-textarea v-model:value="formState.description" :rows="3" :disabled="drawerMode === 'view' || isLabelOnlyOverlayMode"
            placeholder="请输入描述信息" />
        </a-form-item>
        <a-form-item v-if="isLabelOnlyOverlayMode" label="覆盖规则">
          <a-alert message="平台字典的租户覆盖仅允许修改 label，description / 排序 / 状态沿用平台定义。" type="info" show-icon />
        </a-form-item>
        <a-form-item label="记录所属租户ID" name="recordTenantId">
          <a-input :value="recordTenantIdDisplay" disabled />
        </a-form-item>
        <a-form-item label="排序" name="sortOrder">
          <a-input-number v-model:value="formState.sortOrder" :min="0" style="width: 100%"
            :disabled="drawerMode === 'view' || isLabelOnlyOverlayMode" placeholder="排序值，数字越小越靠前" />
        </a-form-item>
        <a-form-item label="是否内置" name="isBuiltin">
          <a-switch v-model:checked="formState.isBuiltin" :disabled="true" />
          <span style="margin-left: 8px; color: var(--color-text-secondary, #595959); font-size: 12px;">平台内置字典项，创建后不可修改</span>
        </a-form-item>
        <a-form-item label="状态" name="enabled">
          <a-switch v-model:checked="formState.enabled" :disabled="drawerMode === 'view' || isLabelOnlyOverlayMode" />
        </a-form-item>
      </a-form>
      <template #footer>
        <div style="text-align: right;">
          <a-button style="margin-right: 8px" @click="handleDrawerClose">{{ drawerMode === 'view' ? '关闭' : '取消'
          }}</a-button>
          <a-button v-if="drawerMode !== 'view'" type="primary" :disabled="!canSaveDraft" @click="handleSubmit">保存</a-button>
        </div>
      </template>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
import { useDictionaryPresentation } from '../../composables/useDictionaryPresentation'
import { useTenantDictionaryAuthorization } from '../../composables/useTenantDictionaryAuthorization'
import { usePlatformDictionaryAuthorization } from '../../composables/usePlatformDictionaryAuthorization'
import { ref, computed, onMounted, onBeforeUnmount, nextTick, watch } from 'vue'
import { PlusOutlined, ReloadOutlined, EditOutlined, DeleteOutlined, EyeOutlined } from '@ant-design/icons-vue'
import { message, Modal } from 'ant-design-vue'
import { useThrottle } from '@tiny-platform/ui-infrastructure/utils/debounce'
import { getActiveTenantId } from '@tiny-platform/ui-infrastructure/utils/tenant'
import {
  ACTIVE_SCOPE_CHANGED_EVENT,
  shouldReloadTenantControlPlaneOnActiveScopeChange,
} from '@tiny-platform/ui-infrastructure/utils/activeScopeEvents'
import {
  getVisibleDictTypes,
  getDictItemList,
  createDictOverlay, updateDictOverlay, deleteDictOverlay, getDictOverlayCandidates,
  type DictItem,
  createDictItem,
  updateDictItem,
  deleteDictItem,
  getPlatformVisibleDictTypes,
  getPlatformDictItemList,
  createPlatformDictItem,
  updatePlatformDictItem,
  deletePlatformDictItem,
  type DictTypeItem,
  type DictItemQuery,
  type DictItemCreateUpdateDto,
} from '@tiny-platform/dict-ui/api/dict'

const props = withDefaults(
  defineProps<{
    platformMode?: boolean
  }>(),
  {
    platformMode: false,
  },
)

// 阶段6: 基础响应式数据
const tableContentRef = ref<HTMLElement | null>(null)
const paginationRef = ref<HTMLElement | null>(null)
let tableResizeObserver: ResizeObserver | null = null

// 阶段7: 查询表单数据
const query = ref({
  dictTypeId: undefined as number | undefined,
  value: '',
  label: '',
  enabled: undefined as 'true' | 'false' | undefined,
})

const platformAuthorization = usePlatformDictionaryAuthorization()
const tenantAuthorization = useTenantDictionaryAuthorization()
const presentation = useDictionaryPresentation(props.platformMode)
const canAct = (verb: string) => (verb === 'read' || presentation.allowsMutation('item', verb)) && (props.platformMode ? platformAuthorization.allows('item', verb) : tenantAuthorization.allows('item', verb))
const captureAction = (kind: 'type' | 'item' | 'overlay', verb: string) => {
  const valid = props.platformMode ? platformAuthorization.capture(kind === 'overlay' ? 'item' : kind, verb) : tenantAuthorization.capture(kind, verb)
  return () => valid() && presentation.allowsMutation(kind, verb)
}
let readGeneration = 0

// 字典类型选项
const dictTypeOptions = ref<DictTypeItem[]>([])

// 加载字典类型选项
async function loadDictTypeOptions() {
  const valid = props.platformMode ? platformAuthorization.capture('type', 'read') : tenantAuthorization.capture('type', 'read')
  if (!valid()) { dictTypeOptions.value = []; return }
  try {
    const activeTenantId = resolveActiveTenantId()
    if (!props.platformMode && activeTenantId == null) {
      message.error('请先确定当前活动租户')
      dictTypeOptions.value = []
      return
    }
    const result = props.platformMode ? await getPlatformVisibleDictTypes() : await getVisibleDictTypes()
    if (!valid()) return
    dictTypeOptions.value = result
  } catch (error) {
    console.error('加载字典类型选项失败:', error)
  }
}

// 阶段9: 数据加载和CRUD操作
async function loadData() {
  const own = ++readGeneration
  const valid = props.platformMode ? platformAuthorization.capture('item', 'read') : tenantAuthorization.capture('item', 'read')
  if (!canAct('read')) { tableData.value = []; pagination.value.total = 0; loading.value = false; return }
  loading.value = true
  try {
    // 确保分页参数有效：page >= 0, size 在 1-100 范围内
    const currentPage = Math.max(1, pagination.value.current || 1)
    const pageSize = Math.max(1, Math.min(100, pagination.value.pageSize || 10))

    const params: DictItemQuery = {
      dictTypeId: query.value.dictTypeId,
      value: query.value.value?.trim() || undefined,
      label: query.value.label?.trim() || undefined,
      enabled: query.value.enabled === undefined ? undefined : query.value.enabled === 'true',
      page: currentPage - 1, // 转换为 0-based
      size: pageSize,
    }
    const res = props.platformMode ? await getPlatformDictItemList(params) : await getDictItemList(params)
    if (own !== readGeneration || !valid()) return
    tableData.value = res.content || []
    pagination.value.total = res.totalElements || 0
  } catch (error: any) {
    if (own !== readGeneration || !valid()) return
    console.error('加载字典项数据失败:', error)
    message.error('加载字典项数据失败: ' + (error?.message || '未知错误'))
  } finally {
    if (own !== readGeneration || !valid()) return
    loading.value = false
    updateTableBodyHeight()
    window.setTimeout(updateTableBodyHeight, 80)
  }
}

function handleSearch() {
  pagination.value.current = 1
  loadData()
}

function handleReset() {
  query.value.dictTypeId = undefined
  query.value.value = ''
  query.value.label = ''
  query.value.enabled = undefined
  pagination.value.current = 1
  loadData()
}

const throttledSearch = useThrottle(handleSearch, 800)
const throttledReset = useThrottle(handleReset, 800)

// 阶段8: 工具栏相关状态
const refreshing = ref(false)
const showSortTooltip = ref(true)
const zebraStripeEnabled = ref(true)
const tableSize = ref<'default' | 'small' | 'middle' | 'large'>('middle')

// 阶段8: 表格数据
const tableData = ref<any[]>([])
const loading = ref(false)
const tableBodyHeight = ref(400)

// 阶段8: 分页配置
const pagination = ref({
  current: 1,
  pageSize: 10,
  showSizeChanger: true,
  pageSizeOptions: ['10', '20', '30', '40', '50'],
  total: 0,
  showTotal: (total: number) => `共 ${total} 条`,
})

const paginationConfig = computed(() => {
  const current = Number(pagination.value.current) || 1
  const pageSize = Number(pagination.value.pageSize) || 10
  return {
    ...pagination.value,
    current,
    pageSize,
    total: Number(pagination.value.total) || 0,
  }
})

// 阶段8: 列定义
const INITIAL_COLUMNS: Array<Record<string, any>> = [
  { title: 'ID', dataIndex: 'id', width: 80, sorter: true },
  { title: '字典编码', dataIndex: 'dictCode', width: 150 },
  { title: '字典值', dataIndex: 'value', width: 150 },
  { title: '字典标签', dataIndex: 'label', width: 150 },
  { title: '描述', dataIndex: 'description', width: 200 },
  { title: '记录所属租户ID', dataIndex: 'recordTenantId', width: 120 },
  { title: '是否内置', dataIndex: 'isBuiltin', width: 100 },
  { title: '排序', dataIndex: 'sortOrder', width: 80, sorter: true },
  { title: '状态', dataIndex: 'enabled', width: 100 },
  { title: '创建时间', dataIndex: 'createdAt', width: 180, sorter: true },
  { title: '更新时间', dataIndex: 'updatedAt', width: 180, sorter: true },
  { title: '操作', dataIndex: 'action', width: 200, fixed: 'right' },
]

// 默认显示的列
const DEFAULT_VISIBLE_COLUMNS = [
  'id', 'dictCode', 'value', 'label', 'description', 'isBuiltin', 'sortOrder', 'enabled', 'createdAt', 'action'
]

const allColumns = ref<Array<Record<string, any>>>([...INITIAL_COLUMNS])
const showColumnKeys = ref(DEFAULT_VISIBLE_COLUMNS.filter((key): key is string => typeof key === 'string'))

// 阶段8: 计算列（过滤显示的列）
const columns = computed(() => {
  if (!allColumns.value || !Array.isArray(allColumns.value) || !showColumnKeys.value || !Array.isArray(showColumnKeys.value)) {
    return []
  }
  const filtered = allColumns.value.filter(
    (col) => col && col.dataIndex && typeof col.dataIndex === 'string' && showColumnKeys.value.includes(col.dataIndex),
  )
  return filtered.filter((col) => col && col.dataIndex)
})

// 阶段8: 计算表格横向滚动宽度
const tableScrollX = computed(() => {
  if (!columns.value || !Array.isArray(columns.value) || columns.value.length === 0) {
    return 1500
  }
  const totalWidth = columns.value.reduce((sum, col) => {
    if (!col) return sum
    return sum + (col.width || 100)
  }, 0)
  return totalWidth + 100
})

// 阶段8: 表格语言配置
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

// 阶段8: 分页处理
function handlePageChange(page: number) {
  pagination.value.current = page || 1
  loadData()
}

function handlePageSizeChange(_current: number, size: number) {
  pagination.value.pageSize = size || 10
  pagination.value.current = 1
  loadData()
}

// 阶段8: 行类名（用于斑马纹）
function getRowClassName(_record: any, index: number) {
  if (!zebraStripeEnabled.value) {
    return ''
  }
  return index % 2 === 0 ? 'table-row-even' : 'table-row-odd'
}

// 阶段8: 更新表格高度
function updateTableBodyHeight() {
  nextTick(() => {
    const update = () => {
      if (!tableContentRef.value || !paginationRef.value) {
        return
      }
      try {
        const tableHeader = tableContentRef.value.querySelector('.ant-table-header') as HTMLElement
        const toolbar = tableContentRef.value.querySelector('.toolbar-container') as HTMLElement
        const rect = tableContentRef.value.getBoundingClientRect()
        const viewportHeight = window.innerHeight || document.documentElement.clientHeight || 0
        const viewportAvailableHeight = viewportHeight > 0 ? viewportHeight - rect.top - 16 : 0
        const containerHeight = Math.max(tableContentRef.value.clientHeight, viewportAvailableHeight)
        const paginationHeight = paginationRef.value.clientHeight
        const tableHeaderHeight = tableHeader ? tableHeader.clientHeight : 55
        const toolbarHeight = toolbar ? toolbar.clientHeight : 0
        const bodyHeight = containerHeight - toolbarHeight - paginationHeight - tableHeaderHeight
        tableBodyHeight.value = Math.max(bodyHeight, 200)
      } catch (error) {
        console.warn('updateTableBodyHeight error:', error)
      }
    }

    if (typeof requestAnimationFrame === 'function') {
      requestAnimationFrame(update)
    } else {
      update()
    }
  })
}

function observeTableResize() {
  if (typeof ResizeObserver === 'undefined' || !tableContentRef.value) {
    return
  }
  tableResizeObserver = new ResizeObserver(() => {
    updateTableBodyHeight()
  })
  tableResizeObserver.observe(tableContentRef.value)
  if (paginationRef.value) {
    tableResizeObserver.observe(paginationRef.value)
  }
}

// 阶段9: Drawer 相关状态
const drawerVisible = ref(false)
const drawerMode = ref<'create' | 'edit' | 'view'>('create')

interface DictItemFormState {
  id?: number
  baselineItemId?: number
  ownerKind?: DictItem['ownerKind']
  dictTypeId: number
  value: string
  label: string
  description?: string
  recordTenantId?: number
  isBuiltin?: boolean
  enabled?: boolean
  sortOrder?: number
}

const formState = ref<DictItemFormState>({
  dictTypeId: 0,
  value: '',
  label: '',
  description: '',
  recordTenantId: undefined,
  enabled: true,
  sortOrder: 0,
})

const recordTenantIdDisplay = computed(() => {
  const recordTenantId = formState.value.recordTenantId ?? resolveActiveTenantId()
  return recordTenantId != null ? String(recordTenantId) : '-'
})

const selectedDictType = computed(() =>
  dictTypeOptions.value.find((type) => type.id === formState.value.dictTypeId),
)

const isPlatformOverlayCreate = computed(() =>
  !props.platformMode &&
  drawerMode.value === 'create' && selectedDictType.value?.ownerKind === 'BASELINE',
)

const isPlatformOverlayEdit = computed(() =>
  !props.platformMode &&
  drawerMode.value === 'edit' &&
  formState.value.ownerKind === 'OVERLAY',
)

const isLabelOnlyOverlayMode = computed(() => isPlatformOverlayCreate.value || isPlatformOverlayEdit.value)
const canSaveDraft = computed(() => captureAction(isLabelOnlyOverlayMode.value ? 'overlay' : 'item', drawerMode.value === 'create' ? 'create' : 'edit')())

const overlayCandidates = ref<DictItem[]>([])
const canCreateSelected = computed(() => {
  if (props.platformMode) return canAct('create')
  const kind = dictTypeOptions.value.find(type => type.id === query.value.dictTypeId)?.ownerKind === 'BASELINE' ? 'overlay' : 'item'
  return presentation.allowsMutation(kind, 'create') && tenantAuthorization.allows(kind, 'create')
})
function canMutateRecord(record: {ownerKind?: DictItem['ownerKind']}, verb: string) {
  if (props.platformMode) return canAct(verb)
  if (record.ownerKind === 'BASELINE') return false
  if (record.ownerKind === 'ORPHAN_OVERLAY' && verb !== 'delete') return false
  const kind = record.ownerKind === 'OVERLAY' || record.ownerKind === 'ORPHAN_OVERLAY' ? 'overlay' : 'item'
  return presentation.allowsMutation(kind, verb) && tenantAuthorization.allows(kind, verb)
}
function selectBaseline(value: unknown) {
  const id = Number(value)
  const baseline = overlayCandidates.value.find(item => item.id === id)
  if (!baseline) return
  Object.assign(formState.value, {value: baseline.value, description: baseline.description, enabled: baseline.enabled, sortOrder: baseline.sortOrder})
}
async function loadOverlayCandidates() {
  overlayCandidates.value = []
  if (!isPlatformOverlayCreate.value) return
  const valid = tenantAuthorization.capture('item', 'read')
  const type = formState.value.dictTypeId
  if (!valid()) return
  const rows = await getDictOverlayCandidates(type)
  if (valid() && drawerVisible.value && formState.value.dictTypeId === type) overlayCandidates.value = rows
}

function resolveActiveTenantId(): number | undefined {
  const raw = getActiveTenantId()
  if (!raw) return undefined
  const parsed = Number(raw)
  return Number.isFinite(parsed) ? parsed : undefined
}

// 阶段9: Drawer 操作
function openCreateDrawer() {
  if (!canCreateSelected.value) return
  if (!query.value.dictTypeId) {
    message.warning('请先选择字典类型')
    return
  }
  if (!props.platformMode && resolveActiveTenantId() == null) {
    message.warning('请先确定当前活动租户')
    return
  }
  drawerMode.value = 'create'
  formState.value = {
    dictTypeId: query.value.dictTypeId,
    value: '',
    label: '',
    description: '',
    recordTenantId: props.platformMode ? undefined : resolveActiveTenantId(),
    isBuiltin: false,
    enabled: true,
    sortOrder: 0,
  }
  drawerVisible.value = true
  void loadOverlayCandidates().catch(() => { message.error('基线项加载失败') })
}

function openEditDrawer(record: any) {
  if (!canMutateRecord(record, 'edit')) return
  drawerMode.value = 'edit'
  formState.value = {
    id: record.id,
    baselineItemId: record.baselineItemId,
    ownerKind: record.ownerKind,
    dictTypeId: record.dictTypeId || query.value.dictTypeId || 0,
    value: record.value || '',
    label: record.label || '',
    description: record.description || '',
    recordTenantId: record.recordTenantId ?? resolveActiveTenantId(),
    isBuiltin: record.isBuiltin ?? false,
    enabled: record.enabled ?? true,
    sortOrder: record.sortOrder ?? 0,
  }
  drawerVisible.value = true
}

function handleView(record: any) {
  drawerMode.value = 'view'
  formState.value = {
    id: record.id,
    baselineItemId: record.baselineItemId,
    ownerKind: record.ownerKind,
    dictTypeId: record.dictTypeId || query.value.dictTypeId || 0,
    value: record.value || '',
    label: record.label || '',
    description: record.description || '',
    recordTenantId: record.recordTenantId ?? resolveActiveTenantId(),
    isBuiltin: record.isBuiltin ?? false,
    enabled: record.enabled ?? true,
    sortOrder: record.sortOrder ?? 0,
  }
  drawerVisible.value = true
}

const throttledView = useThrottle(handleView, 500)

function handleDrawerClose() {
  drawerVisible.value = false
}

async function handleSubmit() {
  const verb = drawerMode.value === 'create' ? 'create' : 'edit'
  const kind = isLabelOnlyOverlayMode.value ? 'overlay' : 'item'
  const valid = captureAction(kind, verb)
  if (!valid()) return
  try {
    const activeTenantId = resolveActiveTenantId()
    if (!props.platformMode && activeTenantId == null) {
      message.error('请先确定当前活动租户')
      return
    }
    const payload: DictItemCreateUpdateDto = {
      dictTypeId: formState.value.dictTypeId,
      value: formState.value.value,
      label: formState.value.label,
    }
    if (!isLabelOnlyOverlayMode.value) {
      payload.description = formState.value.description
      payload.enabled = formState.value.enabled ?? true
      payload.sortOrder = formState.value.sortOrder ?? 0
    }
    if (drawerMode.value === 'create') {
      if (props.platformMode) {
        await createPlatformDictItem({ ...payload, enabled: payload.enabled ?? true, sortOrder: payload.sortOrder ?? 0 })
      } else if (isPlatformOverlayCreate.value) {
        if (!formState.value.baselineItemId) { message.warning('请选择平台基线项'); return }
        await createDictOverlay({baselineItemId: formState.value.baselineItemId, label: formState.value.label})
      } else {
        await createDictItem({ ...payload, enabled: payload.enabled ?? true, sortOrder: payload.sortOrder ?? 0 })
      }
      if (!valid()) return
      message.success('创建字典项成功')
    } else if (drawerMode.value === 'edit' && formState.value.id != null) {
      if (props.platformMode) {
        await updatePlatformDictItem(formState.value.id, { ...payload, enabled: payload.enabled ?? true, sortOrder: payload.sortOrder ?? 0 })
      } else if (isPlatformOverlayEdit.value) {
        await updateDictOverlay(formState.value.id, {label: formState.value.label})
      } else {
        await updateDictItem(formState.value.id, { ...payload, enabled: payload.enabled ?? true, sortOrder: payload.sortOrder ?? 0 })
      }
      if (!valid()) return
      message.success('更新字典项成功')
    }
    drawerVisible.value = false
    loadData()
  } catch (error: any) {
    message.error('保存字典项失败: ' + (error?.message || '未知错误'))
  }
}

function handleDelete(record: any) {
  if (!canMutateRecord(record, 'delete')) return
  const valid = captureAction(record.ownerKind === 'OVERLAY' || record.ownerKind === 'ORPHAN_OVERLAY' ? 'overlay' : 'item', 'delete')
  if (!props.platformMode && record.ownerKind === 'BASELINE') return
  Modal.confirm({
    title: '确认删除',
    content: `确定要删除字典项 "${record.label}" 吗？`,
    okText: '确认',
    cancelText: '取消',
    onOk: () => {
      if (!valid()) return Promise.reject(new Error('授权上下文已变化，请重新打开操作'))
      const deleteAction = props.platformMode ? deletePlatformDictItem(record.id) : record.ownerKind === 'OVERLAY' || record.ownerKind === 'ORPHAN_OVERLAY' ? deleteDictOverlay(record.id) : deleteDictItem(record.id)
      return deleteAction
        .then(() => {
          if (!valid()) return
          message.success('删除成功')
          loadData()
        })
        .catch((error: any) => {
          message.error('删除失败: ' + (error?.message || '未知错误'))
          return Promise.reject(error)
        })
    },
  })
}

function isReadonlyItemRecord(record: any) {
  if (props.platformMode) {
    return false
  }
  return record?.ownerKind === 'BASELINE' || record?.ownerKind === 'ORPHAN_OVERLAY'
}

function getItemReadonlyReason(record: any) {
  if (record?.recordTenantId == null) {
    return '平台字典项只读，不允许修改'
  }
  return '当前字典项不允许修改'
}

// 监听字典类型变化，自动加载数据
watch(
  () => query.value.dictTypeId,
  (newVal) => {
    if (newVal) {
      pagination.value.current = 1
      loadData()
    }
  },
)

async function handleRefresh() {
  refreshing.value = true
  loading.value = true
  await loadData().catch(() => { })
  setTimeout(() => {
    refreshing.value = false
  }, 800)
  loading.value = false
}

const throttledRefresh = useThrottle(handleRefresh, 1000)

/** 租户字典项列表：见 `shouldReloadTenantControlPlaneOnActiveScopeChange`。 */
function handleActiveScopeChanged() {
  if (props.platformMode) {
    void loadDictTypeOptions().then(() => loadData())
    return
  }
  if (!shouldReloadTenantControlPlaneOnActiveScopeChange()) {
    return
  }
  void loadDictTypeOptions().then(() => loadData())
}

onMounted(() => {
  loadDictTypeOptions()
  updateTableBodyHeight()
  observeTableResize()
  window.addEventListener('resize', updateTableBodyHeight)
  window.addEventListener(ACTIVE_SCOPE_CHANGED_EVENT, handleActiveScopeChanged)
  // 初始化时加载数据（如果没有选择字典类型，则加载所有字典项）
  loadData()
})

// 暴露方法给父组件
watch([platformAuthorization.context, tenantAuthorization.context], () => {
  readGeneration++; tableData.value = []; pagination.value.total = 0; loading.value = false; drawerVisible.value = false
  dictTypeOptions.value = []; void loadDictTypeOptions()
  void loadData()
}, { flush: 'sync' })

defineExpose({
  loadData,
  openCreateDrawer,
  setDictTypeId: (dictTypeId: number) => {
    query.value.dictTypeId = dictTypeId
    loadData()
  },
})

onBeforeUnmount(() => {
  tableResizeObserver?.disconnect()
  tableResizeObserver = null
  window.removeEventListener('resize', updateTableBodyHeight)
  window.removeEventListener(ACTIVE_SCOPE_CHANGED_EVENT, handleActiveScopeChanged)
})

watch(
  () => pagination.value.pageSize,
  () => {
    updateTableBodyHeight()
  },
)
</script>

<style scoped>
/* 阶段6: 基础样式 */
.dict-item-container {
  height: 100%;
  display: flex;
  flex-direction: column;
}

.form-container {
  padding: 24px;
  border-bottom: 1px solid #f0f0f0;
  background: transparent;
}

.table-container {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
  width: 100%;
  overflow: hidden;
}

.toolbar-container {
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-bottom: 1px solid #f0f0f0;
  padding: 8px 24px;
  flex-shrink: 0;
  background-color: #fff;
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
}

.table-scroll-container {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding-bottom: 12px;
  scrollbar-width: none;
  -ms-overflow-style: none;
}

.table-scroll-container::-webkit-scrollbar {
  display: none;
}

.pagination-container {
  position: sticky;
  bottom: 0;
  z-index: 2;
  display: flex;
  align-items: center;
  justify-content: space-between;
  background: #fff;
  padding: 12px 24px;
  min-height: 56px;
  border-top: 1px solid #f0f0f0;
}

.ml-2 {
  margin-left: 8px;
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

.pagination-left {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 100%;
}

/* 表格样式 */
:deep(.ant-table-cell) {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

:deep(.ant-table-body) {
  scrollbar-width: none;
  -ms-overflow-style: none;
}

:deep(.ant-table-body::-webkit-scrollbar) {
  display: none;
}

:deep(.ant-table-content) {
  scrollbar-width: none;
  -ms-overflow-style: none;
}

:deep(.ant-table-content::-webkit-scrollbar) {
  display: none;
}

/* 斑马纹和行悬停效果 */
:deep(.ant-table-tbody > tr) {
  transition: background-color 0.2s ease, box-shadow 0.2s ease;
  cursor: default;
}

:deep(.ant-table-tbody > tr.table-row-even) {
  background-color: #fafbfc;
}

:deep(.ant-table-tbody > tr.table-row-odd) {
  background-color: #fff;
}

:deep(.ant-table-tbody > tr:hover) {
  background-color: #f0f7ff !important;
  box-shadow: 0 1px 4px rgba(24, 144, 255, 0.1);
  transform: translateY(-1px);
}

:deep(.ant-table-thead > tr > th) {
  background-color: #fafafa;
  font-weight: 600;
  border-bottom: 2px solid #e8e8e8;
}

:deep(.ant-table) {
  border-radius: 8px;
  overflow: hidden;
}

:deep(.ant-table-tbody > tr > td) {
  border-bottom: 1px solid #f0f0f0;
}

/* 分页样式 */
:deep(.ant-pagination) {
  display: flex !important;
  flex-direction: row !important;
  align-items: center !important;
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
:deep(.ant-table-tbody > tr > td) {
  white-space: nowrap;
}
</style>
