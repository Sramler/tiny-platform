<template>
  <div class="tenant-create-wizard" data-test="tenant-create-wizard">
    <a-alert type="info" show-icon message="租户开通需审批" description="选择已发布的原生基线，保存受控预览后提交。审批通过才创建租户及初始管理员。" />
    <a-alert v-if="error" class="mt-3" type="error" :message="error" />
    <a-alert v-if="submitted" class="mt-3" type="success" message="申请已提交，等待审批" :description="`申请 ${submitted.requestId}；流程 ${submitted.processInstanceId}`" data-test="wizard-submit-success" />
    <a-steps v-if="!submitted" :current="step" class="mt-3"><a-step title="基础信息" /><a-step title="初始化策略" /><a-step title="初始管理员" /><a-step title="确认" /></a-steps>
    <a-form v-if="!submitted" layout="vertical" class="mt-3" :disabled="busy || !!prepared || !platform">
      <div v-show="step === 1">
      <a-form-item label="开通流程定义">
        <a-select v-model:value="definitionId" :options="definitions.map(d => ({ value: d.id, label: `${d.name || d.key} · v${d.version}` }))" data-test="wizard-definition" />
      </a-form-item>
      <a-form-item label="已发布租户基线">
        <a-select :value="selected ? `${selected.templateAssetId}:${selected.templateVersion}` : undefined" :options="baselines.map(b => ({ value: `${b.templateAssetId}:${b.templateVersion}`, label: `${b.templateKey} · v${b.templateVersion}` }))" @change="selectBaseline" data-test="wizard-baseline" />
        <a-space><a-button :disabled="page === 0 || busy" @click="loadBaselines(page - 1)">上一页</a-button><a-button :disabled="(page + 1) * 20 >= total || busy" @click="loadBaselines(page + 1)">下一页</a-button></a-space>
      </a-form-item>
      <a-alert v-if="selected" type="info" :message="`基线 ${selected.templateAssetId} / ${selected.templateVersion}`" :description="selected.templateSha256" />
      <details v-if="baselinePayload"><summary>查看已授权的基线定义</summary><pre>{{ JSON.stringify(baselinePayload, null, 2) }}</pre></details>
      </div>
      <div v-show="step === 0">
      <a-form-item label="申请标题"><a-input v-model:value="input.requestTitle" data-test="wizard-title" /></a-form-item>
      <a-form-item label="申请原因"><a-textarea v-model:value="input.requestReason" data-test="wizard-reason" /></a-form-item>
      <a-form-item label="租户编码"><a-input v-model:value="input.tenantCode" data-test="wizard-code" /></a-form-item>
      <a-form-item label="租户名称"><a-input v-model:value="input.tenantName" data-test="wizard-name" /></a-form-item>
      <a-form-item label="套餐编码"><a-input v-model:value="input.planCode" data-test="wizard-plan" /></a-form-item>
      <a-form-item label="最大用户数"><a-input-number v-model:value="input.maxUsers" :min="1" :max="2147483647" :precision="0" data-test="wizard-users" /></a-form-item>
      <a-form-item label="最大存储 GB"><a-input-number v-model:value="input.maxStorageGb" :min="1" :max="2147483647" :precision="0" data-test="wizard-storage" /></a-form-item>
      </div>
      <div v-show="step === 2">
      <a-form-item label="初始管理员用户名"><a-input v-model:value="input.initialAdminUsername" data-test="wizard-admin" /></a-form-item>
      <a-form-item label="初始管理员密码"><a-input-password v-model:value="password" autocomplete="new-password" data-test="wizard-password" /></a-form-item>
      <a-form-item label="确认密码"><a-input-password v-model:value="confirmation" autocomplete="new-password" data-test="wizard-confirm-password" /></a-form-item>
      </div>
    </a-form>
    <div v-if="step === 3 && prepared && !submitted" class="mt-3" data-test="wizard-server-preview">
      <a-alert type="info" message="确认服务器保存的申请" description="确认只提交该预览的受限回执，修改表单需要生成新申请。" />
      <pre>{{ JSON.stringify(prepared.preview, null, 2) }}</pre>
      <p>流程定义：{{ prepared.processDefinitionId }}；输入摘要：{{ prepared.inputHash }}</p>
    </div>
    <a-space class="mt-3">
      <a-button @click="cancel">关闭</a-button>
      <a-button v-if="submitted" @click="goToInstances" data-test="wizard-go-instance">查看审批流程</a-button>
      <a-button v-else-if="step === 3 && prepared" :disabled="busy || !validConfirmation" type="primary" @click="submit" data-test="wizard-submit-create">确认提交审批</a-button>
      <a-button v-else-if="step === 3" :disabled="busy || !platform" type="primary" @click="prepare" data-test="wizard-precheck">保存预览</a-button>
      <a-button v-if="!submitted && step > 0 && !prepared" :disabled="busy" @click="step--">上一步</a-button>
      <a-button v-if="!submitted && step < 3" :disabled="busy || !platform" type="primary" @click="nextStep">下一步</a-button>
      <a-button v-if="prepared && !submitted" :disabled="busy" @click="modify">修改申请</a-button>
    </a-space>
  </div>
</template>
<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import request from '@tiny-platform/ui-infrastructure/utils/request'
import { createTenant, precheckTenantCreate, type TenantProvisionPrepared, type TenantProvisionSubmitted } from '@tiny-platform/tenant-ui/api/tenant'
const emit = defineEmits<{ (e: 'cancel'): void; (e: 'completed'): void }>()
const router = useRouter(), { user } = useAuth()
type Publication = { templateAssetId: string; templateVersion: string; templateKey: string; templateSha256: string }
type Definition = { id: string; key: string; name?: string; version: number }
const platform = computed(() => user.value?.activeScopeType === 'PLATFORM' && user.value?.activeScopeId == null && user.value?.activeTenantId == null)
const fingerprint = computed(() => JSON.stringify(user.value))
const definitionId = ref(''), definitions = ref<Definition[]>([]), baselines = ref<Publication[]>([]), selected = ref<Publication | null>(null), baselinePayload = ref<unknown>(null)
const step = ref(0)
const page = ref(0), total = ref(0), busy = ref(false), error = ref(''), password = ref(''), confirmation = ref('')
const prepared = ref<TenantProvisionPrepared | null>(null), submitted = ref<TenantProvisionSubmitted | null>(null)
let preparedContext = '', selectedContext = '', generation = 0, disposed = false
function newInput() { return { requestId: crypto.randomUUID(), requestTitle: '', requestReason: '', tenantCode: '', tenantName: '', planCode: '', maxUsers: 1, maxStorageGb: 1, initialAdminUsername: '' } }
const input = ref(newInput())
const validConfirmation = computed(() => platform.value && preparedContext === fingerprint.value && prepared.value?.processDefinitionId === definitionId.value)
function invalidate() { step.value = 0; input.value = newInput(); generation++; prepared.value = null; preparedContext = ''; selected.value = null; selectedContext = ''; baselinePayload.value = null; submitted.value = null; password.value = ''; confirmation.value = ''; baselines.value = []; definitions.value = []; definitionId.value = ''; error.value = ''; busy.value = false }
watch(fingerprint, () => { invalidate(); void load() })
onBeforeUnmount(() => { disposed = true; invalidate() })
onMounted(() => { void load() })
async function load() {
  if (!platform.value || disposed) return
  const identity = fingerprint.value, current = generation; busy.value = true
  try {
    const response = await request.get<{ content: Definition[] }>('/process/definitions', { params: { processKey: 'platform_tenant_onboarding', page: 0, size: 100 } })
    if (disposed || current !== generation || identity !== fingerprint.value) return
    definitions.value = (response.content || []).filter(d => d.key === 'platform_tenant_onboarding'); definitionId.value = definitions.value[0]?.id || ''
    await loadBaselines(0)
  } catch (reason: unknown) { if (!disposed && current === generation && identity === fingerprint.value) error.value = reason instanceof Error ? reason.message : '流程定义读取失败' }
  finally { if (current === generation) busy.value = false }
}
async function loadBaselines(next: number) {
  if (!platform.value || disposed) return
  const identity = fingerprint.value, current = generation; busy.value = true
  try {
    const response = await request.get<{ items: Publication[]; total: number }>('/platform/tenant-baselines', { params: { page: next, size: 20 } })
    if (disposed || current !== generation || identity !== fingerprint.value) return
    baselines.value = response.items; total.value = response.total; page.value = next
  } catch (reason: unknown) { if (current === generation) error.value = reason instanceof Error ? reason.message : '租户基线读取失败' }
  finally { if (current === generation) busy.value = false }
}
async function selectBaseline(value: unknown) {
  if (typeof value !== 'string') return
  selected.value = null; baselinePayload.value = null; selectedContext = ''; prepared.value = null
  const chosen = baselines.value.find(b => `${b.templateAssetId}:${b.templateVersion}` === value)
  if (!chosen || !platform.value) return
  const identity = fingerprint.value, current = ++generation; busy.value = true
  try {
    const response = await request.get<{ publication: Publication; payload: unknown }>(`/platform/tenant-baselines/${chosen.templateAssetId}`, { params: { version: chosen.templateVersion } })
    if (disposed || current !== generation || identity !== fingerprint.value) return
    if (response.publication.templateAssetId !== chosen.templateAssetId || response.publication.templateVersion !== chosen.templateVersion || response.publication.templateSha256 !== chosen.templateSha256) throw new Error('基线版本或原文摘要发生变化，请重新选择')
    selected.value = response.publication; baselinePayload.value = response.payload; selectedContext = identity
  } catch (reason: unknown) { if (current === generation) error.value = reason instanceof Error ? reason.message : '基线详情读取失败' }
  finally { if (current === generation) busy.value = false }
}
async function prepare() {
  if (!platform.value || !selected.value || selectedContext !== fingerprint.value || !definitionId.value) { error.value = '必须选择当前授权的流程定义及基线'; return }
  if (password.value !== confirmation.value || password.value.length < 6 || password.value.length > 20) { error.value = '密码须为 6–20 个字符且两次输入一致'; return }
  const identity = fingerprint.value, current = ++generation; busy.value = true; error.value = ''
  try {
    const receipt = await precheckTenantCreate({ expectedDefinitionId: definitionId.value, input: { ...input.value, initialAdminPassword: password.value, initialAdminConfirmPassword: confirmation.value, templateAssetId: selected.value.templateAssetId, templateVersion: selected.value.templateVersion, templateSha256: selected.value.templateSha256 } })
    if (disposed || current !== generation || identity !== fingerprint.value) return
    if (receipt.processDefinitionId !== definitionId.value || receipt.scopeType !== 'PLATFORM' || receipt.recordTenantId != null) throw new Error('预览不属于当前平台定义')
    prepared.value = receipt; preparedContext = identity; password.value = ''; confirmation.value = ''
  } catch (reason: unknown) { if (current === generation) error.value = reason instanceof Error ? reason.message : '申请预览失败' }
  finally { if (current === generation) busy.value = false }
}
async function submit() {
  if (!validConfirmation.value || !prepared.value) return
  const identity = fingerprint.value, current = ++generation; const receipt = prepared.value; busy.value = true; error.value = ''
  try {
    const result = await createTenant({ expectedDefinitionId: receipt.processDefinitionId, confirmationId: receipt.confirmationId })
    if (disposed || current !== generation || identity !== fingerprint.value) return
    if (result.status !== 'PENDING_APPROVAL') throw new Error('服务端未返回待审批状态')
    submitted.value = result; prepared.value = null; emit('completed')
  } catch (reason: unknown) { if (current === generation) error.value = reason instanceof Error ? reason.message : '审批提交失败' }
  finally { if (current === generation) busy.value = false }
}
function modify() { step.value = 0; prepared.value = null; preparedContext = ''; input.value.requestId = crypto.randomUUID() }
function nextStep() {
  error.value = ''
  if (step.value === 0 && (!input.value.requestTitle.trim() || !input.value.requestReason.trim() || !input.value.tenantCode.trim() || !input.value.tenantName.trim() || !input.value.planCode.trim() || !Number.isInteger(input.value.maxUsers) || input.value.maxUsers < 1 || !Number.isInteger(input.value.maxStorageGb) || input.value.maxStorageGb < 1)) { error.value = '请填写完整基础信息及明确的正整数配额'; return }
  if (step.value === 1 && (!selected.value || selectedContext !== fingerprint.value || !definitionId.value)) { error.value = '必须选择当前授权的流程定义及基线'; return }
  if (step.value === 2 && (!input.value.initialAdminUsername.trim() || password.value !== confirmation.value || password.value.length < 6 || password.value.length > 20)) { error.value = '请填写管理员用户名及两次一致的 6–20 字符密码'; return }
  if (step.value < 3) step.value++
}
function cancel() { invalidate(); emit('cancel') }
function goToInstances() { if (submitted.value) void router.push({ path: '/process/instances', query: { instanceId: submitted.value.processInstanceId } }) }
</script>
