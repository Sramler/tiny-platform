<script setup lang="ts">
import { useRoleAssignmentReview } from '@tiny-platform/ui-infrastructure/composables/useRoleAssignmentReview'
const assignmentReview = useRoleAssignmentReview()

import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { usePlatformUserPresentation } from '../usePlatformUserPresentation'
import { useRouter } from 'vue-router'
import { message, Modal } from 'ant-design-vue'
import MoreAction from '@tiny-platform/ui-kit/components/MoreAction.vue'
import {
  DeleteOutlined,
  EditOutlined,
  SearchOutlined,
  CloseOutlined,
  ColumnHeightOutlined,
  CopyOutlined,
  EyeOutlined,
  HolderOutlined,
  PlusOutlined,
  PoweroffOutlined,
  ReloadOutlined,
  SettingOutlined,
} from '@ant-design/icons-vue'
import VueDraggable from 'vuedraggable'
import GlobalIdentityDelete from './GlobalIdentityDelete.vue'
import GlobalIdentityEditor from './GlobalIdentityEditor.vue'
import PlatformPasswordReset from './PlatformPasswordReset.vue'
import { provisionPlatformUser, identityContext, requireIdentityContext } from '@tiny-platform/identity-ui/api/nativeIdentity'
import { isOperationVerificationRequired } from '@tiny-platform/ui-infrastructure/utils/operationVerification'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { runtimeAuthorities, runtimeUserId } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import {
  batchDeletePlatformUsers,
  getPlatformUserDetail,
  getPlatformUserRoles,
  listPlatformUsers,
  changePlatformUserRoles,
  precheckPlatformUserRoleChange,
  updatePlatformUserStatus,
  type PlatformUserDetail,
  type PlatformUserListItem,
  type PlatformUserRole,
  type PlatformUserStatus,
} from '@tiny-platform/identity-ui/api/platform-user'
import { listPlatformRoleOptions, type PlatformRoleOption } from '@tiny-platform/access-control-ui/api/platform-role'
import { listPlatformRoleAssignmentRequests } from '@tiny-platform/access-control-ui/api/platform-role-approval'
import { usePageNavigation } from '@tiny-platform/access-control-ui/composables/pageNavigation'
import { useUiActionProjection } from '@tiny-platform/access-control-ui/composables/useUiActionProjection'
import { clearPlatformUserGrantIntent, isExactRoleApprovalId, preparePlatformUserGrantIntent } from '@tiny-platform/access-control-ui/composables/platformUserGrantIntent'
import { usePlatformScope } from '@tiny-platform/ui-infrastructure/composables/usePlatformScope'

type TableDensity = 'default' | 'middle' | 'small'
type ColumnAlign = 'left' | 'center' | 'right'
type FixedSide = 'left' | 'right'
type PlatformUserColumnKey =
  | 'userId'
  | 'username'
  | 'displayName'
  | 'nickname'
  | 'builtin'
  | 'userEnabled'
  | 'platformStatus'
  | 'hasPlatformRoleAssignment'
  | 'updatedAt'
  | 'action'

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

const PLATFORM_USER_INITIAL_COLUMNS: Array<TableColumnConfig<PlatformUserColumnKey>> = [
  { title: '用户 ID', dataIndex: 'userId', sorter: true, width: 120 },
  { title: '用户名', dataIndex: 'username', sorter: true, width: 180 },
  { title: '展示名', dataIndex: 'displayName', sorter: true, width: 180 },
  { title: '昵称', dataIndex: 'nickname', sorter: true, width: 160 },
  { title: '是否内置', dataIndex: 'builtin', width: 110 },
  { title: '是否启用', dataIndex: 'userEnabled', sorter: true, width: 120 },
  { title: '平台档案状态', dataIndex: 'platformStatus', sorter: true, width: 140 },
  { title: '平台角色绑定', dataIndex: 'hasPlatformRoleAssignment', width: 140 },
  { title: '更新时间', dataIndex: 'updatedAt', sorter: true, width: 180 },
  { title: '操作', dataIndex: 'action', width: 160, fixed: 'right', align: 'center' },
]

const { user } = useAuth()
const { isPlatformScope } = usePlatformScope()
const router = useRouter()
const authorities = computed(() => new Set(runtimeAuthorities(user.value)))

const query = ref<{
  keyword: string
  enabled?: boolean
  status?: PlatformUserStatus
}>({
  keyword: '',
  enabled: undefined,
  status: undefined,
})

const tableData = ref<PlatformUserListItem[]>([])
const loading = ref(false)
const detailLoading = ref(false)
const saving = ref(false)
const cellCopyEnabled = ref(false)
const showSortTooltip = ref(true)
let queryGeneration = 0
let detailGeneration = 0
let contextGeneration = 0
const roleReadUnavailable = ref(false)
const identityDeleteTarget = ref<string | null>(null)
const identityDeleteAllowed = computed(() => isPlatformScope.value && presentation.visible('identity-delete'))
const identityEditTarget = ref<{ userId: string; username: string } | null>(null)
const passwordResetTarget = ref<{ userId: string; username: string } | null>(null)
const detailVisible = ref(false)
const createVisible = ref(false)
const activeDetail = ref<(PlatformUserDetail & { roles?: PlatformUserRole[] }) | null>(null)
const platformRoleOptions = ref<PlatformRoleOption[]>([])
const roleEditorVisible = ref(false)
const roleEditorLoading = ref(false)
const roleEditorSaving = ref(false)
const roleEditorUserId = ref<number | null>(null)
const selectedRoleIds = ref<number[]>([])
const initialVisibleRoleIds = ref<number[]>([])
let roleEditorGeneration = 0
const pendingApprovalTotal = ref(0)
const createForm = ref({ username: '', displayName: '', initialPassword: '', confirmPassword: '' })
const createNeedsAuthentication = ref(false)
let createCommandId = crypto.randomUUID()
const pagination = ref({
  current: 1,
  pageSize: 10,
  showSizeChanger: true,
  pageSizeOptions: ['10', '20', '30', '40', '50'],
  total: 0,
  showTotal: (total: number) => `共 ${total} 条`,
})
const selectedRowKeys = ref<Array<string | number>>([])
const tableDensity = ref<TableDensity>('default')
const draggableColumns = ref<TableColumnConfig<PlatformUserColumnKey>[]>([...PLATFORM_USER_INITIAL_COLUMNS])
const visibleColumns = ref<PlatformUserColumnKey[]>(PLATFORM_USER_INITIAL_COLUMNS.map((item) => item.dataIndex))
const zebraStripeEnabled = ref(true)
const queryEnabledValue = computed<string | undefined>({
  get: () => {
    if (query.value.enabled === undefined) {
      return undefined
    }
    return query.value.enabled ? 'true' : 'false'
  },
  set: (value) => {
    if (value === undefined) {
      query.value.enabled = undefined
      return
    }
    query.value.enabled = value === 'true'
  },
})

const tableContentRef = ref<HTMLElement | null>(null)
const paginationRef = ref<HTMLElement | null>(null)
const tableBodyHeight = ref(400)

const presentation = usePlatformUserPresentation()
const canEditIdentity = computed(() => isPlatformScope.value && presentation.visible('identity-edit'))
function openIdentityEditor(record: Record<string, unknown>) {
  if (!canEditIdentity.value || !/^[1-9]\d*$/.test(String(record.userId)) || typeof record.username !== 'string') return
  identityEditTarget.value = { userId: String(record.userId), username: record.username }
}
watch([() => runtimeUserId(user.value), () => user.value?.activeScopeType, () => user.value?.activeTenantId, () => user.value?.activeScopeId, canEditIdentity], () => { identityEditTarget.value = null }, { flush: 'sync' })
const canResetPassword = computed(() => user.value?.activeScopeType === 'PLATFORM' && user.value.activeTenantId == null && user.value.activeScopeId == null && presentation.visible('identity-password-reset') && runtimeAuthorities(user.value).includes('platform:identity:password:read') && runtimeAuthorities(user.value).includes('platform:identity:password:reset'))
function canResetRowPassword(userId: unknown) {
  return canResetPassword.value && String(runtimeUserId(user.value)) !== String(userId)
}
function openPasswordReset(record: Record<string, unknown>) {
  if (!canResetRowPassword(record.userId) || !/^[1-9]\d*$/.test(String(record.userId)) || typeof record.username !== 'string') return
  passwordResetTarget.value = { userId: String(record.userId), username: record.username }
}
const canCreate = computed(() => isPlatformScope.value && presentation.visible('create'))
const canBatchDelete = computed(() => isPlatformScope.value && presentation.visible('batch-delete'))
const deleting = ref(false)
const canUpdate = computed(() => isPlatformScope.value && presentation.visible('edit'))
function canTogglePlatformStatus(status: unknown) {
  return canUpdate.value && (status === 'ACTIVE' || status === 'DISABLED')
}
// Necessary presentation prerequisites only; exact target/role decisions remain server-side.
const canReadPlatformUserRoles = computed(() => isPlatformScope.value && presentation.visible('roles-view'))
const canEditPlatformUserRoles = computed(() => canReadPlatformUserRoles.value
  && presentation.visible('roles-edit'))
const canAccessPlatformUsers = computed(() => isPlatformScope.value && presentation.visible('list') && presentation.visible('list-query'))
const approvalPath = '/platform/role-assignment-requests'
const pages = usePageNavigation()
const actorId = computed(() => user.value?.userId ?? user.value?.id)
const platformActor = computed(() => isPlatformScope.value && user.value?.activeTenantId == null
  && user.value?.activeScopeId == null && isExactRoleApprovalId(actorId.value))
const canViewApprovalCenter = computed(() => platformActor.value && presentation.visible('approval-list'))
const canOpenApprovalHistory = computed(() => canViewApprovalCenter.value && pages.visible(approvalPath))
const selectedGrantUser = computed(() => {
  if (!platformActor.value || !canAccessPlatformUsers.value || !presentation.visible('submit') || !pages.visible(approvalPath)
    || loading.value || selectedRowKeys.value.length !== 1) return
  const key = selectedRowKeys.value[0]
  if (!isExactRoleApprovalId(key)) return
  const row = tableData.value.find(user => String(user.userId) === String(key))
  if (row && isExactRoleApprovalId(row.userId) && typeof row.username === 'string' && row.username.trim()) return row
})
const approvalPresentation = useUiActionProjection(ref(approvalPath), computed(() => !!selectedGrantUser.value))
const canRequestGrant = computed(() => !!selectedGrantUser.value && approvalPresentation.visible('submit'))
const grantNavigationPending = ref(false)

async function requestSelectedUserGrant() {
  const target = selectedGrantUser.value
  if (!target || !canRequestGrant.value || grantNavigationPending.value) return
  const grantIntent = preparePlatformUserGrantIntent(actorId.value, target)
  if (!grantIntent) return
  grantNavigationPending.value = true
  try {
    const failure = await router.push({ path: approvalPath, query: {
      targetUserId: String(target.userId), grantIntent, status: 'PENDING',
    } })
    if (failure || router.currentRoute.value.path !== approvalPath || router.currentRoute.value.query.grantIntent !== grantIntent) {
      clearPlatformUserGrantIntent(grantIntent)
    }
  } catch {
    clearPlatformUserGrantIntent(grantIntent)
    message.error('无法打开角色分配申请，请重试')
  } finally {
    grantNavigationPending.value = false
  }
}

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

function statusLabel(status?: string) {
  return status === 'REMOVED' ? '已移除' : status === 'DISABLED' ? '已禁用' : '启用中'
}

function statusColor(status?: string) {
  return status === 'DISABLED' ? 'red' : 'green'
}

function enabledLabel(value?: boolean) {
  return value ? '启用' : '禁用'
}

function enabledColor(value?: boolean) {
  return value ? 'green' : 'red'
}

function yesNoLabel(value?: boolean) {
  return value ? '是' : '否'
}

function platformRoleBindingLabel(value?: boolean) {
  return value ? '已绑定平台角色' : '缺少平台角色绑定'
}

function platformRoleBindingColor(value?: boolean) {
  return value ? 'blue' : 'default'
}

function roleTagLabel(role: PlatformUserRole) {
  if (role.code && role.name) {
    return `${role.name} (${role.code})`
  }
  return role.name || role.code || `角色#${role.roleId}`
}

function displayValue(value?: string | number | null) {
  if (value === null || value === undefined) {
    return '-'
  }
  const text = String(value).trim()
  return text ? text : '-'
}

function formatDateTime(value?: string | null) {
  if (!value) {
    return '-'
  }
  try {
    const date = new Date(value)
    if (Number.isNaN(date.getTime())) {
      return '-'
    }
    return date.toLocaleString('zh-CN', {
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
      hour12: false,
    })
  } catch {
    return '-'
  }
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

function handleColumnChange(columnKey: PlatformUserColumnKey, checked: boolean) {
  visibleColumns.value = updateVisibleColumns(visibleColumns.value, columnKey, checked, '平台用户列表至少保留一列')
}

function handleCheckAllChange(event: any) {
  if (event?.target?.checked) {
    visibleColumns.value = draggableColumns.value.map((column) => column.dataIndex)
    return
  }
  visibleColumns.value = [PLATFORM_USER_INITIAL_COLUMNS[0]?.dataIndex ?? 'userId']
}

function resetColumnOrder() {
  draggableColumns.value = [...PLATFORM_USER_INITIAL_COLUMNS]
  visibleColumns.value = PLATFORM_USER_INITIAL_COLUMNS.map((column) => column.dataIndex)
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
    updateTableBodyHeight()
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

function deletionUnavailableReason(record: PlatformUserListItem) {
  if (record.builtin) return '内置用户不能移除平台资格'
  if (String(record.userId) === String(runtimeUserId(user.value))) return '不能移除当前登录用户的平台资格'
  if (record.hasPlatformRoleAssignment !== false) return '选中用户仍有平台角色绑定，请先正式撤销角色'
  if (!record.revision) return '选中用户版本不可用，请刷新列表'
  if (record.platformStatus === 'REMOVED') return '选中用户的平台资格已移除'
  return ''
}
function deletionUnavailable(record: PlatformUserListItem) { return !!deletionUnavailableReason(record) }
const batchDeleteDisabledReason = computed(() => {
  const selected = tableData.value.filter(record => selectedRowKeys.value.some(key => String(key) === String(record.userId)))
  if (!selected.length || selected.length !== selectedRowKeys.value.length) return '请选择当前页用户'
  return selected.map(deletionUnavailableReason).find(Boolean) || ''
})

async function handleBatchDelete() {
  if (!canBatchDelete.value || deleting.value) return
  const selected = tableData.value.filter(record => selectedRowKeys.value.some(key => String(key) === String(record.userId)))
  if (!selected.length || selected.length !== selectedRowKeys.value.length || selected.some(deletionUnavailable)) {
    message.warning('请选择当前页可移除平台资格的用户；内置用户、本人及仍有角色绑定的用户不支持此操作')
    return
  }
  const generation = contextGeneration
  const command = { commandId: crypto.randomUUID(), targets: selected.map(record => ({ userId: record.userId, expectedRevision: record.revision })) }
  Modal.confirm({
    title: '确认移除平台资格',
    content: `将移除 ${selected.length} 个用户的平台资格，保留统一账号及租户成员资格。存在角色绑定或待审批申请的用户须先完成正式撤销。`,
    okText: '确认移除', okType: 'danger', cancelText: '取消',
    async onOk() {
      if (generation !== contextGeneration || !canBatchDelete.value) throw new Error('当前权限已变化，请重新选择')
      deleting.value = true
      try {
        await batchDeletePlatformUsers(command)
        if (generation !== contextGeneration) return
        selectedRowKeys.value = []
        message.success('已移除所选用户的平台资格')
        await loadData()
      } catch (error: any) {
        message.error(error?.message || '移除平台资格失败')
        throw error
      } finally { deleting.value = false }
    },
  })
}

const rowSelection = computed(() => ({
  selectedRowKeys: selectedRowKeys.value,
  onChange: (keys: Array<string | number>) => {
    selectedRowKeys.value = [...keys]
  },
  checkStrictly: false,
  preserveSelectedRowKeys: false,
  fixed: true,
}))

function getRowClassName(record: PlatformUserListItem, index: number) {
  if (selectedRowKeys.value.some((selectedKey) => String(selectedKey) === String(record.userId))) {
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

function onCustomRow(record: PlatformUserListItem) {
  return {
    onClick: (event: MouseEvent) => {
      if ((event.target as HTMLElement).closest('.ant-checkbox-wrapper')) {
        return
      }
      toggleSingleRowSelection(record.userId)
    },
  }
}

function clearSelection() {
  selectedRowKeys.value = []
}

function updateTableBodyHeight() {
  nextTick(() => {
    if (tableContentRef.value && paginationRef.value) {
      const tableHeader = tableContentRef.value.querySelector('.ant-table-header') as HTMLElement | null
      const containerHeight = tableContentRef.value.clientHeight
      const paginationHeight = paginationRef.value.clientHeight
      const tableHeaderHeight = tableHeader ? tableHeader.clientHeight : 55
      const bodyHeight = containerHeight - paginationHeight - tableHeaderHeight
      tableBodyHeight.value = Math.max(bodyHeight, 200)
    }
  })
}

async function loadData() {
  const generation = ++queryGeneration
  if (!canAccessPlatformUsers.value) {
    tableData.value = []
    pagination.value.total = 0
    return
  }
  loading.value = true
  try {
    const result = await listPlatformUsers({
      current: pagination.value.current,
      pageSize: pagination.value.pageSize,
      keyword: query.value.keyword || undefined,
      enabled: query.value.enabled,
      status: query.value.status,
    })
    if (generation !== queryGeneration) return
    tableData.value = result.records
    pagination.value.total = result.total
  } catch (error: any) {
    if (generation !== queryGeneration) return
    tableData.value = []
    pagination.value.total = 0
    message.error(error?.message || '平台用户列表加载失败')
  } finally {
    if (generation === queryGeneration) loading.value = false
    updateTableBodyHeight()
  }
}

async function loadPlatformRoleOptions() {
  const context = contextGeneration
  try {
    const result = await listPlatformRoleOptions({
      limit: 200,
    })
    if (context !== contextGeneration) return
    const content = Array.isArray(result) ? result : []
    platformRoleOptions.value = content
      .map((item: any) => ({
        roleId: Number(item.roleId),
        code: typeof item.code === 'string' ? item.code : '',
        name: typeof item.name === 'string' ? item.name : '',
        description: typeof item.description === 'string' ? item.description : undefined,
        enabled: typeof item.enabled === 'boolean' ? item.enabled : undefined,
        builtin: typeof item.builtin === 'boolean' ? item.builtin : undefined,
        riskLevel: typeof item.riskLevel === 'string' ? item.riskLevel : undefined,
        approvalMode: typeof item.approvalMode === 'string' ? item.approvalMode : undefined,
      }))
      .filter((role) => Number.isSafeInteger(role.roleId) && role.roleId > 0)
  } catch (error: any) {
    platformRoleOptions.value = []
    message.warning(error?.message || '平台角色候选加载失败')
  }
}

function handleSearch() {
  pagination.value.current = 1
  selectedRowKeys.value = []
  void loadData()
}

function handleReset() {
  query.value = {
    keyword: '',
    enabled: undefined,
    status: undefined,
  }
  pagination.value.current = 1
  selectedRowKeys.value = []
  void loadData()
}

function handlePageChange(page: number, pageSize: number) {
  pagination.value.current = page
  pagination.value.pageSize = pageSize
  selectedRowKeys.value = []
  void loadData()
}

function handleTableChange(pag: { current?: number; pageSize?: number }) {
  if (typeof pag?.current === 'number') {
    pagination.value.current = pag.current
  }
  if (typeof pag?.pageSize === 'number') {
    pagination.value.pageSize = pag.pageSize
  }
  selectedRowKeys.value = []
  void loadData()
}

async function loadPendingApprovalCount(userId: string | number) {
  const generation = detailGeneration
  pendingApprovalTotal.value = 0
  if (!canViewApprovalCenter.value) {
    return
  }
  try {
    const res = await listPlatformRoleAssignmentRequests({
      targetUserId: userId,
      status: 'PENDING',
      current: 1,
      pageSize: 1,
    })
    if (generation === detailGeneration) pendingApprovalTotal.value = res.total
  } catch {
    pendingApprovalTotal.value = 0
  }
}

async function showDetail(record: PlatformUserListItem | Record<string, any>) {
  const userId = record.userId
  if (!isExactRoleApprovalId(userId) || !presentation.visible('view')) return
  const generation = ++detailGeneration
  detailVisible.value = true
  detailLoading.value = true
  activeDetail.value = null
  roleReadUnavailable.value = false
  pendingApprovalTotal.value = 0
  try {
    const [detail, roles] = await Promise.allSettled([getPlatformUserDetail(userId), canReadPlatformUserRoles.value ? getPlatformUserRoles(userId) : Promise.reject(new Error('角色读取未授权'))])
    if (generation !== detailGeneration) return
    if (detail.status === 'rejected') throw detail.reason
    roleReadUnavailable.value = roles.status === 'rejected'
    activeDetail.value = { ...detail.value, roles: roles.status === 'fulfilled' ? roles.value : undefined }
    await loadPendingApprovalCount(userId)
  } catch (error: any) {
    if (generation !== detailGeneration) return
    detailVisible.value = false
    message.error(error?.message || '平台用户详情加载失败')
  } finally {
    if (generation === detailGeneration) detailLoading.value = false
  }
}

function goToApprovalQueue(userId: string | number, status?: 'PENDING') {
  if (!canOpenApprovalHistory.value || !isExactRoleApprovalId(userId)) return
  router.push({ path: approvalPath, query: { targetUserId: String(userId), ...(status && { status }) } })
}

function platformRoleOptionLabel(role: PlatformRoleOption) {
  const label = roleTagLabel({
    roleId: role.roleId,
    code: role.code,
    name: role.name,
  } as PlatformUserRole)
  const mode = (role.approvalMode || 'NONE').toUpperCase()
  if (mode === 'ONE_STEP') {
    return `${label} [需审批]`
  }
  return label
}

watch(detailVisible, (open) => {
  if (!open) {
    ++detailGeneration
    pendingApprovalTotal.value = 0
  }
})

watch(roleEditorVisible, (open) => {
  if (!open) ++roleEditorGeneration
}, { flush: 'sync' })

async function openRoleEditor(userId: number) {
  if (!canEditPlatformUserRoles.value) return
  const generation = ++roleEditorGeneration
  const context = contextGeneration
  roleEditorVisible.value = true
  roleEditorUserId.value = userId
  roleEditorLoading.value = true
  selectedRoleIds.value = []
  initialVisibleRoleIds.value = []
  try {
    const [assignedRoles] = await Promise.all([
      getPlatformUserRoles(userId),
      loadPlatformRoleOptions(),
    ])
    if (generation !== roleEditorGeneration || context !== contextGeneration) return
    initialVisibleRoleIds.value = assignedRoles.map((role) => role.roleId)
    selectedRoleIds.value = [...initialVisibleRoleIds.value]
  } catch (error: any) {
    if (generation !== roleEditorGeneration || context !== contextGeneration) return
    roleEditorVisible.value = false
    message.error(error?.message || '平台角色编辑数据加载失败')
  } finally {
    if (generation === roleEditorGeneration && context === contextGeneration) roleEditorLoading.value = false
  }
}

async function submitRoleEditor() {
  if (!canEditPlatformUserRoles.value || !roleEditorUserId.value || roleEditorLoading.value || roleEditorSaving.value) return
  const userId = roleEditorUserId.value
  const generation = roleEditorGeneration
  const context = contextGeneration
  const selection = [...selectedRoleIds.value].sort((a,b) => a-b)
  const delta = {
    addRoleIds: selection.filter(id => !initialVisibleRoleIds.value.includes(id)),
    removeRoleIds: initialVisibleRoleIds.value.filter(id => !selection.includes(id)).sort((a,b) => a-b),
  }
  if (!delta.addRoleIds.length && !delta.removeRoleIds.length) { roleEditorVisible.value = false; return }
  if ((delta.addRoleIds.length && !authorities.value.has('platform:role:delegation:grant'))
    || (delta.removeRoleIds.length && !authorities.value.has('platform:role:delegation:revoke'))) {
    message.error('当前授权不包含所选变更需要的角色授予或撤销权限')
    return
  }
  const current = () => generation === roleEditorGeneration && context === contextGeneration
  roleEditorSaving.value = true
  try {
    await precheckPlatformUserRoleChange(userId, { ...delta, activationReviewDigest: assignmentReview.digestFor([userId, delta, generation, context]) })
    if (!current() || JSON.stringify(selection) !== JSON.stringify([...selectedRoleIds.value].sort((a,b) => a-b))) return
    await changePlatformUserRoles(userId, { ...delta, activationReviewDigest: assignmentReview.digestFor([userId, delta, generation, context]) })
    if (!current()) return
    roleEditorVisible.value = false
    activeDetail.value = null
    detailVisible.value = false
    await loadData()
    if (context === contextGeneration) message.success('角色关系已保存；能力仍按来源、对象条件和策略执行')
  } catch (error: any) {
    if (!current()) return
    if (assignmentReview.handle(error, [userId, delta, generation, context])) return
    if (current()) message.error(error?.message || '当前角色变更未获授权或保存失败')
  } finally {
    if (context === contextGeneration) roleEditorSaving.value = false
  }
}

function openCreateModal() {
  createNeedsAuthentication.value = false
  createForm.value = { username: '', displayName: '', initialPassword: '', confirmPassword: '' }
  createCommandId = crypto.randomUUID()
  createVisible.value = true
}
watch(createVisible, open => { if (!open) { createForm.value.initialPassword = ''; createForm.value.confirmPassword = '' } })

async function submitCreate() {
  if (saving.value) return
  if (!canCreate.value) {
    message.warning('当前会话缺少平台用户创建权限')
    return
  }
  if (!/^[A-Za-z0-9_.@-]{1,50}$/.test(createForm.value.username) || createForm.value.initialPassword.length < 12 || new TextEncoder().encode(createForm.value.initialPassword).length > 72 || createForm.value.initialPassword !== createForm.value.confirmPassword) {
    message.warning('请填写合法用户名及至少 12 字符、最多 72 字节的初始密码，并确认两次密码一致')
    return
  }
  const context = contextGeneration
  saving.value = true
  try {
    const started = identityContext(user.value)
    const result = await provisionPlatformUser({
      commandId: createCommandId, username: createForm.value.username,
      userCode: 'PLATFORM_' + createCommandId.replaceAll('-', ''),
      profile: { displayName: createForm.value.displayName.trim() || createForm.value.username, email: '', phone: '' },
      initialPassword: createForm.value.initialPassword,
    })
    requireIdentityContext(result, started)
    requireIdentityContext(result, identityContext(user.value))
    if(context !== contextGeneration)return
    createVisible.value = false
    pagination.value.current = 1
    await loadData()
    if(context === contextGeneration)message.success('平台用户创建成功')
  } catch (error: any) {
    if(context === contextGeneration && isOperationVerificationRequired(error)) {
      createNeedsAuthentication.value = true
      message.warning('创建草稿已保留。完成二次验证后，请再次确认创建。')
      return
    }
    if(context === contextGeneration) {
      createForm.value.initialPassword = ''; createForm.value.confirmPassword = ''
      createNeedsAuthentication.value = false
      message.error(error?.message || '平台用户创建结果未确认，请核对后重新填写密码；不会自动重试。')
    }
  } finally {
    if(context === contextGeneration)saving.value = false
  }
}

async function toggleStatus(record: PlatformUserListItem | Record<string, any>) {
  if (!canTogglePlatformStatus(record.platformStatus)) {
    message.warning('当前无法变更该用户的平台资格状态')
    return
  }
  const userId = Number(record.userId)
  if (!Number.isInteger(userId) || userId <= 0) {
    message.warning('缺少平台用户 ID，暂无法更新状态')
    return
  }
  const nextStatus: PlatformUserStatus = record.platformStatus === 'ACTIVE' ? 'DISABLED' : 'ACTIVE'
  const context = contextGeneration
  try {
    await updatePlatformUserStatus(userId, nextStatus)
    if(context !== contextGeneration)return
    record.platformStatus = nextStatus
    if (activeDetail.value?.userId === userId) {
      activeDetail.value = {
        ...activeDetail.value,
        platformStatus: nextStatus,
      }
    }
    message.success(`平台用户已${nextStatus === 'ACTIVE' ? '恢复' : '停用'}`)
    selectedRowKeys.value = []
    await loadData()
  } catch (error: any) {
    if(context === contextGeneration)message.error(error?.message || '平台用户状态更新失败')
  }
}

watch(() => presentation.visible('view'), allowed => {
  if (!allowed) { ++detailGeneration; activeDetail.value = null; detailVisible.value = false }
})
watch(canEditPlatformUserRoles, allowed => {
  if (!allowed) { ++roleEditorGeneration; roleEditorVisible.value = false; selectedRoleIds.value = [] }
})
watch(canCreate, allowed => {
  if (!allowed) {
    createVisible.value = false
    createForm.value.initialPassword = ''
    createForm.value.confirmPassword = ''
  }
}, { flush: 'sync' })

onMounted(() => {
  void loadData()
  updateTableBodyHeight()
  window.addEventListener('resize', updateTableBodyHeight)
})

onBeforeUnmount(() => {
  createForm.value.initialPassword = ''
  createForm.value.confirmPassword = ''
  ++roleEditorGeneration
  ++contextGeneration
  ++queryGeneration
  ++detailGeneration
  window.removeEventListener('resize', updateTableBodyHeight)
})

watch([canAccessPlatformUsers, actorId, () => user.value?.permissionsVersion], (current, previous) => {
  // A refreshed authorization version invalidates fetched data, not an unrelated unsaved create draft.
  // Actual create denial is handled by watch(canCreate); account/scope changes still close it.
  const keepCreateDraft = createVisible.value && current[0] && previous[0]
    && current[1] === previous[1] && canCreate.value
  ++roleEditorGeneration
  ++contextGeneration
  ++queryGeneration
  ++detailGeneration
  tableData.value = []
  pagination.value.total = 0
  selectedRowKeys.value = []
  activeDetail.value = null
  detailVisible.value = false
  detailLoading.value = false
  pendingApprovalTotal.value = 0
  platformRoleOptions.value = []
  roleEditorVisible.value = false
  roleEditorUserId.value = null
  selectedRoleIds.value = []
  initialVisibleRoleIds.value = []
  roleEditorSaving.value = false
  if (!keepCreateDraft) createVisible.value = false
  saving.value = false
  if (canAccessPlatformUsers.value) void loadData()
}, { flush: 'sync' })

watch(
  () => [pagination.value.pageSize, tableDensity.value],
  () => {
    updateTableBodyHeight()
  },
)

defineExpose({
  openCreateModal,
  submitCreate,
  showDetail,
  openRoleEditor,
  submitRoleEditor,
})
watch([roleEditorVisible, roleEditorUserId, () => selectedRoleIds.value.join(',')], () => assignmentReview.clear(), { flush: 'sync' })
</script>

<template>
  <div class="tab-workspace">
    
    <div class="form-container">
      <a-form layout="inline" :model="query">
        <a-form-item label="用户名 / 昵称 / 展示名">
          <a-input v-model:value="query.keyword" placeholder="用户名 / 昵称 / 展示名" />
        </a-form-item>
        <a-form-item label="是否启用">
          <a-select v-model:value="queryEnabledValue" allow-clear style="width: 140px" placeholder="全部">
            <a-select-option value="true">启用</a-select-option>
            <a-select-option value="false">禁用</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="平台档案">
          <a-select v-model:value="query.status" allow-clear style="width: 140px" placeholder="全部">
            <a-select-option value="ACTIVE">ACTIVE</a-select-option>
            <a-select-option value="DISABLED">DISABLED</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item>
          <a-button v-if="canAccessPlatformUsers" type="primary" @click="handleSearch"><template #icon><SearchOutlined /></template>查询</a-button>
          <a-button class="ml-2" @click="handleReset">重置</a-button>
        </a-form-item>
      </a-form>
    </div>

    <div class="toolbar-container">
      <div class="table-title">用户列表</div>
      <div class="table-actions">
        <div v-if="selectedRowKeys.length > 0" class="batch-actions">
          <a-button v-if="canRequestGrant" type="primary" class="toolbar-btn" :loading="grantNavigationPending" @click="requestSelectedUserGrant">
            申请分配角色
          </a-button>
          <a-tooltip v-if="canBatchDelete" :title="batchDeleteDisabledReason">
            <span>
              <a-button danger :disabled="!!batchDeleteDisabledReason" :loading="deleting" class="toolbar-btn" @click="handleBatchDelete">
                <template #icon><DeleteOutlined /></template>
                移除平台资格 ({{ selectedRowKeys.length }})
              </a-button>
            </span>
          </a-tooltip>
          <a-button @click="clearSelection" class="toolbar-btn">
            <template #icon>
              <CloseOutlined />
            </template>
            取消选择
          </a-button>
        </div>
        <a-button v-if="canCreate" type="link" class="toolbar-btn" @click="openCreateModal">
          <template #icon>
            <PlusOutlined />
          </template>
          新增
        </a-button>
        <a-tooltip title="刷新">
          <span class="action-icon" @click="loadData">
            <ReloadOutlined :spin="loading" />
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
              :item-key="(item: any) => item?.dataIndex || `platform_col_${Math.random()}`"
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
      </div>
    </div>

    <div class="table-container" ref="tableContentRef">
      <div class="table-scroll-container">
        <a-table
          class="selection-enabled-table"
          :columns="columns"
          :data-source="tableData"
          :pagination="false"
          :row-key="(record: PlatformUserListItem) => String(record.userId)"
          bordered
          :size="tableDensity === 'default' ? undefined : tableDensity"
          :loading="loading"
          :row-selection="rowSelection"
          :custom-row="onCustomRow"
          :row-class-name="getRowClassName"
          :scroll="{ x: 1500, y: tableBodyHeight }"
          :locale="tableLocale"
          :show-sorter-tooltip="showSortTooltip"
          @change="handleTableChange"
          @resizeColumn="handleResizeColumn"
        >
          <template #bodyCell="{ column, record, index }">
            <template v-if="column.dataIndex === 'index'">
              {{
                ((Number(pagination.current) || 1) - 1) *
                (Number(pagination.pageSize) || 10) +
                index + 1
              }}
            </template>
            <template v-else-if="column.dataIndex === 'builtin'">
              <a-tag :color="record.builtin ? 'blue' : 'default'">{{ yesNoLabel(record.builtin) }}</a-tag>
            </template>
            <template v-else-if="column.dataIndex === 'userEnabled'">
              <a-tag :color="record.userEnabled ? 'green' : 'red'">
                {{ record.userEnabled ? '是' : '否' }}
              </a-tag>
            </template>
            <template v-else-if="column.dataIndex === 'platformStatus'">
              <a-tag :color="statusColor(record.platformStatus)">
                {{ statusLabel(record.platformStatus) }}
              </a-tag>
            </template>
            <template v-else-if="column.dataIndex === 'hasPlatformRoleAssignment'">
              <a-tag :color="record.hasPlatformRoleAssignment ? 'blue' : 'default'">
                {{ record.hasPlatformRoleAssignment ? '已绑定' : '缺少绑定' }}
              </a-tag>
            </template>
            <template v-else-if="column.dataIndex === 'updatedAt'">
              {{ formatDateTime(record.updatedAt) }}
            </template>
            <template v-else-if="column.dataIndex === 'action'">
              <div class="action-buttons" @click.stop>
                <a-tooltip v-if="presentation.visible('view')" title="查看平台用户" :trigger="['hover', 'focus']">
                  <a-button type="link" size="small" aria-label="查看平台用户" @click="showDetail(record)"><EyeOutlined /></a-button>
                </a-tooltip>
                <a-tooltip v-if="canEditIdentity" title="编辑统一账号" :trigger="['hover', 'focus']">
                  <a-button type="link" size="small" aria-label="编辑统一账号" @click="openIdentityEditor(record)"><EditOutlined /></a-button>
                </a-tooltip>
                <a-tooltip v-if="identityDeleteAllowed && !record.builtin && String(record.userId) !== String(runtimeUserId(user))" title="删除统一账号" :trigger="['hover', 'focus']">
                  <a-button type="link" danger size="small" aria-label="删除统一账号" @click="identityDeleteTarget = String(record.userId)"><DeleteOutlined /></a-button>
                </a-tooltip>
                <MoreAction v-if="canEditPlatformUserRoles || canOpenApprovalHistory || canResetRowPassword(record.userId) || canTogglePlatformStatus(record.platformStatus)">
                  <template #overlay>
                    <a-menu>
                      <a-menu-item v-if="canEditPlatformUserRoles" key="roles" @click="openRoleEditor(record.userId)">角色绑定</a-menu-item>
                      <a-menu-item v-if="canOpenApprovalHistory" key="approval-history" @click="goToApprovalQueue(record.userId)">查看该用户的审批记录</a-menu-item>
                      <a-menu-item v-if="canResetRowPassword(record.userId)" key="password" @click="openPasswordReset(record)">重置密码</a-menu-item>
                      <a-menu-item v-if="canTogglePlatformStatus(record.platformStatus)" key="status" @click="toggleStatus(record)">
                        {{ record.platformStatus === 'ACTIVE' ? '停用平台用户' : '恢复平台用户' }}
                      </a-menu-item>
                    </a-menu>
                  </template>
                </MoreAction>
              </div>
            </template>
            <template v-else>
              <template v-if="cellCopyEnabled && column.dataIndex && column.dataIndex !== 'action'">
                <span class="cell-text">{{ record[String(column.dataIndex || '')] ?? '-' }}</span>
                <CopyOutlined
                  class="cell-copy-icon"
                  @click.stop="handleCellCopy(record[String(column.dataIndex || '')], String(column.title || ''))"
                />
              </template>
              <span v-else-if="column.dataIndex" class="cell-text">{{ record[String(column.dataIndex || '')] ?? '-' }}</span>
              <span v-else>-</span>
            </template>
          </template>
        </a-table>

        <div v-if="tableData.length === 0 && !loading" class="table-empty-state">
          暂无平台用户档案，创建平台用户档案后会显示在这里。
        </div>
      </div>

      <div class="pagination-container" ref="paginationRef">
        <div class="pagination-left">

        </div>
        <a-pagination
          v-model:current="pagination.current"
          :page-size="pagination.pageSize"
          :total="pagination.total"
          :show-size-changer="pagination.showSizeChanger"
          :page-size-options="pagination.pageSizeOptions"
          :show-total="pagination.showTotal"
          :locale="{ items_per_page: '条/页' }"
          @change="handlePageChange"
          @showSizeChange="handlePageChange"
        />
      </div>
    </div>

    <a-drawer :open="!!identityDeleteTarget" title="删除统一账号" :width="520" destroy-on-close @close="identityDeleteTarget = null">
      <GlobalIdentityDelete v-if="identityDeleteTarget" :key="identityDeleteTarget" :user-id="identityDeleteTarget" @deleted="identityDeleteTarget = null; loadData()" />
    </a-drawer>
    <a-drawer :open="!!identityEditTarget" :title="`账号信息：${identityEditTarget?.username || ''}`" :width="520" destroy-on-close @close="identityEditTarget = null">
      <GlobalIdentityEditor v-if="identityEditTarget" :key="identityEditTarget.userId" :user-id="identityEditTarget.userId" auto-load @saved="identityEditTarget = null; loadData()" />
    </a-drawer>

    <a-drawer :open="!!passwordResetTarget" :title="`重置密码：${passwordResetTarget?.username || ''}`" :width="520" destroy-on-close @close="passwordResetTarget = null">
      <PlatformPasswordReset v-if="passwordResetTarget" :key="passwordResetTarget.userId" :user-id="passwordResetTarget.userId" @close="passwordResetTarget = null" />
    </a-drawer>

    <a-drawer
      v-model:open="detailVisible"
      title="平台用户详情"
      width="42%"
      :get-container="false"
      :style="{ position: 'absolute' }"
    >
      <div class="drawer-body">
        <div class="drawer-intro">
          <div class="drawer-kicker">Platform Profile</div>
          <p>这里展示平台账号在平台侧控制面的档案状态、角色绑定情况和账号安全状态。</p>
        </div>
        <a-spin :spinning="detailLoading">
          <template v-if="activeDetail">
            <div class="drawer-summary">
              <a-tag :color="statusColor(activeDetail.platformStatus)">
                {{ statusLabel(activeDetail.platformStatus) }}
              </a-tag>
              <a-tag :color="enabledColor(activeDetail.userEnabled)">
                账号{{ enabledLabel(activeDetail.userEnabled) }}
              </a-tag>
              <a-tag :color="platformRoleBindingColor(activeDetail.hasPlatformRoleAssignment)">
                {{ platformRoleBindingLabel(activeDetail.hasPlatformRoleAssignment) }}
              </a-tag>
            </div>

            <a-alert
              v-if="pendingApprovalTotal > 0"
              type="warning"
              show-icon
              style="margin-bottom: 16px"
              :message="`该平台用户有 ${pendingApprovalTotal} 条待审批的平台角色赋权申请`"
            >
              <template #description>
                <span v-if="canOpenApprovalHistory">
                  可在
                  <a class="approval-link" href="#" @click.prevent="goToApprovalQueue(activeDetail.userId, 'PENDING')">平台角色赋权审批</a>
                  中查看待审批申请。
                </span>
              </template>
            </a-alert>

            <GlobalIdentityEditor :user-id="String(activeDetail.userId)" />
            <section class="drawer-section">
              <div class="drawer-section-header">
                <h4>基础身份</h4>
                <p>平台侧档案关联的基础用户信息。</p>
              </div>
              <div class="detail-grid">
                <div class="detail-field">
                  <span class="detail-label">用户 ID</span>
                  <span class="detail-value">{{ displayValue(activeDetail.userId) }}</span>
                </div>
                <div class="detail-field">
                  <span class="detail-label">是否内置</span>
                  <span class="detail-value">{{ yesNoLabel(activeDetail.builtin) }}</span>
                </div>
                <div class="detail-field">
                  <span class="detail-label">用户名</span>
                  <span class="detail-value">{{ displayValue(activeDetail.username) }}</span>
                </div>
                <div class="detail-field">
                  <span class="detail-label">昵称</span>
                  <span class="detail-value">{{ displayValue(activeDetail.nickname) }}</span>
                </div>
                <div class="detail-field">
                  <span class="detail-label">展示名</span>
                  <span class="detail-value">{{ displayValue(activeDetail.displayName) }}</span>
                </div>
                <div class="detail-field">
                  <span class="detail-label">邮箱</span>
                  <span class="detail-value">{{ displayValue(activeDetail.email) }}</span>
                </div>
                <div class="detail-field">
                  <span class="detail-label">手机号</span>
                  <span class="detail-value">{{ displayValue(activeDetail.phone) }}</span>
                </div>
              </div>
            </section>

            <section class="drawer-section">
              <div class="drawer-section-header">
                <h4>账号与授权状态</h4>
                <p>这里确认平台登录是否满足账号安全链路和平台角色绑定要求。</p>
              </div>
              <div class="detail-grid">
                <div class="detail-field">
                  <span class="detail-label">账号启用</span>
                  <span class="detail-value">{{ yesNoLabel(activeDetail.userEnabled) }}</span>
                </div>
                <div class="detail-field">
                  <span class="detail-label">账号未过期</span>
                  <span class="detail-value">{{ yesNoLabel(activeDetail.accountNonExpired) }}</span>
                </div>
                <div class="detail-field">
                  <span class="detail-label">账号未锁定</span>
                  <span class="detail-value">{{ yesNoLabel(activeDetail.accountNonLocked) }}</span>
                </div>
                <div class="detail-field">
                  <span class="detail-label">凭据未过期</span>
                  <span class="detail-value">{{ yesNoLabel(activeDetail.credentialsNonExpired) }}</span>
                </div>
                <div class="detail-field">
                  <span class="detail-label">平台档案状态</span>
                  <span class="detail-value">{{ displayValue(activeDetail.platformStatus) }}</span>
                </div>
                <div class="detail-field">
                  <span class="detail-label">平台角色绑定</span>
                  <span class="detail-value">{{ platformRoleBindingLabel(activeDetail.hasPlatformRoleAssignment) }}</span>
                </div>
              </div>
            </section>

            <section class="drawer-section">
              <div class="drawer-section-header">
                <h4>平台角色绑定明细</h4>
                <p>平台用户角色绑定由 /platform/users 控制面承载，保持 PLATFORM 作用域语义不变。</p>
              </div>
              <div class="drawer-role-toolbar">
                <a-button v-if="canReadPlatformUserRoles" :disabled="!canEditPlatformUserRoles" type="primary" @click="openRoleEditor(activeDetail.userId)">编辑平台角色</a-button>
                <span v-if="canReadPlatformUserRoles && !canEditPlatformUserRoles">当前授权缺少角色变更或角色授予／撤销能力。</span>
                <a-button v-if="canOpenApprovalHistory" @click="goToApprovalQueue(activeDetail.userId)">查看该用户的审批记录</a-button>
              </div>
              <div v-if="roleReadUnavailable" class="table-empty-state drawer-role-empty">当前无法读取角色绑定明细。</div>
              <div v-else-if="activeDetail.roles && activeDetail.roles.length > 0" class="drawer-role-list">
                <a-tag v-for="role in activeDetail.roles" :key="role.roleId" color="blue">
                  {{ roleTagLabel(role) }}
                </a-tag>
              </div>
              <div v-else class="table-empty-state drawer-role-empty">
                当前可见范围内暂无角色绑定。
              </div>
            </section>

            <section class="drawer-section">
              <div class="drawer-section-header">
                <h4>时间线</h4>
                <p>最近活动和档案更新时间。</p>
              </div>
              <div class="detail-grid">
                <div class="detail-field">
                  <span class="detail-label">最近登录</span>
                  <span class="detail-value">{{ displayValue(activeDetail.lastLoginAt) }}</span>
                </div>
                <div class="detail-field">
                  <span class="detail-label">创建时间</span>
                  <span class="detail-value">{{ displayValue(activeDetail.createdAt) }}</span>
                </div>
                <div class="detail-field">
                  <span class="detail-label">更新时间</span>
                  <span class="detail-value">{{ displayValue(activeDetail.updatedAt) }}</span>
                </div>
              </div>
            </section>
          </template>
        </a-spin>
      </div>
    </a-drawer>

    <a-drawer
      v-model:open="createVisible"
      title="新建平台用户"
      width="42%"
      :get-container="false"
      :style="{ position: 'absolute' }"
    >
      <div class="drawer-body">
        <div class="drawer-intro">
          <div class="drawer-kicker">Create User</div>
          <p>
            一次创建账号、平台资格和登录密码。创建后可登录；业务角色需另行授权。
          </p>
        </div>
        <a-form :model="createForm" layout="vertical">
          <div v-if="createNeedsAuthentication" role="alert">
            <p>创建草稿仅保留在当前表单。完成二次验证后，请再次确认创建，不会自动提交。</p>
          </div>
          <section class="drawer-section">
            <div class="drawer-section-header">
              <h4>账号信息</h4>
              <p>填写新账号信息，无需提供用户 ID。</p>
            </div>
            <div class="drawer-form-grid">
              <a-form-item label="用户名" required>
                <a-input v-model:value="createForm.username" :maxlength="50" autocomplete="off" />
              </a-form-item>
              <a-form-item label="展示名">
                <a-input v-model:value="createForm.displayName" placeholder="为空时使用用户名" />
              </a-form-item>
            </div>
          </section>

          <section class="drawer-section">
            <a-form-item label="初始密码" required><a-input-password v-model:value="createForm.initialPassword" autocomplete="new-password" /></a-form-item>
            <a-form-item label="确认密码" required><a-input-password v-model:value="createForm.confirmPassword" autocomplete="new-password" /></a-form-item>
            <p>密码至少 12 字符、最多 72 字节。新账号不自动获得任何业务角色。</p>
          </section>
        </a-form>
      </div>
      <template #footer>
        <div class="drawer-footer">
          <a-button @click="createVisible = false">取消</a-button>
          <a-button type="primary" :loading="saving" @click="submitCreate">创建用户</a-button>
        </div>
      </template>
    </a-drawer>

    <a-modal
      v-model:open="roleEditorVisible"
      title="编辑平台角色绑定"
      :confirm-loading="roleEditorSaving"
      @ok="submitRoleEditor"
      @cancel="roleEditorVisible = false"
    >
      <a-spin :spinning="roleEditorLoading">
        <p class="role-editor-hint">
          仅展示当前可查看的角色。保存只新增或移除本次明确修改的角色，其他绑定保持不变。
          标记为「需审批」的角色须通过「平台角色赋权审批」发起申请；直写将拒绝变更此类绑定。
        </p>
        <a-button v-if="canOpenApprovalHistory && roleEditorUserId" @click="goToApprovalQueue(roleEditorUserId)">查看该用户的审批记录</a-button>
        <a-select
          v-model:value="selectedRoleIds"
          mode="multiple"
          style="width: 100%"
          placeholder="请选择平台角色"
          :disabled="roleEditorLoading || roleEditorSaving"
          :options="platformRoleOptions.map((role) => ({ value: role.roleId, label: platformRoleOptionLabel(role), disabled: role.approvalMode === 'ONE_STEP' }))"
        />
      </a-spin>
    </a-modal>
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
  gap: 12px;
  padding: 8px 24px;
  border-bottom: 1px solid #f0f0f0;
  background: transparent;
  border-radius: 0;
  box-shadow: none;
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

.table-container {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  overflow: hidden;
}

.table-scroll-container {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  overflow: auto;
  padding-bottom: 12px;
}

.table-empty-state {
  padding: 32px 24px;
  color: var(--color-text-secondary, #595959);
  text-align: center;
  border-top: 1px solid #fafafa;
}

.ml-2 {
  margin-left: 8px;
}

.pagination-container {
  position: sticky;
  bottom: 0;
  z-index: 2;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 12px 24px;
  min-height: 56px;
  border-top: 1px solid #f0f0f0;
  background: #fff;
  box-shadow: none;
}

.pagination-left {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 32px;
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

.action-buttons {
  display: flex;
  align-items: center;
  gap: 4px;
  justify-content: center;
}

.action-buttons :deep(.ant-btn) {
  width: 28px;
  min-width: 28px;
  padding-inline: 0;
}

.cell-text {
  display: block;
  width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  cursor: text;
  user-select: text;
  padding: 0;
  margin: 0;
  border-radius: 2px;
  box-sizing: border-box;
}

.cell-copy-icon {
  position: absolute;
  top: 4px;
  right: 4px;
  opacity: 0.4;
  font-size: 12px;
  color: #8c8c8c;
  transition: opacity 0.2s ease, color 0.2s ease, transform 0.2s ease;
  z-index: 10;
  background-color: rgba(255, 255, 255, 0.9);
  padding: 2px;
  border-radius: 2px;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.1);
  pointer-events: auto;
  line-height: 1;
  cursor: pointer;
  width: 16px;
  height: 16px;
  margin: 0;
}

:deep(.ant-table-tbody > tr > td:hover .cell-copy-icon) {
  opacity: 1;
  color: #1890ff;
  transform: scale(1.1);
  box-shadow: 0 2px 4px rgba(24, 144, 255, 0.2);
}

.cell-copy-icon:hover {
  opacity: 1 !important;
  color: #1890ff !important;
  transform: scale(1.15);
  box-shadow: 0 2px 6px rgba(24, 144, 255, 0.3);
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

.drawer-form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 16px;
}

.drawer-footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

.drawer-role-toolbar {
  margin-bottom: 12px;
}

.drawer-role-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.drawer-role-empty {
  border: 1px dashed #f0f0f0;
  border-radius: 8px;
}

.role-editor-hint {
  margin: 0 0 12px;
  color: #595959;
}

.approval-link {
  color: var(--color-link, #0958d9);
  cursor: pointer;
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
  .form-container,
  .toolbar-container,
  .pagination-container {
    padding-left: 16px;
    padding-right: 16px;
  }

  .toolbar-container,
  .pagination-container {
    align-items: flex-start;
    flex-direction: column;
  }

  .detail-grid,
  .drawer-form-grid {
    grid-template-columns: 1fr;
  }
}
</style>
