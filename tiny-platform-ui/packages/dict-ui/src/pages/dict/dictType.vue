<template>
  <div class="dict-type-container">
    <!-- 阶段2: 查询表单 -->
    <div class="form-container">
      <a-form layout="inline" :model="query">
        <a-form-item label="字典编码">
          <a-input v-model:value="query.dictCode" placeholder="请输入字典编码" allow-clear />
        </a-form-item>
        <a-form-item label="字典名称">
          <a-input v-model:value="query.dictName" placeholder="请输入字典名称" allow-clear />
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
      <!-- 阶段3: 工具栏 -->
      <div class="toolbar-container">
        <div class="table-title">
          {{ props.platformMode ? '平台字典类型管理' : '字典类型管理' }}
        </div>
        <div class="table-actions">
          <a-button v-if="canAct('create')" type="link" @click="openCreateDrawer" class="toolbar-btn">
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
        <!-- 阶段4: 表格 -->
        <a-table :columns="columns" :data-source="tableData" :pagination="false"
          :row-key="(record: any) => String(record.id)" bordered :loading="loading"
          :scroll="{ x: tableScrollX, y: tableBodyHeight }" :locale="tableLocale" :show-sorter-tooltip="showSortTooltip"
          :row-class-name="getRowClassName" :size="tableSize === 'default' ? undefined : tableSize">
          <template #bodyCell="{ column, record }">
            <!-- 阶段5: 表格自定义渲染 -->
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
            <template v-else-if="column && column.dataIndex === 'builtinLocked'">
              <a-tag :color="record.builtinLocked ? 'orange' : 'default'">
                {{ record.builtinLocked ? '已锁定' : '未锁定' }}
              </a-tag>
            </template>
            <template v-else-if="column && column.dataIndex === 'dictCode'">
              <a-button type="link" @click.stop="handleViewItems(record)" class="dict-code-link"
                :style="{ padding: 0, height: 'auto' }">
                {{ record.dictCode }}
              </a-button>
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
                <a-tooltip v-if="canAct('edit') && isReadonlyTypeRecord(record)" :title="getTypeReadonlyReason(record)">
                  <a-button type="link" size="small" disabled class="action-btn">
                    <template #icon>
                      <EditOutlined />
                    </template>
                    编辑
                  </a-button>
                </a-tooltip>
                <a-button v-else-if="canAct('edit')" type="link" size="small" @click.stop="openEditDrawer(record)" class="action-btn">
                  <template #icon>
                    <EditOutlined />
                  </template>
                  编辑
                </a-button>
                <a-tooltip v-if="canAct('delete') && isReadonlyTypeRecord(record)" :title="getTypeReadonlyReason(record)">
                  <a-button type="link" size="small" danger disabled class="action-btn">
                    <template #icon>
                      <DeleteOutlined />
                    </template>
                    删除
                  </a-button>
                </a-tooltip>
                <a-button v-else-if="canAct('delete')" type="link" size="small" danger @click.stop="handleDelete(record)" class="action-btn">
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
                <a-button type="link" size="small" @click.stop="handleViewItems(record)" class="action-btn">
                  <template #icon>
                    <EyeOutlined />
                  </template>
                  查看字典项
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

    <!-- 阶段5: Drawer 表单 -->
    <a-drawer v-model:open="drawerVisible"
      :title="drawerMode === 'create' ? '新建字典类型' : drawerMode === 'edit' ? '编辑字典类型' : '查看字典类型'" width="50%"
      :get-container="false" :style="{ position: 'absolute' }" @close="handleDrawerClose">
      <a-form :model="formState" layout="vertical">
        <a-form-item label="字典编码" name="dictCode">
          <a-input v-model:value="formState.dictCode" :disabled="drawerMode === 'view'" placeholder="请输入字典编码" />
        </a-form-item>
        <a-form-item label="字典名称" name="dictName">
          <a-input v-model:value="formState.dictName" :disabled="drawerMode === 'view'" placeholder="请输入字典名称" />
        </a-form-item>
        <a-form-item label="描述" name="description">
          <a-textarea v-model:value="formState.description" :rows="3" :disabled="drawerMode === 'view'"
            placeholder="请输入描述信息" />
        </a-form-item>
        <a-form-item label="记录所属租户ID" name="recordTenantId">
          <a-input :value="recordTenantIdDisplay" disabled />
        </a-form-item>
        <a-form-item label="分类ID" name="categoryId">
          <a-input-number v-model:value="formState.categoryId" :min="props.platformMode ? 1 : 0" style="width: 100%"
            :disabled="drawerMode === 'view'" placeholder="分类ID，用于字典分组" />
        </a-form-item>
        <a-form-item label="排序" name="sortOrder">
          <a-input-number v-model:value="formState.sortOrder" :min="0" style="width: 100%"
            :disabled="drawerMode === 'view'" placeholder="排序值，数字越小越靠前" />
        </a-form-item>
        <a-form-item label="是否内置" name="isBuiltin">
          <a-switch v-model:checked="formState.isBuiltin" :disabled="drawerMode === 'view' || drawerMode === 'edit'" />
          <span style="margin-left: 8px; color: var(--color-text-secondary, #595959); font-size: 12px;">平台内置字典，创建后不可修改</span>
        </a-form-item>
        <a-form-item label="是否锁定" name="builtinLocked" v-if="formState.isBuiltin">
          <a-switch v-model:checked="formState.builtinLocked"
            :disabled="drawerMode === 'view' || drawerMode === 'edit'" />
          <span style="margin-left: 8px; color: var(--color-text-secondary, #595959); font-size: 12px;">锁定后不允许删除和修改关键字段</span>
        </a-form-item>
        <a-form-item label="状态" name="enabled">
          <a-switch v-model:checked="formState.enabled" :disabled="drawerMode === 'view'" />
        </a-form-item>
      </a-form>
      <template #footer>
        <div style="text-align: right;">
          <a-button style="margin-right: 8px" @click="handleDrawerClose">{{ drawerMode === 'view' ? '关闭' : '取消'
          }}</a-button>
          <a-button v-if="drawerMode !== 'view'" type="primary" :disabled="!canAct(drawerMode === 'create' ? 'create' : 'edit')" @click="handleSubmit">保存</a-button>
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
  getDictTypeList,
  createDictType,
  updateDictType,
  deleteDictType,
  getPlatformDictTypeList,
  createPlatformDictType,
  updatePlatformDictType,
  deletePlatformDictType,
  type DictTypeQuery,
  type DictTypeCreateUpdateDto,
} from '@tiny-platform/dict-ui/api/dict'

const props = withDefaults(
  defineProps<{
    platformMode?: boolean
  }>(),
  {
    platformMode: false,
  },
)

// 定义事件，用于与父组件通信
const emit = defineEmits<{
  (e: 'viewItems', dictTypeId: number): void
}>()

// 阶段1: 基础响应式数据
const tableContentRef = ref<HTMLElement | null>(null)
const paginationRef = ref<HTMLElement | null>(null)
let tableResizeObserver: ResizeObserver | null = null

// 阶段2: 查询表单数据
const platformAuthorization = usePlatformDictionaryAuthorization()
const tenantAuthorization = useTenantDictionaryAuthorization()
const presentation = useDictionaryPresentation(props.platformMode)
const canAct = (verb: string) => (verb === 'read' || presentation.allowsMutation('type', verb)) && (props.platformMode ? platformAuthorization.allows('type', verb) : tenantAuthorization.allows('type', verb))
const captureAction = (kind: 'type' | 'item' | 'overlay', verb: string) => {
  const valid = props.platformMode ? platformAuthorization.capture(kind === 'overlay' ? 'item' : kind, verb) : tenantAuthorization.capture(kind, verb)
  return () => valid() && presentation.allowsMutation(kind, verb)
}
let readGeneration = 0

const query = ref({
  dictCode: '',
  dictName: '',
  enabled: undefined as 'true' | 'false' | undefined,
})

// 阶段5: 数据加载和CRUD操作
async function loadData() {
  const own = ++readGeneration
  const valid = props.platformMode ? platformAuthorization.capture('type', 'read') : tenantAuthorization.capture('type', 'read')
  if (!canAct('read')) { tableData.value = []; pagination.value.total = 0; loading.value = false; return }
  loading.value = true
  try {
    // 确保分页参数有效：page >= 0, size 在 1-100 范围内
    const currentPage = Math.max(1, pagination.value.current || 1)
    const pageSize = Math.max(1, Math.min(100, pagination.value.pageSize || 10))

    const params: DictTypeQuery = {
      dictCode: query.value.dictCode?.trim() || undefined,
      dictName: query.value.dictName?.trim() || undefined,
      enabled: query.value.enabled === undefined ? undefined : query.value.enabled === 'true',
      page: currentPage - 1, // 转换为 0-based
      size: pageSize,
    }
    const res = props.platformMode ? await getPlatformDictTypeList(params) : await getDictTypeList(params)
    if (own !== readGeneration || !valid()) return
    tableData.value = res.content || []
    pagination.value.total = res.totalElements || 0
  } catch (error: any) {
    if (own !== readGeneration || !valid()) return
    console.error('加载字典类型数据失败:', error)
    message.error('加载字典类型数据失败: ' + (error?.message || '未知错误'))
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
  query.value.dictCode = ''
  query.value.dictName = ''
  query.value.enabled = undefined
  pagination.value.current = 1
  loadData()
}

const throttledSearch = useThrottle(handleSearch, 800)
const throttledReset = useThrottle(handleReset, 800)

// 阶段3: 工具栏相关状态
const refreshing = ref(false)
const showSortTooltip = ref(true)
const zebraStripeEnabled = ref(true)
const tableSize = ref<'default' | 'small' | 'middle' | 'large'>('middle')

// 阶段4: 表格数据
const tableData = ref<any[]>([])
const loading = ref(false)
const tableBodyHeight = ref(400)

// 阶段4: 分页配置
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

// 阶段4: 列定义
const INITIAL_COLUMNS: Array<Record<string, any>> = [
  { title: 'ID', dataIndex: 'id', width: 80, sorter: true },
  { title: '字典编码', dataIndex: 'dictCode', width: 150 },
  { title: '字典名称', dataIndex: 'dictName', width: 150 },
  { title: '描述', dataIndex: 'description', width: 200 },
  { title: '记录所属租户ID', dataIndex: 'recordTenantId', width: 120 },
  { title: '分类ID', dataIndex: 'categoryId', width: 100 },
  { title: '是否内置', dataIndex: 'isBuiltin', width: 100 },
  { title: '是否锁定', dataIndex: 'builtinLocked', width: 100 },
  { title: '排序', dataIndex: 'sortOrder', width: 80, sorter: true },
  { title: '状态', dataIndex: 'enabled', width: 100 },
  { title: '创建时间', dataIndex: 'createdAt', width: 180, sorter: true },
  { title: '更新时间', dataIndex: 'updatedAt', width: 180, sorter: true },
  { title: '操作', dataIndex: 'action', width: 200, fixed: 'right' },
]

// 默认显示的列
const DEFAULT_VISIBLE_COLUMNS = [
  'id', 'dictCode', 'dictName', 'description', 'isBuiltin', 'builtinLocked', 'sortOrder', 'enabled', 'createdAt', 'action'
]

const allColumns = ref<Array<Record<string, any>>>([...INITIAL_COLUMNS])
const showColumnKeys = ref(DEFAULT_VISIBLE_COLUMNS.filter((key): key is string => typeof key === 'string'))

// 阶段4: 计算列（过滤显示的列）
const columns = computed(() => {
  if (!allColumns.value || !Array.isArray(allColumns.value) || !showColumnKeys.value || !Array.isArray(showColumnKeys.value)) {
    return []
  }
  const filtered = allColumns.value.filter(
    (col) => col && col.dataIndex && typeof col.dataIndex === 'string' && showColumnKeys.value.includes(col.dataIndex),
  )
  return filtered.filter((col) => col && col.dataIndex)
})

// 阶段4: 计算表格横向滚动宽度
const tableScrollX = computed(() => {
  if (!columns.value || !Array.isArray(columns.value) || columns.value.length === 0) {
    return 1500
  }
  const totalWidth = columns.value.reduce((sum, col) => {
    if (!col) return sum
    return sum + Number(col.width || 100)
  }, 0)
  return totalWidth + 100
})

// 阶段4: 表格语言配置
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

// 阶段4: 分页处理
function handlePageChange(page: number) {
  pagination.value.current = page || 1
  loadData()
}

function handlePageSizeChange(_current: number, size: number) {
  pagination.value.pageSize = size || 10
  pagination.value.current = 1
  loadData()
}

// 阶段4: 行类名（用于斑马纹）
function getRowClassName(_record: any, index: number) {
  if (!zebraStripeEnabled.value) {
    return ''
  }
  return index % 2 === 0 ? 'table-row-even' : 'table-row-odd'
}

// 阶段4: 更新表格高度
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

// 阶段5: Drawer 相关状态
const drawerVisible = ref(false)
const drawerMode = ref<'create' | 'edit' | 'view'>('create')

interface DictTypeFormState {
  id?: number
  dictCode: string
  dictName: string
  description?: string
  recordTenantId?: number
  categoryId?: number
  isBuiltin?: boolean
  builtinLocked?: boolean
  enabled?: boolean
  sortOrder?: number
}

const formState = ref<DictTypeFormState>({
  dictCode: '',
  dictName: '',
  description: '',
  recordTenantId: undefined,
  categoryId: undefined,
  enabled: true,
  sortOrder: 0,
})

const recordTenantIdDisplay = computed(() => {
  const recordTenantId = formState.value.recordTenantId ?? resolveActiveTenantId()
  return recordTenantId != null ? String(recordTenantId) : '-'
})

function resolveActiveTenantId(): number | undefined {
  const raw = getActiveTenantId()
  if (!raw) return undefined
  const parsed = Number(raw)
  return Number.isFinite(parsed) ? parsed : undefined
}

// 阶段5: Drawer 操作
function openCreateDrawer() {
  if (!canAct('create')) return
  drawerMode.value = 'create'
  formState.value = {
    dictCode: '',
    dictName: '',
    description: '',
    recordTenantId: props.platformMode ? undefined : resolveActiveTenantId(),
    categoryId: undefined,
    isBuiltin: false,
    builtinLocked: false,
    enabled: true,
    sortOrder: 0,
  }
  drawerVisible.value = true
}

function openEditDrawer(record: any) {
  if (!canAct('edit')) return
  drawerMode.value = 'edit'
  formState.value = {
    id: record.id,
    dictCode: record.dictCode || '',
    dictName: record.dictName || '',
    description: record.description || '',
    recordTenantId: record.recordTenantId ?? resolveActiveTenantId(),
    categoryId: record.categoryId,
    isBuiltin: record.isBuiltin ?? false,
    builtinLocked: record.builtinLocked ?? false,
    enabled: record.enabled ?? true,
    sortOrder: record.sortOrder ?? 0,
  }
  drawerVisible.value = true
}

function handleView(record: any) {
  drawerMode.value = 'view'
  formState.value = {
    id: record.id,
    dictCode: record.dictCode || '',
    dictName: record.dictName || '',
    description: record.description || '',
    recordTenantId: record.recordTenantId ?? resolveActiveTenantId(),
    categoryId: record.categoryId,
    isBuiltin: record.isBuiltin ?? false,
    builtinLocked: record.builtinLocked ?? false,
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
  if (!canAct(verb)) return
  const valid = captureAction('type', verb)
  try {
    const activeTenantId = resolveActiveTenantId()
    if (!props.platformMode && activeTenantId == null) {
      message.error('请先确定当前活动租户')
      return
    }
    const payload: DictTypeCreateUpdateDto = {
      dictCode: formState.value.dictCode,
      dictName: formState.value.dictName,
      description: formState.value.description,
      categoryId: formState.value.categoryId,
      enabled: formState.value.enabled ?? true,
      sortOrder: formState.value.sortOrder ?? 0,
    }
    if (drawerMode.value === 'create') {
      if (props.platformMode) {
        await createPlatformDictType({ ...payload, enabled: payload.enabled ?? true, sortOrder: payload.sortOrder ?? 0 })
      } else {
        await createDictType({ ...payload, enabled: payload.enabled ?? true, sortOrder: payload.sortOrder ?? 0 })
      }
      if (!valid()) return
      message.success('创建字典类型成功')
    } else if (drawerMode.value === 'edit' && formState.value.id != null) {
      if (props.platformMode) {
        await updatePlatformDictType(formState.value.id, { ...payload, enabled: payload.enabled ?? true, sortOrder: payload.sortOrder ?? 0 })
      } else {
        await updateDictType(formState.value.id, { ...payload, enabled: payload.enabled ?? true, sortOrder: payload.sortOrder ?? 0 })
      }
      if (!valid()) return
      message.success('更新字典类型成功')
    }
    drawerVisible.value = false
    loadData()
  } catch (error: any) {
    message.error('保存字典类型失败: ' + (error?.message || '未知错误'))
  }
}

function handleDelete(record: any) {
  if (!canAct('delete')) return
  const valid = captureAction('type', 'delete')
  if (isReadonlyTypeRecord(record)) {
    message.warning(getTypeReadonlyReason(record))
    return
  }
  Modal.confirm({
    title: '确认删除',
    content: props.platformMode ? `确定要删除空字典类型 "${record.dictName}" 吗？请先单独处理字典项。` : `确定要删除字典类型 "${record.dictName}" 吗？请先单独删除字典项；非空类型禁止删除。`,
    okText: '确认',
    cancelText: '取消',
    onOk: () => {
      if (!valid()) return Promise.reject(new Error('授权上下文已变化，请重新打开操作'))
      const deleteAction = props.platformMode ? deletePlatformDictType(record.id) : deleteDictType(record.id)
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

function isReadonlyTypeRecord(record: any) {
  if (props.platformMode) {
    return Boolean(record?.builtinLocked)
  }
  return record?.recordTenantId == null || Boolean(record?.builtinLocked)
}

function getTypeReadonlyReason(record: any) {
  if (props.platformMode && record?.builtinLocked) {
    return '内置字典已锁定，不允许修改'
  }
  if (record?.recordTenantId == null) {
    return '平台字典只读，不允许修改'
  }
  if (record?.builtinLocked) {
    return '内置字典已锁定，不允许修改'
  }
  return '当前字典不允许修改'
}

function handleViewItems(record: any) {
  if (!(props.platformMode ? platformAuthorization.allows('item', 'read') : tenantAuthorization.allows('item', 'read'))) return
  if (record && record.id) {
    emit('viewItems', record.id)
  }
}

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

/** 租户字典控制面：见 `shouldReloadTenantControlPlaneOnActiveScopeChange`（统一边界，禁止页面各自推断 scope）。 */
function handleActiveScopeChanged() {
  if (props.platformMode) {
    loadData()
    return
  }
  if (!shouldReloadTenantControlPlaneOnActiveScopeChange()) {
    return
  }
  loadData()
}

onMounted(() => {
  updateTableBodyHeight()
  observeTableResize()
  window.addEventListener('resize', updateTableBodyHeight)
  window.addEventListener(ACTIVE_SCOPE_CHANGED_EVENT, handleActiveScopeChanged)
  loadData()
})

// 暴露方法给父组件
watch([platformAuthorization.context, tenantAuthorization.context], () => {
  readGeneration++; tableData.value = []; pagination.value.total = 0; loading.value = false; drawerVisible.value = false

  void loadData()
}, { flush: 'sync' })

defineExpose({
  loadData,
  openCreateDrawer,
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
/* 阶段1: 基础样式 */
.dict-type-container {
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

.dict-code-link {
  color: var(--color-link, #0958d9);
  cursor: pointer;
  text-decoration: none;
  transition: color 0.2s;
}

.dict-code-link:hover {
  color: var(--color-link-hover, #003eb3);
  text-decoration: underline;
}
:deep(.ant-table-tbody > tr > td) {
  white-space: nowrap;
}
</style>
