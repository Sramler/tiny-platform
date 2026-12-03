<template>
  <!-- 外层内容容器，统一风格 -->
  <div class="content-container" style="position: relative;">
    <div v-if="!canReadRoleManagement" class="content-card">
      <div class="platform-guard-card">
        <h3 role="alert">{{ roleListFailure }}</h3>
        <a-button :loading="loading" @click="loadData">重试</a-button>
      </div>
    </div>
    <div v-else class="content-card">
      <!-- 查询表单，风格与用户管理一致 -->
      <div class="form-container">
        <a-form layout="inline" :model="query">
          <a-form-item label="角色名">
            <a-input v-model:value="query.name" placeholder="请输入角色名" />
          </a-form-item>
          <a-form-item label="角色标识">
            <a-input v-model:value="query.code" placeholder="请输入角色标识" />
          </a-form-item>
          <a-form-item>
            <a-button type="primary" @click="throttledSearch">搜索</a-button>
            <a-button class="ml-2" @click="throttledReset">重置</a-button>
          </a-form-item>
        </a-form>
      </div>
      <!-- 工具栏，包含批量操作、新建、刷新、列设置等 -->
      <div class="toolbar-container">
        <div class="table-title">角色列表</div>
        <div class="table-actions">
          <div v-if="selectedRowKeys.length > 0" class="batch-actions">
            <a-tooltip
              v-if="canDeleteRoleManagement && hasBuiltinSelected && selectedRowKeys.length > 0"
              title="选中项包含内置角色，无法批量删除"
            >
              <span>
                <a-button
                  type="primary"
                  danger
                  disabled
                  class="toolbar-btn danger"
                  style="pointer-events: auto;"
                >
                  <template #icon>
                    <DeleteOutlined />
                  </template>
                  批量删除 ({{ selectedRowKeys.length }})
                </a-button>
              </span>
            </a-tooltip>
            <a-button
              v-else-if="canDeleteRoleManagement"
              type="primary"
              danger
              @click="throttledBatchDelete"
              class="toolbar-btn danger"
            >
              <template #icon>
                <DeleteOutlined />
              </template>
              批量删除 ({{ selectedRowKeys.length }})
            </a-button>
            <a-button @click="clearSelection" class="toolbar-btn">取消选择</a-button>
            <a-tooltip v-if="canAssignRoleUsers && selectedRowKeys.length !== 1" title="请仅选择一个角色进行用户配置">
              <span>
                <a-button type="primary" class="toolbar-btn" disabled style="pointer-events: auto;">
                  <template #icon>
                    <SettingOutlined />
                  </template>
                  配置用户
                </a-button>
              </span>
            </a-tooltip>
            <a-button v-else-if="canAssignRoleUsers" type="primary" class="toolbar-btn" @click="openBatchUserTransfer">
              <template #icon>
                <SettingOutlined />
              </template>
              配置用户
            </a-button>
            <!-- 新增：配置权限按钮 -->
            <a-tooltip v-if="canAssignRolePermissions && selectedRowKeys.length !== 1" title="请仅选择一个角色进行权限配置">
              <span>
                <a-button type="primary" class="toolbar-btn" disabled style="pointer-events: auto;">
                  <template #icon>
                    <SettingOutlined />
                  </template>
                  展示与业务授权
                </a-button>
              </span>
            </a-tooltip>
            <a-button v-else-if="canAssignRolePermissions" type="primary" class="toolbar-btn" @click="openResourceTransfer()">
              <template #icon>
                <SettingOutlined />
              </template>
              展示与业务授权
            </a-button>
          </div>
          <a-button v-if="canCreateRoleManagement" type="link" @click="throttledCreate" class="toolbar-btn">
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
          <a-popover placement="bottomRight" trigger="click">
            <template #content>
              <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 8px;">
                <div style="display: flex; align-items: center;">
                  <a-checkbox
                    :checked="showColumnKeys.length === allColumns.length"
                    :indeterminate="showColumnKeys.length > 0 && showColumnKeys.length < allColumns.length"
                    @change="onCheckAllChange"
                  />
                  <span style="font-weight: bold; margin-left: 8px;">列展示/排序</span>
                </div>
                <span
                  style="font-weight: bold; color: var(--color-link, #0958d9); cursor: pointer;"
                  @click="resetColumnOrder"
                >
                  重置
                </span>
              </div>
              <VueDraggable
                v-model="draggableColumns"
                :item-key="(item: any) => item?.dataIndex || ('col_' + Math.random())"
                handle=".drag-handle"
                @end="onDragEnd"
                class="draggable-columns"
                ghost-class="sortable-ghost"
                chosen-class="sortable-chosen"
                tag="div"
              >
                <template #item="{ element }">
                  <div class="draggable-column-item">
                    <HolderOutlined class="drag-handle" />
                    <a-checkbox
                      :checked="showColumnKeys.includes(element.dataIndex)"
                      @change="onColumnCheckboxChange(element.dataIndex, $event)"
                    >
                      {{ element.title }}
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
      <!-- 表格区域，支持多选、动态列、分页 -->
      <div class="table-container" ref="tableContentRef">
        <div class="table-scroll-container" ref="tableScrollContainerRef">
          <a-table
            :columns="columns"
            :data-source="tableData"
            :pagination="false"
            :row-key="(record: any) => String(record.id)"
            bordered
            :loading="loading"
            :row-selection="rowSelection"
            :custom-row="onCustomRow"
            :row-class-name="getRowClassName"
            :scroll="{ x: 'max-content', y: tableBodyHeight }"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.dataIndex === 'builtin'">
                <a-tag :color="record.builtin ? 'blue' : 'default'">
                  {{ record.builtin ? '是' : '否' }}
                </a-tag>
              </template>
              <template v-else-if="column.dataIndex === 'enabled'">
                <a-tag :color="record.enabled ? 'green' : 'red'">
                  {{ record.enabled ? '启用' : '禁用' }}
                </a-tag>
              </template>
              <template v-else-if="column.dataIndex === 'createdAt'">
                {{ formatDateTime(record.createdAt) }}
              </template>
              <template v-else-if="column.dataIndex === 'updatedAt'">
                {{ formatDateTime(record.updatedAt) }}
              </template>
              <template v-else-if="column.dataIndex === 'action'">
                <div class="action-buttons">
                  <a-button v-if="canAssignRolePermissions" type="link" size="small"
                    @click.stop="openResourceTransfer({ id: record.id })" class="action-btn">展示与业务授权</a-button>
                  <a-button
                    v-if="canUpdateRoleManagement"
                    type="link"
                    size="small"
                    @click.stop="throttledEdit({ id: record.id })"
                    class="action-btn"
                  >
                    <template #icon>
                      <EditOutlined />
                    </template>
                    编辑
                  </a-button>
                  <a-tooltip v-if="canDeleteRoleManagement && record.builtin" title="内置角色不允许删除">
                    <span>
                      <a-button
                        type="link"
                        size="small"
                        danger
                        disabled
                        class="action-btn danger"
                        style="pointer-events: auto;"
                      >
                        <template #icon>
                          <DeleteOutlined />
                        </template>
                        删除
                      </a-button>
                    </span>
                  </a-tooltip>
                  <a-button
                    v-else-if="canDeleteRoleManagement"
                    type="link"
                    size="small"
                    danger
                    @click.stop="throttledDelete(record)"
                    class="action-btn danger"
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
            :page-size="Number(pagination.pageSize)"
            :total="Number(pagination.total)"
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
    <!-- 抽屉表单，编辑/新建角色 -->
    <a-drawer
      v-if="drawerVisible"
      v-model:open="drawerVisible"
      :title="drawerMode === 'create' ? '新建角色' : '编辑角色'"
      width="50%"
      :get-container="false"
      :style="{ position: 'absolute' }"
      :destroy-on-close="true"
      @close="handleDrawerClose"
    >
      <RoleForm
        :mode="drawerMode"
        :role-data="currentRole"
        @submit="handleFormSubmit"
        @cancel="handleDrawerClose"
      />
    </a-drawer>
    <!-- 新增：批量配置用户弹窗 -->
    <UserTransfer
      v-if="showBatchUserTransfer"
      :open="showBatchUserTransfer"
      :all-users="allUsers"
      :model-value="batchSelectedUserIds"
      title="配置租户直接成员"
      @update:open="showBatchUserTransfer = $event"
      @update:modelValue="batchSelectedUserIds = $event"
      @submit="handleBatchUserAssign"
      @search-candidates="searchMemberCandidates"
    />
    <!-- 新增：资源分配弹窗 -->
    <ResourceTransfer
      v-if="showResourceTransfer"
      :open="showResourceTransfer"
      :role-id="currentRoleId"
      :writable="canAssignRolePermissions && !rolePresentation.loading.value"
      title="展示与业务授权"
      @update:open="showResourceTransfer = $event"
    />
  </div>
</template>

<script setup lang="ts">
import { useRoleAssignmentReview } from '@tiny-platform/ui-infrastructure/composables/useRoleAssignmentReview'
const assignmentReview = useRoleAssignmentReview()

import { isOperationVerificationRequired } from '@tiny-platform/ui-infrastructure/utils/operationVerification'
import { getServiceFailureMessage } from '@tiny-platform/ui-infrastructure/utils/serviceRequestError'
// 引入Vue相关API
import { ref, computed, onMounted, watch, nextTick, onBeforeUnmount } from 'vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import type { ColumnsType } from 'ant-design-vue/es/table'
import type { CheckboxChangeEvent } from 'ant-design-vue/es/checkbox/interface'
// 引入角色API
import {
  roleList,
  createRole,
  updateRole,
  getRoleForEdit,
  deleteRole,
  getRoleMembers,
  getRoleMemberCandidates,
  changeRoleMembers,
  type RoleMember,
  type RoleMemberCandidate,
  type RoleMemberDelta,
} from '@tiny-platform/access-control-ui/api/role'
// 引入Antd组件和图标
import { message, Modal } from 'ant-design-vue'
import { ReloadOutlined, SettingOutlined, HolderOutlined, PlusOutlined, EditOutlined, DeleteOutlined } from '@ant-design/icons-vue'
import VueDraggable from 'vuedraggable'
import RoleForm from './RoleForm.vue'
import UserTransfer from './UserTransfer.vue' // 引入用户分配弹窗组件
import ResourceTransfer from './ResourceTransfer.vue' // 资源分配弹窗组件
import { useUiActionProjection } from '../../composables/useUiActionProjection'
const props = defineProps<{ presentationPagePath?: string }>()
// Read visibility comes from the current query PEP, not login-time authority strings.
const query = ref({ name: '', code: '' })
const { user } = useAuth()
const roleListFailure = ref('')
const canReadRoleManagement = computed(() => !roleListFailure.value)
const runtimeContext = computed(() => JSON.stringify([
  user.value?.userId ?? user.value?.id, user.value?.activeTenantId,
  user.value?.activeScopeType, user.value?.activeScopeId,
]))
let contextGeneration = 0
let queryGeneration = 0

const rolePresentation = useUiActionProjection(computed(() => props.presentationPagePath ?? '/system/role'), canReadRoleManagement)
const canCreateRoleManagement = computed(() => rolePresentation.visible('create'))
const canUpdateRoleManagement = computed(() => rolePresentation.visible('edit'))
const canDeleteRoleManagement = computed(() => rolePresentation.visible('delete'))
const canAssignRoleUsers = computed(() => user.value?.activeScopeType === 'TENANT' && rolePresentation.visible('members'))
const canAssignRolePermissions = computed(() => rolePresentation.visible('permissions'))
// 表格数据
const tableData = ref<any[]>([])
// 加载状态
const loading = ref(false)
// 选中行key
const selectedRowKeys = ref<string[]>([])
// 分页配置
const pagination = ref({
  current: 1,
  pageSize: 10,
  showSizeChanger: true,
  pageSizeOptions: ['10', '20', '30', '40', '50'],
  total: 0,
  showTotal: (total: number) => `共 ${total} 条`
})
const paginationConfig = computed(() => ({
  current: Number(pagination.value.current) || 1,
  pageSize: Number(pagination.value.pageSize) || 10,
  showSizeChanger: pagination.value.showSizeChanger,
  pageSizeOptions: pagination.value.pageSizeOptions,
  total: Number(pagination.value.total) || 0,
  showTotal: pagination.value.showTotal
}))
// 所有列定义
const INITIAL_COLUMNS = [
  { title: 'ID', dataIndex: 'id', width: 80 },
  { title: '角色名', dataIndex: 'name', width: 120 },
  { title: '角色标识', dataIndex: 'code', width: 150 },
  { title: '是否内置', dataIndex: 'builtin', width: 100 },
  { title: '是否启用', dataIndex: 'enabled', width: 100 },
  { title: '描述', dataIndex: 'description', width: 200 },
  { title: '创建时间', dataIndex: 'createdAt', width: 160 },
  { title: '更新时间', dataIndex: 'updatedAt', width: 160 },
  { title: '操作', dataIndex: 'action', width: 160, fixed: 'right', align: 'center' }
]
const allColumns = ref([...INITIAL_COLUMNS])
// 可拖拽列
const draggableColumns = ref([...INITIAL_COLUMNS])
// 当前显示的列
const showColumnKeys = ref(
  INITIAL_COLUMNS.map(col => col.dataIndex).filter(key => typeof key === 'string' && key)
)
// 列变化时同步
watch(allColumns, (val) => {
  showColumnKeys.value = showColumnKeys.value.filter(key => val.some(col => col.dataIndex === key))
})
watch(draggableColumns, (val) => {
  allColumns.value = val.filter(col => typeof col.dataIndex === 'string')
  showColumnKeys.value = showColumnKeys.value.filter(key => allColumns.value.some(col => col.dataIndex === key))
})
// 列复选框变化
function onCheckboxChange(dataIndex: string, checked: boolean) {
  if (!dataIndex) return
  if (checked) {
    if (!showColumnKeys.value.includes(dataIndex)) showColumnKeys.value.push(dataIndex)
  } else {
    showColumnKeys.value = showColumnKeys.value.filter(key => key !== dataIndex)
  }
}
function onColumnCheckboxChange(dataIndex: string, e: CheckboxChangeEvent) {
  onCheckboxChange(dataIndex, Boolean(e.target?.checked))
}
// 列全选
function onCheckAllChange(e: CheckboxChangeEvent) {
  if (e.target.checked) {
    showColumnKeys.value = INITIAL_COLUMNS.map(col => col.dataIndex)
  } else {
    showColumnKeys.value = []
  }
}
const DEFAULT_COLUMN_KEYS = INITIAL_COLUMNS
  .filter(col => typeof col.dataIndex === 'string' && col.dataIndex)
  .map(col => col.dataIndex)

function resetColumnOrder() {
  allColumns.value = [...INITIAL_COLUMNS]
  draggableColumns.value = [...INITIAL_COLUMNS]
  showColumnKeys.value = [...DEFAULT_COLUMN_KEYS]
}
// 拖拽结束
function onDragEnd() {}
// 计算最终表格列
const columns = computed(() => ([
  {
    title: '序号',
    dataIndex: 'index',
    width: 80,
    align: 'center' as const,
    fixed: 'left' as const,
    customRender: ({ index }: { index?: number }) => {
      const current = Number(pagination.value.current) || 1
      const pageSize = Number(pagination.value.pageSize) || 10
      return (current - 1) * pageSize + (typeof index === 'number' ? index : 0) + 1
    }
  },
  ...INITIAL_COLUMNS.filter((col) => typeof col.dataIndex === 'string' && showColumnKeys.value.includes(col.dataIndex))
] as ColumnsType<any>))
// 多选配置，所有 id 强制转字符串，保证类型一致
const rowSelection = computed(() => ({
  selectedRowKeys: selectedRowKeys.value,
  onChange: (selectedKeys: (string|number)[]) => {
    // 全部转为字符串，防止类型不一致
    selectedRowKeys.value = selectedKeys.map(String);
  },
  checkStrictly: false,
  preserveSelectedRowKeys: true,
  fixed: true
}))
// 表格内容区高度自适应
const tableContentRef = ref<HTMLElement | null>(null)
const tableScrollContainerRef = ref<HTMLElement | null>(null)
const paginationRef = ref<HTMLElement | null>(null)
const tableBodyHeight = ref(400)
function updateTableBodyHeight() {
  nextTick(() => {
    if (tableContentRef.value && paginationRef.value) {
      const tableHeader = tableContentRef.value.querySelector('.ant-table-header') as HTMLElement;
      const containerHeight = tableContentRef.value.clientHeight;
      const paginationHeight = paginationRef.value.clientHeight;
      const tableHeaderHeight = tableHeader ? tableHeader.clientHeight : 55;
      const bodyHeight = containerHeight - paginationHeight - tableHeaderHeight;
      tableBodyHeight.value = Math.max(bodyHeight, 200);
    }
  });
}
// 加载数据
async function loadData() {
  const generation = ++queryGeneration
  const context = contextGeneration
  const current = () => generation === queryGeneration && context === contextGeneration
  loading.value = true
  try {
    const params = {
      name: query.value.name.trim(),
      code: query.value.code.trim(),
      page: (Number(pagination.value.current) || 1) - 1,
      size: Number(pagination.value.pageSize) || 10
    }
    const res = await roleList(params)
    if (!current()) return
    roleListFailure.value = ''
    tableData.value = Array.isArray(res.content) ? res.content : []
    // 确保 total 是数字类型，避免类型检查警告
    pagination.value.total = Number(res.totalElements) || 0
  } catch (error) {
    if (!current()) return
    roleListFailure.value = getServiceFailureMessage(error, {
      serviceName: '角色列表',
      timeoutMessage: '角色列表加载超时，请重试。',
      forbiddenMessage: '当前作用域未授权读取角色列表。',
      unknownMessage: '当前无法读取角色列表，请重试。',
    })
    tableData.value = []
    selectedRowKeys.value = []
    pagination.value.total = 0
  } finally {
    if (current()) loading.value = false
  }
}

// 查询
function handleSearch() {
  pagination.value.current = 1
  loadData()
}
const throttledSearch = handleSearch
// 重置
function handleReset() {
  query.value.name = ''
  query.value.code = ''
  pagination.value.current = 1
  loadData()
}
const throttledReset = handleReset
// 新建
function handleCreate() {
  if (!canCreateRoleManagement.value) {
    message.warning('缺少角色创建权限')
    return
  }
  editRequest++
  drawerMode.value = 'create'
  currentRole.value = { id: '', name: '', code: '', description: '', builtin: false, enabled: true }
  drawerVisible.value = true
}
const throttledCreate = handleCreate
// 刷新动画状态，控制刷新按钮旋转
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
const throttledRefresh = handleRefresh
// 清除选择
function clearSelection() { selectedRowKeys.value = [] }
// 分页变化
function handlePageChange(page: number) {
  pagination.value.current = page || 1
  loadData()
}
function handlePageSizeChange(current: number, size: number) {
  pagination.value.pageSize = size || 10
  pagination.value.current = 1
  loadData()
}
// 批量删除
function handleBatchDelete() {
  if (!canDeleteRoleManagement.value) {
    message.warning('缺少角色删除权限')
    return
  }
  if (selectedRowKeys.value.length === 0) {
    message.warning('请先选择要删除的角色')
    return
  }
  Modal.confirm({
    title: '确认批量删除',
    content: `确定要删除选中的 ${selectedRowKeys.value.length} 个角色吗？`,
    okText: '确认',
    cancelText: '取消',
    onOk: () => {
      return Promise.all(selectedRowKeys.value.map(id => deleteRole(id)))
        .then(() => {
          message.success('批量删除成功')
          selectedRowKeys.value = []
          loadData()
        })
        .catch((error: any) => {
          // 优先使用 Problem 格式的 detail，否则使用 error.message
            const errorMessage = (error as any)?.errorInfo?.message || error?.message || '未知错误'
            message.error('批量删除失败: ' + errorMessage)
          return Promise.reject(error);
        })
    }
  })
}
const throttledBatchDelete = handleBatchDelete
// 单条删除
function handleDelete(record: any) {
  if (!canDeleteRoleManagement.value) {
    message.warning('缺少角色删除权限')
    return
  }
  Modal.confirm({
    title: '确认删除',
    content: `确定要删除角色 ${record.name} 吗？`,
    okText: '确认',
    cancelText: '取消',
    onOk: () => {
      return deleteRole(record.id).then(() => {
        message.success('删除成功')
        loadData()
      }).catch((error: any) => {
        message.error('删除角色失败: ' + (error.message || '未知错误'))
        return Promise.reject(error);
      });
    }
  })
}
const throttledDelete = handleDelete
// 编辑
let editRequest = 0
async function handleEdit(record: { id: string | number }) {
  if (!canUpdateRoleManagement.value) return
  const attempt = ++editRequest
  const generation = contextGeneration
  const version = user.value?.permissionsVersion
  const current = () => attempt === editRequest && generation === contextGeneration
    && version === user.value?.permissionsVersion && canUpdateRoleManagement.value
  try {
    const definition = await getRoleForEdit(record.id)
    if (!current()) return
    drawerMode.value = 'edit'
    currentRole.value = { ...definition, id: record.id }
    drawerVisible.value = true
  } catch {
    if (current()) message.error('无法读取可编辑角色，请重新核对当前权限')
  }
}
const throttledEdit = handleEdit
// 抽屉关闭
function handleDrawerClose() {
  editRequest++
  drawerVisible.value = false
  currentRole.value = null
}
// 保存（新建/编辑）
async function handleFormSubmit(formData: any) {
  if (drawerMode.value === 'edit' && !canUpdateRoleManagement.value) {
    message.warning('缺少角色更新权限')
    return
  }
  if (drawerMode.value === 'create' && !canCreateRoleManagement.value) {
    message.warning('缺少角色创建权限')
    return
  }
  const context = contextGeneration
  try {
    if (drawerMode.value === 'edit' && formData.id) {
      await updateRole(formData.id, formData)
      if (context !== contextGeneration) return
      message.success('更新成功')
    } else {
      await createRole(formData)
      if (context !== contextGeneration) return
      message.success('创建成功，请继续配置展示与业务授权')
    }
    handleDrawerClose()
    loadData()
  } catch (error: any) {
    if (context !== contextGeneration) return
    message.error('保存失败: ' + (error.message || '未知错误'))
  }
}
// 格式化日期时间函数
function formatDateTime(dateTime: string | null | undefined): string {
  if (!dateTime) return '-'
  try {
    const date = new Date(dateTime)
    return date.toLocaleString('zh-CN', {
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit'
    })
  } catch (error) {
    return '-'
  }
}

// 生命周期钩子
onMounted(() => {
  if (canReadRoleManagement.value) {
    loadData()
  }
  updateTableBodyHeight()
  window.addEventListener('resize', updateTableBodyHeight)
})
onBeforeUnmount(() => {
  contextGeneration++
  queryGeneration++
  window.removeEventListener('resize', updateTableBodyHeight)
})
watch(() => pagination.value.pageSize, () => {
  updateTableBodyHeight()
})
watch([runtimeContext, () => user.value?.permissionsVersion], ([context], [previousContext]) => {
  if (context === previousContext) {
    void loadData()
    return
  }
  contextGeneration++
  queryGeneration++
  tableData.value = []
  selectedRowKeys.value = []
  pagination.value.total = 0
  pagination.value.current = 1
  drawerVisible.value = false
  currentRole.value = null
  showBatchUserTransfer.value = false
  showResourceTransfer.value = false
  allUsers.value = []
  batchSelectedUserIds.value = []
  memberGeneration++; memberBaseline.value = []; memberCandidates.value = []; memberSaving.value = false
  allResources.value = []
  batchSelectedResourceIds.value = []
  void loadData()
}, { flush: 'sync' })
watch(canReadRoleManagement, readable => {
  if (!readable) { showResourceTransfer.value = false; currentRole.value = null; drawerVisible.value = false }
}, { flush: 'sync' })
// 抽屉相关
const drawerVisible = ref(false)
const drawerMode = ref<'create' | 'edit'>('edit')
const currentRole = ref<any | null>(null)
watch([canCreateRoleManagement, canUpdateRoleManagement, canAssignRoleUsers, canAssignRolePermissions], ([create, edit, members, permissions]) => {
  if (drawerVisible.value && !(drawerMode.value === 'create' ? create : edit)) { drawerVisible.value = false; currentRole.value = null }
  if (!members) { showBatchUserTransfer.value = false; memberGeneration++; memberBaseline.value = []; memberCandidates.value = [] }
  // Losing write visibility disables submission; read access governs draft retention.
}, { flush: 'sync' })

// 行点击事件，单选/取消唯一选中，和用户管理完全一致，所有 id 统一用字符串
function onCustomRow(record: any) {
  return {
    onClick: (event: MouseEvent) => {
      // 如果点击的是复选框本身则不处理
      if ((event.target as HTMLElement).closest('.ant-checkbox-wrapper')) return;
      // 统一用字符串类型的 id
      const recordId = String(record.id)
      const isSelected = selectedRowKeys.value.includes(recordId)
      if (isSelected && selectedRowKeys.value.length === 1) {
        // 只选中当前行时，点击取消选中
        selectedRowKeys.value = []
      } else {
        // 只选中当前行
        selectedRowKeys.value = [recordId]
      }
    }
  }
}
function getRowClassName(record: any) {
  if (selectedRowKeys.value.includes(String(record.id))) {
    return 'checkbox-selected-row'
  }
  return ''
}

// 是否选中项包含内置角色
const hasBuiltinSelected = computed(() =>
  tableData.value.some(
    (row: any) => selectedRowKeys.value.includes(String(row.id)) && row.builtin
  )
)

// 批量配置用户弹窗相关响应式变量
const showBatchUserTransfer = ref(false) // 控制弹窗显示
const allUsers = ref<any[]>([]) // 所有可选用户
const batchSelectedUserIds = ref<string[]>([]) // 已分配用户ID
const memberBaseline = ref<RoleMember[]>([])
const memberCandidates = ref<RoleMemberCandidate[]>([])
const memberSaving = ref(false)
let memberGeneration = 0
let candidateGeneration = 0
let editingMemberRole: number | null = null

function rebuildMemberChoices() {
  allUsers.value = [
    ...memberBaseline.value.map(row => ({ key: `assignment:${row.assignmentId}`, title: `${row.username}（${row.status}，${row.startsAt} 至 ${row.endsAt || '长期'}）` })),
    ...memberCandidates.value.map(row => ({ key: `user:${row.userId}`, title: row.username })),
  ]
}
async function searchMemberCandidates(username?: string) {
  const context = contextGeneration, generation = memberGeneration, candidate = ++candidateGeneration, role = editingMemberRole
  if (role === null) return
  try {
    const rows = await getRoleMemberCandidates(role, username || undefined)
    if (context !== contextGeneration || generation !== memberGeneration || candidate !== candidateGeneration) return
    memberCandidates.value = [...new Map([...memberCandidates.value, ...rows].map(row => [row.userId, row])).values()]
  } catch (error: any) {
    if (context !== contextGeneration || generation !== memberGeneration || candidate !== candidateGeneration) return
    memberCandidates.value = []
    batchSelectedUserIds.value = batchSelectedUserIds.value.filter(key => key.startsWith('assignment:'))
    message.warning(error?.message || '无可读取的授予候选，请按当前授权操作')
  }
  rebuildMemberChoices()
}
async function openBatchUserTransfer() {
  if (!canAssignRoleUsers.value || selectedRowKeys.value.length !== 1) return
  const context = contextGeneration, generation = ++memberGeneration
  editingMemberRole = Number(selectedRowKeys.value[0])
  memberBaseline.value = []; memberCandidates.value = []; batchSelectedUserIds.value = []; allUsers.value = []
  const [members, candidates] = await Promise.allSettled([getRoleMembers(editingMemberRole), getRoleMemberCandidates(editingMemberRole)])
  if (context !== contextGeneration || generation !== memberGeneration) return
  if (members.status === 'rejected' && candidates.status === 'rejected') {
    message.error('当前无法读取成员或授予候选')
    return
  }
  memberBaseline.value = members.status === 'fulfilled' ? members.value : []
  memberCandidates.value = candidates.status === 'fulfilled' ? candidates.value : []
  batchSelectedUserIds.value = memberBaseline.value.map(row => `assignment:${row.assignmentId}`)
  rebuildMemberChoices()
  showBatchUserTransfer.value = true
}

async function handleBatchUserAssign(keys: string[]) {
  const context = contextGeneration, generation = memberGeneration, role = editingMemberRole
  if (!canAssignRoleUsers.value || role === null || memberSaving.value || !showBatchUserTransfer.value) return
  const selected = new Set(keys)
  const payload: RoleMemberDelta = {
    addUserIds: memberCandidates.value.filter(row => selected.has(`user:${row.userId}`)).map(row => row.userId),
    removeAssignmentIds: memberBaseline.value.filter(row => !selected.has(`assignment:${row.assignmentId}`)).map(row => row.assignmentId),
  }
  if (!payload.addUserIds.length && !payload.removeAssignmentIds.length) { showBatchUserTransfer.value = false; return }
  memberSaving.value = true
  try {
    await changeRoleMembers(role, { ...payload, activationReviewDigest: assignmentReview.digestFor([role, payload, context, generation]) })
    if (context !== contextGeneration || generation !== memberGeneration) return
    message.success('角色关系已保存；能力仍按来源、对象条件和策略执行')
    showBatchUserTransfer.value = false
    void loadData()
  } catch (error: any) {
    if (context !== contextGeneration || generation !== memberGeneration) return
    if (assignmentReview.handle(error, [role, payload, context, generation])) return
    if (context === contextGeneration && generation === memberGeneration) message.error(error?.message || '成员变更失败')
  } finally {
    if (context === contextGeneration && generation === memberGeneration) memberSaving.value = false
  }
}
watch(showBatchUserTransfer, open => { if (!open) { memberGeneration++; candidateGeneration++; editingMemberRole = null; memberSaving.value = false } })

// 控制资源分配弹窗显示
const showResourceTransfer = ref(false)
// 当前角色ID
const currentRoleId = ref<number>(0)
// 所有资源列表
const allResources = ref<any[]>([])
// 已分配资源ID
const batchSelectedResourceIds = ref<string[]>([])

// 打开资源分配弹窗
async function openResourceTransfer(record?: { id: string | number }) {
  if (!canAssignRolePermissions.value) {
    message.warning('缺少角色权限分配权限')
    return
  }
  const target = record?.id ?? (selectedRowKeys.value.length === 1 ? selectedRowKeys.value[0] : undefined)
  if (target == null || !/^[1-9][0-9]*$/.test(String(target))) return
  currentRoleId.value = Number(target)
  showResourceTransfer.value = true
}

watch([showBatchUserTransfer, () => batchSelectedUserIds.value.join(',')], () => assignmentReview.clear(), { flush: 'sync' })
</script>

<style scoped>
/* 复用用户管理页面样式，保证风格一致 */
.content-container {
  height: 100%;
  display: flex;
  flex-direction: column;
  /* background: #f0f2f5; */
  background: #fff; /* 与 user.vue 保持一致 */
}

.content-card {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0; /* 关键，防止撑开 */
}

.table-container {
  display: flex;              /* 启用flex布局 */
  flex-direction: column;     /* 垂直排列子元素 */
  flex: 1;                    /* 占满父容器剩余空间 */
  min-height: 0;              /* 关键，防止撑开 */
}

.table-scroll-container {
  flex: 1;
  min-height: 0; /* 可选，防止撑开 */
  overflow: auto; /* 内容多时滚动 */
  padding-bottom: 12px;
  /* 隐藏滚动条但保持滚动功能 */
  scrollbar-width: none; /* Firefox */
  -ms-overflow-style: none; /* IE and Edge */
}

/* 隐藏 Webkit 浏览器的滚动条 */
.table-scroll-container::-webkit-scrollbar {
  display: none;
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
  transition: color 0.2s, background 0.2s;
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
  color: var(--color-text-secondary, #595959);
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

.action-buttons {
  display: flex;
  align-items: center;
  gap: 8px;
  justify-content: center;
  min-width: 120px;
}

.action-btn {
  padding: 0 8px;
  height: 28px;
  line-height: 28px;
  font-size: 13px;
  border-radius: 4px;
  transition: background 0.2s;
  color: var(--color-link, #0958d9);
  background: none;
  border: none;
  cursor: pointer;
  display: flex;
  align-items: center;
}

.action-btn:hover {
  background-color: #f0f5ff;
  color: #0958d9;
}

/* 删除按钮特殊色 */
.action-btn.danger,
.action-btn[danger] {
  color: var(--color-danger-text, #a8071a);
}

.action-btn.danger:hover,
.action-btn[danger]:hover {
  background-color: #fff1f0;
  color: #cf1322;
}

/* 禁用状态的删除按钮变灰色，保留边框 */
.action-btn.danger[disabled],
.action-btn.danger[disabled]:hover,
.action-btn.danger[disabled]:focus {
  color: #bfbfbf !important;
  background: #fff !important;
  border: 1px solid #d9d9d9 !important; /* 保留灰色边框 */
  cursor: not-allowed !important;
  box-shadow: none !important;
}

/* 隐藏所有滚动条但保持滚动功能 */
:deep(.ant-table-body),
:deep(.ant-table-content),
:deep(.ant-table-scroll) {
  scrollbar-width: none !important; /* Firefox */
  -ms-overflow-style: none !important; /* IE and Edge */
}

:deep(.ant-table-body::-webkit-scrollbar),
:deep(.ant-table-content::-webkit-scrollbar),
:deep(.ant-table-scroll::-webkit-scrollbar) {
  display: none !important;
}

/* 确保表格容器也不显示滚动条 */
.table-scroll-container :deep(.ant-table) {
  scrollbar-width: none !important;
  -ms-overflow-style: none !important;
}

.table-scroll-container :deep(.ant-table::-webkit-scrollbar) {
  display: none !important;
}

/* 表头单行显示控制 */
:deep(.ant-table-thead > tr > th) {
  white-space: nowrap !important; /* 防止换行 */
  overflow: hidden !important; /* 隐藏溢出内容 */
  text-overflow: ellipsis !important; /* 显示省略号 */
  word-break: keep-all !important; /* 防止单词断开 */
  line-height: 1.2 !important; /* 控制行高 */
  padding: 12px 8px !important; /* 调整内边距 */
  height: 48px !important; /* 固定表头高度 */
  vertical-align: middle !important; /* 垂直居中 */
}

/* 表头文字样式 */
:deep(.ant-table-thead > tr > th .ant-table-column-title) {
  white-space: nowrap !important;
  overflow: hidden !important;
  text-overflow: ellipsis !important;
  display: block !important;
  width: 100% !important;
}

/* 表头排序图标位置调整 */
:deep(.ant-table-thead > tr > th .ant-table-column-sorter) {
  margin-left: 4px !important;
}

/* 表头复选框位置调整 */
:deep(.ant-table-thead > tr > th .ant-checkbox-wrapper) {
  margin: 0 !important;
}

/* 表头单元格内容布局 */
:deep(.ant-table-thead > tr > th > div) {
  white-space: nowrap !important;
  overflow: hidden !important;
  text-overflow: ellipsis !important;
  display: flex !important;
  align-items: center !important;
  justify-content: center !important;
  height: 100% !important;
}

/* 表头文字容器 */
:deep(.ant-table-thead > tr > th .ant-table-column-title) {
  flex: 1 !important;
  min-width: 0 !important;
  white-space: nowrap !important;
  overflow: hidden !important;
  text-overflow: ellipsis !important;
}

/* 表头排序图标容器 */
:deep(.ant-table-thead > tr > th .ant-table-column-sorter) {
  flex-shrink: 0 !important;
  margin-left: 4px !important;
}

/* 表头复选框容器 */
:deep(.ant-table-thead > tr > th .ant-checkbox-wrapper) {
  flex-shrink: 0 !important;
}

/* 确保表头行高度固定 */
:deep(.ant-table-thead > tr) {
  height: 48px !important;
}

/* 表头单元格最小宽度控制 */
:deep(.ant-table-thead > tr > th) {
  min-width: 80px !important;
  max-width: none !important;
}

/* 复用user/index.vue的隔行换色和高亮样式 */
:deep(.ant-table-tbody > tr:nth-child(odd)) {
  background-color: #fafbfc;
}
:deep(.ant-table-tbody > tr:nth-child(even)) {
  background-color: #fff;
}
:deep(.ant-table-tbody > tr.checkbox-selected-row) {
  background-color: #e6f7ff !important;
}
:deep(.ant-table-tbody > tr.checkbox-selected-row:hover) {
  background-color: #bae7ff !important;
}

/* 表格内容单元格单行省略号 */
:deep(.ant-table-tbody > tr > td) {
  white-space: nowrap !important;      /* 不换行 */
  overflow: hidden !important;         /* 超出隐藏 */
  text-overflow: ellipsis !important;  /* 超出显示省略号 */
  word-break: keep-all !important;     /* 防止单词断开 */
  max-width: 100%;                     /* 防止撑破表格 */
}

/* 禁用状态的批量删除按钮变灰色，保留边框 */
.toolbar-btn.danger[disabled],
.toolbar-btn.danger[disabled]:hover,
.toolbar-btn.danger[disabled]:focus {
  color: #bfbfbf !important;
  background: #fff !important;
  border: 1px solid #d9d9d9 !important; /* 保留灰色边框 */
  cursor: not-allowed !important;
  box-shadow: none !important;
}

/* 操作列禁用删除按钮无边框，仅变灰色，背景透明 */
:deep(.action-buttons .action-btn.danger[disabled]),
:deep(.action-buttons .action-btn.danger[disabled]:hover),
:deep(.action-buttons .action-btn.danger[disabled]:focus) {
  color: #bfbfbf !important;
  background: none !important;
  border: none !important;
  box-shadow: none !important;
  cursor: not-allowed !important;
  outline: none !important;
}
:deep(.ant-table-tbody > tr > td) {
  white-space: nowrap;
}
</style>

<style scoped src="../../styles/management-list-layout.css"></style>
