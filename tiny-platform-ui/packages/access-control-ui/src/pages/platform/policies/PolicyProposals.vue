<script setup lang="ts">
import PolicyDocumentEditor from './PolicyDocumentEditor.vue'
import WorkloadSources from './WorkloadSources.vue'
import { useUiActionProjection } from '../../../composables/useUiActionProjection'
import { candidateForSubmit, baseEpoch } from './policyDocument'
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { isOperationVerificationRequired } from '@tiny-platform/ui-infrastructure/utils/operationVerification'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { policyPublicationApi as api, type PolicyProposal } from '../../../api/policy-publication'

const { user } = useAuth()
const platform = computed(() => user.value?.activeScopeType === 'PLATFORM'
  && user.value?.activeScopeId == null && user.value?.activeTenantId == null)
const activeTab = ref('')
const visitedWorkloads = ref(false)
const presentation = useUiActionProjection(ref('/platform/policies'), platform)
const policyTab = computed(() => platform.value)
const policyAccess = ref<'unknown' | 'allowed' | 'denied'>('unknown')
const workloadTab = computed(() => !presentation.loading.value && presentation.visible('workload-sources-tab'))
const rows = ref<PolicyProposal[]>([])
const page = ref(0)
const epoch = ref('')
const capabilities = ref<string[]>([])
const selected = ref<PolicyProposal | null>(null)
const selectedId = ref<string | null>(null)
const draft = ref('')
const configurationDocument = ref('')
const integerExample = JSON.stringify({ kind: 'compare', attribute: { namespace: 'RESOURCE', name: 'proposedMaxAssignments' }, operator: 'LTE', expected: { kind: 'integer', value: '10' } }, null, 2)
const loading = ref(false)
const actionBusy = ref(false)
const error = ref('')
const notice = ref('')
const verificationPending = ref(false)
const draftError = ref('')
let listGeneration = 0
let detailGeneration = 0
let identityGeneration = 0
let disposed = false
let timer: ReturnType<typeof setInterval> | undefined

function clear() {
  ++listGeneration; ++detailGeneration; ++identityGeneration
  rows.value = []; capabilities.value = []; selected.value = null; selectedId.value = null
  verificationPending.value = false
  draftError.value = ''
  epoch.value = ''; draft.value = ''; configurationDocument.value = ''; notice.value = ''; error.value = ''; loading.value = false; actionBusy.value = false
}
async function detail(id: string) {
  if (!platform.value || !policyTab.value || activeTab.value !== 'policies' || disposed) return
  const generation = ++detailGeneration
  selectedId.value = id
  if (selected.value?.id === id) selected.value = { ...selected.value, allowedActions: [] }
  else selected.value = null
  try {
    const result = await api.detail(id)
    if (disposed || generation !== detailGeneration) return
    selected.value = result
  } catch {
    if (disposed || generation !== detailGeneration) return
    selected.value = null
    error.value = '无法读取当前提案，请确认权限和提案状态后重试。'
  }
}
async function load() {
  if (!platform.value || !policyTab.value || activeTab.value !== 'policies' || disposed) return
  verificationPending.value = false
  const generation = ++listGeneration
  ++detailGeneration
  if (selected.value) selected.value = { ...selected.value, allowedActions: [] }
  loading.value = true
  try {
    const result = await api.list(page.value)
    if (disposed || generation !== listGeneration) return
    policyAccess.value = 'allowed'
    rows.value = result.items; epoch.value = result.policyEpoch; capabilities.value = result.allowedActions
    configurationDocument.value = result.configurationDocument ?? ''
    error.value = ''
    if (selectedId.value) await detail(selectedId.value)
  } catch (cause: any) {
    if (disposed || generation !== listGeneration) return
    if (cause?.response?.status === 403) policyAccess.value = 'denied'
    rows.value = []; capabilities.value = []; selected.value = null; selectedId.value = null
    configurationDocument.value = ''
    ++detailGeneration
    error.value = '无法读取策略发布队列。当前权限不足或服务不可用，请刷新后重试。'
  } finally {
    if (generation === listGeneration) loading.value = false
  }
}
function useCurrentConfiguration() {
  if (!configurationDocument.value || actionBusy.value || loading.value) return
  draft.value = configurationDocument.value
  verificationPending.value = false
  notice.value = '已载入当前配置草稿，请修改、审阅后手动提交。'
}
async function submit() {
  if (!platform.value || !policyTab.value || activeTab.value !== 'policies' || disposed || actionBusy.value || loading.value || !capabilities.value.includes('propose') || !draft.value.trim() || !epoch.value) return
  const identity = identityGeneration
  actionBusy.value = true
  verificationPending.value = false
  try {
    if (draftError.value) { error.value = draftError.value; return }
    const result = await api.propose(baseEpoch(draft.value, epoch.value), candidateForSubmit(draft.value, configurationDocument.value))
    if (disposed || identity !== identityGeneration) return
    notice.value = `提案 ${result.id} 已提交，需由另一位有权限的人员审批。`
    draft.value = ''; page.value = 0; await load()
  } catch (cause) {
    if (!disposed && identity === identityGeneration) {
      verificationPending.value = isOperationVerificationRequired(cause)
      error.value = verificationPending.value
        ? '提交需要二次验证。候选文档和基础版本已保留，验证后请再次确认提交；不会自动重试。'
        : '提交失败。请检查策略文档、当前权限和基础版本；提案不会自动重试。'
    }
  } finally { if (!disposed && identity === identityGeneration) actionBusy.value = false }
}
async function approve() {
  const proposal = selected.value
  if (!platform.value || !policyTab.value || activeTab.value !== 'policies' || disposed || actionBusy.value || loading.value || !proposal?.allowedActions.includes('approve')) return
  const identity = identityGeneration
  actionBusy.value = true
  verificationPending.value = false
  selected.value = { ...proposal, allowedActions: [] }
  try {
    await api.approve(proposal.id, proposal.digest)
    if (disposed || identity !== identityGeneration) return
    notice.value = '策略发布成功。'; await load()
  } catch (cause) {
    if (!disposed && identity === identityGeneration) {
      verificationPending.value = isOperationVerificationRequired(cause)
      if (verificationPending.value) {
        selected.value = proposal
        selectedId.value = proposal.id
        error.value = '审批需要二次验证。已保留当前提案和已审阅摘要，验证后请再次确认批准；不会自动发布。'
      } else {
        error.value = '发布未完成。权限、版本或提案状态可能已变化，请重新读取并审阅后操作。'
        selected.value = null; selectedId.value = null
      }
    }
  } finally { if (!disposed && identity === identityGeneration) actionBusy.value = false }
}
function refreshVisible() {
  if (policyAccess.value === 'allowed' && policyTab.value && activeTab.value === 'policies' && !document.hidden && !loading.value && !actionBusy.value && !verificationPending.value) void load()
}
function changePage(delta: number) { page.value += delta; selected.value = null; selectedId.value = null; void load() }
// Compare canonical values, not a newly allocated array on every principal refresh.
watch(() => JSON.stringify([user.value?.id, user.value?.userId, user.value?.activeTenantId, user.value?.activeScopeType,
  user.value?.activeScopeId, user.value?.permissionsVersion, [...runtimeAuthorities(user.value)].sort()]), () => {
  clear(); policyAccess.value = 'unknown'; activeTab.value = ''; page.value = 0
  if (!presentation.loading.value && platform.value) { activeTab.value = workloadTab.value ? 'workloads' : 'policies'; if (activeTab.value === 'policies') void load() }
}, { immediate: true, flush: 'sync' })
watch([platform, workloadTab, () => presentation.loading.value], ([eligible, workload, pending]) => {
  if (!eligible || pending) return
  if (!activeTab.value || activeTab.value === 'workloads' && !workload)
    activeTab.value = workload ? 'workloads' : 'policies'
  if (activeTab.value === 'policies' && policyAccess.value === 'unknown' && !loading.value) void load()
  if (activeTab.value === 'workloads') visitedWorkloads.value = true
}, { immediate: true, flush: 'sync' })
watch(activeTab, tab => {
  if (tab === 'policies' && policyTab.value && !loading.value) void load()
  if (tab === 'workloads') visitedWorkloads.value = true
})
onMounted(() => {
  timer = setInterval(refreshVisible, 15_000)
  window.addEventListener('focus', refreshVisible); window.addEventListener('online', refreshVisible)
})
onUnmounted(() => {
  disposed = true; clear(); clearInterval(timer)
  window.removeEventListener('focus', refreshVisible); window.removeEventListener('online', refreshVisible)
})
</script>

<template>
  <div class="policy-page">
    <a-tabs v-if="policyTab || workloadTab" v-model:activeKey="activeTab" type="card"><a-tab-pane v-if="policyTab" key="policies" tab="策略发布" /><a-tab-pane v-if="workloadTab" key="workloads" tab="工作负载来源" /></a-tabs>
    <WorkloadSources v-if="workloadTab && visitedWorkloads" v-show="activeTab === 'workloads'" :allow-propose="presentation.visible('workload-source-propose')" :allow-approve="presentation.visible('workload-source-approve')" :allow-revoke="presentation.visible('workload-source-revoke')" />
    <a-alert v-if="!policyTab && !workloadTab && !presentation.loading.value" type="info" message="当前没有可访问的治理内容。" />
    <div v-if="policyTab" v-show="activeTab === 'policies'" class="policy-content">
    <a-card title="策略发布">
      <p>提交候选策略，由另一位授权人员审阅并发布。审批前会重新核对双方权限和策略版本。</p>
      <a-alert v-if="!platform" type="info" message="请切换到平台作用域后访问策略发布。" show-icon />
      <template v-else>
        <a-alert v-if="error" type="error" :message="error" role="alert" show-icon />
        <a-alert v-if="notice" type="success" :message="notice" show-icon />
        <a-space class="toolbar">
          <span>当前策略版本：{{ epoch || '—' }}</span>
          <a-button :loading="loading" :disabled="actionBusy" @click="load()">刷新</a-button>
        </a-space>
        <section v-if="capabilities.includes('propose')" class="proposal-form">
          <a-space class="configuration-toolbar">
            <label for="policy-candidate">候选策略文档</label>
            <a-popconfirm title="替换当前草稿？" :disabled="!draft.trim()" @confirm="useCurrentConfiguration">
              <a-button :disabled="!configurationDocument || actionBusy || loading" @click="!draft.trim() && useCurrentConfiguration()">载入当前配置</a-button>
            </a-popconfirm>
          </a-space>
          <PolicyDocumentEditor v-model:value="draft" :catalogue="configurationDocument" :disabled="actionBusy || loading" @validation="v => draftError = v" />
          <details class="policy-integer-help">
            <summary>高级文档与整数条件格式</summary>
            <p>整数值使用带引号的十进制字符串，范围为有符号 64 位整数；不接受小数、指数或隐式类型转换。比较支持 LT、LTE、GT、GTE，并且必须使用该动作已注册的整数属性。</p>
            <pre>{{ integerExample }}</pre>
          <textarea id="policy-candidate" v-model="draft" :maxlength="1048576" :disabled="actionBusy" rows="10" spellcheck="false" />
          </details>
          <a-button type="primary" :loading="actionBusy" :disabled="!draft.trim() || loading || !!draftError" @click="submit">提交提案</a-button>
        </section>
        <table aria-label="策略发布提案">
          <thead><tr><th>提案</th><th>基础版本</th><th>提交人</th><th>状态</th><th>失效时间</th><th>操作</th></tr></thead>
          <tbody><tr v-for="row in rows" :key="row.id">
            <td>{{ row.id }}</td><td>{{ row.baseEpoch }}</td><td>{{ row.proposedBy }}</td>
            <td>{{ row.status === 'APPLIED' ? '已发布' : '待审批' }}</td><td>{{ row.expiresAt }}</td>
            <td><a-button v-if="row.allowedActions.includes('view')" :disabled="actionBusy" @click="detail(row.id)">审阅</a-button></td>
          </tr></tbody>
        </table>
        <p v-if="!loading && !rows.length && !error">暂无可读取的提案。</p>
        <a-space class="toolbar">
          <a-button :disabled="page === 0 || loading || actionBusy" @click="changePage(-1)">上一页</a-button>
          <span>第 {{ page + 1 }} 页</span>
          <a-button :disabled="rows.length < 20 || loading || actionBusy" @click="changePage(1)">下一页</a-button>
        </a-space>
      </template>
    </a-card>
    <a-card v-if="selected" title="审阅候选策略">
      <p>提案：{{ selected.id }} · 基础版本：{{ selected.baseEpoch }}</p>
      <p class="digest">摘要：{{ selected.digest }}</p>
      <PolicyDocumentEditor :value="selected.document || ''" :catalogue="configurationDocument" readonly />
      <details><summary>查看原始文档</summary><pre>{{ selected.document }}</pre></details>
      <a-button v-if="selected.allowedActions.includes('approve')" type="primary" :loading="actionBusy" :disabled="loading" @click="approve">批准并发布已审阅版本</a-button>
    </a-card>
    </div>
  </div>
</template>

<style scoped>
.policy-content { display: grid; gap: 16px; }
.policy-page { display: grid; gap: 16px; padding: 20px; }
.toolbar { margin: 16px 0; }
.proposal-form { display: grid; gap: 10px; margin: 16px 0; }
textarea { width: 100%; padding: 12px; border: 1px solid #d9d9d9; border-radius: 6px; font-family: monospace; }
table { width: 100%; border-collapse: collapse; }
th, td { text-align: left; padding: 10px 8px; border-bottom: 1px solid #f0f0f0; overflow-wrap: anywhere; }
pre { max-height: 480px; overflow: auto; padding: 16px; background: #fafafa; white-space: pre-wrap; overflow-wrap: anywhere; }
.digest { overflow-wrap: anywhere; }
</style>
