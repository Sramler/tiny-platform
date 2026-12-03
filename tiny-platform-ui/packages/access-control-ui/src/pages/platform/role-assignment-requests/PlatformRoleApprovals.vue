<template>
  <div class="content-container">
    <a-card v-if="!isPlatformScope" title="平台作用域限制" class="scope-guard-card">
      当前会话不是 PLATFORM 作用域，已阻止加载平台角色赋权审批。请切换到平台作用域后访问本页。
    </a-card>

    <div v-else class="content-card">
      <div class="platform-page-shell">
        <div class="toolbar-container">
          <div class="table-title">
            <h1>平台角色赋权审批</h1>
          </div>
          <a-space>
            <a-button v-if="canSubmit" type="primary" @click="openSubmitModal()">
              <template #icon><PlusOutlined aria-hidden="true" /></template>
              发起申请
            </a-button>
            <a-tooltip title="刷新">
              <span class="action-icon" @click="loadTable">
                <ReloadOutlined :spin="loading" />
              </span>
            </a-tooltip>
          </a-space>
        </div>

        <div v-if="queueDenied" class="platform-guard-card" role="alert">
          <h3>当前无法读取审批队列</h3>
          <p>{{ queueConflict ? '申请正在处理，请稍后重试。' : '当前没有可展示的审批记录。' }}</p>
          <a-button :loading="loading" @click="loadTable">重试读取队列</a-button>
        </div>

        <div v-if="!queueDenied" class="form-container">
          <a-form layout="inline" class="approval-filters">
            <a-form-item label="目标用户 ID">
              <a-input-number v-model:value="filterTargetUserId" :min="1" string-mode placeholder="可选" style="width: 160px" />
            </a-form-item>
            <a-form-item label="状态">
              <a-select v-model:value="filterStatus" allow-clear placeholder="全部" style="width: 160px">
                <a-select-option value="PENDING">PENDING</a-select-option>
                <a-select-option value="APPLIED">APPLIED</a-select-option>
                <a-select-option value="FAILED">FAILED</a-select-option>
                <a-select-option value="REJECTED">REJECTED</a-select-option>
                <a-select-option value="CANCELED">CANCELED</a-select-option>
              </a-select>
            </a-form-item>
            <a-form-item>
              <a-button type="primary" @click="applyFilters">查询</a-button>
            </a-form-item>
          </a-form>
        </div>

        <div v-if="!queueDenied" class="table-container">
          <a-table
            :columns="columns"
            :data-source="rows"
            :loading="loading"
            :scroll="{ x: 2520 }"
            :pagination="{
              current: pagination.current,
              pageSize: pagination.pageSize,
              total: pagination.total,
              showSizeChanger: true,
            }"
            :row-key="(r: PlatformRoleAssignmentRequestItem) => r.id"
            bordered
            @change="handleTableChange"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.dataIndex === 'targetDisplayName'">
                {{ record.targetDisplayName?.trim() || '—' }}
              </template>
              <template v-else-if="column.dataIndex === 'targetUsername'">
                {{ record.targetUsername?.trim() || '—' }}
              </template>
              <template v-else-if="column.dataIndex === 'roleName'">
                {{ record.roleName?.trim() || '—' }}
              </template>
              <template v-else-if="column.dataIndex === 'roleCode'">
                {{ record.roleCode?.trim() || '—' }}
                <div v-if="!record.roleCode?.trim() && !record.roleName?.trim() && record.roleId">
                  角色 ID {{ record.roleId }}
                </div>
              </template>
              <template v-else-if="column.dataIndex === 'targetAssignmentId' || column.dataIndex === 'targetAssignmentRevision'">
                {{ record.actionType === 'REVOKE' ? (record[column.dataIndex] || '未记录') : '—' }}
              </template>
              <template v-else-if="column.dataIndex === 'requestedEndTime'">
                {{ record.actionType === 'GRANT' ? formatExpiry(record.requestedEndTime) : '—' }}
              </template>
              <template v-else-if="column.key === 'note'">
                <template v-if="record.status === 'PENDING' && lacksRevokeSource(record)">旧撤销申请未绑定来源，请取消或拒绝后重新提交。</template>
                <template v-else>
                {{ record.applyError || record.reason || record.reviewComment || '—' }}
                </template>
              </template>
              <template v-else-if="column.dataIndex === 'status'">
                <a-tag :color="statusColor(record.status)">{{ record.status }}</a-tag>
              </template>
              <template v-else-if="column.key === 'actions'">
                <a-space>
                  <a-button v-if="canViewDetails" type="link" size="small" @click="() => openDetail(record.id)">详情</a-button>
                  <a-button
                    v-if="mayReview(record, 'approve')"
                    type="link"
                    size="small"
                    @click="() => openReviewModal('approve', record)"
                  >
                    通过
                  </a-button>
                  <a-button
                    v-if="mayReview(record, 'reject')"
                    type="link"
                    size="small"
                    danger
                    @click="() => openReviewModal('reject', record)"
                  >
                    拒绝
                  </a-button>
                  <a-button
                    v-if="mayReview(record, 'cancel')"
                    type="link"
                    size="small"
                    @click="() => confirmCancel(record)"
                  >
                    撤销
                  </a-button>
                </a-space>
              </template>
            </template>
          </a-table>
        </div>
      </div>
    </div>

    <a-modal v-model:open="detailOpen" title="赋权申请详情" :footer="null" @cancel="clearDetail">
      <p v-if="detailLoading">正在加载…</p>
      <dl v-else-if="detailRecord" class="request-summary">
        <dt>申请</dt><dd>#{{ detailRecord.id }} · {{ detailRecord.status }}</dd>
        <dt>目标用户</dt>
        <dd><ApprovalIdentityLabel :name="detailRecord.targetDisplayName" :identifier="detailRecord.targetUsername" fallback="用户已不可用" /></dd>
        <dt>目标用户 ID</dt><dd>{{ detailRecord.targetUserId }}</dd>
        <dt>角色</dt>
        <dd><ApprovalIdentityLabel :name="detailRecord.roleName" :identifier="detailRecord.roleCode" :fallback="detailRecord.roleId" /></dd>
        <dt>动作</dt><dd>{{ detailRecord.actionType }}</dd>
        <dt>申请人</dt><dd>{{ detailRecord.requestedBy }} · {{ detailRecord.requestedAt }}</dd>
        <dt>授权到期时间</dt><dd>{{ detailRecord.actionType === 'GRANT' ? formatExpiry(detailRecord.requestedEndTime) : '不适用（回收）' }}</dd>
        <dt>申请说明</dt><dd>{{ detailRecord.reason || '—' }}</dd>
        <template v-if="detailRecord.targetAssignmentId"><dt>精确撤销来源</dt><dd>#{{ detailRecord.targetAssignmentId }} · 修订 {{ detailRecord.targetAssignmentRevision }}</dd></template>
        <template v-else-if="detailRecord.status === 'PENDING' && lacksRevokeSource(detailRecord)"><dt>撤销来源</dt><dd>历史申请未绑定明确来源，请取消或拒绝后重新选择来源提交。</dd></template>
        <dt>处理意见</dt><dd>{{ detailRecord.reviewComment || '—' }}</dd>
      </dl>
    </a-modal>

    <a-modal
      v-model:open="submitOpen"
      title="发起平台角色赋权审批"
      :width="800"
      :confirm-loading="submitLoading"
      :ok-button-props="{ disabled: !submitAllowed || precheckLoading }"
      @cancel="invalidatePrecheck"
      ok-text="提交"
      @ok="submitRequest"
    >
      <p v-if="precheckLoading">正在核验申请…</p>
      <p v-else-if="precheckError || candidateError" role="status">{{ precheckError || candidateError }}</p>
      <a-button :loading="precheckLoading" :disabled="!revocationSourceReady() || submitLoading" @click="checkProposal">重新核验申请</a-button>
      <p v-if="entryMode === 'search'">可选择最多 20 个角色，每个角色独立审批、撤销。</p>
      <a-form layout="vertical">
        <a-form-item v-if="!lockedGrantTarget" label="填写方式">
          <a-button :disabled="submitLoading" @click="entryMode = entryMode === 'search' ? 'exact' : 'search'">
            {{ entryMode === 'search' ? '按已知 ID 填写' : '返回查询选择' }}
          </a-button>
        </a-form-item>
        <a-form-item label="目标用户" required>
          <span v-if="lockedGrantTarget">{{ userOption(lockedGrantTarget).label }}</span>
          <input v-else-if="entryMode === 'exact'" v-model.trim="submitForm.targetUserId" class="ant-input" inputmode="numeric"
            maxlength="19" aria-label="目标用户 ID" :disabled="submitLoading" />
          <a-select v-else v-model:value="submitForm.targetUserId" show-search allow-clear
            :filter-option="false" :options="targetUserOptions" :loading="targetSearchLoading"
            placeholder="搜索用户名或展示名" @search="scheduleTargetSearch" style="width: 100%" />
        </a-form-item>
        <a-form-item label="操作" required>
          <span v-if="lockedGrantTarget">授予角色</span>
          <a-radio-group v-else v-model:value="submitForm.actionType">
            <a-radio value="GRANT">授予角色</a-radio>
            <a-radio value="REVOKE">撤销角色授权</a-radio>
          </a-radio-group>
        </a-form-item>
        <template v-if="entryMode === 'exact'">
          <a-form-item label="平台角色 ID" required>
            <input v-model.trim="exactRoleId" class="ant-input" inputmode="numeric" maxlength="19"
              aria-label="平台角色 ID" :disabled="submitLoading" />
          </a-form-item>
          <template v-if="submitForm.actionType === 'REVOKE'">
            <a-form-item label="原分配 ID" required>
              <input v-model.trim="exactAssignmentId" class="ant-input" inputmode="numeric" maxlength="19"
                aria-label="原分配 ID" :disabled="submitLoading" />
            </a-form-item>
            <a-form-item label="原分配修订号" required>
              <input v-model.trim="exactAssignmentRevision" class="ant-input" inputmode="numeric" maxlength="19"
                aria-label="原分配修订号" :disabled="submitLoading" />
            </a-form-item>
          </template>
        </template>
        <a-form-item v-else label="平台角色" required>
          <a-input-search v-if="submitForm.targetUserId"
            v-model:value="roleKeyword" placeholder="按角色编码或名称查询" :maxlength="128"
            aria-label="查询可申请角色"
            :loading="candidateLoading" :disabled="submitLoading" @search="refreshRoleOptions" />
          <a-transfer :data-source="candidateTransferItems" :target-keys="selectedCandidateKeys"
            :titles="submitForm.actionType === 'GRANT' ? ['可申请授予', '本次申请授予'] : ['可申请撤销', '本次申请撤销']"
            :render="item => item.title" show-search :disabled="!submitForm.targetUserId || !roleOptionsReady"
            :list-style="{ width: '46%', height: '280px' }" @change="selectCandidateRoles" />
          <p v-if="candidateLoading">正在核验可申请角色…</p>
          <p v-else-if="submitForm.targetUserId && roleOptionsReady && !roleOptions.length">当前没有可申请的角色或撤销来源。请核对目标用户和申请权限。</p>
          <p v-else-if="roleOptions.length === 500">最多显示 500 条结果，可按角色编码或名称缩小范围。</p>
          <a-button v-if="submitForm.targetUserId && (submitForm.actionType === 'REVOKE' || candidateError)"
            :loading="candidateLoading" :disabled="submitLoading" @click="refreshRoleOptions">
            {{ submitForm.actionType === 'REVOKE' ? '重新选择撤销来源' : '重试读取角色' }}
          </a-button>
        </a-form-item>
        <a-form-item v-if="submitForm.actionType === 'GRANT'" label="授权到期时间（可选）">
          <input v-model="submitForm.requestedEndTime" type="datetime-local" step="1" aria-label="授权到期时间" />
          <p>按本机时区选择；到期后授权失效。留空表示不设到期时间，审批人不能延长申请期限。</p>
        </a-form-item>
        <a-form-item label="说明">
          <a-textarea v-model:value="submitForm.reason" :rows="3" placeholder="可选" />
        </a-form-item>
      </a-form>
    </a-modal>

    <a-modal
      v-model:open="reviewOpen"
      :title="reviewMode === 'approve' ? '审批通过' : '审批拒绝'"
      :confirm-loading="reviewLoading"
      ok-text="确认"
      @ok="submitReview"
    >
      <dl v-if="reviewRecord" class="request-summary">
        <dt>申请</dt><dd>#{{ reviewRecord.id }}</dd>
        <dt>目标用户</dt>
        <dd><ApprovalIdentityLabel :name="reviewRecord.targetDisplayName" :identifier="reviewRecord.targetUsername" fallback="用户已不可用" /></dd>
        <dt>目标用户 ID</dt><dd>{{ reviewRecord.targetUserId }}</dd>
        <dt>角色</dt>
        <dd><ApprovalIdentityLabel :name="reviewRecord.roleName" :identifier="reviewRecord.roleCode" :fallback="reviewRecord.roleId" /></dd>
      </dl>
      <p v-if="reviewRecord?.targetAssignmentId">仅撤销来源 #{{ reviewRecord.targetAssignmentId }}（修订 {{ reviewRecord.targetAssignmentRevision }}）；不影响同角色其他来源。</p>
      <p v-if="reviewRecord?.actionType === 'GRANT'">授权到期时间：{{ formatExpiry(reviewRecord.requestedEndTime) }}。审批不改变该期限。</p>
      <a-form-item label="意见（可选）">
        <a-textarea v-model:value="reviewComment" :rows="3" />
      </a-form-item>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { useRoleAssignmentReview } from '@tiny-platform/ui-infrastructure/composables/useRoleAssignmentReview'
const proposalEffects = useRoleAssignmentReview()
const reviewEffects = useRoleAssignmentReview()

import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { message, theme } from 'ant-design-vue'
import ApprovalIdentityLabel from './ApprovalIdentityLabel.vue'
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons-vue'
import { useUiActionProjection } from '@tiny-platform/access-control-ui/composables/useUiActionProjection'
import { clearPlatformUserGrantIntent, isExactRoleApprovalId as isExactId, takePlatformUserGrantIntent } from '@tiny-platform/access-control-ui/composables/platformUserGrantIntent'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { listPlatformRoleOptions, type PlatformRoleOption } from '@tiny-platform/access-control-ui/api/platform-role'
import {
  type ApprovalTargetUser,
  type AssignmentTarget,
  type RoleApprovalId,
  approvePlatformRoleAssignmentRequest,
  cancelPlatformRoleAssignmentRequest,
  searchApprovalTargetUsers,
  listPlatformRoleAssignmentRequests,
  getPlatformRoleAssignmentRequest,
  rejectPlatformRoleAssignmentRequest,
  submitPlatformRoleAssignmentRequest,
  precheckPlatformRoleAssignmentRequest,
  type PlatformRoleAssignmentRequestItem,
} from '@tiny-platform/access-control-ui/api/platform-role-approval'
import { usePlatformScope } from '@tiny-platform/ui-infrastructure/composables/usePlatformScope'

const { token } = theme.useToken()
const { user } = useAuth()
const { isPlatformScope: declaredPlatformScope } = usePlatformScope()
const isPlatformScope = computed(() => declaredPlatformScope.value
  && user.value?.activeTenantId == null && user.value?.activeScopeId == null)
const route = useRoute()
const approvalPath = '/platform/role-assignment-requests'
const active = ref(false)
const pageActive = computed(() => active.value && route.path === approvalPath)
const activePlatformPage = computed(() => pageActive.value && isPlatformScope.value)
const presentation = useUiActionProjection(ref(approvalPath), activePlatformPage)
const canSubmit = computed(() => activePlatformPage.value && presentation.visible('submit'))
const canViewDetails = computed(() => isPlatformScope.value && presentation.visible('view'))
type ReviewAction = 'approve' | 'reject' | 'cancel'
function lacksRevokeSource(record: Pick<PlatformRoleAssignmentRequestItem, 'actionType' | 'targetAssignmentId' | 'targetAssignmentRevision'> | Record<string, any>) {
  return record.actionType === 'REVOKE' && (!record.targetAssignmentId || !record.targetAssignmentRevision)
}
function mayReview(record: Pick<PlatformRoleAssignmentRequestItem, 'allowedActions' | 'requestedEndTime' | 'actionType' | 'targetAssignmentId' | 'targetAssignmentRevision'> | Record<string, any>, action: ReviewAction) {
  return isPlatformScope.value && presentation.visible(action) && record.allowedActions?.includes(action)
    && (action !== 'approve' || !lacksRevokeSource(record))
    && (action !== 'approve' || !record.requestedEndTime || Date.parse(record.requestedEndTime) > Date.now())
}

// Server query and proposal checks drive presentation; cached permission strings are not decisions.
const queueDenied = ref(false)
const queueConflict = ref(false)
let contextGeneration = 0
let optionsGeneration = 0
const submitAllowed = ref(false)
const precheckLoading = ref(false)
const precheckError = ref('')
let precheckGeneration = 0
let precheckTimer: ReturnType<typeof setTimeout> | undefined
function invalidatePrecheck() {
  if (precheckTimer !== undefined) clearTimeout(precheckTimer)
  precheckTimer = undefined
  precheckError.value = ''
  ++precheckGeneration
  submitAllowed.value = false
  precheckLoading.value = false
}

const loading = ref(false)
const rows = ref<PlatformRoleAssignmentRequestItem[]>([])
const pagination = ref({
  current: 1,
  pageSize: 20,
  total: 0,
  showSizeChanger: true,
})

const filterTargetUserId = ref<RoleApprovalId | undefined>(undefined)
const filterStatus = ref<string | undefined>(undefined)

const roleOptions = ref<PlatformRoleOption[]>([])
const roleOptionsReady = ref(false)
const candidateLoading = ref(false)
const candidateError = ref('')
const roleKeyword = ref('')
const candidateKey = (r: PlatformRoleOption) => submitForm.value.actionType === 'REVOKE' ? `assignment:${r.assignmentId}` : String(r.roleId)
const selectedCandidateKeys = computed(() => submitForm.value.actionType === 'REVOKE'
  ? submitForm.value.assignmentTargets.map(r => `assignment:${r.assignmentId}`) : submitForm.value.roleIds.map(String))
const assignmentStatusLabels: Record<string, string> = { ACTIVE: '生效中', EXPIRED: '已到期', SCHEDULED: '未生效', DISABLED: '停用', REVOKED: '已撤销' }
const candidateTransferItems = computed(() => roleOptions.value.map(r => {
  const status = r.assignmentEffectiveStatus || r.assignmentStatus || ''
  const source = r.assignmentId
    ? ` · 来源#${r.assignmentId} / 修订${r.assignmentRevision} · ${r.assignmentStartTime || '—'} 至 ${r.assignmentEndTime || '无截止'}${status ? ` · ${assignmentStatusLabels[status] || status}` : ''}`
    : ''
  return { key: candidateKey(r), title: `${r.name} (${r.code})${source}` }
}))
const targetUserOptions = ref<{ value: RoleApprovalId; label: string }[]>([])
const targetSearchLoading = ref(false)
let targetSearchGeneration = 0
let targetSearchTimer: ReturnType<typeof setTimeout> | undefined
const userOption = (u: ApprovalTargetUser) => ({
  value: u.userId, label: `${u.username}${u.displayName ? ' · ' + u.displayName : ''}（ID：${u.userId}）`,
})
function scheduleTargetSearch(keyword: string) {
  if (!canSubmit.value || !submitOpen.value || lockedGrantTarget.value || entryMode.value !== 'search') return
  clearTimeout(targetSearchTimer)
  const generation = ++targetSearchGeneration
  targetSearchTimer = setTimeout(() => { void searchTargets(keyword, generation) }, 250)
}
async function searchTargets(keyword: string, generation = ++targetSearchGeneration) {
  if (!canSubmit.value || !submitOpen.value || lockedGrantTarget.value || entryMode.value !== 'search') return
  const context = contextGeneration
  targetSearchLoading.value = true
  try {
    const users = await searchApprovalTargetUsers(keyword)
    if (generation !== targetSearchGeneration || context !== contextGeneration || !submitOpen.value) return
    const selected = targetUserOptions.value.find(o => o.value === submitForm.value.targetUserId)
    const options = users.filter(user => isExactId(user.userId)).map(userOption)
    targetUserOptions.value = selected && !options.some(o => o.value === selected.value) ? [selected, ...options] : options
  } catch (failure: unknown) {
    if (generation !== targetSearchGeneration || context !== contextGeneration || !submitOpen.value) return
    targetUserOptions.value = targetUserOptions.value.filter(o => o.value === submitForm.value.targetUserId)
    const status = (failure as { response?: { status?: number } })?.response?.status
    message.error(status === 403 ? '当前权限无法查询目标用户' : '无法查询目标用户，请稍后重试')
  } finally { if (generation === targetSearchGeneration) targetSearchLoading.value = false }
}
function selectCandidateRoles(keys: (string | number)[]) {
  if (keys.length > 20) { message.warning('每次最多选择 20 个角色'); return }
  const selected = roleOptions.value.filter(r => keys.map(String).includes(candidateKey(r)))
  if (selected.some(role => !isExactId(role.roleId))) { message.warning('角色标识无效，请重新读取来源'); return }
  if (new Set(selected.map(r => String(r.roleId))).size !== selected.length) { message.warning('同一角色每次请选择一个明确来源'); return }
  if (submitForm.value.actionType === 'REVOKE' && selected.some(r => !r.assignmentId || !r.assignmentRevision)) return
  submitForm.value.roleIds = selected.map(r => r.roleId)
  submitForm.value.assignmentTargets = submitForm.value.actionType === 'REVOKE'
    ? selected.map(r => ({ roleId: r.roleId, assignmentId: String(r.assignmentId), expectedRevision: String(r.assignmentRevision) })) : []
}

const detailOpen = ref(false)
const detailLoading = ref(false)
const detailRecord = ref<PlatformRoleAssignmentRequestItem | null>(null)
let detailGeneration = 0
function clearDetail() {
  ++detailGeneration
  detailOpen.value = false
  detailLoading.value = false
  detailRecord.value = null
}
async function openDetail(id: RoleApprovalId) {
  if (!canViewDetails.value || !isExactId(id)) return
  const generation = ++detailGeneration
  detailRecord.value = null
  detailOpen.value = true
  detailLoading.value = true
  try {
    const current = await getPlatformRoleAssignmentRequest(id)
    if (!isExactId(current.id) || String(current.id) !== String(id)) throw new Error('申请详情与所选申请不一致')
    if (generation === detailGeneration) detailRecord.value = current
  } catch (error: any) {
    if (generation !== detailGeneration) return
    clearDetail()
    message.error(error?.message || '无法读取申请详情')
  } finally {
    if (generation === detailGeneration) detailLoading.value = false
  }
}

const submitOpen = ref(false)
const lockedGrantTarget = ref<ApprovalTargetUser>()
const submitLoading = ref(false)
const entryMode = ref<'search' | 'exact'>('search')
const exactRoleId = ref('')
const exactAssignmentId = ref('')
const exactAssignmentRevision = ref('')
const rejectedExactSource = ref('')
const submitForm = ref({
  targetUserId: undefined as RoleApprovalId | undefined,
  roleIds: [] as RoleApprovalId[],
  assignmentTargets: [] as AssignmentTarget[],
  actionType: 'GRANT' as 'GRANT' | 'REVOKE',
  reason: '' as string | undefined,
  requestedEndTime: '',
})

const reviewOpen = ref(false)
const reviewLoading = ref(false)
const reviewMode = ref<'approve' | 'reject'>('approve')
const reviewRecord = ref<PlatformRoleAssignmentRequestItem | null>(null)
const reviewComment = ref('')


const columns = [
  { title: 'ID', dataIndex: 'id', width: 72 },
  { title: '目标用户展示名', dataIndex: 'targetDisplayName', width: 168 },
  { title: '目标用户名', dataIndex: 'targetUsername', width: 200 },
  { title: '目标用户 ID', dataIndex: 'targetUserId', width: 176 },
  { title: '角色名称', dataIndex: 'roleName', width: 176 },
  { title: '角色编码', dataIndex: 'roleCode', width: 248 },
  { title: '动作', dataIndex: 'actionType', width: 88 },
  { title: '原角色分配 ID', dataIndex: 'targetAssignmentId', width: 180 },
  { title: '原分配版本', dataIndex: 'targetAssignmentRevision', width: 120 },
  { title: '状态', dataIndex: 'status', width: 104 },
  { title: '申请人', dataIndex: 'requestedBy', width: 88 },
  { title: '申请时间', dataIndex: 'requestedAt', width: 168 },
  { title: '授权到期时间', dataIndex: 'requestedEndTime', width: 200 },
  { title: '备注', key: 'note', ellipsis: true },
  { title: '操作', key: 'actions', width: 220, fixed: 'right' as const },
]

function formatExpiry(value?: string | null) {
  return value ? `${new Date(value).toLocaleString()}（本地时间）` : '不设到期时间'
}

function statusColor(status: string) {
  switch (status) {
    case 'APPLIED':
      return 'success'
    case 'PENDING':
      return 'processing'
    case 'FAILED':
      return 'error'
    case 'REJECTED':
    case 'CANCELED':
      return 'default'
    default:
      return 'blue'
  }
}



function syncFiltersFromRoute() {
  const q = route.query
  const tid = q.targetUserId
  if (tid != null && tid !== '') filterTargetUserId.value = isExactId(tid) ? tid : undefined
  const st = q.status
  filterStatus.value = typeof st === 'string' && st.length > 0 ? st : undefined
}

function refreshRoleOptions() {
  submitForm.value.roleIds = []
  submitForm.value.assignmentTargets = []
  proposalEffects.clear()
  invalidatePrecheck()
  void loadRoleOptions()
}

async function loadRoleOptions() {
  const generation = ++optionsGeneration
  const context = contextGeneration
  const { targetUserId, actionType } = submitForm.value
  roleOptions.value = []
  submitForm.value.assignmentTargets = []
  roleOptionsReady.value = false
  candidateError.value = ''
  candidateLoading.value = false
  if (!canSubmit.value || !submitOpen.value || !targetUserId) return
  candidateLoading.value = true
  try {
    const keyword = roleKeyword.value.trim()
    const options = await listPlatformRoleOptions({ limit: 500, targetUserId, actionType, ...(keyword ? { keyword } : {}) })
    if (generation !== optionsGeneration || context !== contextGeneration || !submitOpen.value) return
    roleOptions.value = actionType === 'REVOKE' ? options.filter(r => r.assignmentId && r.assignmentRevision) : options
    roleOptionsReady.value = true
  } catch (failure: any) {
    if (generation === optionsGeneration) {
      const detail = failure?.response?.data?.detail || failure?.response?.data?.message
      candidateError.value = failure?.response?.status === 409 && typeof detail === 'string' && detail
        ? detail : '无法读取可申请角色，请刷新重试'
    }
  } finally { if (generation === optionsGeneration) candidateLoading.value = false }
}

let queryGeneration = 0

async function loadTable() {
  const generation = ++queryGeneration
  if (!isPlatformScope.value) {
    return
  }
  loading.value = true
  try {
    const res = await listPlatformRoleAssignmentRequests({
      targetUserId: filterTargetUserId.value,
      status: filterStatus.value,
      current: pagination.value.current,
      pageSize: pagination.value.pageSize,
    })
    if (generation !== queryGeneration) return
    queueDenied.value = false
    queueConflict.value = false
    rows.value = res.records
    pagination.value.total = res.total
  } catch (e: any) {
    if (generation !== queryGeneration) return
    rows.value = []
    pagination.value.total = 0
    queueDenied.value = true
    queueConflict.value = e?.response?.status === 409
    reviewOpen.value = false
    reviewRecord.value = null
    clearDetail()
    if (!queueConflict.value) message.error(e?.message || '加载审批列表失败')
  } finally {
    if (generation === queryGeneration) loading.value = false
  }
}

function applyFilters() {
  pagination.value.current = 1
  loadTable()
}

function handleTableChange(pag: { current?: number; pageSize?: number }) {
  if (pag?.current != null) {
    pagination.value.current = pag.current
  }
  if (pag?.pageSize != null) {
    pagination.value.pageSize = pag.pageSize
  }
  loadTable()
}

function openSubmitModal(target?: ApprovalTargetUser) {
  if (!canSubmit.value) return
  submitOpen.value = false
  invalidatePrecheck()
  entryMode.value = 'search'
  exactRoleId.value = ''
  exactAssignmentId.value = ''
  exactAssignmentRevision.value = ''
  rejectedExactSource.value = ''
  lockedGrantTarget.value = target
  submitForm.value = {
    targetUserId: target?.userId,
    roleIds: [],
    assignmentTargets: [],
    actionType: 'GRANT',
    reason: '',
    requestedEndTime: '',
  }
  targetUserOptions.value = []
  submitOpen.value = true
}

function currentProposal() {
  const { targetUserId, actionType, reason } = submitForm.value
  const exact = entryMode.value === 'exact'
  if (lockedGrantTarget.value && (targetUserId !== lockedGrantTarget.value.userId || actionType !== 'GRANT' || exact)) return null
  const roleIds = exact ? [exactRoleId.value] : submitForm.value.roleIds
  const assignmentTargets = exact
    ? [{ roleId: exactRoleId.value, assignmentId: exactAssignmentId.value, expectedRevision: exactAssignmentRevision.value }]
    : submitForm.value.assignmentTargets
  if (!isExactId(targetUserId) || roleIds.length === 0 || roleIds.length > 20) return null
  if (exact && !isExactId(exactRoleId.value)) return null
  if (actionType === 'REVOKE' && (assignmentTargets.length !== roleIds.length || assignmentTargets.some(t =>
    !roleIds.includes(t.roleId) || !isExactId(t.assignmentId) || !isExactId(t.expectedRevision)))) return null
  let requestedEndTime: string | undefined
  if (actionType === 'GRANT' && submitForm.value.requestedEndTime) {
    const end = new Date(submitForm.value.requestedEndTime).getTime()
    if (!Number.isFinite(end) || end <= Date.now()) { precheckError.value = '授权到期时间必须晚于当前时间'; return null }
    requestedEndTime = new Date(end).toISOString()
  }
  return { targetUserId, roleIds: [...roleIds], actionType, reason: reason?.trim() || undefined,
    ...(requestedEndTime ? { requestedEndTime } : {}),
    ...(actionType === 'REVOKE' ? { assignmentTargets: assignmentTargets.map(t => ({ ...t })) } : {}) }
}

function exactSourceKey() {
  return JSON.stringify([submitForm.value.targetUserId, exactRoleId.value, exactAssignmentId.value, exactAssignmentRevision.value])
}

function revocationSourceReady() {
  if (submitForm.value.actionType !== 'REVOKE') return true
  return entryMode.value === 'exact' ? rejectedExactSource.value !== exactSourceKey() : roleOptionsReady.value
}

function invalidateRevocationCandidates(detail: unknown) {
  roleOptionsReady.value = false
  const exact = entryMode.value === 'exact'
  if (exact) rejectedExactSource.value = exactSourceKey()
  const nextStep = exact ? '请核对原分配 ID 和最新修订号后重新填写。' : '请重新选择撤销来源并核验。'
  candidateError.value = typeof detail === 'string' && detail
    ? `${detail}。${nextStep}`
    : `撤销申请发生冲突。${nextStep}`
}

async function checkProposal() {
  invalidatePrecheck()
  const proposal = currentProposal()
  if (!canSubmit.value || !submitOpen.value || !proposal
    || !revocationSourceReady()) return
  const generation = precheckGeneration
  const context = contextGeneration
  precheckLoading.value = true
  try {
    await precheckPlatformRoleAssignmentRequest({ ...proposal, activationReviewDigest: proposalEffects.digestFor([context, proposal]) })
    if (generation === precheckGeneration && context === contextGeneration && submitOpen.value) submitAllowed.value = true
  } catch (error: any) {
    if (generation === precheckGeneration) {
      submitAllowed.value = false
      if (proposalEffects.handle(error, [context, proposal])) { precheckError.value = '请确认能力范围后手动点击“重新核验申请”'; return }
      const detail = error?.response?.data?.detail || error?.response?.data?.message || error?.message || ''
      if (proposal.actionType === 'REVOKE' && error?.response?.status === 409) {
        invalidateRevocationCandidates(detail)
        return
      }
      precheckError.value = detail.includes('receipt-owned') || detail.includes('dedicated finite lifecycle')
        ? '所选角色包含受管治理角色，不能通过普通角色申请分配。请移除该角色后重新核验；当前入口不支持变更治理审批人员。'
        : detail || '当前申请未通过核验，请检查目标、角色和操作。'
    }
  } finally {
    if (generation === precheckGeneration) precheckLoading.value = false
  }
}

async function submitRequest() {
  const proposal = currentProposal()
  if (!canSubmit.value || !submitOpen.value || !submitAllowed.value || precheckLoading.value || submitLoading.value || !proposal
    || !revocationSourceReady()) return
  const context = contextGeneration
  const generation = precheckGeneration
  const draft = submitForm.value
  submitLoading.value = true
  try {
    // The server rechecks current sources, proposal facts and policy in the write transaction.
    const receipts = await submitPlatformRoleAssignmentRequest({ ...proposal, activationReviewDigest: proposalEffects.digestFor([context, proposal]) })
    if (context !== contextGeneration || generation !== precheckGeneration) return
    const expectedRoles = new Set(proposal.roleIds.map(String))
    const expectedSources = new Map(proposal.assignmentTargets?.map(source => [String(source.roleId), source]))
    const requestIds = new Set<string>()
    const matched = Array.isArray(receipts) && receipts.length === expectedRoles.size && receipts.every(receipt => {
      if (!receipt || !isExactId(receipt.id) || requestIds.has(String(receipt.id))
        || !isExactId(receipt.targetUserId) || String(receipt.targetUserId) !== String(proposal.targetUserId)
        || !isExactId(receipt.roleId) || !expectedRoles.delete(String(receipt.roleId))
        || receipt.actionType !== proposal.actionType || receipt.status !== 'PENDING') return false
      requestIds.add(String(receipt.id))
      if (proposal.actionType !== 'REVOKE') return true
      const source = expectedSources.get(String(receipt.roleId))
      return source != null && receipt.targetAssignmentId === source.assignmentId
        && receipt.targetAssignmentRevision === source.expectedRevision
    })
    if (!matched) {
      invalidatePrecheck()
      if (proposal.actionType === 'REVOKE') invalidateRevocationCandidates(undefined)
      candidateError.value = '提交结果尚未确认，请先核对审批列表中的申请记录。'
      await loadTable()
      return
    }
    message.success('申请已提交')
    submitOpen.value = false
    invalidatePrecheck()
    await loadTable()
  } catch (e: any) {
    if (context !== contextGeneration || generation !== precheckGeneration) return
    invalidatePrecheck()
    if (e?.response?.status === 403) {
      proposalEffects.clear()
      precheckError.value = '当前权限无法提交此申请。草稿已保留，请重新核验申请。'
      return
    }
    if (proposalEffects.handle(e, [context, proposal])) return
    if (proposal.actionType === 'REVOKE' && e?.response?.status === 409) {
      invalidateRevocationCandidates(e.response.data?.detail || e.response.data?.message)
      return
    }
    message.error(e?.message || '提交失败，请重新核验申请')
  } finally {
    if (context === contextGeneration && draft === submitForm.value) submitLoading.value = false
  }
}

watch(submitOpen, open => {
  if (open) return
  ++targetSearchGeneration
  clearTimeout(targetSearchTimer)
  targetSearchLoading.value = false
  submitLoading.value = false
  if (lockedGrantTarget.value) {
    lockedGrantTarget.value = undefined
    submitForm.value.targetUserId = undefined
  }
}, { flush: 'sync' })

watch([submitOpen, () => submitForm.value.targetUserId, () => submitForm.value.actionType], () => {
  roleKeyword.value = ''
  submitForm.value.roleIds = []
  submitForm.value.assignmentTargets = []
  if (submitForm.value.actionType === 'REVOKE') submitForm.value.requestedEndTime = ''
  invalidatePrecheck()
  if (entryMode.value === 'search') void loadRoleOptions()
}, { flush: 'sync' })

watch(entryMode, () => {
  ++optionsGeneration
  ++targetSearchGeneration
  clearTimeout(targetSearchTimer)
  targetSearchLoading.value = false
  candidateLoading.value = false
  candidateError.value = ''
  roleOptionsReady.value = false
  roleOptions.value = []
  targetUserOptions.value = []
  submitForm.value.targetUserId = undefined
}, { flush: 'sync' })

watch([submitOpen, entryMode, exactRoleId, exactAssignmentId, exactAssignmentRevision,
  () => submitForm.value.targetUserId, () => submitForm.value.roleIds.join(','), () => JSON.stringify(submitForm.value.assignmentTargets),
  () => submitForm.value.actionType, () => submitForm.value.reason, () => submitForm.value.requestedEndTime], () => {
  proposalEffects.clear()
  invalidatePrecheck()
  if (entryMode.value === 'exact' && revocationSourceReady()) candidateError.value = ''
  if (submitOpen.value && (entryMode.value === 'search' || revocationSourceReady()) && currentProposal()) {
    precheckLoading.value = true
    precheckTimer = setTimeout(() => { void checkProposal() }, 200)
  }
}, { flush: 'sync' })

function openReviewModal(mode: 'approve' | 'reject', record: PlatformRoleAssignmentRequestItem | Record<string, any>) {
  if (!isPlatformScope.value || !isExactId(record.id) || !rows.value.some(row => row.id === record.id && mayReview(row, mode))) return
  reviewMode.value = mode
  reviewRecord.value = record as PlatformRoleAssignmentRequestItem
  reviewEffects.clear()
  reviewComment.value = ''
  reviewOpen.value = true
}

async function submitReview() {
  const rec = reviewRecord.value
  if (!reviewOpen.value || !rec || !rows.value.some(row => row.id === rec.id && mayReview(row, reviewMode.value)) || reviewLoading.value) {
    return
  }
  const context = contextGeneration
  reviewLoading.value = true
  try {
    if (reviewMode.value === 'approve') {
      const result = await approvePlatformRoleAssignmentRequest(rec.id, reviewComment.value.trim() || undefined, reviewEffects.digestFor([context, rec.id, rec.status, rec.requestedEndTime, reviewComment.value, reviewMode.value]))
      if (context !== contextGeneration) return
      if (String(result?.id) !== String(rec.id) || result?.status !== 'APPLIED'
        || (rec.actionType === 'REVOKE' && (result.targetAssignmentId !== rec.targetAssignmentId
          || result.targetAssignmentRevision !== rec.targetAssignmentRevision))) {
        throw new Error('审批结果尚未确认，请重新读取申请状态')
      }
      message.success(rec.actionType === 'REVOKE' ? `已撤销来源 #${rec.targetAssignmentId}` : '已通过并写入角色绑定')
    } else {
      const result = await rejectPlatformRoleAssignmentRequest(rec.id, reviewComment.value.trim() || undefined)
      if (context !== contextGeneration) return
      if (String(result?.id) !== String(rec.id) || result?.status !== 'REJECTED') {
        throw new Error('拒绝结果尚未确认，请重新读取申请状态')
      }
      message.success('已拒绝')
    }
    reviewOpen.value = false
    await loadTable()
  } catch (e: any) {
    if (context !== contextGeneration) return
    if (reviewEffects.handle(e, [context, rec.id, rec.status, rec.requestedEndTime, reviewComment.value, reviewMode.value])) return
    if (e?.response?.status === 403) {
      reviewOpen.value = false
      reviewRecord.value = null
      message.error('当前权限不允许处理这笔申请')
      await loadTable()
      return
    }
    message.error(e?.message || '操作失败')
  } finally {
    if (context === contextGeneration) reviewLoading.value = false
  }
}

async function confirmCancel(record: PlatformRoleAssignmentRequestItem | Record<string, any>) {
  if (!isPlatformScope.value || !rows.value.some(row => row.id === record.id && mayReview(row, 'cancel'))) return
  const context = contextGeneration
  const requestId = record.id
  if (!isExactId(requestId)) {
    message.warning('缺少审批申请 ID，暂无法撤销')
    return
  }
  try {
    await cancelPlatformRoleAssignmentRequest(requestId)
    if (context !== contextGeneration) return
    message.success('已取消申请')
    await loadTable()
  } catch (e: any) {
    if (context !== contextGeneration) return
    message.error(e?.message || '撤销失败')
  }
}

watch(canViewDetails, allowed => { if (!allowed) clearDetail() }, { flush: 'sync' })
watch(canSubmit, allowed => {
  if (allowed) return
  invalidatePrecheck()
  ++targetSearchGeneration
  ++optionsGeneration
  clearTimeout(targetSearchTimer)
  submitOpen.value = false
  submitLoading.value = false
  roleOptionsReady.value = false
  targetUserOptions.value = []
  roleOptions.value = []
  proposalEffects.clear()
}, { flush: 'sync' })
watch(() => reviewRecord.value && mayReview(reviewRecord.value, reviewMode.value), allowed => {
  if (!allowed) { reviewOpen.value = false; reviewRecord.value = null; reviewEffects.clear() }
}, { flush: 'sync' })

const grantIntentKey = computed(() => pageActive.value ? route.query.grantIntent : undefined)
watch([grantIntentKey, () => route.query.targetUserId], (_, [previousKey]) => {
  if (previousKey) clearPlatformUserGrantIntent(previousKey)
  if (lockedGrantTarget.value) submitOpen.value = false
}, { flush: 'sync' })

watch([grantIntentKey, () => route.query.targetUserId, canSubmit, presentation.loading], ([key, targetUserId, allowed, loading]) => {
  if (!key || loading) return
  if (!allowed) {
    clearPlatformUserGrantIntent(key)
    return
  }
  const target = takePlatformUserGrantIntent(key, targetUserId, user.value?.userId ?? user.value?.id)
  if (target) openSubmitModal(target)
})

watch(
  () => route.query,
  () => {
    if (!pageActive.value) return
    syncFiltersFromRoute()
    if (isPlatformScope.value) {
      pagination.value.current = 1
      loadTable()
    }
  },
  { deep: true },
)

watch(
  [isPlatformScope, () => user.value?.id, () => user.value?.userId, () => user.value?.permissionsVersion,
    () => JSON.stringify([...runtimeAuthorities(user.value)].sort())],
  () => {
    if (grantIntentKey.value) clearPlatformUserGrantIntent(grantIntentKey.value)
    ++contextGeneration
    ++optionsGeneration
    ++queryGeneration
    invalidatePrecheck()
    queueDenied.value = false
    queueConflict.value = false
    submitLoading.value = false
    reviewLoading.value = false
    clearDetail()
    rows.value = []
    pagination.value.total = 0
    reviewOpen.value = false
    reviewRecord.value = null
    submitOpen.value = false
    roleOptions.value = []
    roleOptionsReady.value = false
    loading.value = false
    if (activePlatformPage.value) void loadTable()
  },
  { flush: 'sync' },
)

onBeforeUnmount(() => {
  active.value = false
  ++contextGeneration
  ++optionsGeneration
  ++queryGeneration
  ++detailGeneration
  ++targetSearchGeneration
  clearTimeout(targetSearchTimer)
  invalidatePrecheck()
})

function activatePage() {
  if (active.value) return
  active.value = true
  syncFiltersFromRoute()
  if (activePlatformPage.value) void loadTable()
}
onMounted(activatePage)
onActivated(activatePage)
onDeactivated(() => { active.value = false })
watch([reviewOpen, reviewComment, reviewMode, () => reviewRecord.value?.id, () => reviewRecord.value?.status, () => reviewRecord.value?.requestedEndTime], () => reviewEffects.clear(), { flush: 'sync' })
</script>

<style scoped>
.content-container {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: v-bind('token.colorBgContainer');
  color: v-bind('token.colorText');
}

.scope-guard-card {
  margin: 24px;
}

.content-card {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.platform-page-shell {
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.toolbar-container {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding: 12px 24px;
  border-bottom: 1px solid v-bind('token.colorBorderSecondary');
}

.table-title h1 {
  margin: 0;
  color: v-bind('token.colorTextHeading');
  font-size: 16px;
  font-weight: 600;
}

.form-container {
  padding: 16px 24px 0;
}

.approval-filters {
  row-gap: 8px;
}

.table-container {
  padding: 16px 24px 24px;
  flex: 1;
  min-height: 0;
}

.action-icon {
  cursor: pointer;
  font-size: 18px;
  color: #1677ff;
}

.request-summary {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 4px 16px;
  margin-bottom: 12px;
}

.request-summary dd {
  min-width: 0;
  margin: 0;
}

.platform-guard-card {
  margin: 24px;
  padding: 24px;
  border: 1px solid v-bind('token.colorInfoBorder');
  border-radius: 12px;
  background: linear-gradient(135deg, v-bind('token.colorInfoBg'), v-bind('token.colorBgContainer'));
}

.platform-guard-kicker {
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.08em;
  text-transform: uppercase;
  color: #1677ff;
}
</style>
