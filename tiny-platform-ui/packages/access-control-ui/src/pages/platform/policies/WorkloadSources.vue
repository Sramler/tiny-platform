<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { isOperationVerificationRequired } from '@tiny-platform/ui-infrastructure/utils/operationVerification'
import { workloadSourcesApi as api, type WorkloadCandidate, type WorkloadProposal, type WorkloadGrant, type WorkloadAction, type WorkloadCatalogueScope } from '../../../api/workload-sources'
import PolicyConditionEditor from './PolicyConditionEditor.vue'
import { tenantScopeCandidates, type Tenant } from '@tiny-platform/tenant-ui/api/tenant'
import { registerResourceDraftGuard } from '../../../composables/operationVerificationDrafts'
import { conditionError, type Rule } from './policyDocument'
const props = defineProps<{ allowPropose: boolean; allowApprove: boolean; allowRevoke: boolean }>()
const { user } = useAuth()
const candidates = ref<WorkloadCandidate[]>([]), rows = ref<WorkloadProposal[]>([]), actions = ref<WorkloadAction[]>([])
const tenants=ref<Tenant[]>([]), tenantSearch=ref(''), tenantPage=ref(0), tenantUnavailable=ref(false)
let tenantAttempt=0
async function loadTenants() { const attempt=++tenantAttempt, identity=context.value; try { const result=await tenantScopeCandidates(tenantSearch.value,tenantPage.value); if(attempt===tenantAttempt&&identity===context.value&&!disposed){tenants.value=result.content ?? [];tenantUnavailable.value=false} } catch { if(attempt===tenantAttempt&&identity===context.value&&!disposed){tenants.value=[];tenantUnavailable.value=true} } }
const targetScopeType=ref<'PLATFORM'|'TENANT'>('PLATFORM'), targetTenantId=ref<number|null>(null)
const catalogueScope=computed<WorkloadCatalogueScope|null>(()=>targetScopeType.value==='PLATFORM'?{targetScopeType:'PLATFORM'}:Number.isSafeInteger(targetTenantId.value)&&Number(targetTenantId.value)>0?{targetScopeType:'TENANT',targetScopeId:Number(targetTenantId.value)}:null)
const untilRevoked = ref(false)
const supportsStanding = computed(() => targetScopeType.value === 'PLATFORM'
  && ['demo-generator', 'export-worker'].includes(principal.value))
const principal = ref(''), startsAt = ref(''), endsAt = ref(''), grants = ref<WorkloadGrant[]>([])
const selected = ref<WorkloadProposal | null>(null), revokeTarget = ref<WorkloadCandidate | null>(null), reason = ref('')
const busy = ref(false), loading = ref(false), error = ref(''), notice = ref('')
let generation = 0, detailAttempt = 0, disposed = false
const candidate = computed(() => candidates.value.find(item => item.principalId === principal.value))
const acceptsDraft = (item: WorkloadCandidate) => item.allowedActions.includes('propose') || item.conditionalActions?.includes('propose')
const canPropose = computed(() => props.allowPropose && !!catalogueScope.value && !!candidate.value && acceptsDraft(candidate.value))
const hasDraft=computed(()=>!!principal.value||!!startsAt.value||!!endsAt.value||untilRevoked.value||grants.value.length>0||!!reason.value)
const canReuse = computed(() => {
  const proposal = selected.value
  if (!proposal || proposal.status !== 'APPROVED' || hasDraft.value || busy.value || !props.allowPropose) return false
  const source = candidates.value.find(item => item.principalId === proposal.principalId)
  return !!source && source.sourceId === proposal.sourceId && acceptsDraft(source)
    && proposal.grants.length > 0
    && proposal.grants.every(grant => grant.scopeType === targetScopeType.value && (grant.scopeId ?? null) === targetTenantId.value)
})
function reuseAsDraft() {
  const proposal = selected.value
  if (!proposal || !canReuse.value) return
  principal.value = proposal.principalId
  grants.value = proposal.grants.map(grant => ({
    scopeType: grant.scopeType,
    scopeId: grant.scopeId ?? null,
    action: grant.action,
    resourceType: grant.resourceType,
    conditionDocument: grant.conditionDocument,
  }))
  untilRevoked.value = supportsStanding.value && proposal.endsAt == null
  selected.value = null
  notice.value = '已复制当前来源的授权条件。请选择生效时间，核对后提交新提案。'
}
const removeDraftGuard = registerResourceDraftGuard(() => hasDraft.value)
const platform = computed(() => user.value?.activeScopeType === 'PLATFORM' && user.value?.activeScopeId == null && user.value?.activeTenantId == null)
const context = computed(() => JSON.stringify([user.value?.userId ?? user.value?.id, user.value?.activeScopeType, user.value?.activeScopeId, user.value?.permissionsVersion, runtimeAuthorities(user.value)]))
function reset() { targetScopeType.value='PLATFORM';targetTenantId.value=null;generation++; detailAttempt++; tenantAttempt++;tenantSearch.value='';tenantPage.value=0; tenants.value=[]; tenantUnavailable.value=false; candidates.value=[]; rows.value=[]; actions.value=[]; principal.value=''; startsAt.value=''; endsAt.value='';untilRevoked.value=false; grants.value=[]; selected.value=null; revokeTarget.value=null; reason.value=''; busy.value=false; error.value=''; notice.value='' }
async function load() {
  if (!platform.value || disposed) return
  const current = ++generation, scope=catalogueScope.value; loading.value=true
  try { const [catalogue, proposals] = await Promise.all([scope?api.workloads(scope):Promise.resolve({items:[],actions:[]}), api.list()]); if (current !== generation || disposed) return; candidates.value=catalogue.items; actions.value=catalogue.actions; rows.value=proposals; error.value='' }
  catch { if (current === generation) { candidates.value=[]; rows.value=[]; actions.value=[]; error.value='无法读取工作负载来源，请核对当前权限或刷新重试。' } }
  finally { if(current === generation) loading.value=false }
}
function discardDraft() { if(busy.value)return;principal.value='';startsAt.value='';endsAt.value='';untilRevoked.value=false;grants.value=[];revokeTarget.value=null;reason.value='';error.value='';notice.value='草稿已放弃，可以重新选择目标作用域。' }
function changeCatalogueScope(type: 'PLATFORM'|'TENANT', tenantId: number|null=null) {
  if(busy.value)return
  if(type===targetScopeType.value&&tenantId===targetTenantId.value)return
  if(hasDraft.value){error.value='当前草稿已保留。请先提交或明确放弃草稿，再切换目标作用域。';return}
  targetScopeType.value=type;targetTenantId.value=type==='PLATFORM'?null:tenantId;selected.value=null;revokeTarget.value=null;candidates.value=[];actions.value=[];void load()
}
function addGrant() { if(!catalogueScope.value)return;grants.value.push({ scopeType:targetScopeType.value, scopeId:targetScopeType.value==='PLATFORM'?null:targetTenantId.value, action:'', resourceType:'', conditionDocument:JSON.stringify({kind:'constant',value:false}) }) }
function chooseAction(row: WorkloadGrant, value: unknown) { const action=actions.value.find(item=>item.action===value); if(action) { row.action=action.action; row.resourceType=action.resourceType; row.conditionDocument=JSON.stringify({kind:'constant',value:false}) } }
function condition(row: WorkloadGrant): Rule { return JSON.parse(row.conditionDocument) as Rule }
async function write(task: () => Promise<unknown>, success: string) {
  if (busy.value || loading.value || !platform.value) return false
  const identity = context.value
  const current = generation; busy.value=true; error.value=''; notice.value=''
  try { await task(); if(current !== generation || disposed) return false; notice.value=success; await load(); return identity === context.value && !disposed }
  catch(cause: any) { if(current === generation) error.value=isOperationVerificationRequired(cause) ? '请完成二次验证，再手动确认提交。当前草稿已保留。' : cause?.response?.status===409 ? '来源或策略版本已变化，请刷新并重新审阅。当前草稿已保留。' : cause?.message || '提交被拒绝，当前草稿已保留。' }
  finally { if(!disposed && identity === context.value) busy.value=false }
  return false
}
async function propose() {
  if(!canPropose.value || !candidate.value) return
  const standing = supportsStanding.value && untilRevoked.value
  const start=Date.parse(startsAt.value), end=Date.parse(endsAt.value)
  if(!Number.isFinite(start)||(!standing && (!Number.isFinite(end)||end<=start))||!grants.value.length) { error.value='请设置有效起止时间并添加授权范围。'; return }
  for(const row of grants.value) { const definition=actions.value.find(item=>item.action===row.action); if(!definition || (row.scopeType==='TENANT' && (!Number.isSafeInteger(row.scopeId)||Number(row.scopeId)<=0)) || conditionError(condition(row),definition.attributes)) { error.value='请完整配置业务动作、作用域及数据范围。'; return } }
  const payload={principalId:principal.value,expectedHeadRevision:candidate.value.headRevision,startsAt:new Date(start).toISOString(),endsAt:standing ? null : new Date(end).toISOString(),untilRevoked:standing,grants:grants.value.map(row=>({...row,scopeId:row.scopeType==='PLATFORM'?null:row.scopeId}))}
  if(await write(async()=>{await api.propose(payload)},'提案已提交，等待另一位授权人员独立审批。')) { principal.value=''; startsAt.value=''; endsAt.value='';untilRevoked.value=false; grants.value=[] }
}
function openProposal(id: string) { const row=rows.value.find(item=>item.proposalId===id); if(row)void detail(row) }
function beginRevoke(id: string) { const row=candidates.value.find(item=>item.principalId===id); if(row)revokeTarget.value={...row} }
async function detail(row: WorkloadProposal) { const current=generation, attempt=++detailAttempt; selected.value=null; try { const value=await api.detail(row.proposalId); if(current===generation&&attempt===detailAttempt&&!disposed)selected.value=value } catch { if(current===generation&&attempt===detailAttempt)error.value='提案详情不可读取，请刷新后重试。' } }
async function approve() { const proposal=selected.value; if(!proposal||!props.allowApprove||!proposal.allowedActions.includes('approve'))return; if(await write(()=>api.approve(proposal),'新来源已正式建立，旧来源保持失效。'))selected.value=null }
async function revoke() { const target=revokeTarget.value; if(!target||!props.allowRevoke||!target.allowedActions.includes('revoke')||!reason.value.trim())return; const saved=await write(()=>api.revoke(target,reason.value.trim()),'指定来源已永久撤销。'); if(saved){revokeTarget.value=null;reason.value=''} }
watch(context,()=>{reset();void load()},{immediate:true})
onBeforeUnmount(()=>{disposed=true;generation++;removeDraftGuard()})
</script>
<template>
  <a-card title="工作负载授权来源">
    <a-alert v-if="error" type="error" :message="error" role="alert" show-icon />
    <a-alert v-if="notice" type="success" :message="notice" show-icon />
    <a-space class="catalogue-scope">
      <label>目标作用域</label>
      <a-select aria-label="目录目标作用域" :value="targetScopeType" :options="[{value:'PLATFORM',label:'平台'},{value:'TENANT',label:'租户'}]" :disabled="busy" @change="v=>changeCatalogueScope(v as 'PLATFORM'|'TENANT')" />
      <a-select v-if="targetScopeType==='TENANT'" aria-label="目录目标租户" :value="targetTenantId??undefined" :options="tenants.map(t=>({value:Number(t.id),label:t.name+'（'+t.code+'）'}))" :disabled="busy" placeholder="请选择目标租户" show-search :filter-option="false" @focus="loadTenants" @search="v=>{tenantSearch=String(v);tenantPage=0;loadTenants()}" @change="v=>changeCatalogueScope('TENANT',Number(v))" />
      <a-button :loading="loading" :disabled="busy||!catalogueScope" @click="load">刷新</a-button>
      <a-button v-if="hasDraft" :disabled="busy" @click="discardDraft">放弃当前草稿</a-button>
    </a-space>
    <a-alert v-if="targetScopeType==='TENANT'&&!catalogueScope" type="info" message="请选择目标租户后读取工作负载候选。" />
<div v-if="targetScopeType==='TENANT'||grants.some(g=>g.scopeType==='TENANT')"><a-alert v-if="tenantUnavailable" type="info" message="当前无法读取租户候选，请使用已有租户目录读取权限；不会自动增加权限。" /><a-space><a-button :disabled="tenantPage===0||busy" @click="tenantPage--;loadTenants()">上一页租户</a-button><a-button :disabled="tenants.length<20||busy" @click="tenantPage++;loadTenants()">下一页租户</a-button></a-space></div>
    <section v-if="allowPropose" class="source-form">
      <a-alert v-if="candidate?.conditionalActions?.includes('propose')" type="info" message="提交时按所选业务动作及范围校验。" />
      <a-form layout="vertical">
        <a-form-item label="工作负载"><a-select v-model:value="principal" aria-label="工作负载" :options="candidates.filter(acceptsDraft).map(c=>({value:c.principalId,label:c.principalId}))" :disabled="busy" /></a-form-item>
        <a-space><a-form-item label="生效时间"><input v-model="startsAt" aria-label="生效时间" type="datetime-local" :disabled="busy" /></a-form-item><a-form-item v-if="!(supportsStanding && untilRevoked)" label="到期时间"><input v-model="endsAt" aria-label="到期时间" type="datetime-local" :disabled="busy" /></a-form-item></a-space>
        <a-form-item v-if="supportsStanding">
          <a-checkbox v-model:checked="untilRevoked" :disabled="busy">主动撤销前有效</a-checkbox>
        </a-form-item>
        <a-button :disabled="busy||!canPropose" @click="addGrant">增加授权范围</a-button>
        <div v-for="(row,index) in grants" :key="index" class="grant-row">
          <a-select aria-label="业务动作" :value="row.action||undefined" :options="actions.map(a=>({value:a.action,label:a.action}))" :disabled="busy" show-search option-filter-prop="label" @change="v=>chooseAction(row,v)" />
          <a-select aria-label="作用域" v-model:value="row.scopeType" :options="[{value:'PLATFORM',label:'平台'},{value:'TENANT',label:'租户'}]" :disabled="busy" />
          <a-select v-if="row.scopeType==='TENANT'" :value="row.scopeId ?? undefined" @update:value="v=>row.scopeId=Number(v)" aria-label="租户" :options="tenants.map(t=>({value:Number(t.id),label:t.name+'（'+t.code+'）'}))" :disabled="busy" placeholder="按名称查询租户" show-search :filter-option="false" @focus="loadTenants" @search="v=>{tenantSearch=String(v);tenantPage=0;loadTenants()}" />
          <a-button danger :disabled="busy" @click="grants.splice(index,1)">删行</a-button>
          <PolicyConditionEditor v-if="row.action" :value="condition(row)" :attributes="actions.find(a=>a.action===row.action)?.attributes||[]" :disabled="busy" @update:value="v=>row.conditionDocument=JSON.stringify(v)" />
        </div>

        <a-button type="primary" :disabled="!canPropose||loading" :loading="busy" @click="propose">提交新来源提案</a-button>
      </a-form>
    </section>
    <h3>提案</h3>
    <a-table :data-source="rows" row-key="proposalId" :pagination="{pageSize:10}" :columns="[{title:'工作负载',dataIndex:'principalId'},{title:'状态',dataIndex:'status'},{title:'提案有效期',dataIndex:'expiresAt'},{title:'操作',key:'actions'}]"><template #bodyCell="{column,record}"><a-button v-if="column.key==='actions'" :disabled="busy" @click="openProposal(String(record.proposalId))">审阅</a-button></template></a-table>
    <h3>当前来源</h3>
    <a-table :data-source="candidates" row-key="principalId" :pagination="{pageSize:10}" :columns="[{title:'工作负载',dataIndex:'principalId'},{title:'来源世代',dataIndex:'generation'},{title:'状态',dataIndex:'status'},{title:'截止时间',dataIndex:'endsAt'},{title:'操作',key:'actions'}]"><template #bodyCell="{column,record}"><a-button v-if="column.key==='actions'&&allowRevoke&&record.allowedActions.includes('revoke')" danger :disabled="busy" @click="beginRevoke(String(record.principalId))">撤销</a-button><span v-else-if="column.dataIndex==='status'&&!record.sourceId">未建立来源</span><span v-else-if="column.dataIndex==='endsAt' && record.sourceId && !record.endsAt">主动撤销前有效</span></template></a-table>
    <a-modal :open="!!selected" title="审阅新工作负载来源" :footer="null" @cancel="!busy&&(selected=null)">
      <template v-if="selected"><a-alert v-if="error" type="error" :message="error" /><a-descriptions :column="1" bordered><a-descriptions-item label="工作负载">{{selected.principalId}}</a-descriptions-item><a-descriptions-item label="提出人">{{selected.proposerId}}</a-descriptions-item><a-descriptions-item label="生效时间">{{selected.startsAt}}</a-descriptions-item><a-descriptions-item label="到期时间">{{selected.endsAt ?? '主动撤销前有效'}}</a-descriptions-item><a-descriptions-item label="定义摘要">{{selected.definitionSha256}}</a-descriptions-item></a-descriptions><pre>{{selected.grants}}</pre><a-button v-if="canReuse" @click="reuseAsDraft">复制为新来源草稿</a-button><a-button v-if="allowApprove&&selected.allowedActions.includes('approve')" type="primary" :loading="busy" @click="approve">批准已审阅的新来源</a-button></template>
    </a-modal>
    <a-modal :open="!!revokeTarget" title="永久撤销指定来源" :confirm-loading="busy" :ok-button-props="{disabled:!reason.trim()}" @ok="revoke" @cancel="!busy&&(revokeTarget=null)"><a-alert v-if="error" type="error" :message="error" /><p>{{revokeTarget?.principalId}} · 世代 {{revokeTarget?.generation}}</p><a-textarea v-model:value="reason" aria-label="撤销原因" placeholder="撤销原因" :maxlength="500" :disabled="busy" /></a-modal>
  </a-card>
</template>
<style scoped>
.catalogue-scope{margin:16px 0}.catalogue-scope :deep(.ant-select){min-width:180px}.source-form{margin:20px 0}.grant-row{display:grid;grid-template-columns:2fr 1fr 1fr auto;gap:12px;margin:16px 0}.grant-row>.condition{grid-column:1/-1}pre{white-space:pre-wrap;overflow-wrap:anywhere;max-height:300px;overflow:auto}h3{margin-top:24px}input{padding:6px;border:1px solid #d9d9d9;border-radius:6px}
</style>
