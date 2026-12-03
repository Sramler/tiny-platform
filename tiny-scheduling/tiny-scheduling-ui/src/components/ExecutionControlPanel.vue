<template>
  <section class="execution-control" aria-label="执行控制">
    <a-alert v-if="error" :message="error" type="error" show-icon />
    <div v-if="state && (state.enabled || state.pendingResult) && state.reconciliation && state.reconciliation.state !== 'READY'" aria-label="执行状态核对">
      <a-alert :type="state.reconciliation.state === 'BLOCKED' ? 'error' : 'warning'" :message="reconciliationMessage" show-icon />
      <p v-if="state.reconciliation.state === 'RETRY' && state.reconciliation.nextAttemptAt">下次重试：{{ state.reconciliation.nextAttemptAt }}</p>
    </div>
    <template v-if="state?.enabled && state.supported">
      <a-space wrap>
        <span>执行控制：{{ labels[state.phase] || state.phase }}</span>
        <span>执行段 {{ state.executionEpoch }}</span>
        <a-button :loading="loading" @click="refresh">刷新控制状态</a-button>
        <a-button v-for="action in permitted" :key="action" :danger="action === 'TERMINATE'"
          :disabled="busy || loading || !state.allowedActions.includes(action) || attempt !== state.attemptNo"
          @click="prepare(action)">{{ actionLabels[action] }}</a-button>
      </a-space>
      <p v-if="attempt !== state.attemptNo">历史尝试只读，控制操作只针对当前执行。</p>
      <p v-else-if="state.blockedReason">{{ state.blockedReason }}</p>
      <form v-if="confirming" class="control-confirm" @submit.prevent="submit">
        <p>{{ confirming === 'TERMINATE' ? '终止不可恢复；请求受理后仍须等待执行端确认退出。' : '请求受理不代表操作完成，请等待控制状态确认。' }}</p>
        <label>操作原因<input v-model="reason" aria-label="执行控制原因" maxlength="512" :disabled="busy" /></label>
        <a-button html-type="submit" :danger="confirming === 'TERMINATE'" :loading="busy" :disabled="busy || !reason.trim()">确认{{ actionLabels[confirming] }}</a-button>
        <a-button :disabled="busy" @click="confirming = undefined">取消</a-button>
      </form>
    </template>
    <a-space v-else-if="state?.enabled" wrap>
      <span>{{ state.blockedReason }}</span>
      <a-button :loading="loading" @click="refresh">刷新控制状态</a-button>
    </a-space>
    <div v-if="state?.pendingResult" aria-label="未接受结果处置">
      <a-space v-if="!state.enabled" wrap>
        <span>{{ state.blockedReason }}</span>
        <a-button :loading="loading" @click="refresh">刷新控制状态</a-button>
      </a-space>
      <p v-if="state.pendingResult.disposition">原结果已放弃，物理退出未确认；{{ state.pendingResult.occupancyRetained ? '执行占用仍保留' : '当前执行占用未保留，请核查后续处置' }}。回执：{{ state.pendingResult.receiptId }}</p>
      <a-button v-if="state.pendingResult.eligible && canDiscard" danger :disabled="busy || loading || attempt !== state.attemptNo" @click="prepareDiscard">放弃结果并保留占用</a-button>
      <form v-if="discardDraft" class="control-confirm" @submit.prevent="submitDiscard">
        <p>仅停止接受与重试此结果，保留原始观察和执行占用；不会终止远端进程，也不保证其他任务隔离。</p>
        <label>处置原因<input v-model="discardReason" aria-label="结果处置原因" maxlength="512" :disabled="busy" /></label>
        <a-button html-type="submit" danger :loading="busy" :disabled="busy || !discardReason.trim()">确认放弃结果</a-button>
        <a-button :disabled="busy" @click="discardDraft = undefined">取消</a-button>
      </form>
    </div>
  </section>
</template>
<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { commandExecutionControl, discardExecutionResult, getExecutionControl, type ExecutionControlAction, type ExecutionControlStatus } from '../api/scheduling'
import { useSchedulingHost } from '../host'
const props=defineProps<{instanceId: string; attempt: number}>()
const emit=defineEmits<{changed: []}>()
const host=useSchedulingHost()
const visible=host.usePresentation?.(() => host.getCurrentUser()?.activeScopeType === 'PLATFORM' ? '/platform/scheduling' : '/scheduling/task') ?? (() => false)
const state=ref<ExecutionControlStatus>(), error=ref(''), loading=ref(false), busy=ref(false)
const confirming=ref<ExecutionControlAction>(), reason=ref('')
const discardDraft=ref<Parameters<typeof discardExecutionResult>[1]>(),discardReason=ref('')
let generation=0, unavailablePolls=0, timer:ReturnType<typeof setTimeout>|undefined
const actionLabels:Record<ExecutionControlAction,string>={PAUSE:'暂停',RESUME:'恢复',TERMINATE:'终止'}
const labels:Record<string,string>={NONE:'未请求',REQUESTED:'待派发',DISPATCHING:'派发中',ACCEPTED:'已受理',IN_PROGRESS:'处理中',WAITING_EXIT:'等待执行退出',PAUSED:'已暂停',RESUMED:'已恢复',TERMINATED:'已终止',REJECTED:'已拒绝',UNKNOWN:'结果待确认',RESULT_DISCARDED:'结果已放弃（占用保留）'}
const authorizationBlockLabels:Record<string,string>={
  EXECUTION_TASK_UNAVAILABLE:'原执行任务已停用或不可用',EXECUTION_RUN_CANCELLED:'所属链运行已取消',
  EXECUTION_GRAPH_UNAVAILABLE:'原发布图不可用',EXECUTION_INPUT_UNAVAILABLE:'固定执行输入不可用',EXECUTION_OBJECT_UNAVAILABLE:'原执行对象不可用',
  ORIGINAL_EXECUTION_IDENTITY_UNAVAILABLE:'原执行身份缺失',ORIGINAL_AUTHORIZATION_REJECTED:'原执行身份、来源或授权校验被拒绝',
  ORIGINAL_DELEGATION_NOT_FOUND:'原委托记录不存在',ORIGINAL_DELEGATION_BINDING_CHANGED:'原委托与当前对象绑定不一致',
  ORIGINAL_POLICY_REJECTED:'当前用户或工作负载策略未允许',ORIGINAL_VERIFICATION_REQUIRED:'原委托缺少当前要求的附加验证',
}
const reconciliationMessage=computed(()=>{
  const reconciliation=state.value?.reconciliation
  if(reconciliation?.state==='BLOCKED' && authorizationBlockLabels[reconciliation.reason ?? ''])
    return `${authorizationBlockLabels[reconciliation.reason ?? '']}，已停止自动重试。请人工核查并使用正式处置流程；原结果和执行占用保持不变。`
  if(reconciliation?.state==='BLOCKED')return reconciliation.reason==='MISSING_ORIGINAL_EXECUTION_CAPABILITY'
    ? '执行状态核对已阻断：缺少原始执行授权，不能补造或自动重新授权。'
    : reconciliation.reason==='ORIGINAL_DELEGATION_EXPIRED'
    ? '原执行委托已过期，已停止自动重试。原结果尚未被平台接受，执行占用保持不变。'
    : reconciliation.reason==='RESULT_DISCARDED_OCCUPANCY_RETAINED'
    ? '此结果已正式放弃，停止自动处理；原始结果和执行占用保留。'
    : '执行状态核对已阻断，请检查执行记录。'
  return '执行状态暂未完成核对，系统将重试；尚不能认定业务操作已完成。'
})
const context=computed(()=>{const user=host.getCurrentUser();return JSON.stringify([user?.id,user?.activeScopeType,user?.activeScopeId,host.getActiveTenantId(),user?.permissionsVersion,[...host.getAuthorities()].sort(),permitted.value,dispositionVisible.value])})
const permitted=computed<ExecutionControlAction[]>(()=>{
  const prefix=host.getCurrentUser()?.activeScopeType==='PLATFORM'?'platform:':''
  return (['PAUSE','RESUME','TERMINATE'] as ExecutionControlAction[]).filter(action=>visible(`scheduling-execution-${action.toLowerCase()}`) && host.getAuthorities().includes(`${prefix}scheduling:execution:${action.toLowerCase()}`))
})
const dispositionVisible=computed(()=>visible('scheduling-execution-discard-result'))
// Metadata comes from the current execution-point configuration; this projection never replaces the final PEP.
const canDiscard=computed(()=>{const action=state.value?.pendingResult?.requiredAction;return !!action && dispositionVisible.value && host.getAuthorities().includes(action)})
// 排队阶段可能还没有执行账本；有界重查，不能把暂未就绪误认为永远不支持。
function schedule(){clearTimeout(timer);if(state.value?.enabled&&(state.value.supported||unavailablePolls<30)&&!['SUCCESS','FAILED','CANCELLED'].includes(state.value.executionPhase))timer=setTimeout(()=>void refresh(false),2000)}
async function refresh(manual: unknown=true){
  if(manual)unavailablePolls=0
  const current=++generation
  clearTimeout(timer);loading.value=true;error.value=''
  try{
    const result=await getExecutionControl(props.instanceId)
    if(current!==generation)return
    const previous=state.value
    state.value=result
    if(discardDraft.value && (!result.pendingResult?.eligible || !canDiscard.value || props.attempt!==result.attemptNo))discardDraft.value=undefined
    // 刷新可能发现业务已结束或权限/屏障变化；失效命令的确认表单不能继续留在页面上。
    if(confirming.value && (!result.enabled || !result.supported || !result.allowedActions.includes(confirming.value)
      || props.attempt!==result.attemptNo || !permitted.value.includes(confirming.value))){
      confirming.value=undefined;reason.value=''
    }
    unavailablePolls=result.supported?0:unavailablePolls+1
    // 命令受理后业务仍可能运行；轮询确认终态时同步刷新外层日志，不能一直保留 RUNNING。
    if(previous && previous.executionPhase!==result.executionPhase && ['SUCCESS','FAILED','CANCELLED'].includes(result.executionPhase))emit('changed')
    schedule()
  }catch(e){if(current===generation)error.value=host.extractError(e,'读取执行控制失败')}
  finally{if(current===generation)loading.value=false}
}
function prepareDiscard(){
  const current=state.value,pending=current?.pendingResult
  if(!current||!pending?.eligible||busy.value||loading.value||props.attempt!==current.attemptNo||!canDiscard.value)return
  confirming.value=undefined;discardReason.value=''
  discardDraft.value={expectedVersion:current.version,reason:'',expectedAttempt:String(current.attemptNo),expectedExecutionEpoch:current.executionEpoch,expectedReconcileRevision:pending.reconcileRevision,expectedResultDigest:pending.resultDigest}
}
async function submitDiscard(){
  const draft=discardDraft.value
  if(!draft||busy.value||!discardReason.value.trim()||!canDiscard.value||props.attempt!==state.value?.attemptNo)return
  clearTimeout(timer);const current=++generation;busy.value=true;error.value=''
  try{const result=await discardExecutionResult(props.instanceId,{...draft,reason:discardReason.value.trim()});if(current!==generation)return;state.value=result;discardDraft.value=undefined;emit('changed')}
  catch(e){if(current===generation)error.value=host.extractError(e,'处置未确认；草稿已保留，请核对后手动提交，不会自动重试')}
  finally{if(current===generation){busy.value=false;schedule()}}
}
function prepare(action:ExecutionControlAction){if(busy.value||loading.value||!state.value?.allowedActions.includes(action)||!permitted.value.includes(action)||props.attempt!==state.value.attemptNo)return;discardDraft.value=undefined;confirming.value=action;reason.value=''}
async function submit(){
  const action=confirming.value,currentState=state.value
  if(!action||!currentState||busy.value||!reason.value.trim()||!permitted.value.includes(action)||!currentState.allowedActions.includes(action)||props.attempt!==currentState.attemptNo)return
  clearTimeout(timer);const current=++generation;busy.value=true;error.value=''
  try{const result=await commandExecutionControl(props.instanceId,{action,expectedVersion:currentState.version,reason:reason.value.trim()});if(current!==generation)return;state.value=result;confirming.value=undefined;emit('changed')}
  catch(e){if(current===generation){error.value=host.extractError(e,'控制请求未确认，请刷新状态；不会自动重复提交');}}
  finally{if(current===generation){busy.value=false;schedule()}}
}
watch(()=>[props.instanceId,props.attempt,context.value],()=>{++generation;clearTimeout(timer);unavailablePolls=0;state.value=undefined;confirming.value=undefined;discardDraft.value=undefined;discardReason.value='';busy.value=false;void refresh(false)},{immediate:true})
onBeforeUnmount(()=>{++generation;clearTimeout(timer)})
</script>
<style scoped>
.execution-control{margin:16px 0}.control-confirm{padding:12px;border:1px solid #d9d9d9;border-radius:6px;margin-top:8px}.control-confirm input{margin:0 12px 12px 8px;max-width:100%;padding:5px;border:1px solid #d9d9d9;border-radius:4px}p{color:#666}
</style>
