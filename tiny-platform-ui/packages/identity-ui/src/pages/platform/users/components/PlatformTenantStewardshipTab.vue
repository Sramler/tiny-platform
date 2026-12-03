<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { usePlatformUserPresentation } from '../usePlatformUserPresentation'
import TenantMemberCommandDialog from '../../../user/TenantMemberCommandDialog.vue'
import { useRoute, useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import {
  CloseOutlined,
  ColumnHeightOutlined,
  CopyOutlined,
  EyeOutlined,
  HolderOutlined,
  PoweroffOutlined,
  ReloadOutlined,
  SettingOutlined,
} from '@ant-design/icons-vue'
import VueDraggable from 'vuedraggable'
import TenantUserManagementWorkspace from '../../../user/TenantUserManagementWorkspace.vue'
import { scopedUserSort } from '../../../../api/scopedUserList'
import { membershipStatusLabel } from '../../../../api/tenantMembership'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import {
  getPlatformTenantUserDetail,
  listPlatformTenantUsers,
  joinPlatformTenantMember,
  removePlatformTenantMember,
  type PlatformTenantUserDetail,
  type PlatformTenantUserListItem,
} from '@tiny-platform/identity-ui/api/platform-tenant-user'
import { getTenantById, tenantList, type Tenant } from '@tiny-platform/tenant-ui/api/tenant'
import { usePlatformScope } from '@tiny-platform/ui-infrastructure/composables/usePlatformScope'
import {
  buildPlatformUserRouteQuery,
  buildPlatformUserTabPath,
  resolvePlatformUserTabFromPath,
} from '@tiny-platform/ui-infrastructure/utils/platformRuntime'

type TableDensity = 'default' | 'middle' | 'small'
type ColumnAlign = 'left' | 'center' | 'right'
type FixedSide = 'left' | 'right'
type TenantUserColumnKey = keyof PlatformTenantUserListItem | 'action'

type TableColumnConfig<T extends string> = {
  title: string
  dataIndex: T
  sorter?: boolean
  width?: number
  minWidth?: number
  maxWidth?: number
  resizable?: boolean
  fixed?: FixedSide
  align?: ColumnAlign
}

const TENANT_USER_INITIAL_COLUMNS: Array<TableColumnConfig<TenantUserColumnKey>> = [
  { title: '用户 ID', dataIndex: 'id', sorter: true, width: 150 },
  { title: '用户名', dataIndex: 'username', sorter: true, width: 180 },
  { title: '用户编码', dataIndex: 'userCode', sorter: true, width: 160 },
  { title: '显示名称', dataIndex: 'displayName', sorter: true, width: 160 },
  { title: '成员资格', dataIndex: 'membershipStatus', width: 120 },
  { title: '当前有效', dataIndex: 'effectiveActive', width: 120 },
  { title: '操作', dataIndex: 'action', width: 120, fixed: 'right', align: 'center' },
]

const { user, fetchWithAuth } = useAuth()
const { isPlatformScope } = usePlatformScope()
const route = useRoute()
const router = useRouter()

const tenantEntries = ref<Tenant[]>([])
const tenantLoading = ref(false)
const tenantNextPage = ref(0)
const tenantHasMore = ref(false)
let tenantEntryGeneration = 0
const tenantDirectoryContext = computed(() => JSON.stringify(user.value))
const tenantUserLoading = ref(false)
const tenantUserDetailLoading = ref(false)
const cellCopyEnabled = ref(false)
const showSortTooltip = ref(true)
const tenantUserDetailVisible = ref(false)
const activeTenantUserDetail = ref<PlatformTenantUserDetail | null>(null)
const selectedStewardshipTenant = ref<Tenant | null>(null)
const tenantUserQuery = ref({
  username: '',
  displayName: '',
})
const listSort = ref<ReturnType<typeof scopedUserSort>>({})
const tenantUserPagination = ref({
  current: 1,
  pageSize: 10,
  showSizeChanger: true,
  pageSizeOptions: ['10', '20', '30', '40', '50'],
  total: 0,
  showTotal: (total: number) => `共 ${total} 条`,
})
const tenantUserTableData = ref<PlatformTenantUserListItem[]>([])
const selectedRowKeys = ref<Array<string | number>>([])
const tableDensity = ref<TableDensity>('default')
const draggableColumns = ref<TableColumnConfig<TenantUserColumnKey>[]>([...TENANT_USER_INITIAL_COLUMNS])
const visibleColumns = ref<TenantUserColumnKey[]>(TENANT_USER_INITIAL_COLUMNS.map((item) => item.dataIndex))
const zebraStripeEnabled = ref(true)

function normalizeTenantRecord(tenant: Tenant | Record<string, any>): Tenant {
  return {
    id: Number(tenant.id),
    code: typeof tenant.code === 'string' ? tenant.code : '',
    name: typeof tenant.name === 'string' ? tenant.name : '',
    domain: typeof tenant.domain === 'string' ? tenant.domain : undefined,
    enabled: typeof tenant.enabled === 'boolean' ? tenant.enabled : undefined,
    lifecycleStatus: typeof tenant.lifecycleStatus === 'string' ? tenant.lifecycleStatus : undefined,
  }
}

const presentation = usePlatformUserPresentation()
const canReadTenants = computed(() => presentation.visible('tenant-list'))
const canReadTenantUsers = computed(() => canReadTenants.value
  && ['tenant-list-query', 'platform-tenant-membership-join', 'platform-tenant-membership-remove'].some(presentation.visible))
const canAccessTenantStewardship = computed(() =>
  isPlatformScope.value && canReadTenants.value && canReadTenantUsers.value,
)

const memberCommand = ref<{ tenantId: string; tenantLabel: string; context: string; member?: PlatformTenantUserListItem } | null>(null)
const memberAccountId = ref('')
const memberCommandError = ref('')
const memberCommandPending = ref(false)
const canJoinMember = computed(() => canAccessTenantStewardship.value && presentation.visible('platform-tenant-membership-join'))
const canRemoveMember = computed(() => canAccessTenantStewardship.value && presentation.visible('platform-tenant-membership-remove'))
const actorId = computed(() => String(user.value?.userId ?? user.value?.id ?? ''))

function canRemoveRecord(member: PlatformTenantUserListItem) {
  return canRemoveMember.value && String(member.id) !== actorId.value && member.membershipStatus === 'ACTIVE'
    && !!member.membershipId && member.membershipRevision != null
}

function prepareMemberCommand(member?: PlatformTenantUserListItem) {
  const tenant = selectedStewardshipTenant.value
  if (!tenant || memberCommandPending.value || !(member ? canRemoveRecord(member) : canJoinMember.value)) return
  memberAccountId.value = ''
  memberCommandError.value = ''
  const tenantName = tenant.name || tenant.code
  memberCommand.value = { tenantId: String(tenant.id), tenantLabel: tenantName ? `${tenantName}（租户 ID ${tenant.id}）` : `租户 ID ${tenant.id}`,
    context: stewardshipContext.value, member: member ? { ...member } : undefined }
}

async function submitMemberCommand() {
  const command = memberCommand.value
  if (!command || memberCommandPending.value || command.context !== stewardshipContext.value
    || !(command.member ? canRemoveRecord(command.member) : canJoinMember.value)) return
  if (!command.member && memberAccountId.value.trim() === actorId.value) {
    memberCommandError.value = '不能变更自己的成员资格'
    return
  }
  const current = () => !disposed && memberCommand.value === command && stewardshipContext.value === command.context
  memberCommandPending.value = true
  memberCommandError.value = ''
  try {
    const result = command.member
      ? await removePlatformTenantMember(command.tenantId, command.member.membershipId!, command.member.membershipRevision!)
      : await joinPlatformTenantMember(command.tenantId, memberAccountId.value.trim())
    if (!current()) return
    if (result.tenantId !== command.tenantId) throw new Error('成员上下文已变化，请刷新后核对')
    memberCommand.value = null
    await loadStewardshipUsers()
  } catch (failure) {
    if (current()) memberCommandError.value = failure instanceof Error ? failure.message : '代管成员操作失败'
  } finally {
    memberCommandPending.value = false
  }
}

const tenantSelectOptions = computed(() => {
  const mergedTenants = new Map<number, Tenant>()
  if (selectedStewardshipTenant.value?.id) {
    mergedTenants.set(selectedStewardshipTenant.value.id, normalizeTenantRecord(selectedStewardshipTenant.value))
  }
  tenantEntries.value.forEach((tenant) => {
    const normalized = normalizeTenantRecord(tenant)
    if (normalized.id > 0) {
      mergedTenants.set(normalized.id, normalized)
    }
  })
  return Array.from(mergedTenants.values()).map((tenant) => ({
    value: tenant.id,
    label: tenant.code ? `${tenant.name || `租户 ${tenant.id}`} (${tenant.code})` : tenant.name || `租户 ${tenant.id}`,
  }))
})

const selectedStewardshipTenantId = computed<number | undefined>({
  get: () => selectedStewardshipTenant.value?.id,
  set: (value) => {
    void handleStewardshipTenantChange(value)
  },
})

const columnOptions = TENANT_USER_INITIAL_COLUMNS.map((column) => ({
  key: column.dataIndex,
  label: column.title,
}))

const columns = computed(() => {
  const filtered = draggableColumns.value.filter((column) => visibleColumns.value.includes(column.dataIndex))
  return [
    {
      title: '序号',
      dataIndex: 'index',
      width: 80,
      align: 'center' as const,
      fixed: 'left' as const,
      resizable: false,
    },
    ...normalizeColumns(filtered),
  ]
})

const workspaceTable = computed(() => ({
  columns: columns.value,
  size: tableDensity.value === 'default' ? undefined : tableDensity.value,
  rowSelection: rowSelection.value,
  customRow: onCustomRow,
  rowClassName: getRowClassName,
  showSorterTooltip: showSortTooltip.value,
  onChange: handleTableChange,
  onResizeColumn: handleResizeColumn,
}))

const workspaceGuard = computed(() => {
  if (!canReadTenants.value) return '当前会话缺少 platform:tenant:list，因此无法选择租户。'
  if (!selectedStewardshipTenant.value) return '请选择租户后查看租户侧用户列表。'
  if (!canReadTenantUsers.value) return '当前会话缺少 platform:tenant:user:list，因此无法加载租户用户列表。'
  return undefined
})

function resolveRequestedTab() {
  return resolvePlatformUserTabFromPath(route.path) ?? 'platformUsers'
}

function buildTenantStewardshipReturnPath(tenantId: number) {
  return `${buildPlatformUserTabPath('tenantStewardship')}?tenantId=${tenantId}`
}

function syncTenantStewardshipRoute(tenantId?: number | null) {
  router.replace({
    path: buildPlatformUserTabPath('tenantStewardship'),
    query: buildPlatformUserRouteQuery(
      tenantId
        ? {
            tenantId: String(tenantId),
          }
        : {},
      'tenantStewardship',
    ),
  })
}

async function resolveStewardshipTenant(tenantId: number) {
  const localTenant = tenantEntries.value.find((tenant) => tenant.id === tenantId)
  if (localTenant) {
    return normalizeTenantRecord(localTenant)
  }
  return normalizeTenantRecord(await getTenantById(tenantId))
}

async function restoreTenantStewardshipFromRoute() {
  if (resolveRequestedTab() !== 'tenantStewardship' || !canReadTenants.value) {
    return
  }
  const requestedTenantId = Number(route.query.tenantId)
  if (!Number.isInteger(requestedTenantId) || requestedTenantId <= 0) {
    return
  }
  const selection = tenantSelectionVersion
  try {
    const tenant = await resolveStewardshipTenant(requestedTenantId)
    if (disposed || selection !== tenantSelectionVersion || tenant.id !== requestedTenantId) return
    selectedStewardshipTenant.value = tenant
    tenantUserPagination.value.current = 1
    await loadStewardshipUsers()
  } catch (error: any) {
    if (!disposed && selection === tenantSelectionVersion) message.warning(error?.message || '无法恢复租户代管上下文，请重新选择租户')
  }
}

function getApiBaseUrl() {
  const apiBaseUrl = import.meta.env.VITE_API_BASE_URL || ''
  return apiBaseUrl.endsWith('/') ? apiBaseUrl.slice(0, -1) : apiBaseUrl
}

async function extractResponseMessage(response: Response, fallback: string) {
  try {
    const data = await response.json()
    if (typeof data?.message === 'string' && data.message.trim()) {
      return data.message
    }
    if (typeof data?.detail === 'string' && data.detail.trim()) {
      return data.detail
    }
    if (typeof data?.error === 'string' && data.error.trim()) {
      return data.error
    }
  } catch {
    // ignore non-json responses
  }
  return fallback
}

function normalizeColumns<T extends string>(columnDefs: Array<TableColumnConfig<T>>) {
  return columnDefs.map((column) => ({
    ...column,
    width: Number(column.width) > 0 ? Number(column.width) : 160,
    minWidth: Number(column.minWidth) > 0 ? Number(column.minWidth) : 100,
    maxWidth: Number(column.maxWidth) > 0 ? Number(column.maxWidth) : 640,
    resizable: column.resizable ?? column.dataIndex !== 'action',
  }))
}

function updateVisibleColumns<T extends string>(current: T[], key: T, checked: boolean, fallbackMessage: string) {
  if (checked) {
    return current.includes(key) ? current : [...current, key]
  }
  if (current.length <= 1) {
    message.warning(fallbackMessage)
    return current
  }
  return current.filter((item) => item !== key)
}

function handleColumnChange(columnKey: TenantUserColumnKey, checked: boolean) {
  visibleColumns.value = updateVisibleColumns(visibleColumns.value, columnKey, checked, '租户用户列表至少保留一列')
}

function handleCheckAllChange(event: any) {
  if (event?.target?.checked) {
    visibleColumns.value = draggableColumns.value.map((column) => column.dataIndex)
    return
  }
  visibleColumns.value = [TENANT_USER_INITIAL_COLUMNS[0]?.dataIndex ?? 'id']
}

function resetColumnOrder() {
  draggableColumns.value = [...TENANT_USER_INITIAL_COLUMNS]
  visibleColumns.value = TENANT_USER_INITIAL_COLUMNS.map((column) => column.dataIndex)
}

function onDragEnd() {
  // v-model on VueDraggable keeps order in sync.
}

function handleResizeColumn(width: number, column: { dataIndex?: unknown }) {
  const dataIndex = typeof column?.dataIndex === 'string' ? column.dataIndex : undefined
  if (!dataIndex) {
    return
  }
  const normalizedWidth = Math.max(100, Math.min(Number(width) || 160, 800))
  draggableColumns.value = draggableColumns.value.map((item) =>
    item.dataIndex === dataIndex ? { ...item, width: normalizedWidth } : item,
  )
}

function handleDensityMenuClick({ key }: { key: string | number }) {
  const nextKey = String(key)
  if (nextKey === 'default' || nextKey === 'middle' || nextKey === 'small') {
    tableDensity.value = nextKey as TableDensity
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
      return
    }
  } catch {
    // ignore fallback errors
  }
  message.error('复制失败，请手动复制')
}

function handleCellCopy(value: unknown, columnTitle: string) {
  if (!cellCopyEnabled.value) {
    return
  }
  const textToCopy = value !== null && value !== undefined ? String(value) : ''
  if (!textToCopy.trim()) {
    message.warning('单元格内容为空，无法复制')
    return
  }
  if (navigator.clipboard && navigator.clipboard.writeText) {
    navigator.clipboard
      .writeText(textToCopy)
      .then(() => message.success(`已复制 ${columnTitle || '单元格'}：${textToCopy}`))
      .catch(() => fallbackCopy(textToCopy, columnTitle))
    return
  }
  fallbackCopy(textToCopy, columnTitle)
}

const rowSelection = computed(() => ({
  selectedRowKeys: selectedRowKeys.value,
  onChange: (keys: Array<string | number>) => {
    selectedRowKeys.value = [...keys]
  },
  checkStrictly: false,
  preserveSelectedRowKeys: true,
  fixed: true,
}))

function getRowClassName(record: PlatformTenantUserListItem, index: number) {
  if (selectedRowKeys.value.some((selectedKey) => String(selectedKey) === String(record.id))) {
    return 'checkbox-selected-row'
  }
  if (!zebraStripeEnabled.value) {
    return ''
  }
  return index % 2 === 0 ? 'table-row-even' : 'table-row-odd'
}

function toggleSingleRowSelection(rowId: string | number) {
  const isSelected = selectedRowKeys.value.some((selectedKey) => String(selectedKey) === String(rowId))
  if (isSelected && selectedRowKeys.value.length === 1) {
    selectedRowKeys.value = []
    return
  }
  selectedRowKeys.value = [rowId]
}

function onCustomRow(record: PlatformTenantUserListItem) {
  return {
    onClick: (event: MouseEvent) => {
      if ((event.target as HTMLElement).closest('.ant-checkbox-wrapper')) {
        return
      }
      toggleSingleRowSelection(record.id)
    },
  }
}

function clearSelection() {
  selectedRowKeys.value = []
}

async function loadTenantEntries(append = false) {
  if (append && (tenantLoading.value || !tenantHasMore.value || tenantNextPage.value > 100)) return
  const generation = ++tenantEntryGeneration
  const context = tenantDirectoryContext.value
  const current = () => !disposed && generation === tenantEntryGeneration && context === tenantDirectoryContext.value
  const page = append ? tenantNextPage.value : 0
  if (!append) { tenantEntries.value = []; tenantNextPage.value = 0; tenantHasMore.value = false }
  if (!isPlatformScope.value || !canReadTenants.value) {
    tenantEntries.value = []
    return
  }
  tenantLoading.value = true
  try {
    const result = await tenantList({
      page,
      size: 100,
    })
    if (!current()) return
    const entries = Array.isArray(result.content) ? result.content.map((tenant) => normalizeTenantRecord(tenant)) : []
    tenantEntries.value = append ? [...tenantEntries.value, ...entries] : entries
    tenantNextPage.value = page + 1
    tenantHasMore.value = entries.length === 100 && (result.totalElements == null || (page + 1) * 100 < Number(result.totalElements))
  } catch (error: any) {
    if (current()) message.error(error?.message || '租户列表加载失败')
  } finally {
    if (current()) { tenantLoading.value = false }
  }
}

async function handleStewardshipTenantChange(value?: string | number | null) {
  if (value === undefined || value === null || value === '') {
    clearStewardshipTenant()
    return
  }
  const tenantId = Number(value)
  if (!Number.isInteger(tenantId) || tenantId <= 0) {
    message.warning('请选择有效租户')
    return
  }
  const selection = ++tenantSelectionVersion
  selectedStewardshipTenant.value = null
  try {
    const tenant = await resolveStewardshipTenant(tenantId)
    if (disposed || selection !== tenantSelectionVersion || tenant.id !== tenantId) return
    selectedStewardshipTenant.value = tenant
    tenantUserPagination.value.current = 1
    selectedRowKeys.value = []
    syncTenantStewardshipRoute(tenantId)
    await loadStewardshipUsers()
  } catch (error: any) {
    if (!disposed && selection === tenantSelectionVersion) message.error(error?.message || '加载租户上下文失败')
  }
}

async function refreshTenantStewardshipView() {
  await loadTenantEntries()
  if (selectedStewardshipTenant.value?.id) {
    await loadStewardshipUsers()
  }
}

let tenantSelectionVersion = 0
let listGeneration = 0
let detailGeneration = 0
let disposed = false
const stewardshipContext = computed(() => JSON.stringify([user.value, selectedStewardshipTenant.value?.id, isPlatformScope.value]))
const canViewTenantUser = computed(() => isPlatformScope.value && presentation.visible('tenant-view'))

async function loadStewardshipUsers() {
  const tenantId = selectedStewardshipTenant.value?.id
  if (!tenantId || tenantId <= 0 || !canAccessTenantStewardship.value) {
    tenantUserTableData.value = []
    tenantUserPagination.value.total = 0
    return
  }
  const generation = ++listGeneration
  const context = stewardshipContext.value
  const current = () => !disposed && generation === listGeneration && context === stewardshipContext.value
  tenantUserLoading.value = true
  try {
    const result = await listPlatformTenantUsers({
      tenantId,
      current: tenantUserPagination.value.current,
      pageSize: tenantUserPagination.value.pageSize,
      username: tenantUserQuery.value.username.trim() || undefined,
      displayName: tenantUserQuery.value.displayName.trim() || undefined,
      ...listSort.value,
    })
    if (!current()) return
    tenantUserTableData.value = result.records
    tenantUserPagination.value.total = result.total
  } catch (error: any) {
    if (current()) message.error(error?.message || '租户代管用户列表加载失败')
  } finally {
    if (current()) { tenantUserLoading.value = false }
  }
}

function handleTenantUserSearch() {
  if (!selectedStewardshipTenant.value?.id) {
    message.warning('请先选择租户')
    return
  }
  tenantUserPagination.value.current = 1
  selectedRowKeys.value = []
  void loadStewardshipUsers()
}

function clearStewardshipTenant(options?: { resetFilters?: boolean }) {
  tenantSelectionVersion++
  selectedStewardshipTenant.value = null
  tenantUserTableData.value = []
  tenantUserPagination.value.total = 0
  selectedRowKeys.value = []
  tenantUserPagination.value.current = 1
  if (options?.resetFilters) {
    tenantUserQuery.value = {
      username: '',
      displayName: '',
    }
  }
  syncTenantStewardshipRoute()
}

function handleTenantUserReset() {
  clearStewardshipTenant({ resetFilters: true })
}

function handleTenantUserPageChange(page: number, pageSize: number) {
  tenantUserPagination.value.current = page
  tenantUserPagination.value.pageSize = pageSize
  selectedRowKeys.value = []
  void loadStewardshipUsers()
}

function handleTableChange(_pagination: unknown, _filters: unknown, sorter: Parameters<typeof scopedUserSort>[0]) {
  listSort.value = scopedUserSort(sorter)
  tenantUserPagination.value.current = 1
  selectedRowKeys.value = []
  void loadStewardshipUsers()
}

async function openTenantDetail(tenantRecord: Tenant | Record<string, any>) {
  if (!presentation.visible('tenant-directory-view')) return
  const tenant = normalizeTenantRecord(tenantRecord)
  if (!tenant.id || tenant.id <= 0) {
    message.warning('缺少有效租户 ID，暂无法进入平台详情')
    return
  }
  try {
    const response = await fetchWithAuth(`${getApiBaseUrl()}/sys/tenants/${tenant.id}`, {
      method: 'GET',
      headers: {
        Accept: 'application/json',
      },
    })
    if (!response.ok) {
      const fallback =
        response.status === 403 ? '当前会话暂不可查看该租户的平台详情' : '加载租户详情前置校验失败'
      message.warning(await extractResponseMessage(response, fallback))
      return
    }
    router.push({
      path: `/platform/tenants/${tenant.id}`,
      query: {
        from: buildTenantStewardshipReturnPath(tenant.id),
      },
    })
  } catch (error: any) {
    message.error(error?.message || '进入平台租户详情失败')
  }
}

async function showTenantUserDetail(record: PlatformTenantUserListItem | Record<string, any>) {
  const tenantId = selectedStewardshipTenant.value?.id
  const userId = String(record?.id ?? '')
  if (!tenantId || !/^[1-9][0-9]*$/.test(userId)) {
    message.warning('缺少租户或用户上下文，暂无法查看详情')
    return
  }
  if (!canViewTenantUser.value) return
  const generation = ++detailGeneration
  const context = stewardshipContext.value
  const current = () => !disposed && generation === detailGeneration && context === stewardshipContext.value
  tenantUserDetailVisible.value = true
  tenantUserDetailLoading.value = true
  activeTenantUserDetail.value = null
  try {
    const detail = await getPlatformTenantUserDetail(tenantId, userId)
    if (current()) activeTenantUserDetail.value = detail
  } catch (error: any) {
    if (current()) { tenantUserDetailVisible.value = false; message.error(error?.message || '租户用户详情加载失败') }
  } finally {
    if (current()) tenantUserDetailLoading.value = false
  }
}

watch(canViewTenantUser, allowed => {
  if (!allowed) { detailGeneration++; activeTenantUserDetail.value = null; tenantUserDetailVisible.value = false }
})

onMounted(() => {
  const selection = tenantSelectionVersion
  void loadTenantEntries().then(() => {
    if (!disposed && selection === tenantSelectionVersion) return restoreTenantStewardshipFromRoute()
  })
})

onBeforeUnmount(() => {
  disposed = true; listGeneration++; detailGeneration++
})

watch(stewardshipContext, () => {
  memberCommand.value = null
  memberAccountId.value = ''
  memberCommandError.value = ''
  listGeneration++; detailGeneration++
  tenantUserTableData.value = []; tenantUserPagination.value.total = 0
  activeTenantUserDetail.value = null; tenantUserDetailVisible.value = false
  tenantUserDetailLoading.value = false; tenantUserLoading.value = false
  selectedRowKeys.value = []
}, { flush: 'sync' })

watch([tenantDirectoryContext, canReadTenants], () => {
  tenantSelectionVersion++
  selectedStewardshipTenant.value = null
  void loadTenantEntries()
}, { flush: 'sync' })

watch([canJoinMember, canRemoveMember], ([canJoin, canRemove]) => {
  const command = memberCommand.value
  if (command && !(command.member ? canRemove : canJoin)) {
    memberCommand.value = null
    memberAccountId.value = ''
    memberCommandError.value = ''
  }
}, { flush: 'sync' })

defineExpose({
  handleStewardshipTenantChange,
  clearStewardshipTenant,
  showTenantUserDetail,
  openTenantDetail,
  tenantSelectOptions,
  selectedStewardshipTenant,
  columnOptions,
  loadTenantEntries,
})
</script>

<template>
  <div class="tab-workspace">
    <TenantUserManagementWorkspace
      v-model:username="tenantUserQuery.username" v-model:name-filter="tenantUserQuery.displayName"
      title="租户侧用户列表" name-label="显示名称" name-placeholder="请输入显示名称" empty-text="当前租户下暂无匹配的用户记录。"
      :rows="tenantUserTableData" :table="workspaceTable" :pagination="tenantUserPagination"
      :loading="tenantUserLoading" :cell-copy="cellCopyEnabled" :can-search="canReadTenantUsers" :guard="workspaceGuard"
      @search="handleTenantUserSearch" @reset="handleTenantUserReset" @copy="handleCellCopy"
      @page-change="handleTenantUserPageChange" @page-size-change="handleTenantUserPageChange">
      <template #scopeFilter>
        <a-form-item label="目标租户">
          <a-select
            v-model:value="selectedStewardshipTenantId"
            allow-clear
            show-search
            option-filter-prop="label"
            style="width: 320px"
            placeholder="请选择租户"
            :options="tenantSelectOptions"
            :loading="tenantLoading"
          />
          <a-button v-if="tenantHasMore && tenantNextPage <= 100" :loading="tenantLoading" @click="loadTenantEntries(true)">加载更多租户</a-button>
          <span v-if="tenantHasMore && tenantNextPage > 100">已达租户目录浏览上限</span>
        </a-form-item>
      </template>
      <template #toolbar>
        <a-button v-if="selectedStewardshipTenant && canJoinMember" type="primary"
          :disabled="memberCommandPending" @click="prepareMemberCommand()">添加已有账号</a-button>
        <div v-if="selectedRowKeys.length > 0" class="batch-actions">
          <a-button @click="clearSelection" class="toolbar-btn">
            <template #icon>
              <CloseOutlined />
            </template>
            取消选择
          </a-button>
        </div>
        <a-button v-if="selectedStewardshipTenant && presentation.visible('tenant-directory-view')" @click="openTenantDetail(selectedStewardshipTenant)">
          平台详情
        </a-button>
        <a-button v-if="selectedStewardshipTenant" @click="() => clearStewardshipTenant()">清空租户</a-button>
        <a-tooltip title="刷新">
          <span class="action-icon" @click="refreshTenantStewardshipView">
            <ReloadOutlined :spin="tenantLoading || tenantUserLoading" />
          </span>
        </a-tooltip>
        <a-tooltip :title="showSortTooltip ? '关闭排序提示' : '开启排序提示'">
          <PoweroffOutlined :class="['action-icon', { active: showSortTooltip }]" @click="showSortTooltip = !showSortTooltip" />
        </a-tooltip>
        <a-tooltip :title="cellCopyEnabled ? '关闭单元格复制' : '开启单元格复制'">
          <CopyOutlined :class="['action-icon', { active: cellCopyEnabled }]" @click="cellCopyEnabled = !cellCopyEnabled" />
        </a-tooltip>
        <a-dropdown placement="bottomRight" trigger="click">
          <a-tooltip title="表格密度">
            <ColumnHeightOutlined class="action-icon" />
          </a-tooltip>
          <template #overlay>
            <a-menu @click="handleDensityMenuClick" :selected-keys="[tableDensity]">
              <a-menu-item key="default">默认</a-menu-item>
              <a-menu-item key="middle">中等</a-menu-item>
              <a-menu-item key="small">紧凑</a-menu-item>
            </a-menu>
          </template>
        </a-dropdown>
        <a-popover placement="bottomRight" trigger="click" :destroyTooltipOnHide="false">
          <template #content>
            <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 8px;">
              <div style="display: flex; align-items: center;">
                <a-checkbox
                  :checked="visibleColumns.length === draggableColumns.length"
                  :indeterminate="visibleColumns.length > 0 && visibleColumns.length < draggableColumns.length"
                  @change="(e: any) => handleCheckAllChange(e)"
                />
                <span style="font-weight: bold; margin-left: 8px;">列展示/排序</span>
              </div>
              <span style="font-weight: bold; color: var(--color-link, #0958d9); cursor: pointer;" @click="resetColumnOrder">重置</span>
            </div>
            <VueDraggable
              v-model="draggableColumns"
              :item-key="(item: any) => item?.dataIndex || `tenant_col_${Math.random()}`"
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
                    :checked="visibleColumns.includes(col.dataIndex)"
                    @change="(e: any) => handleColumnChange(col.dataIndex, e.target.checked)"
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
      </template>
      <template #actions="{ record }">
        <a-button v-if="canViewTenantUser" type="link" size="small" class="action-btn" @click.stop="showTenantUserDetail(record)">
          <template #icon>
            <EyeOutlined />
          </template>
          详情
        </a-button>
        <a-button v-if="canRemoveRecord(record)"
          danger type="link" size="small" :disabled="memberCommandPending" @click.stop="prepareMemberCommand(record)">移出</a-button>
      </template>
    </TenantUserManagementWorkspace>

    <TenantMemberCommandDialog v-if="memberCommand" :operation="memberCommand.member ? 'remove' : 'join'"
      :tenant-label="memberCommand.tenantLabel" v-model:account-id="memberAccountId"
      :member-labels="memberCommand.member ? [memberCommand.member.username + '（账号 ID ' + memberCommand.member.id + '）'] : []"
      :pending="memberCommandPending" :error="memberCommandError"
      @confirm="submitMemberCommand" @cancel="!memberCommandPending && (memberCommand = null)" />
    <a-drawer
      v-model:open="tenantUserDetailVisible"
      title="租户用户详情"
      width="42%"
      :get-container="false"
      :style="{ position: 'absolute' }"
    >
      <div class="drawer-body">
        <div class="drawer-intro">
          <div class="drawer-kicker">Tenant Stewardship</div>
          <p>当前详情由平台桥接接口返回，只读取目标租户用户信息，不切换当前会话的 active scope。</p>
        </div>
        <a-spin :spinning="tenantUserDetailLoading">
          <template v-if="activeTenantUserDetail">
            <section class="drawer-section">
              <div class="drawer-section-header"><h4>租户用户身份</h4></div>
              <div class="detail-grid">
                <div class="detail-field"><span class="detail-label">用户 ID</span><span class="detail-value">{{ activeTenantUserDetail.id }}</span></div>
                <div class="detail-field"><span class="detail-label">用户名</span><span class="detail-value">{{ activeTenantUserDetail.username }}</span></div>
                <div class="detail-field"><span class="detail-label">用户编码</span><span class="detail-value">{{ activeTenantUserDetail.userCode || '—' }}</span></div>
                <div class="detail-field"><span class="detail-label">显示名称</span><span class="detail-value">{{ activeTenantUserDetail.displayName || '—' }}</span></div>
                <div class="detail-field"><span class="detail-label">成员资格</span><span class="detail-value">{{ membershipStatusLabel(activeTenantUserDetail.membershipStatus) }}</span></div>
                <div class="detail-field"><span class="detail-label">当前有效</span><span class="detail-value">{{ activeTenantUserDetail.effectiveActive === true ? '是' : activeTenantUserDetail.effectiveActive === false ? '否' : '—' }}</span></div>
              </div>
            </section>
          </template>
        </a-spin>
      </div>
    </a-drawer>
  </div>
</template>

<style scoped>
.tab-workspace {
  display: flex;
  flex: 1;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  background: transparent;
}

.batch-actions {
  display: flex;
  align-items: center;
  gap: 8px;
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

.export-group .export-btn[type='primary'] {
  background: #1890ff;
  color: #fff;
  border-color: #1890ff;
}

.export-group .export-btn[type='primary']:hover {
  background: #40a9ff;
  border-color: #40a9ff;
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

:deep(.selection-enabled-table .ant-table-tbody > tr) {
  cursor: pointer;
}

:deep(.ant-table-tbody > tr > td) {
  white-space: nowrap;
}

:deep(.selection-enabled-table .ant-table-tbody > tr > td) {
  transition: background-color 0.2s ease;
}

:deep(.selection-enabled-table .ant-table-tbody > tr:hover > td) {
  background: #f5f9ff;
}

:deep(.selection-enabled-table .ant-table-tbody > tr.checkbox-selected-row > td) {
  background: #e6f4ff !important;
}

:deep(.selection-enabled-table .ant-table-tbody > tr.checkbox-selected-row:hover > td) {
  background: #d4ebff !important;
}

:deep(.selection-enabled-table .ant-table-tbody > tr .ant-checkbox-wrapper) {
  pointer-events: auto;
}

:deep(.selection-enabled-table .ant-table-tbody > tr.table-row-even > td) {
  background: #fafbfc;
}

:deep(.selection-enabled-table .ant-table-tbody > tr.table-row-odd > td) {
  background: #fff;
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

.drawer-body {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.drawer-intro {
  padding: 16px;
  border: 1px solid #e6f4ff;
  border-radius: 12px;
  background: linear-gradient(135deg, #f7fbff 0%, #ffffff 100%);
}

.drawer-kicker {
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.08em;
  text-transform: uppercase;
  color: var(--color-link, #0958d9);
}

.drawer-intro p {
  margin: 8px 0 0;
  color: #595959;
  line-height: 1.7;
}

.drawer-summary {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.drawer-section {
  padding: 16px;
  border: 1px solid #f0f0f0;
  border-radius: 12px;
  background: #fff;
}

.drawer-section-header {
  margin-bottom: 16px;
}

.drawer-section-header h4 {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
  color: #1f1f1f;
}

.drawer-section-header p {
  margin: 6px 0 0;
  color: var(--color-text-secondary, #595959);
  line-height: 1.6;
}

.detail-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.detail-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 12px;
  border-radius: 10px;
  background: #fafafa;
}

.detail-label {
  font-size: 12px;
  color: var(--color-text-secondary, #595959);
}

.detail-value {
  font-size: 14px;
  font-weight: 500;
  color: #1f1f1f;
  line-height: 1.6;
  word-break: break-word;
}

:deep(.ant-table-body) {
  scrollbar-width: none;
  -ms-overflow-style: none;
}

:deep(.ant-table-body::-webkit-scrollbar) {
  display: none;
}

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

:deep(.ant-table-thead > tr > th) {
  white-space: nowrap;
  text-overflow: clip;
  overflow: visible;
}

:deep(.ant-table-cell-resize-handle) {
  cursor: col-resize;
}

@media (max-width: 960px) {
  .detail-grid {
    grid-template-columns: 1fr;
  }
}
</style>
