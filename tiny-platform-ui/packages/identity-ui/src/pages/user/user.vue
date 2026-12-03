<template>
  <div class="content-container" style="position: relative;">
    <div class="content-card">
      <div v-if="!canAccessTenantScopedUserManagement" class="platform-guard-card">
        <template v-if="isPlatformScope">
          <div class="platform-guard-kicker">Tenant Scope Required</div>
          <h3>当前页面仅支持租户侧作用域</h3>
          <p>
            <code>/sys/users</code> 当前仍是租户侧控制面接口。当前会话处于 <code>PLATFORM</code>，
            已阻止加载用户列表；若要管理平台用户，请进入 <code>/platform/users</code>，
            若要管理租户用户，请先切换到目标租户后重试。
          </p>
        </template>
        <template v-else>
          <div class="platform-guard-kicker">Permission Required</div>
          <h3>用户管理需要额外授权</h3>
          <p>
            当前页面属于后台配置面。需要当前租户的用户列表授权，才会请求
            <code>/sys/users</code> 并展示用户管理数据。
          </p>
        </template>
      </div>

      <template v-else>
        <TenantUserManagementWorkspace
          v-model:username="query.username" v-model:name-filter="query.displayName"
          title="用户列表" search-label="搜索" name-label="显示名称" name-placeholder="请输入显示名称"
          :rows="tableData" :table="workspaceTable" :loading="loading" :cell-copy="cellCopyEnabled"
          :pagination="pagination" @search="throttledSearch" @reset="throttledReset" @copy="handleCellCopy"
          @page-change="handlePageChange" @page-size-change="handlePageSizeChange">
          <template #toolbar>
            <router-link v-if="canAccessTenantScopedUserManagement && ['memberships', 'tenant-membership-join', 'tenant-membership-invite', 'tenant-membership-remove'].some(hasRuntimeUiAction)" to="/tenant/memberships">管理租户成员资格</router-link>
            <div v-if="selectedRowKeys.length > 0" class="batch-actions">
              <a-button @click="clearSelection" class="toolbar-btn">
                <template #icon>
                  <CloseOutlined />
                </template>
                取消选择
              </a-button>
              <!-- 分配角色按钮，仅单选时可用，否则禁用并提示 -->
              <a-tooltip v-if="canAssignUserRoles && selectedRowKeys.length !== 1" title="请仅选择一个用户进行角色分配">
                <span>
                  <a-button type="primary" class="toolbar-btn" disabled style="pointer-events: auto;">
                    <template #icon>
                      <SettingOutlined />
                    </template>
                    分配角色
                  </a-button>
                </span>
              </a-tooltip>
              <a-button v-else-if="canAssignUserRoles" type="primary" class="toolbar-btn"
                @click="openBatchRoleTransfer">
                <template #icon>
                  <SettingOutlined />
                </template>
                分配角色
              </a-button>
            </div>

            <a-button v-if="canCreateUserManagement" type="link" @click="throttledCreate" class="toolbar-btn">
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
            <a-tooltip :title="showSortTooltip ? '关闭排序提示' : '开启排序提示'">
              <PoweroffOutlined :class="['action-icon', { active: showSortTooltip }]"
                @click="showSortTooltip = !showSortTooltip" />
            </a-tooltip>
            <a-tooltip :title="cellCopyEnabled ? '关闭单元格复制' : '开启单元格复制'">
              <CopyOutlined :class="['action-icon', { active: cellCopyEnabled }]"
                @click="cellCopyEnabled = !cellCopyEnabled" />
            </a-tooltip>
            <a-dropdown placement="bottomRight" trigger="click">
              <a-tooltip title="表格密度">
                <ColumnHeightOutlined class="action-icon" />
              </a-tooltip>
              <template #overlay>
                <a-menu @click="handleDensityMenuClick" :selected-keys="[tableSize]">
                  <a-menu-item key="default">
                    <span>默认</span>
                  </a-menu-item>
                  <a-menu-item key="middle">
                    <span>中等</span>
                  </a-menu-item>
                  <a-menu-item key="small">
                    <span>紧凑</span>
                  </a-menu-item>
                </a-menu>
              </template>
            </a-dropdown>
            <a-popover placement="bottomRight" trigger="click" :destroyTooltipOnHide="false">
              <template #content>
                <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 8px;">
                  <div style="display: flex; align-items: center;">
                    <a-checkbox :checked="showColumnKeys.length === allColumns.length"
                      :indeterminate="showColumnKeys.length > 0 && showColumnKeys.length < allColumns.length"
                      @change="(e: any) => onCheckAllChange(e)" />
                    <span style="font-weight: bold; margin-left: 8px;">列展示/排序</span>
                  </div>
                  <span style="font-weight: bold; color: var(--color-link, #0958d9); cursor: pointer;" @click="resetColumnOrder">
                    重置
                  </span>
                </div>
                <VueDraggable v-model="draggableColumns"
                  :item-key="(item: any) => item?.dataIndex || `col_${Math.random()}`" handle=".drag-handle"
                  @end="onDragEnd" class="draggable-columns" ghost-class="sortable-ghost" chosen-class="sortable-chosen"
                  tag="div">
                  <template #item="{ element: col }">
                    <div class="draggable-column-item">
                      <HolderOutlined class="drag-handle" />
                      <a-checkbox :checked="showColumnKeys.includes(col.dataIndex)"
                        @change="(e: any) => onCheckboxChange(col.dataIndex, e.target.checked)">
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
          </template>
          <template #actions="{ record }">
            <a-button v-if="canEditUserManagement" type="link" size="small" @click.stop="throttledEdit(record)"
              class="action-btn">
              <template #icon>
                <EditOutlined />
              </template>
              编辑
            </a-button>
            <a-button v-if="canReadUserManagement" type="link" size="small" @click.stop="throttledView(record)"
              class="action-btn">
              <template #icon>
                <EyeOutlined />
              </template>
              查看
            </a-button>
          </template>
          <template #footer>
            <div class="export-group">
              <a-button v-if="hasRuntimeUiAction('export')" type="primary" :loading="exporting" @click="handleExportSync" class="export-btn">
                <template #icon>
                  <DownloadOutlined />
                </template>
                导出当前页
              </a-button>
              <a-button v-if="hasRuntimeUiAction('export-async')" :loading="exportingAsync" @click="handleExportAsync" class="export-btn">
                <template #icon>
                  <DownloadOutlined />
                </template>
                导出全部（异步）
              </a-button>
            </div>
          </template>
        </TenantUserManagementWorkspace>
      </template>
    </div>

    <a-drawer v-model:open="drawerVisible"
      :title="drawerMode === 'create' ? '新建用户' : drawerMode === 'edit' ? '编辑用户' : '查看用户'" width="50%"
      :get-container="false" :style="{ position: 'absolute' }" @close="handleDrawerClose">
      <UserForm ref="userFormRef" :saving="formSaving" v-if="drawerVisible" :mode="drawerMode" :user-data="currentUser" @submit="handleFormSubmit"
        @cancel="handleDrawerClose" />
    </a-drawer>


    <RoleTransfer v-if="showBatchRoleTransfer" :open="showBatchRoleTransfer" :all-roles="allRoles"
      :model-value="batchSelectedRoleIds" @update:open="showBatchRoleTransfer = $event"
      @update:modelValue="batchSelectedRoleIds = $event" @submit="handleBatchRoleAssign" @search="searchRoleCandidates" />
  </div>
</template>

<script setup lang="ts">
import { useRoleAssignmentReview } from '@tiny-platform/ui-infrastructure/composables/useRoleAssignmentReview'
const assignmentReview = useRoleAssignmentReview()

import { ref, computed, onMounted, watch, h, onBeforeUnmount } from 'vue'
import { scopedUserSort } from '../../api/scopedUserList'
import TenantUserManagementWorkspace from './TenantUserManagementWorkspace.vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { userList } from '@tiny-platform/identity-ui/api/user'
import { provisionUser, writeUserProfile, identityContext, requireIdentityContext } from '@tiny-platform/identity-ui/api/nativeIdentity'
import { useUiActionProjection } from '@tiny-platform/access-control-ui/composables/useUiActionProjection'
import { PlusOutlined, ReloadOutlined, SettingOutlined, HolderOutlined, CloseOutlined, EditOutlined, EyeOutlined, InfoCircleOutlined, QuestionCircleOutlined, PoweroffOutlined, DownloadOutlined, ColumnHeightOutlined, CopyOutlined } from '@ant-design/icons-vue'
import VueDraggable from 'vuedraggable'
import UserForm from '@tiny-platform/identity-ui/pages/user/UserForm.vue'
import { message, Modal } from 'ant-design-vue'
import { useThrottle } from '@tiny-platform/ui-infrastructure/utils/debounce'
import RoleTransfer from './RoleTransfer.vue'
import { getUserRoleAssignments, getUserRoleCandidates, changeUserRoles, type UserRoleAssignment, type UserRoleCandidate } from '@tiny-platform/identity-ui/api/user'
import { usePlatformScope } from '@tiny-platform/ui-infrastructure/composables/usePlatformScope'
import request from '@tiny-platform/ui-infrastructure/utils/request'
import { exportSync, exportAsync } from '@tiny-platform/export-ui/api/export'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import {
  USER_MANAGEMENT_READ_AUTHORITIES,
} from '@tiny-platform/ui-infrastructure/constants/permission'
import { ACTIVE_SCOPE_CHANGED_EVENT } from '@tiny-platform/ui-infrastructure/utils/activeScopeEvents'
import dayjs from 'dayjs'

const query = ref({
  username: '',
  displayName: ''
})

const listSort = ref<ReturnType<typeof scopedUserSort>>({})
const tableData = ref<any[]>([])
const { user } = useAuth()
const { isPlatformScope } = usePlatformScope()
const userAuthorities = computed(() => new Set(runtimeAuthorities(user.value)))

function hasAnyUserAuthority(requiredAuthorities: string[]) {
  return requiredAuthorities.some((authority) => userAuthorities.value.has(authority))
}

const canReadUserManagement = computed(() => hasRuntimeUiAction('view'))
const canAccessTenantScopedUserManagement = computed(
  () => hasAnyUserAuthority(USER_MANAGEMENT_READ_AUTHORITIES) && user.value?.activeScopeType === 'TENANT' && Number(user.value?.activeTenantId) > 0 && String(user.value?.activeTenantId) === String(user.value?.activeScopeId),
)
const actionProjection = useUiActionProjection(computed(() => resolveRuntimePagePath()), canAccessTenantScopedUserManagement)
const hasRuntimeUiAction = actionProjection.visible

const canCreateUserManagement = computed(() => hasRuntimeUiAction('create'))
const canEditUserManagement = computed(() => hasRuntimeUiAction('edit'))
const canAssignUserRoles = computed(() => canAccessTenantScopedUserManagement.value && hasRuntimeUiAction('roles'))

const loading = ref(false)
const exporting = ref(false)
const exportingAsync = ref(false)
const cellCopyEnabled = ref(false)
const tableSize = ref<'default' | 'small' | 'middle' | 'large'>('default')
const zebraStripeEnabled = ref(true)

const selectedRowKeys = ref<string[]>([])

const pagination = ref({
  current: 1,
  pageSize: 10,
  showSizeChanger: true,
  pageSizeOptions: ['10', '20', '30', '40', '50'].filter(option => option && typeof option === 'string'),
  total: 0,
  showTotal: (total: number) => `共 ${total} 条`
})

type UserTableColumn = {
  title: string
  dataIndex: string
  sorter?: boolean
  width?: number
  minWidth?: number
  maxWidth?: number
  resizable?: boolean
  fixed?: 'left' | 'right'
  align?: 'left' | 'center' | 'right'
  customRender?: (args: { text: unknown; index?: number }) => unknown
}

// 定义初始列顺序常量
const INITIAL_COLUMNS: UserTableColumn[] = [
  { title: 'ID', dataIndex: 'id', sorter: true },
  { title: '用户名', dataIndex: 'username', sorter: true },
  { title: '用户编码', dataIndex: 'userCode', sorter: true },
  { title: '显示名称', dataIndex: 'displayName', sorter: true },
  { title: '成员资格', dataIndex: 'membershipStatus' },
  { title: '当前有效', dataIndex: 'effectiveActive' },
  {
    title: '操作',
    dataIndex: 'action',
    width: 200,
    fixed: 'right' as const,
    align: 'center' as const
  }
]

// 用初始列顺序初始化
const allColumns = ref<UserTableColumn[]>([...INITIAL_COLUMNS])
const draggableColumns = ref<UserTableColumn[]>([...INITIAL_COLUMNS])
const showColumnKeys = ref(
  INITIAL_COLUMNS.map(col => col.dataIndex).filter(key => typeof key === 'string' && key)
)

watch(allColumns, (val) => {
  showColumnKeys.value = showColumnKeys.value.filter(key =>
    val.some(col => col.dataIndex === key)
  );
});

watch(draggableColumns, (val) => {
  // 只保留合法列
  allColumns.value = val.filter(col => col && typeof col.dataIndex === 'string')
  // showColumnKeys 只保留 allColumns 里存在的 dataIndex
  showColumnKeys.value = showColumnKeys.value.filter(key =>
    allColumns.value.some(col => col.dataIndex === key)
  )
})

function onCheckboxChange(dataIndex: string, checked: boolean) {
  console.log('复选框变化:', dataIndex, checked)
  if (!dataIndex || typeof dataIndex !== 'string') {
    console.warn('无效的 dataIndex:', dataIndex)
    return
  }
  if (checked) {
    if (!showColumnKeys.value.includes(dataIndex)) {
      showColumnKeys.value.push(dataIndex)
    }
  } else {
    showColumnKeys.value = showColumnKeys.value.filter(key => key !== dataIndex)
  }
  console.log('当前显示的列:', showColumnKeys.value)
}

console.log('allColumns.value:', allColumns.value)
console.log('showColumnKeys.value:', showColumnKeys.value)
const columns = computed(() => {
  console.log('columns computed 触发，allColumns:', allColumns.value)
  console.log('columns computed 触发，showColumnKeys:', showColumnKeys.value)

  // 只保留合法列
  const filtered = allColumns.value.filter(
    col =>
      col &&
      typeof col.dataIndex === 'string' &&
      col.dataIndex &&
      showColumnKeys.value.includes(col.dataIndex)
  )
  // 打印调试最终columns
  console.log('columns for table:', filtered)
  const normalizedColumns = filtered.map((col) => ({
    ...col,
    width: Number(col.width) > 0 ? Number(col.width) : 160,
    minWidth: Number(col.minWidth) > 0 ? Number(col.minWidth) : 100,
    maxWidth: Number(col.maxWidth) > 0 ? Number(col.maxWidth) : 640,
    resizable: true,
  }))

  return [
    {
      title: '序号',
      dataIndex: 'index',
      width: 80,
      align: 'center' as const,
      fixed: 'left' as const,
      resizable: false,
      customRender: ({ index }: { index?: number }) => {
        const safeIndex = typeof index === 'number' && !isNaN(index) ? index : 0
        const current = Number(pagination.value.current) || 1
        const pageSize = Number(pagination.value.pageSize) || 10
        return (current - 1) * pageSize + safeIndex + 1
      }
    },
    ...normalizedColumns
  ]
})

function handleResizeColumn(width: number, column: any) {
  const dataIndex = column?.dataIndex
  if (!dataIndex) {
    return
  }
  const normalizedWidth = Math.max(100, Math.min(Number(width) || 160, 800))
  const updateColumnWidth = (targetColumns: any[]) =>
    targetColumns.map((col) =>
      col?.dataIndex === dataIndex
        ? { ...col, width: normalizedWidth }
        : col,
    )

  allColumns.value = updateColumnWidth(allColumns.value)
  draggableColumns.value = updateColumnWidth(draggableColumns.value)
}

const rowSelection = computed(() => ({
  selectedRowKeys: selectedRowKeys.value,
  onChange: (selectedKeys: Array<string | number>, selectedRows: any[]) => {
    selectedRowKeys.value = selectedKeys.map(String);
    console.log('复选框选中变化后的行:', selectedRowKeys.value)
  },
  checkStrictly: false,
  preserveSelectedRowKeys: true,
  fixed: true
}))

let listGeneration = 0, listDisposed = false
const listContext = computed(() => JSON.stringify([user.value?.userId ?? user.value?.id, user.value?.activeTenantId, user.value?.activeScopeType, user.value?.activeScopeId, user.value?.permissionsVersion, [...runtimeAuthorities(user.value)].sort()]))
function resetUserManagementState() {
  listGeneration++
  tableData.value = []
  pagination.value.total = 0
  actionProjection.clear()
  loading.value = false
}

async function loadData() {
  const attempt = ++listGeneration, original = listContext.value
  const current = () => !listDisposed && attempt === listGeneration && original === listContext.value && canAccessTenantScopedUserManagement.value
  if (!canAccessTenantScopedUserManagement.value) {
    resetUserManagementState()
    return
  }
  loading.value = true
  try {
    await actionProjection.refresh()
    if (!current()) return
    const params = {
      ...listSort.value,
      username: query.value.username.trim(),
      displayName: query.value.displayName.trim(),
      current: Number(pagination.value.current) || 1,
      pageSize: Number(pagination.value.pageSize) || 10
    }
    const res = await userList(params)
    if (!current()) return
    tableData.value = Array.isArray(res.records) ? res.records : []
    pagination.value.total = Number(res.total ?? 0)
  } catch (error) {
    if (!current()) return
    tableData.value = []
    pagination.value.total = 0
  } finally {
    if (current()) loading.value = false
  }
}

function resolveRuntimePagePath() {
  const currentPath = window?.location?.pathname
  if (currentPath && currentPath !== '/') {
    return currentPath
  }
  return '/system/user'
}


function handleSearch() {
  pagination.value.current = 1
  loadData()
}

const throttledSearch = useThrottle(handleSearch, 1000)

function handleReset() {
  query.value.username = ''
  query.value.displayName = ''
  pagination.value.current = 1
  loadData()
}

const throttledReset = useThrottle(handleReset, 1000)

function handleTableChange(_pagination: unknown, _filters: unknown, sorter: Parameters<typeof scopedUserSort>[0]) {
  listSort.value = scopedUserSort(sorter)
  pagination.value.current = 1
  selectedRowKeys.value = []
  void loadData()
}

function handleCreate() {
  if (!canCreateUserManagement.value) {
    return
  }
  drawerMode.value = 'create'
  currentUser.value = {
    username: '',
    displayName: '',
    email: '',
    phone: '',
    unitIds: [],
    primaryUnitId: undefined,
  }
  drawerVisible.value = true
}

const throttledCreate = useThrottle(handleCreate, 500)

const refreshing = ref(false)
async function handleRefresh() {
  refreshing.value = true      // 开始旋转刷新按钮
  loading.value = true         // 显示表格 loading
  await loadData().catch((error) => {
    console.error('刷新数据失败:', error)
  }).finally(() => {
    setTimeout(() => {
      refreshing.value = false
    }, 1000) // 1秒后停止旋转
    loading.value = false      // 关闭表格 loading
  })
}

const throttledRefresh = useThrottle(handleRefresh, 1000)

function onCheckAllChange(e: any) {
  if (e.target.checked) {
    showColumnKeys.value = INITIAL_COLUMNS.map(col => col.dataIndex)
  } else {
    showColumnKeys.value = []
  }
}

function resetColumnOrder() {
  allColumns.value = [...INITIAL_COLUMNS]
  draggableColumns.value = [...INITIAL_COLUMNS]
  showColumnKeys.value = INITIAL_COLUMNS
    .filter(col => typeof col.dataIndex === 'string' && col.dataIndex)
    .map(col => col.dataIndex)
}

function onDragEnd(event: any) {
  console.log('拖拽结束，新顺序:', draggableColumns.value.map(col => col.title))
  console.log('拖拽事件详情:', event)
}

function handleCellClick(record: any, dataIndex: string) {
  console.log('单元格被点击:', record, dataIndex)

  const recordId = record.id
  const isSelected = selectedRowKeys.value.includes(recordId)

  if (isSelected && selectedRowKeys.value.length === 1) {
    selectedRowKeys.value = []
    console.log('单元格点击: 取消唯一选中行', recordId)
  } else {
    selectedRowKeys.value = [recordId]
    console.log('单元格点击: 仅选中当前行', recordId)
  }

  console.log('更新后的复选框选中行:', selectedRowKeys.value)
}

function onCustomRow(record: any) {
  return {
    onClick: (event: MouseEvent) => {
      if ((event.target as HTMLElement).closest('.ant-checkbox-wrapper')) return;

      const recordId = String(record.id)
      const isSelected = selectedRowKeys.value.includes(recordId)

      if (isSelected && selectedRowKeys.value.length === 1) {
        selectedRowKeys.value = []
      } else {
        selectedRowKeys.value = [recordId]
      }
    }
  }
}

function handleActiveScopeChanged() {
  if (canAccessTenantScopedUserManagement.value) {
    loadData()
    return
  }
  resetUserManagementState()
}

onMounted(() => {
  if (canAccessTenantScopedUserManagement.value) {
    loadData()
  }
  window.addEventListener(ACTIVE_SCOPE_CHANGED_EVENT, handleActiveScopeChanged)
})
onBeforeUnmount(() => {
  window.removeEventListener(ACTIVE_SCOPE_CHANGED_EVENT, handleActiveScopeChanged)
})



function clearSelection() {
  selectedRowKeys.value = []
  console.log('清除选择')
}

function getRowClassName(record: any, index: number) {
  if (selectedRowKeys.value.includes(record.id)) {
    return 'checkbox-selected-row'
  }
  if (!zebraStripeEnabled.value) {
    return ''
  }
  return index % 2 === 0 ? 'table-row-even' : 'table-row-odd'
}

function handlePageChange(page: number) {
  console.log('页码变化:', page)
  pagination.value.current = page || 1
  loadData()
}

function handlePageSizeChange(current: number, size: number) {
  console.log('每页条数变化:', { current, size })
  pagination.value.pageSize = size || 10
  pagination.value.current = 1
  loadData()
}

function handleView(record: any) {
  if (!canAccessTenantScopedUserManagement.value) {
    return
  }
  drawerMode.value = 'view'
  currentUser.value = record
  drawerVisible.value = true
}

const throttledView = useThrottle(handleView, 500)

const drawerVisible = ref(false)
const drawerMode = ref<'create' | 'edit' | 'view'>('edit')
const currentUser = ref<any | null>(null)
const userFormRef = ref<InstanceType<typeof UserForm> | null>(null)
const formSaving = ref(false)



function handleEdit(record: any) {
  if (!canEditUserManagement.value) {
    return
  }
  drawerMode.value = 'edit'
  currentUser.value = record
  drawerVisible.value = true
}

const throttledEdit = useThrottle(handleEdit, 500)

// 处理表单提交（创建或更新用户）
async function handleFormSubmit(formData: any) {
  if (formSaving.value) return
  const form = userFormRef.value
  const row = currentUser.value
  formSaving.value = true
  try {
    if (drawerMode.value === 'create') {
      if (!canCreateUserManagement.value) {
        return
      }
      // 创建用户
      requireIdentityContext(formData.context, identityContext(user.value))
      const result = await provisionUser(formData.command)
      requireIdentityContext(result, identityContext(user.value))
      if (form !== userFormRef.value || row !== currentUser.value) return
      message.success('用户创建成功')
    } else if (drawerMode.value === 'edit') {
      if (!canEditUserManagement.value) {
        return
      }
      // 更新用户
      requireIdentityContext(formData.context, identityContext(user.value))
      if (String(currentUser.value?.id) !== formData.id) return
      const result = await writeUserProfile(formData.id, formData.command)
      requireIdentityContext(result, identityContext(user.value))
      if (form !== userFormRef.value || row !== currentUser.value) return
      message.success('用户更新成功')
    }
    // 关闭抽屉并刷新数据
    handleDrawerClose()
    loadData()
  } catch (error: any) {
    if (form !== userFormRef.value || row !== currentUser.value) return
    if (drawerMode.value === 'edit') form?.rejectSave(error.response?.status)
    message.error('保存失败: ' + (error.message || '未知错误'))
  } finally {
    formSaving.value = false
  }
}

function handleDrawerClose() {
  drawerVisible.value = false
  currentUser.value = null
}

const showSortTooltip = ref(true)

const workspaceTable = computed(() => ({
  columns: columns.value,
  size: tableSize.value === 'default' ? undefined : tableSize.value,
  rowSelection: rowSelection.value,
  customRow: onCustomRow,
  rowClassName: getRowClassName,
  showSorterTooltip: showSortTooltip.value,
  onChange: handleTableChange,
  onResizeColumn: handleResizeColumn,
}))

const selectedRows = computed(() => {
  return tableData.value.filter(row => selectedRowKeys.value.includes(String(row.id)))
})

const getExportColumns = () => {
  const fields = new Set(['id', 'userCode', 'username', 'displayName', 'membershipId', 'membershipStatus', 'effectiveActive', 'email', 'phone'])
  return allColumns.value
    .filter(col => fields.has(col.dataIndex) && showColumnKeys.value.includes(col.dataIndex))
    .map(col => ({ title: col.title, field: col.dataIndex, children: [], metadata: {} }))
}
const getExportFilters = () => {
  const filters: Record<string, string> = {}
  if (query.value.username?.trim()) filters.username = query.value.username.trim()
  if (query.value.displayName?.trim()) filters.displayName = query.value.displayName.trim()
  return filters
}
function handleDensityMenuClick({ key }: { key: string | number }) {
  const nextKey = String(key)
  if (nextKey === 'default' || nextKey === 'small' || nextKey === 'middle' || nextKey === 'large') {
    tableSize.value = nextKey as 'default' | 'small' | 'middle' | 'large'
  }
}

function handleCellCopy(value: any, columnTitle: string) {
  if (!cellCopyEnabled.value) return
  const textToCopy = value !== null && value !== undefined ? String(value) : ''
  if (!textToCopy.trim()) {
    message.warning('单元格内容为空，无法复制')
    return
  }
  if (navigator.clipboard && navigator.clipboard.writeText) {
    navigator.clipboard.writeText(textToCopy)
      .then(() => message.success(`已复制 ${columnTitle || '单元格'}：${textToCopy}`))
      .catch(() => fallbackCopy(textToCopy, columnTitle))
  } else {
    fallbackCopy(textToCopy, columnTitle)
  }
}

function fallbackCopy(text: string, columnTitle: string) {
  try {
    const area = document.createElement('textarea')
    area.value = text
    area.style.position = 'fixed'
    area.style.left = '-9999px'
    document.body.appendChild(area)
    area.focus()
    area.select()
    const ok = document.execCommand('copy')
    document.body.removeChild(area)
    if (ok) {
      message.success(`已复制 ${columnTitle || '单元格'}：${text}`)
    } else {
      message.error('复制失败，请手动复制')
    }
  } catch (e) {
    message.error('复制失败，请手动复制')
  }
}

let exportSyncGeneration = 0, exportAsyncGeneration = 0
let exportSyncAbort: AbortController | undefined, exportAsyncAbort: AbortController | undefined
onBeforeUnmount(() => { exportSyncAbort?.abort(); exportAsyncAbort?.abort() })
watch([listContext, () => user.value], () => {
  exportSyncGeneration++; exportAsyncGeneration++; exportSyncAbort?.abort(); exportAsyncAbort?.abort()
  exporting.value = false; exportingAsync.value = false
}, { flush: 'sync' })
async function handleExportSync() {
  if (!hasRuntimeUiAction('export')) return
  if (exporting.value) return
  const controller = new AbortController(); exportSyncAbort = controller
  const generation = ++exportSyncGeneration
  const principal = user.value
  const context = listContext.value
  const live = () => !listDisposed && generation === exportSyncGeneration && user.value === principal && listContext.value === context
  exporting.value = true
  try {
    const columns = getExportColumns()
    if (!columns.length) throw new Error('请先选择需要导出的列')
    const exportRequest = {
      commandId: crypto.randomUUID(),
      request: {
        fileName: 'user', pageSize: pagination.value.pageSize,
        sheets: [{
          name: '用户列表', dataset: 'user',
          filters: { ...getExportFilters(), __mode: 'page', __page: pagination.value.current, __pageSize: pagination.value.pageSize },
          columns, aggregate: null, options: {},
        }],
      },
    }
    const blob = await exportSync(exportRequest, principal, live, controller.signal)
    if (!live()) return
    const url = window.URL.createObjectURL(blob)
    try { const a = document.createElement('a'); a.href = url; a.download = `user_${dayjs().format('YYYYMMDD_HHmmss')}.xlsx`; a.click() }
    finally { window.URL.revokeObjectURL(url) }
    message.success('导出成功，文件已开始下载')
  } catch (error: any) { if (live()) message.error('导出失败: ' + (error?.message || '未知错误')) }
  finally { if (live()) exporting.value = false }
}
async function handleExportAsync() {
  if (!hasRuntimeUiAction('export-async')) return
  if (exportingAsync.value) return
  const controller = new AbortController(); exportAsyncAbort = controller
  const generation = ++exportAsyncGeneration
  const principal = user.value
  const context = listContext.value
  const live = () => !listDisposed && generation === exportAsyncGeneration && user.value === principal && listContext.value === context
  exportingAsync.value = true
  try {
    const columns = getExportColumns()
    if (!columns.length) throw new Error('请先选择需要导出的列')
    const exportRequest = {
      commandId: crypto.randomUUID(),
      request: {
        fileName: 'user', pageSize: 5000,
        sheets: [{ name: '用户列表', dataset: 'user', filters: { ...getExportFilters(), __mode: 'all' }, columns, aggregate: null, options: {} }],
      },
    }
    const res = await exportAsync(exportRequest, principal, live, controller.signal)
    if (!live()) return
    const actor = String(principal?.userId ?? principal?.id ?? '')
    const scopeId = principal?.activeScopeId == null ? null : String(principal.activeScopeId)
    if (!res?.taskId || res.subjectId !== actor || res.scopeType !== principal?.activeScopeType || res.scopeId !== scopeId) throw new Error('导出回执与当前身份或作用域不一致')
    Modal.success({
      title: '异步导出任务已创建', content: `任务ID: ${res.taskId}，请在“导出任务”页面查看进度并下载文件`, okText: '前往导出任务',
      onOk: () => { if (live()) window.location.href = '/export/task' },
    })
  } catch (error: any) { if (live()) message.error('异步导出失败: ' + (error?.message || '未知错误')) }
  finally { if (live()) exportingAsync.value = false }
}

const showBatchRoleTransfer = ref(false)
const allRoles = ref<any[]>([])
const batchSelectedRoleIds = ref<string[]>([])
const roleBaseline = ref<UserRoleAssignment[]>([])
const roleCandidates = ref<UserRoleCandidate[]>([])
const roleSaving = ref(false)
let roleGeneration = 0
let candidateGeneration = 0
let editingRoleUser: number | null = null
const roleContext = computed(() => JSON.stringify([user.value?.userId ?? user.value?.id, user.value?.activeTenantId, user.value?.activeScopeType, user.value?.activeScopeId, user.value?.permissionsVersion]))
function refreshRoleOptions() {
  allRoles.value = [
    ...roleBaseline.value.map(a => ({ key: `assignment:${a.assignmentId}`, name: a.roleName, code: `${a.status} ${a.startsAt ?? ''} — ${a.endsAt ?? ''}` })),
    ...roleCandidates.value.map(r => ({ key: `role:${r.roleId}`, name: r.roleName, code: '新增' })),
  ]
}
async function searchRoleCandidates(roleCode?: string) {
  if (editingRoleUser === null || !canAssignUserRoles.value) return
  const target = editingRoleUser, generation = roleGeneration, request = ++candidateGeneration
  try {
    const candidates = await getUserRoleCandidates(target, roleCode)
    if (generation !== roleGeneration || request !== candidateGeneration) return
    roleCandidates.value = [...new Map([...roleCandidates.value, ...candidates].map(r => [r.roleId, r])).values()]
    refreshRoleOptions()
  } catch {
    if (generation !== roleGeneration || request !== candidateGeneration) return
    roleCandidates.value = []; batchSelectedRoleIds.value = batchSelectedRoleIds.value.filter(k => k.startsWith('assignment:'))
    refreshRoleOptions(); message.error('角色候选查询未获授权或失败')
  }
}
async function openBatchRoleTransfer() {
  if (!canAssignUserRoles.value || selectedRowKeys.value.length !== 1) return
  const target = Number(selectedRowKeys.value[0]), generation = ++roleGeneration
  candidateGeneration++; editingRoleUser = target
  roleBaseline.value = []; roleCandidates.value = []; batchSelectedRoleIds.value = []
  const [existing, candidates] = await Promise.allSettled([getUserRoleAssignments(target), getUserRoleCandidates(target)])
  if (generation !== roleGeneration) return
  if (existing.status === 'rejected' && candidates.status === 'rejected') { message.error('角色读取和候选查询均未获授权或失败'); return }
  roleBaseline.value = existing.status === 'fulfilled' ? existing.value : []
  roleCandidates.value = candidates.status === 'fulfilled' ? candidates.value : []
  batchSelectedRoleIds.value = roleBaseline.value.map(a => `assignment:${a.assignmentId}`)
  refreshRoleOptions(); showBatchRoleTransfer.value = true
}
async function handleBatchRoleAssign(selected: string[]) {
  if (!canAssignUserRoles.value || editingRoleUser === null || !showBatchRoleTransfer.value || roleSaving.value) return
  const target = editingRoleUser, generation = roleGeneration
  const keys = new Set(selected)
  const delta = {
    addRoleIds: roleCandidates.value.filter(r => keys.has(`role:${r.roleId}`)).map(r => r.roleId),
    removeAssignmentIds: roleBaseline.value.filter(a => !keys.has(`assignment:${a.assignmentId}`)).map(a => a.assignmentId),
  }
  if (!delta.addRoleIds.length && !delta.removeAssignmentIds.length) { showBatchRoleTransfer.value = false; return }
  roleSaving.value = true
  try {
    await changeUserRoles(target, { ...delta, activationReviewDigest: assignmentReview.digestFor([target, delta, generation]) })
    if (generation !== roleGeneration) return
    message.success('角色关系已保存；能力仍按来源、对象条件和策略执行'); showBatchRoleTransfer.value = false; await loadData()
  } catch (error: any) {
    if (generation !== roleGeneration) return
    if (assignmentReview.handle(error, [target, delta, generation])) return
    if (generation === roleGeneration) message.error(error?.message || '角色分配失败')
  } finally { if (generation === roleGeneration) roleSaving.value = false }
}
watch(listContext, () => {
  resetUserManagementState(); selectedRowKeys.value = []; drawerVisible.value = false
  if (canAccessTenantScopedUserManagement.value) void loadData()
}, { flush: 'sync' })
onBeforeUnmount(() => { listDisposed = true; listGeneration++ })
watch(roleContext, () => {
  roleGeneration++; candidateGeneration++; editingRoleUser = null; showBatchRoleTransfer.value = false
  roleBaseline.value = []; roleCandidates.value = []; allRoles.value = []; batchSelectedRoleIds.value = []; roleSaving.value = false
})
onBeforeUnmount(() => { roleGeneration++; candidateGeneration++; editingRoleUser = null })
watch(showBatchRoleTransfer, open => { if (!open) { roleGeneration++; candidateGeneration++; editingRoleUser = null; roleSaving.value = false } })
watch([() => hasRuntimeUiAction('export'), () => hasRuntimeUiAction('export-async')], ([sync, asyncAllowed]) => {
  if (!sync) { exportSyncGeneration++; exportSyncAbort?.abort(); exporting.value = false }
  if (!asyncAllowed) { exportAsyncGeneration++; exportAsyncAbort?.abort(); exportingAsync.value = false }
}, { flush: 'sync' })
watch([canReadUserManagement, canCreateUserManagement, canEditUserManagement, canAssignUserRoles], ([read, create, edit, roles]) => {
  if (drawerVisible.value && !(drawerMode.value === 'create' ? create : drawerMode.value === 'edit' ? edit : read)) {
    drawerVisible.value = false; currentUser.value = null
  }
  if (!roles) { roleGeneration++; candidateGeneration++; editingRoleUser = null; showBatchRoleTransfer.value = false; roleBaseline.value = []; roleCandidates.value = [] }
}, { flush: 'sync' })
watch([showBatchRoleTransfer, () => batchSelectedRoleIds.value.join(',')], () => assignmentReview.clear(), { flush: 'sync' })
</script>

<style scoped>
.content-container {
  height: 100%;
  display: flex;
  flex-direction: column;
  /* background: #f0f2f5; */
  background: #fff;
}

.content-card {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
  /* 关键，防止撑开 */
}

.export-group {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.export-group .export-btn {
  height: 32px;
  border-radius: 6px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
}

:deep(.ant-pagination) {
  display: flex !important;
  flex-direction: row !important;
  /* 强制横向排列 */
  align-items: center !important;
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
  /* 保证高度一致 */
  line-height: 32px !important;
  /* 保证内容垂直居中 */
  min-width: 32px;
  /* 保证宽度一致 */
  box-sizing: border-box;
  vertical-align: middle;
}

:deep(.ant-table-tbody > tr:nth-child(odd)) {
  /* 奇数行背景色，浅灰色 */
  background-color: #fafbfc;
}

:deep(.ant-table-tbody > tr:nth-child(even)) {
  /* 偶数行背景色，白色 */
  background-color: #fff;
}

/* 隐藏表格内容区的滚动条，但保留滚动功能 */
:deep(.ant-table-body) {
  scrollbar-width: none;
  /* Firefox */
  -ms-overflow-style: none;
  /* IE 10+ */
}

:deep(.ant-table-body::-webkit-scrollbar) {
  display: none;
  /* Chrome/Safari/Edge */
}

/* 操作按钮样式 */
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

/* 模态框样式优化 */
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

/* 表单样式优化 */
:deep(.ant-form-item-label > label) {
  font-weight: 500;
  color: #262626;
}

:deep(.ant-switch) {
  min-width: 44px;
}

/* 描述列表样式 */
:deep(.ant-descriptions-item-label) {
  font-weight: 500;
  color: #262626;
  background-color: #fafafa;
}

:deep(.ant-descriptions-item-content) {
  color: #595959;
}

/* 保证表头永远单行显示，不出现省略号，不换行 */
:deep(.ant-table-thead > tr > th) {
  white-space: nowrap;
  /* 不换行，单行显示 */
  text-overflow: clip;
  /* 不显示省略号 */
  overflow: visible;
  /* 超出内容不隐藏 */
}

.toolbar-switch {
  margin-left: 8px;
  vertical-align: middle;
}

:deep(.ant-pagination-item-container) {
  /* 增加一点右边距，防止和"下一页"按钮重叠 */
  margin-right: 8px;
}

/* 修正省略号垂直居中 */
:deep(.ant-pagination-item-ellipsis) {
  line-height: 32px !important;
  /* AntD 默认高度 */
  vertical-align: middle !important;
  display: inline-block !important;
  font-size: 16px !important;
}

/* 保证分页条整体高度和内容一致 */
:deep(.ant-pagination) {
  min-height: 32px !important;
  height: 32px !important;
  line-height: 32px !important;
}

/* 保证每个分页项高度一致 */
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

/* 修正省略号垂直居中 */
:deep(.ant-pagination-item-ellipsis) {
  line-height: 32px !important;
  vertical-align: middle !important;
  display: inline-block !important;
  font-size: 16px !important;
}

/* 斑马纹类名（由 getRowClassName 控制） */
.table-row-even {
  background-color: #fafbfc;
}

.table-row-odd {
  background-color: #fff;
}

/* 单元格复制相关样式 */
:deep(.ant-table-tbody > tr > td) {
  position: relative;
  overflow: visible;
}

:deep(.ant-table-tbody > tr > td .cell-text) {
  width: 100%;
  box-sizing: border-box;
  min-width: 0;
  max-width: 100%;
}

:deep(.ant-table-tbody > tr > td) {
  white-space: nowrap;
}

:deep(.ant-table-cell-resize-handle) {
  cursor: col-resize;
}
</style>
