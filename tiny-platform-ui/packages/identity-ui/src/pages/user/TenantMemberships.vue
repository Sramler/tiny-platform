<template>
  <a-card title="租户成员">
    <a-alert v-if="!canList" type="info" message="请切换到目标租户，并取得成员查询入口及列表权限。" />
    <template v-else>
      <a-space class="membership-toolbar">
        <a-button :loading="loading" @click="load">刷新成员</a-button>
        <a-button v-if="can('join')" type="primary" :disabled="saving" @click="prepareJoin('join')">添加已有账号</a-button>
        <a-button v-if="can('invite')" :disabled="saving" @click="prepareJoin('invite')">邀请已有账号</a-button>
        <a-button v-if="can('suspend')" :disabled="saving || !selected.length || !selected.every(row => row.status === 'ACTIVE')" @click="prepare(selected, 'suspend')">批量暂停</a-button>
        <a-button v-if="can('resume')" :disabled="saving || !selected.length || !selected.every(row => row.status === 'SUSPENDED')" @click="prepare(selected, 'resume')">批量恢复</a-button>
        <a-button v-if="can('remove')" danger :disabled="saving || !selected.length || !selected.every(row => ['ACTIVE', 'SUSPENDED'].includes(row.status))" @click="prepare(selected, 'remove')">批量退出</a-button>
        <span>暂停仅停止当前租户的成员资格；退出后不能直接恢复。</span>
      </a-space>
      <a-alert v-if="error" type="error" :message="error" show-icon />
      <a-table :data-source="rows" :columns="columns" row-key="membershipId" :loading="loading" :pagination="false" :row-selection="rowSelection">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'status'">{{ labels[record.status as TenantMembership['status']] ?? '状态待核对' }}</template>
          <template v-if="column.key === 'actions'">
            <a-space v-if="record.userId !== actorId">
              <a-button v-if="record.status === 'ACTIVE' && can('suspend')" :disabled="saving" @click="prepare([record as TenantMembership], 'suspend')">暂停资格</a-button>
              <a-button v-if="record.status === 'SUSPENDED' && can('resume')" :disabled="saving" @click="prepare([record as TenantMembership], 'resume')">恢复资格</a-button>
              <a-button v-if="['ACTIVE', 'SUSPENDED'].includes(record.status) && can('remove')" danger :disabled="saving" @click="prepare([record as TenantMembership], 'remove')">退出租户</a-button>
            </a-space>
          </template>
        </template>
      </a-table>
      <a-pagination :current="page" :page-size="20" :total="total" :show-size-changer="false" @change="changePage" />
    </template>
    <TenantMemberCommandDialog v-if="joinContext && joinMode === 'join'" operation="join"
      :tenant-label="tenantLabel" v-model:account-id="joinUserId" :pending="saving" :error="joinError"
      @cancel="cancelJoin" @confirm="submitJoin" />
    <a-modal v-else-if="joinContext && joinMode === 'invite'" :open="true" title="邀请已有账号"
      :ok-text="invitation ? '完成' : '生成邀请'" cancel-text="取消"
      :confirm-loading="saving" :closable="!saving" :mask-closable="false"
      @cancel="cancelJoin" @ok="submitJoin">
      <template v-if="invitation">
        <a-form-item label="邀请编号">
          <a-input :value="invitation.invitationId" readonly />
        </a-form-item>
        <p>请将邀请编号交给受邀账号。有效期至 {{ new Date(invitation.expiresAt).toLocaleString() }}。</p>
      </template>
      <a-form v-else layout="vertical" @submit.prevent="submitJoin">
        <a-form-item label="账号 ID" html-for="membership-join-user">
          <a-input id="membership-join-user" v-model:value="joinUserId" :maxlength="19" :disabled="saving" />
        </a-form-item>
        <a-form-item label="有效期至" html-for="membership-invitation-expiry">
          <input id="membership-invitation-expiry" v-model="inviteExpiry" type="datetime-local" :disabled="saving">
        </a-form-item>
        <a-alert v-if="joinError" type="error" :message="joinError" show-icon />
      </a-form>
    </a-modal>
    <TenantMemberCommandDialog v-if="confirmation?.operation === 'remove'" operation="remove"
      :tenant-label="tenantLabel" :member-labels="confirmation.members.map(member => '账号 ID ' + member.userId)"
      :pending="saving" @cancel="cancel" @confirm="submit" />
    <a-modal v-else-if="confirmation" :open="true" title="确认成员变更" ok-text="确定" cancel-text="取消" :confirm-loading="saving" :closable="!saving" :mask-closable="false" @cancel="cancel" @ok="submit">
      <p v-if="confirmation">对 {{ confirmation.members.length }} 名成员执行“{{ operationLabels[confirmation.operation] }}”？</p>
      <p>此操作只影响当前租户的成员资格。</p>
    </a-modal>
  </a-card>
</template>
<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import TenantMemberCommandDialog from './TenantMemberCommandDialog.vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { useUiActionProjection } from '@tiny-platform/access-control-ui/composables/useUiActionProjection'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { inviteTenantMembership, joinTenantMembership, type TenantMembershipInvitation, listTenantMemberships, changeTenantMembership, changeTenantMemberships, type TenantMembership, type MembershipOperation } from '../../api/tenantMembership'
const { user } = useAuth()
const actorId = computed(() => String(user.value?.userId ?? user.value?.id ?? ''))
const tenantLabel = computed(() => '租户 ID ' + user.value?.activeTenantId)
const authorities = computed(() => new Set(runtimeAuthorities(user.value)))
const exactTenant = computed(() => user.value?.activeScopeType === 'TENANT' && Number(user.value?.activeTenantId) > 0 && String(user.value?.activeScopeId) === String(user.value?.activeTenantId))
const projection = useUiActionProjection(ref('/system/user'), exactTenant)
const can = (verb: string) => exactTenant.value && authorities.value.has(`identity:membership:${verb}`) && projection.visible(verb === 'list' ? 'memberships' : `tenant-membership-${verb}`)
const canList = computed(() => exactTenant.value && authorities.value.has('identity:membership:list')
  && (projection.visible('memberships') || ['join', 'invite', 'remove'].some(can)))
const context = computed(() => JSON.stringify([user.value?.userId ?? user.value?.id, user.value?.activeTenantId, user.value?.activeScopeType, user.value?.activeScopeId, user.value?.permissionsVersion, [...authorities.value].sort(), ['list', 'join', 'invite', 'suspend', 'resume', 'remove'].map(can)]))
const rows = ref<TenantMembership[]>([]), total = ref(0), page = ref(1), loading = ref(false), error = ref('')
const pendingWrite = ref<symbol | null>(null)
const saving = computed(() => pendingWrite.value !== null)
const selectedKeys = ref<string[]>([])
const selected = computed(() => rows.value.filter(row => selectedKeys.value.includes(row.membershipId)))
const rowSelection = computed(() => ({ selectedRowKeys: selectedKeys.value, onChange: (keys: (string | number)[]) => { if (!saving.value) selectedKeys.value = keys.map(String) }, getCheckboxProps: (row: TenantMembership) => ({ disabled: saving.value || row.userId === actorId.value || row.status === 'LEFT' }) }))
const confirmation = ref<{ members: TenantMembership[]; operation: MembershipOperation; context: string } | null>(null)
const joinContext = ref<string | null>(null)
const joinUserId = ref('')
const joinMode = ref<'join' | 'invite'>('join')
const inviteExpiry = ref('')
const invitation = ref<TenantMembershipInvitation | null>(null)
const joinError = ref('')
const labels = { ACTIVE: '有效', SUSPENDED: '已暂停', LEFT: '已退出' }
const operationLabels = { suspend: '暂停资格', resume: '恢复资格', remove: '退出租户' }
const columns = [{ title: '用户 ID', dataIndex: 'userId', key: 'userId' }, { title: '成员状态', key: 'status' }, { title: '操作', key: 'actions' }]
let generation = 0, disposed = false
async function load() {
  if (!canList.value) return
  const captured = context.value, request = ++generation
  loading.value = true; confirmation.value = null; selectedKeys.value = []; error.value = ''; rows.value = []; total.value = 0
  try {
    const result = await listTenantMemberships(page.value - 1, 20)
    if (disposed || request !== generation || captured !== context.value) return
    if (result.items.some(row => row.tenantId !== String(user.value?.activeTenantId))) throw new Error('成员上下文已变化，请刷新重试')
    rows.value = result.items; total.value = result.total
  } catch (failure) {
    if (!disposed && request === generation && captured === context.value) error.value = failure instanceof Error ? failure.message : '读取成员失败'
  } finally { if (!disposed && request === generation && captured === context.value) loading.value = false }
}
function prepareJoin(mode: 'join' | 'invite') {
  if (!canList.value || !can(mode) || saving.value) return
  joinMode.value = mode
  inviteExpiry.value = ''
  invitation.value = null
  joinUserId.value = ''
  joinError.value = ''
  joinContext.value = context.value
}
function cancelJoin() {
  if (!saving.value) joinContext.value = null
}
async function submitJoin() {
  const captured = joinContext.value
  if (!captured || captured !== context.value || saving.value || !canList.value || !can(joinMode.value)) return
  if (invitation.value) { joinContext.value = null; invitation.value = null; return }
  if (joinUserId.value.trim() === actorId.value) { joinError.value = '不能变更自己的成员资格'; return }
  const attempt = Symbol()
  pendingWrite.value = attempt
  const current = () => !disposed && pendingWrite.value === attempt && captured === context.value && joinContext.value === captured
  joinError.value = ''
  try {
    if (joinMode.value === 'invite') {
      const expiry = new Date(inviteExpiry.value)
      if (!Number.isFinite(expiry.getTime()) || expiry.getTime() <= Date.now()) throw new Error('请选择未来的有效期')
      const result = await inviteTenantMembership(joinUserId.value.trim(), expiry.toISOString())
      if (!current()) return
      if (result.tenantId !== String(user.value?.activeTenantId)) throw new Error('邀请上下文已变化，请刷新重试')
      invitation.value = result
      return
    }
    const member = await joinTenantMembership(joinUserId.value.trim())
    if (!current()) return
    if (member.tenantId !== String(user.value?.activeTenantId)) throw new Error('成员上下文已变化，请刷新重试')
    joinContext.value = null
    page.value = 1
    await load()
  } catch (failure) {
    if (current()) {
      joinError.value = failure instanceof Error ? failure.message : '添加账号失败'
    }
  } finally {
    if (pendingWrite.value === attempt) pendingWrite.value = null
  }
}
function prepare(members: TenantMembership[], operation: MembershipOperation) {
  if (!can(operation) || saving.value || members.length < 1 || members.length > 50 || members.some(member => member.userId === actorId.value || !rows.value.some(row => row.membershipId === member.membershipId && row.revision === member.revision))) return
  confirmation.value = { members: members.map(member => ({ ...member })), operation, context: context.value }
}
function cancel() { if (!saving.value) confirmation.value = null }
async function submit() {
  const pending = confirmation.value
  if (!pending || saving.value || pending.context !== context.value || !can(pending.operation)) return
  const attempt = Symbol()
  pendingWrite.value = attempt
  error.value = ''
  try {
    if (pending.members.length === 1) await changeTenantMembership(pending.members[0]!, pending.operation)
    else await changeTenantMemberships(pending.members, pending.operation)
    if (disposed || pending.context !== context.value || confirmation.value !== pending) return
    confirmation.value = null; await load()
  } catch (failure) {
    if (!disposed && pending.context === context.value && confirmation.value === pending) { confirmation.value = null; error.value = failure instanceof Error ? failure.message : '成员变更失败，请刷新后重试' }
  } finally { if (pendingWrite.value === attempt) pendingWrite.value = null }
}
function changePage(value: number) { if (saving.value) return; page.value = value; confirmation.value = null; void load() }
watch(context, () => { generation++; joinContext.value = null; invitation.value = null; inviteExpiry.value = ''; joinUserId.value = ''; joinError.value = ''; selectedKeys.value = []; rows.value = []; total.value = 0; page.value = 1; confirmation.value = null; loading.value = false; pendingWrite.value = null; error.value = ''; if (canList.value) void load() }, { immediate: true, flush: 'sync' })
onBeforeUnmount(() => { disposed = true; generation++; confirmation.value = null })
</script>
<style scoped>.membership-toolbar { margin-bottom: 16px; }</style>
