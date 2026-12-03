<template>
  <div class="content-container" style="position: relative;">
    <div class="content-card">
      <div v-if="!canRead" class="platform-guard-card">
        <div class="platform-guard-kicker">Platform Only</div>
        <h3>租户管理仅对平台管理员开放</h3>
        <p>
          请使用具备租户目录读取权限的平台身份访问。
        </p>
      </div>

      <template v-else>
      <div v-if="canEdit || canFreeze || canUnfreeze || canDecommission || canDelete" class="lifecycle-verification">
        <span>资料和生命周期操作需要近期二次验证。验证后请重新确认操作。</span>
        <a-button data-test="tenant-lifecycle-step-up" type="link" @click="verifyLifecycleIdentity">二次验证</a-button>
      </div>
      <div class="form-container">
        <a-form layout="inline" :model="query">
          <a-form-item label="租户编码">
            <a-input
              v-model:value="query.code"
              placeholder="请输入租户编码"
              data-test="tenant-search-code"
            />
          </a-form-item>
          <a-form-item label="租户名称">
            <a-input v-model:value="query.name" placeholder="请输入租户名称" />
          </a-form-item>
          <a-form-item label="域名">
            <a-input v-model:value="query.domain" placeholder="如: tenant.example.com" />
          </a-form-item>
          <a-form-item label="是否启用">
            <a-select v-model:value="query.enabled" allow-clear placeholder="全部">
              <a-select-option value="true">启用</a-select-option>
              <a-select-option value="false">禁用</a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item label="生命周期">
            <a-select v-model:value="query.lifecycleStatus" allow-clear placeholder="全部">
              <a-select-option value="ACTIVE">运行中</a-select-option>
              <a-select-option value="FROZEN">已冻结</a-select-option>
              <a-select-option value="DECOMMISSIONED">已下线</a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item label="包含已删除">
            <a-switch v-model:checked="query.includeDeleted" />
          </a-form-item>
          <a-form-item>
            <a-button
              type="primary"
              @click="throttledSearch"
              data-test="tenant-search-submit"
            >
              搜索
            </a-button>
            <a-button class="ml-2" @click="throttledReset">重置</a-button>
          </a-form-item>
        </a-form>
      </div>

      <div class="toolbar-container">
        <div class="table-title">租户列表</div>
          <div class="table-actions">
          <div v-if="selectedRowKeys.length > 0 && canDelete" class="batch-actions">
            <a-button type="primary" danger @click="throttledBatchDelete" class="toolbar-btn">
              <template #icon>
                <DeleteOutlined />
              </template>
              批量删除 ({{ selectedRowKeys.length }})
            </a-button>
            <a-button @click="clearSelection" class="toolbar-btn">取消选择</a-button>
          </div>
          <a-button
            v-if="canCreate"
            type="link"
            @click="throttledCreate"
            class="toolbar-btn"
            data-test="tenant-create-button"
          >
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
              <template v-if="column.dataIndex === 'enabled'">
                <a-tag :color="record.enabled ? 'green' : 'red'">
                  {{ record.enabled ? '启用' : '禁用' }}
                </a-tag>
              </template>
              <template v-else-if="column.dataIndex === 'lifecycleStatus'">
                <a-tag :color="lifecycleStatusColor(record.lifecycleStatus)">
                  {{ lifecycleStatusLabel(record.lifecycleStatus) }}
                </a-tag>
              </template>
              <template v-else-if="column.dataIndex === 'expiresAt'">
                {{ formatDateTime(record.expiresAt) }}
              </template>
              <template v-else-if="column.dataIndex === 'createdAt'">
                {{ formatDateTime(record.createdAt) }}
              </template>
              <template v-else-if="column.dataIndex === 'updatedAt'">
                {{ formatDateTime(record.updatedAt) }}
              </template>
              <template v-else-if="column.dataIndex === 'action'">
                <div class="action-buttons">
                  <a-button
                    type="link"
                    size="small"
                    @click.stop="throttledViewDetail(record)"
                    :disabled="!canView"
                    class="action-btn"
                  >
                    {{ isPlatformTenantListRoute ? '平台详情' : '详情' }}
                  </a-button>
                  <a-button
                    v-if="canEdit && record.lifecycleStatus !== 'DECOMMISSIONED'"
                    type="link"
                    size="small"
                    @click.stop="throttledEdit(record)"
                    class="action-btn"
                  >
                    <template #icon>
                      <EditOutlined />
                    </template>
                    编辑
                  </a-button>
                  <a-button
                    v-if="canFreeze && record.lifecycleStatus === 'ACTIVE'"
                    type="link"
                    size="small"
                    @click.stop="throttledFreeze(record)"
                    class="action-btn"
                  >
                    冻结
                  </a-button>
                  <a-button
                    v-if="canUnfreeze && record.lifecycleStatus === 'FROZEN'"
                    type="link"
                    size="small"
                    @click.stop="throttledUnfreeze(record)"
                    class="action-btn"
                  >
                    解冻
                  </a-button>
                  <a-button
                    v-if="canDecommission && record.lifecycleStatus !== 'DECOMMISSIONED'"
                    type="link"
                    size="small"
                    danger
                    @click.stop="throttledDecommission(record)"
                    class="action-btn"
                  >
                    下线
                  </a-button>
                  <a-button
                    v-if="canDelete"
                    type="link"
                    size="small"
                    danger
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
            :page-size-options="pagination.pageSizeOptions"
            :show-total="pagination.showTotal"
            @change="handlePageChange"
            @showSizeChange="handlePageSizeChange"
            :locale="{ items_per_page: '条/页' }"
          />
        </div>
      </div>
      </template>
    </div>

    <a-drawer
      v-if="canRead"
      v-model:open="createWizardVisible"
      title="新建租户"
      width="720"
      :closable="false"
      :mask-closable="false"
      :keyboard="false"
      :get-container="false"
      :style="{ position: 'absolute' }"
      @close="handleCreateWizardClose"
    >
      <div data-test="tenant-create-drawer">
        <TenantCreateWizard
          v-if="createWizardVisible"
          :key="createWizardSessionKey"
          @cancel="handleCreateWizardClose"
          @completed="handleCreateWizardCompleted"
        />
      </div>
    </a-drawer>

    <a-drawer
      v-if="canRead"
      v-model:open="editDrawerVisible"
      title="编辑租户"
      width="520"
      :get-container="false"
      :style="{ position: 'absolute' }"
      @close="handleEditDrawerClose"
    >
      <div v-if="editLoading" class="detail-loading">加载中...</div>
      <TenantForm
        v-else-if="currentTenant"
        :tenantData="currentTenant"
        @submit="handleEditSubmit"
        @cancel="handleEditDrawerClose"
      />
    </a-drawer>

    <a-drawer
      v-if="canRead"
      v-model:open="detailVisible"
      title="租户详情"
      width="520"
      :get-container="false"
      :style="{ position: 'absolute' }"
      @close="handleDetailClose"
    >
      <div v-if="detailLoading" class="detail-loading">加载中...</div>
      <div v-else-if="detailTenant" class="tenant-detail">
        <div class="tenant-detail-grid">
          <div class="tenant-detail-item"><span class="label">租户编码</span><span>{{ detailTenant.code || '-' }}</span></div>
          <div class="tenant-detail-item"><span class="label">租户名称</span><span>{{ detailTenant.name || '-' }}</span></div>
          <div class="tenant-detail-item"><span class="label">生命周期</span><span>{{ lifecycleStatusLabel(detailTenant.lifecycleStatus) }}</span></div>
          <div class="tenant-detail-item"><span class="label">启用状态</span><span>{{ detailTenant.enabled ? '启用' : '禁用' }}</span></div>
          <div class="tenant-detail-item"><span class="label">域名</span><span>{{ detailTenant.domain || '-' }}</span></div>
          <div class="tenant-detail-item"><span class="label">套餐</span><span>{{ detailTenant.planCode || '-' }}</span></div>
          <div class="tenant-detail-item"><span class="label">到期时间</span><span>{{ formatDateTime(detailTenant.expiresAt) }}</span></div>
          <div class="tenant-detail-item"><span class="label">最大用户数</span><span>{{ detailTenant.maxUsers ?? '不限人数' }}</span></div>
          <div class="tenant-detail-item"><span class="label">存储配额(GB)</span><span>{{ detailTenant.maxStorageGb ?? '-' }}</span></div>
          <div class="tenant-detail-item"><span class="label">联系人</span><span>{{ detailTenant.contactName || '-' }}</span></div>
          <div class="tenant-detail-item"><span class="label">联系电话</span><span>{{ detailTenant.contactPhone || '-' }}</span></div>
          <div class="tenant-detail-item"><span class="label">联系邮箱</span><span>{{ detailTenant.contactEmail || '-' }}</span></div>
          <div class="tenant-detail-item full"><span class="label">备注</span><span>{{ detailTenant.remark || '-' }}</span></div>
          <div class="tenant-detail-item"><span class="label">创建时间</span><span>{{ formatDateTime(detailTenant.createdAt) }}</span></div>
          <div class="tenant-detail-item"><span class="label">更新时间</span><span>{{ formatDateTime(detailTenant.updatedAt) }}</span></div>
        </div>
      </div>
      <div v-else class="detail-empty">暂无租户详情</div>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount, nextTick, computed, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { message, Modal } from 'ant-design-vue'
import type { ColumnsType } from 'ant-design-vue/es/table'
import type { Key } from 'ant-design-vue/es/_util/type'
import { PlusOutlined, ReloadOutlined, DeleteOutlined, EditOutlined } from '@ant-design/icons-vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import {
  tenantList,
  getTenantById,
  getTenantForEdit,
  updateTenant,
  deleteTenant,
  deleteTenants,
  freezeTenant,
  unfreezeTenant,
  decommissionTenant,
} from '@tiny-platform/tenant-ui/api/tenant'
import { useUiActionProjection } from '@tiny-platform/access-control-ui/composables/useUiActionProjection'
import { isPlatformPrincipal, runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import {
  TENANT_MANAGEMENT_READ_AUTHORITIES,
} from '@tiny-platform/ui-infrastructure/constants/permission'
import TenantForm from './TenantForm.vue'
import TenantCreateWizard from './TenantCreateWizard.vue'

const query = ref({
  code: '',
  name: '',
  domain: '',
  enabled: undefined as string | undefined,
  lifecycleStatus: undefined as string | undefined,
  includeDeleted: false,
})

const loading = ref(false)
const tableData = ref<any[]>([])
const { user } = useAuth()
const router = useRouter()
const route = useRoute()
const authorities = computed(() => new Set(runtimeAuthorities(user.value)))
const isPlatformScope = computed(() => isPlatformPrincipal(user.value))

function hasAnyAuthority(requiredAuthorities: string[]) {
  return isPlatformScope.value && requiredAuthorities.some((authority) => authorities.value.has(authority))
}

const canRead = computed(() => hasAnyAuthority(TENANT_MANAGEMENT_READ_AUTHORITIES))
const canView = computed(() => hasAnyAuthority(['platform:tenant:view']))
const directoryContext = computed(() => JSON.stringify(user.value))
let listGeneration = 0
let detailGeneration = 0
let disposed = false
const RUNTIME_PAGE_PATH_ALIAS: Record<string, string> = {
  '/platform/tenants': '/system/tenant',
}
const actionProjection = useUiActionProjection(computed(() => resolveRuntimePagePath()), canRead)
const hasRuntimeUiAction = actionProjection.visible

const canCreate = computed(() => hasRuntimeUiAction('create'))
const canEdit = computed(() => hasRuntimeUiAction('tenant-edit'))
const canDelete = computed(() => hasRuntimeUiAction('tenant-delete'))
const canFreeze = computed(() => hasRuntimeUiAction('tenant-freeze'))
const canUnfreeze = computed(() => hasRuntimeUiAction('tenant-unfreeze'))
const canDecommission = computed(() => hasRuntimeUiAction('tenant-decommission'))
const isPlatformTenantListRoute = computed(() => route.path.startsWith('/platform/tenants'))


const pagination = ref({
  current: 1,
  pageSize: 10,
  total: 0,
  showSizeChanger: true,
  pageSizeOptions: ['10', '20', '50', '100'],
  showTotal: (total: number) => `共 ${total} 条`
})

const columns: ColumnsType<any> = [
  { title: 'ID', dataIndex: 'id', key: 'id', width: 80 },
  { title: '租户编码', dataIndex: 'code', key: 'code', width: 140 },
  { title: '租户名称', dataIndex: 'name', key: 'name', width: 180 },
  { title: '域名', dataIndex: 'domain', key: 'domain', width: 220 },
  { title: '套餐', dataIndex: 'planCode', key: 'planCode', width: 120 },
  { title: '到期时间', dataIndex: 'expiresAt', key: 'expiresAt', width: 180 },
  { title: '最大用户数', dataIndex: 'maxUsers', key: 'maxUsers', width: 120, customRender: ({ text }: { text: number | null | undefined }) => text ?? '不限人数' },
  { title: '存储配额(GB)', dataIndex: 'maxStorageGb', key: 'maxStorageGb', width: 140 },
  { title: '生命周期', dataIndex: 'lifecycleStatus', key: 'lifecycleStatus', width: 120 },
  { title: '启用', dataIndex: 'enabled', key: 'enabled', width: 100 },
  { title: '创建时间', dataIndex: 'createdAt', key: 'createdAt', width: 180 },
  { title: '更新时间', dataIndex: 'updatedAt', key: 'updatedAt', width: 180 },
  { title: '操作', dataIndex: 'action', key: 'action', width: 320, fixed: 'right' as const }
]

const selectedRowKeys = ref<string[]>([])
const rowSelection = computed(() => {
  if (!canDelete.value) {
    return undefined
  }
  return {
    selectedRowKeys: selectedRowKeys.value,
    onChange: (keys: Key[]) => {
      selectedRowKeys.value = keys.map(String)
    },
  }
})

const tableContentRef = ref<HTMLElement | null>(null)
const tableScrollContainerRef = ref<HTMLElement | null>(null)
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

async function loadData() {
  const generation = ++listGeneration
  const context = directoryContext.value
  const current = () => !disposed && generation === listGeneration && context === directoryContext.value
  if (!canRead.value) {
    tableData.value = []
    pagination.value.total = 0
    actionProjection.clear()
    loading.value = false
    return
  }
  loading.value = true
  try {
    await actionProjection.refresh()
    if (!current()) return
    const params = {
      code: query.value.code.trim(),
      name: query.value.name.trim(),
      domain: query.value.domain.trim(),
      enabled: query.value.enabled === undefined ? undefined : query.value.enabled === 'true',
      lifecycleStatus: query.value.lifecycleStatus || undefined,
      includeDeleted: query.value.includeDeleted,
      page: (Number(pagination.value.current) || 1) - 1,
      size: Number(pagination.value.pageSize) || 10
    }
    const res = await tenantList(params)
    if (!current()) return
    tableData.value = Array.isArray(res.content) ? res.content : []
    pagination.value.total = Number(res.totalElements) || 0
  } catch {
    if (!current()) return
    tableData.value = []
    pagination.value.total = 0
  } finally {
    if (current()) loading.value = false
  }
}

function resolveRuntimePagePath(): string {
  const aliasPath = Object.keys(RUNTIME_PAGE_PATH_ALIAS).find((pathPrefix) =>
    route.path.startsWith(pathPrefix),
  )
  if (aliasPath) {
    return RUNTIME_PAGE_PATH_ALIAS[aliasPath] ?? '/system/tenant'
  }
  const currentPath = window.location.pathname
  if (currentPath === '/system/tenant') {
    return currentPath
  }
  return '/system/tenant'
}


function handleSearch() {
  if (!canRead.value) return
  pagination.value.current = 1
  loadData()
}
const throttledSearch = handleSearch

function handleReset() {
  if (!canRead.value) return
  query.value.code = ''
  query.value.name = ''
  query.value.domain = ''
  query.value.enabled = undefined
  query.value.lifecycleStatus = undefined
  query.value.includeDeleted = false
  pagination.value.current = 1
  loadData()
}
const throttledReset = handleReset

const refreshing = ref(false)
async function handleRefresh() {
  if (!canRead.value) return
  refreshing.value = true
  await loadData().finally(() => {
    setTimeout(() => {
      refreshing.value = false
    }, 800)
  })
}
const throttledRefresh = handleRefresh



function clearSelection() {
  selectedRowKeys.value = []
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

function handleBatchDelete() {
  if (!canDelete.value) {
    message.warning('缺少租户删除权限')
    return
  }
  if (selectedRowKeys.value.length === 0) {
    message.warning('请先选择要删除的租户')
    return
  }
  const targets = [...selectedRowKeys.value]
  const commandContext = directoryContext.value
  const current = () => !disposed && commandContext === directoryContext.value && canDelete.value
  Modal.confirm({
    title: '确认批量删除',
    content: `确定要删除选中的 ${selectedRowKeys.value.length} 个租户吗？`,
    okText: '确认',
    cancelText: '取消',
    onOk: () => {
      if (!current()) return Promise.reject(new Error('授权上下文已变化，请重新确认'))
      return deleteTenants(targets)
        .then(() => {
          if (!current()) return
          message.success('批量删除成功')
          selectedRowKeys.value = []
          loadData()
        })
        .catch((error: any) => {
          if (!current()) return Promise.reject(error)
          message.error('批量删除失败: ' + (error?.message || '未知错误'))
          return Promise.reject(error)
        })
    }
  })
}
const throttledBatchDelete = handleBatchDelete

function handleDelete(record: any) {
  if (!canDelete.value) {
    message.warning('缺少租户删除权限')
    return
  }
  const commandContext = directoryContext.value
  const current = () => !disposed && commandContext === directoryContext.value && canDelete.value
  Modal.confirm({
    title: '确认删除',
    content: `确定要删除租户 ${record.name} 吗？`,
    okText: '确认',
    cancelText: '取消',
    onOk: () => {
      if (!current()) return Promise.reject(new Error('授权上下文已变化，请重新确认'))
      return deleteTenant(record.id)
        .then(() => {
          if (!current()) return
          message.success('删除成功')
          loadData()
        })
        .catch((error: any) => {
          if (!current()) return Promise.reject(error)
          message.error('删除失败: ' + (error?.message || '未知错误'))
          return Promise.reject(error)
        })
    }
  })
}
const throttledDelete = handleDelete

function verifyLifecycleIdentity() {
  void router.push({ path: '/self/security/totp-verify', query: { redirect: route.fullPath || route.path } })
}

function handleFreeze(record: any) {
  if (!canFreeze.value) {
    message.warning('缺少租户冻结权限')
    return
  }
  const commandContext = directoryContext.value
  const current = () => !disposed && commandContext === directoryContext.value && canFreeze.value
  Modal.confirm({
    title: '确认冻结',
    content: `确定要冻结租户 ${record.name} 吗？冻结后将禁止该租户登录和租户内写操作。`,
    okText: '确认',
    cancelText: '取消',
    onOk: () => {
      if (!current()) return Promise.reject(new Error('授权上下文已变化，请重新确认'))
      return freezeTenant(record.id)
        .then(() => {
          if (!current()) return
          message.success('冻结成功')
          loadData()
        })
        .catch((error: any) => {
          if (!current()) return Promise.reject(error)
          message.error('冻结失败: ' + (error?.message || '未知错误'))
          return Promise.reject(error)
        })
    },
  })
}
const throttledFreeze = handleFreeze

function handleUnfreeze(record: any) {
  if (!canUnfreeze.value) {
    message.warning('缺少租户解冻权限')
    return
  }
  const commandContext = directoryContext.value
  const current = () => !disposed && commandContext === directoryContext.value && canUnfreeze.value
  Modal.confirm({
    title: '确认解冻',
    content: `确定要解冻租户 ${record.name} 吗？`,
    okText: '确认',
    cancelText: '取消',
    onOk: () => {
      if (!current()) return Promise.reject(new Error('授权上下文已变化，请重新确认'))
      return unfreezeTenant(record.id)
        .then(() => {
          if (!current()) return
          message.success('解冻成功')
          loadData()
        })
        .catch((error: any) => {
          if (!current()) return Promise.reject(error)
          message.error('解冻失败: ' + (error?.message || '未知错误'))
          return Promise.reject(error)
        })
    },
  })
}
const throttledUnfreeze = handleUnfreeze

function handleDecommission(record: any) {
  if (!canDecommission.value) {
    message.warning('缺少租户下线权限')
    return
  }
  const commandContext = directoryContext.value
  const current = () => !disposed && commandContext === directoryContext.value && canDecommission.value
  Modal.confirm({
    title: '确认下线',
    content: `确定要下线租户 ${record.name} 吗？下线后将停用租户，且不再允许恢复为运行态。`,
    okText: '确认',
    cancelText: '取消',
    okButtonProps: { danger: true },
    onOk: () => {
      if (!current()) return Promise.reject(new Error('授权上下文已变化，请重新确认'))
      return decommissionTenant(record.id)
        .then(() => {
          if (!current()) return
          message.success('下线成功')
          loadData()
        })
        .catch((error: any) => {
          if (!current()) return Promise.reject(error)
          message.error('下线失败: ' + (error?.message || '未知错误'))
          return Promise.reject(error)
        })
    },
  })
}
const throttledDecommission = handleDecommission

const createWizardVisible = ref(false)
const createWizardSessionKey = ref(0)
const editDrawerVisible = ref(false)
const editLoading = ref(false)
const currentTenant = ref<any | null>(null)
let editContext = ''
let editGeneration = 0
let editSubmitting = false
const detailVisible = ref(false)
const detailLoading = ref(false)
const detailTenant = ref<any | null>(null)

function handleCreate() {
  if (!canCreate.value) {
    message.warning('缺少租户创建权限')
    return
  }
  createWizardSessionKey.value += 1
  createWizardVisible.value = true
}
const throttledCreate = handleCreate

async function handleEdit(record: any) {
  if (!canEdit.value) {
    message.warning('缺少租户编辑权限')
    return
  }
  editContext = directoryContext.value
  const generation = ++editGeneration
  const context = editContext
  const current = () => !disposed && generation === editGeneration && context === directoryContext.value && editDrawerVisible.value && canEdit.value
  currentTenant.value = null
  editDrawerVisible.value = true
  editLoading.value = true
  try {
    const detail = await getTenantForEdit(record.id)
    if (!current()) return
    if (String(detail.id) !== String(record.id) || !/^(0|[1-9][0-9]{0,18})$/.test(String(detail.profileRevision ?? ''))) throw new Error('租户编辑资料不匹配')
    currentTenant.value = detail
  } catch {
    if (current()) { handleEditDrawerClose(); message.warning('无法读取当前租户编辑资料') }
  } finally { if (generation === editGeneration) editLoading.value = false }
}
const throttledEdit = handleEdit

function handleCreateWizardClose() {
  createWizardVisible.value = false
  createWizardSessionKey.value += 1
}

async function handleCreateWizardCompleted() {
  await loadData()
}

function handleEditDrawerClose() {
  editGeneration++
  editDrawerVisible.value = false
  editLoading.value = false
  currentTenant.value = null
}

async function handleViewDetail(record: any) {
  if (!canView.value) return
  const generation = ++detailGeneration
  const context = directoryContext.value
  const current = () => !disposed && generation === detailGeneration && context === directoryContext.value
  if (isPlatformTenantListRoute.value) {
    await router.push(`/platform/tenants/${record.id}`)
    return
  }
  detailVisible.value = true
  detailLoading.value = true
  try {
    const detail = await getTenantById(record.id)
    if (current()) detailTenant.value = detail
  } catch {
    if (current()) { detailTenant.value = null; detailVisible.value = false; message.warning('无法读取当前租户详情') }
  } finally {
    if (current()) detailLoading.value = false
  }
}
const throttledViewDetail = handleViewDetail

function handleDetailClose() {
  detailGeneration++
  detailVisible.value = false
  detailTenant.value = null
}

async function handleEditSubmit(formData: any) {
  const target = currentTenant.value
  const generation = editGeneration
  const current = () => !disposed && generation === editGeneration && editContext === directoryContext.value && editDrawerVisible.value && canEdit.value
  if (!current() || !target || editSubmitting || String(formData.id) !== String(target.id)) return
  const revision = String(target.profileRevision ?? '')
  if (!/^(0|[1-9][0-9]{0,18})$/.test(revision)) { message.warning('请刷新租户资料后重新编辑'); return }
  const { code, name, domain, enabled, planCode, expiresAt, contactName, contactEmail, contactPhone, remark } = formData
  const changes = { code, name, domain, enabled, planCode, expiresAt, contactName, contactEmail, contactPhone, remark,
    maxUsers: formData.maxUsers ?? null, maxStorageGb: formData.maxStorageGb ?? null }
  editSubmitting = true
  try {
    await updateTenant(target.id, revision, changes)
    if (!current()) return
    message.success('更新成功')
    handleEditDrawerClose()
    await loadData()
  } catch (error: any) {
    if (current()) message.error('保存失败: ' + (error?.message || '未知错误'))
  } finally { editSubmitting = false }
}

function lifecycleStatusLabel(status: string | null | undefined): string {
  switch (status) {
    case 'FROZEN':
      return '已冻结'
    case 'DECOMMISSIONED':
      return '已下线'
    case 'ACTIVE':
    default:
      return '运行中'
  }
}

function lifecycleStatusColor(status: string | null | undefined): string {
  switch (status) {
    case 'FROZEN':
      return 'orange'
    case 'DECOMMISSIONED':
      return 'red'
    case 'ACTIVE':
    default:
      return 'green'
  }
}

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
  } catch {
    return '-'
  }
}

function onCustomRow(record: any) {
  if (!canDelete.value) {
    return {}
  }
  return {
    onClick: (event: MouseEvent) => {
      if ((event.target as HTMLElement).closest('.ant-checkbox-wrapper')) return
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

function getRowClassName(record: any) {
  if (selectedRowKeys.value.includes(String(record.id))) {
    return 'checkbox-selected-row'
  }
  return ''
}

onMounted(() => {
  updateTableBodyHeight()
  window.addEventListener('resize', updateTableBodyHeight)
})

onBeforeUnmount(() => {
  disposed = true; listGeneration++; detailGeneration++
  window.removeEventListener('resize', updateTableBodyHeight)
})

watch(() => pagination.value.pageSize, () => {
  updateTableBodyHeight()
})

watch(directoryContext, () => {
  listGeneration++; detailGeneration++
  {
    tableData.value = []
    selectedRowKeys.value = []
    pagination.value.total = 0
    createWizardVisible.value = false
    createWizardSessionKey.value += 1
    editDrawerVisible.value = false
    currentTenant.value = null
    detailVisible.value = false
    detailTenant.value = null
    actionProjection.clear()
  }
  if (canRead.value) void loadData()
}, { immediate: true, flush: 'sync' })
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

.platform-guard-card {
  margin: 24px;
  padding: 24px;
  border: 1px solid #f0f0f0;
  border-radius: 12px;
  background: linear-gradient(135deg, #fffaf0 0%, #fff 100%);
}

.platform-guard-kicker {
  color: var(--color-warning-text, #874d00);
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.08em;
  text-transform: uppercase;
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

.table-title {
  font-size: 16px;
  font-weight: 600;
}

.table-actions {
  display: flex;
  align-items: center;
  gap: 8px;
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

.pagination-container {
  position: sticky;
  bottom: 0;
  z-index: 2;
  padding: 12px 24px;
  border-top: 1px solid #f0f0f0;
  display: flex;
  justify-content: flex-end;
  background: #fff;
}

:deep(.ant-table-tbody > tr > td) {
  white-space: nowrap;
}

.toolbar-btn {
  margin-right: 8px;
}

.action-icon {
  cursor: pointer;
  font-size: 16px;
  margin-left: 8px;
}

.batch-actions {
  display: flex;
  align-items: center;
}

.action-buttons {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.checkbox-selected-row td {
  background-color: #e6f7ff !important;
}

.tenant-detail-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 16px 24px;
}

.tenant-detail-item {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.tenant-detail-item.full {
  grid-column: 1 / -1;
}

.tenant-detail-item .label {
  color: var(--color-text-secondary, #595959);
  font-size: 12px;
}

.detail-loading,
.detail-empty {
  color: var(--color-text-secondary, #595959);
}
</style>
