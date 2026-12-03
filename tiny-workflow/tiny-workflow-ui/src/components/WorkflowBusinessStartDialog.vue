<template>
  <a-modal :open="open" title="确认业务申请与流程版本" width="900px" :confirm-loading="submitting || preparing" :ok-text="confirmed ? '提交申请' : '预览申请'" @ok="confirm" @cancel="cancel">
    <a-alert type="info" :message="`流程：${definition?.name || definition?.key} · 版本 ${definition?.version} · ${definition?.id}`" show-icon />
    <a-form layout="vertical" class="business-input">
      <a-form-item label="申请编号"><a-input v-model:value="requestId" :disabled="confirmed || submitting || preparing" :maxlength="128" /></a-form-item>
      <a-form-item label="申请标题"><a-input v-model:value="requestTitle" :disabled="confirmed || submitting || preparing" :maxlength="200" /></a-form-item>
      <a-form-item label="申请理由"><a-textarea v-model:value="requestReason" :disabled="confirmed || submitting || preparing" :maxlength="2000" /></a-form-item>
      <a-space v-if="!confirmed && ['platform_role_baseline_change','platform_permission_publish'].includes(definition?.key ?? '')" class="snapshot-actions">
        <a-input v-model:value="snapshotId" placeholder="目标角色或权限 ID" />
        <a-button :loading="snapshotLoading" @click="readRole">读取完整角色快照</a-button>
        <a-button :loading="snapshotLoading" @click="readPermission">读取权限快照</a-button>
      </a-space>
      <a-alert v-if="definition?.key === 'platform_template_publish'" type="info" show-icon message="模板须显式填写 schemaVersion、templateKind、roles、carriers 和 policies；每项策略包含 id、action、effect、原生 condition 和 obligations。当前不接受非空 obligations。" />
      <a-alert v-if="definition?.key === 'platform_tenant_onboarding'" type="info" show-icon message="租户创建须选择已发布模板的稳定 ID、明确版本及服务端原文摘要；同名模板与浏览器自行计算的摘要不能代替发布凭据。" />
      <a-space v-if="definition?.key === 'platform_tenant_onboarding' && !confirmed" class="snapshot-actions" wrap>
        <a-button :loading="baselineLoading" :disabled="preparing || submitting" @click="loadBaselines(0)">查询已发布租户基线</a-button>
        <a-select v-model:value="baselineChoice" placeholder="选择稳定模板和版本" style="min-width: 260px" :disabled="baselineLoading || preparing || submitting" :options="baselines.map(item => ({ value: item.templateAssetId + ':' + item.templateVersion, label: item.templateKey + ' · v' + item.templateVersion }))" />
        <a-button :disabled="!baselineChoice || baselineLoading || preparing || submitting" @click="readBaseline">读取并采用完整基线</a-button>
        <a-button :disabled="baselinePage === 0 || baselineLoading || preparing || submitting" @click="loadBaselines(baselinePage - 1)">上一页</a-button>
        <a-button :disabled="(baselinePage + 1) * 20 >= baselineTotal || baselineLoading || preparing || submitting" @click="loadBaselines(baselinePage + 1)">下一页</a-button>
      </a-space>
      <pre v-if="baselinePreview" class="confirmed-input">{{ baselinePreview }}</pre>
      <a-form-item label="业务输入（JSON）"><a-textarea v-model:value="inputText" :disabled="confirmed || submitting || preparing" :rows="12" spellcheck="false" /></a-form-item>
      <template v-if="definition?.key === 'platform_tenant_onboarding' && !confirmed">
        <a-form-item label="初始管理员口令"><a-input-password v-model:value="password" autocomplete="new-password" :maxlength="20" /></a-form-item>
        <a-form-item label="确认初始管理员口令"><a-input-password v-model:value="confirmation" autocomplete="new-password" :maxlength="20" /></a-form-item>
      </template>
    </a-form>
    <template v-if="confirmed">
      <a-alert type="warning" message="请确认目标、具体版本、变更及每项授权条件。身份、作用域或授权版本变化后须重新确认。" show-icon />
      <pre class="confirmed-input">{{ preview }}</pre>
      <a-button @click="revise">返回修改（使用新申请编号）</a-button>
    </template>
    <a-alert v-if="snapshotBindings" type="info" message="下方为当前绑定参考，授权新增和移除仍须显式写入 addPermissionGrants / removePermissionGrants。" />
    <pre v-if="snapshotBindings" class="confirmed-input">{{ snapshotBindings }}</pre>
    <a-alert v-if="error" type="error" :message="error" show-icon />
  </a-modal>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { instanceApi, type ProcessDefinition } from '../api/process'
import { workflowRequest, useWorkflowHost } from '../host'

const props = defineProps<{ open: boolean; definition: ProcessDefinition | null; submitting: boolean }>()
const emit = defineEmits<{ cancel: []; submit: [variables: Record<string, unknown>] }>()
const requestId = ref(''), requestTitle = ref(''), requestReason = ref(''), inputText = ref('{}'), snapshotId = ref('')
const snapshotBindings = ref('')
type BaselineSummary = { templateAssetId: string; templateVersion: string; templateKey: string; templateSha256: string }
const baselines = ref<BaselineSummary[]>([]), baselineChoice = ref(''), baselinePage = ref(0), baselineTotal = ref(0), baselineLoading = ref(false), baselinePreview = ref('')
let baselineProof: BaselineSummary | null = null
let baselineIdentity = ''
const preparing = ref(false)
const password = ref(''), confirmation = ref(''), preview = ref(''), confirmed = ref(false), error = ref(''), snapshotLoading = ref(false)
let snapshotGeneration = 0
let confirmationIdentity = ''
let confirmedInput: Record<string, unknown> | null = null
function identity(): string {
  const p = useWorkflowHost().getCurrentPrincipal()
  return JSON.stringify([p?.userId, p?.id, p?.activeScopeType, p?.activeScopeId, p?.activeTenantId, p?.permissionsVersion, p?.tokenSecurityVersion])
}
function clear() {
  baselines.value=[];baselineChoice.value='';baselinePage.value=0;baselineTotal.value=0;baselineLoading.value=false;baselinePreview.value='';baselineProof=null;baselineIdentity='';
  snapshotGeneration++; preparing.value=false; snapshotLoading.value = false; requestId.value = ''; requestTitle.value = ''; requestReason.value = ''; inputText.value = '{}'
  snapshotId.value = ''; snapshotBindings.value = ''; password.value = ''; confirmation.value = ''; preview.value = ''; confirmed.value = false; error.value = ''; confirmedInput = null; confirmationIdentity = ''
}
watch(() => [props.open, props.definition?.id], clear)
function cancel() { clear(); emit('cancel') }
function revise() { confirmed.value=false;confirmedInput=null;preview.value='';requestId.value='';error.value='修改须使用新的申请编号；原准备回执不能复用' }
function parse(): Record<string, unknown> {
  const parsed: unknown = JSON.parse(inputText.value)
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error('业务输入须为 JSON 对象')
  const fields = parsed as Record<string, unknown>
  const containsCredential = (value: unknown): boolean => {
    if (!value || typeof value !== 'object') return false
    return Object.entries(value).some(([key, child]) => ['initialAdminPassword', 'initialAdminConfirmPassword', 'password', 'secret', 'clientSecret', 'initialAdminCredentialHandle'].includes(key) || containsCredential(child))
  }
  if (containsCredential(fields)) throw new Error('口令须使用专用密码字段，业务 JSON 不接受凭据或外部句柄')
  if (Object.keys(fields).some(key => key.startsWith('tp'))) throw new Error('业务输入不能设置服务端流程字段')
  if (props.definition?.key === 'platform_tenant_onboarding' && (!baselineProof || baselineIdentity !== identity() || fields.templateAssetId !== baselineProof.templateAssetId || fields.templateVersion !== baselineProof.templateVersion || fields.templateSha256 !== baselineProof.templateSha256)) throw new Error('请读取明确的已发布基线；身份变化或模板输入修改后须重新读取')
  if (!requestId.value.trim() || !requestTitle.value.trim() || !requestReason.value.trim()) throw new Error('请填写申请编号、标题和理由')
  return { ...fields, requestId: requestId.value.trim(), requestTitle: requestTitle.value.trim(), requestReason: requestReason.value.trim() }
}
async function confirm() {
  if (props.submitting || preparing.value) return
  error.value = ''
  try {
    if (!confirmed.value) {
      const input = parse()
      if (props.definition?.key === 'platform_tenant_onboarding' && (password.value.length < 6 || password.value !== confirmation.value)) throw new Error('初始口令至少六位且两次输入须一致')
      if(!props.definition)throw new Error('请选择明确的流程版本')
      const generation=++snapshotGeneration, scopeIdentity=identity(), exactDefinition=props.definition.id
      preparing.value=true
      try {
        const response=await instanceApi.prepareBusinessStart({processKey:props.definition.key,expectedDefinitionId:exactDefinition,
          variables:{...input,...(props.definition.key==='platform_tenant_onboarding'?{initialAdminPassword:password.value,initialAdminConfirmPassword:confirmation.value}:{})}})
        if(!props.open || generation!==snapshotGeneration || identity()!==scopeIdentity || props.definition?.id!==exactDefinition)return
        const receipt=response.prepared
        if(!receipt || receipt.processDefinitionId!==exactDefinition || receipt.scopeType!=='PLATFORM'
          || !/^[a-f0-9-]{36}$/.test(receipt.confirmationId) || !/^[a-f0-9]{64}$/.test(receipt.inputHash)
          || !receipt.preview || typeof receipt.preview!=='object')throw new Error('服务端准备回执无效')
        confirmedInput={confirmationId:receipt.confirmationId};confirmationIdentity=scopeIdentity
        preview.value=JSON.stringify(receipt.preview,null,2);confirmed.value=true
      } finally {if(generation===snapshotGeneration){password.value='';confirmation.value='';preparing.value=false}}
      return
    }
    if (!confirmedInput || confirmationIdentity !== identity()) throw new Error('身份、作用域或授权版本已变化，请重新确认')
    emit('submit', { ...confirmedInput })
    password.value = ''; confirmation.value = ''; confirmed.value = false; confirmedInput = null; preview.value = ''
  } catch (failure) { error.value = failure instanceof Error ? failure.message : '业务输入校验失败' }
}
async function readSnapshot(type: 'roles' | 'permissions') {
  error.value = ''; if (!/^[1-9][0-9]*$/.test(snapshotId.value)) { error.value = '请输入稳定目标 ID'; return }
  const generation = ++snapshotGeneration, scopeIdentity = identity(); snapshotLoading.value = true
  try {
    const snapshot = await workflowRequest.get<Record<string, unknown>>(`/sys/${type}/${encodeURIComponent(snapshotId.value)}/workflow-snapshot`)
    if (!props.open || generation !== snapshotGeneration || scopeIdentity !== identity()) return
    const parsed: unknown = JSON.parse(inputText.value)
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error('业务输入须为 JSON 对象')
    const { bindings, ...writeFacts } = snapshot
    snapshotBindings.value = bindings ? JSON.stringify(bindings, null, 2) : ''
    inputText.value = JSON.stringify({ ...(parsed as Record<string, unknown>), ...writeFacts,
      ...(type === 'roles' ? { addPermissionGrants: [], removePermissionGrants: [] } : {}) }, null, 2)
    confirmed.value = false
  } catch (failure) { if (props.open && generation === snapshotGeneration) error.value = failure instanceof Error ? failure.message : '读取完整受控快照失败' }
  finally { if (generation === snapshotGeneration) snapshotLoading.value = false }
}
function validBaseline(item: BaselineSummary): boolean { return !!item && /^[1-9][0-9]{0,18}$/.test(item.templateAssetId) && /^[1-9][0-9]{0,9}$/.test(item.templateVersion) && /^[a-f0-9]{64}$/.test(item.templateSha256) && typeof item.templateKey === 'string' }
async function loadBaselines(page: number) {
  if (confirmed.value || preparing.value || props.submitting || baselineLoading.value) return
  const generation=++snapshotGeneration, actor=identity();baselineLoading.value=true;error.value=''
  try {
    const result=await workflowRequest.get<{total:number;page:number;size:number;items:BaselineSummary[]}>('/platform/tenant-baselines',{params:{page,size:20}})
    if(!props.open || generation!==snapshotGeneration || actor!==identity())return
    if(!result || result.page!==page || result.size!==20 || !Number.isSafeInteger(result.total) || result.total<0 || !Array.isArray(result.items) || result.items.length>20 || !result.items.every(validBaseline))throw new Error('服务端基线目录无效')
    baselines.value=result.items;baselinePage.value=page;baselineTotal.value=result.total;baselineChoice.value=''
  } catch(failure) { if(props.open && generation===snapshotGeneration)error.value=failure instanceof Error?failure.message:'读取基线目录失败' }
  finally {if(generation===snapshotGeneration)baselineLoading.value=false}
}
async function readBaseline() {
  if(confirmed.value || preparing.value || props.submitting || baselineLoading.value)return
  const chosen=baselines.value.find(item=>item.templateAssetId+':'+item.templateVersion===baselineChoice.value)
  if(!chosen){error.value='请选择已发布的明确模板版本';return}
  const generation=++snapshotGeneration,actor=identity();baselineLoading.value=true;error.value=''
  try {
    const result=await workflowRequest.get<{publication:BaselineSummary;payload:Record<string,unknown>}>(`/platform/tenant-baselines/${chosen.templateAssetId}`,{params:{version:chosen.templateVersion}})
    if(!props.open || generation!==snapshotGeneration || actor!==identity())return
    if(!result || !validBaseline(result.publication) || result.publication.templateAssetId!==chosen.templateAssetId || result.publication.templateVersion!==chosen.templateVersion || result.publication.templateSha256!==chosen.templateSha256 || result.payload?.templateKind!=='TENANT_BASELINE')throw new Error('服务端完整基线与所选发布版本不一致')
    const parsed:unknown=JSON.parse(inputText.value);if(!parsed || typeof parsed!=='object' || Array.isArray(parsed))throw new Error('业务输入须为 JSON 对象')
    baselineProof={...result.publication};baselineIdentity=actor;baselinePreview.value=JSON.stringify(result.payload,null,2)
    inputText.value=JSON.stringify({...parsed,templateAssetId:baselineProof.templateAssetId,templateVersion:baselineProof.templateVersion,templateSha256:baselineProof.templateSha256},null,2)
  } catch(failure) {if(props.open && generation===snapshotGeneration)error.value=failure instanceof Error?failure.message:'读取完整基线失败'}
  finally {if(generation===snapshotGeneration)baselineLoading.value=false}
}
function readRole() { void readSnapshot('roles') }
function readPermission() { void readSnapshot('permissions') }
</script>

<style scoped>
.business-input { margin-top: 16px; }
.snapshot-actions { margin-bottom: 12px; }
.confirmed-input { max-height: 300px; overflow: auto; white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
