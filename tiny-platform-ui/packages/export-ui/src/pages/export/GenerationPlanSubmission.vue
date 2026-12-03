<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import dayjs from 'dayjs'
import { isOperationVerificationRequired } from '@tiny-platform/ui-infrastructure/utils/operationVerification'
import { nativeDemoContextUnchanged, type GenerationReceipt } from '../../api/demoExportUsage'
import { reserveGeneration, readGenerationReservation, prepareGeneration, commitGeneration, cancelGenerationReservation, readGenerationExecution, persistGenerationSubmission, type GenerationSubmission } from '../../api/demoGeneration'
const props=defineProps<{session:GenerationSubmission}>()
const emit=defineEmits<{submitted:[GenerationReceipt];newPlan:[]}>()
const busy=ref(false),error=ref(''),notice=ref('')
const editable=computed(()=>props.session.phase==='draft'&&!busy.value)
const prepared=computed(()=>props.session.prepared)
const expiry=ref(dayjs(props.session.expiresAt).format('YYYY-MM-DDTHH:mm')),expiryError=ref('')
const statusLabel=computed(()=>({RESERVED:'已固定',CANCELLED:'已取消',EXPIRED:'已到期',SUBMITTED:'已提交'}[props.session.reservation?.status??'RESERVED']))
let attempt=0
watch(()=>props.session,()=>{attempt++;busy.value=false;error.value='';notice.value='';expiry.value=dayjs(props.session.expiresAt).format('YYYY-MM-DDTHH:mm');expiryError.value=''})
const canCancel=computed(()=>!!props.session.reservation&&!['reserving','preparing','committing','commit-unknown','submitted','cancelling','cancel-unknown','cancelled'].includes(props.session.phase))
function setExpiry(value:string){if(!editable.value)return;expiry.value=value;const parsed=Date.parse(value);if(!value||!Number.isFinite(parsed)){expiryError.value='请输入有效的计划到期时间';return}expiryError.value='';props.session.expiresAt=new Date(parsed).toISOString()}
async function perform(action:()=>Promise<void>,message:string){if(busy.value)return;const session=props.session,current=++attempt;busy.value=true;error.value='';notice.value='';try{await action();if(props.session===session&&current===attempt)notice.value=message}catch(cause:any){if(props.session===session&&current===attempt)error.value=isOperationVerificationRequired(cause)?'请完成二次验证后再次手动点击原操作；固定计划和草稿已保留。':cause?.message||'请求未确认，请读取原计划，不要重新提交。'}finally{if(current===attempt)busy.value=false}}
async function reserve(){if(expiryError.value){error.value=expiryError.value;return}await perform(async()=>{nativeDemoContextUnchanged(props.session.owner);persistGenerationSubmission(props.session);await reserveGeneration(props.session)},'计划已固定，尚未准备或执行生成。请完成所需治理后手动准备执行。')}
async function prepare(){await perform(()=>prepareGeneration(props.session),'执行预确认已就绪。请核对原计划后手动确认生成。')}
async function commit(){const session=props.session;await perform(async()=>{const receipt=await commitGeneration(session);if(session===props.session)emit('submitted',receipt)},'生成请求已提交，后续请读取原任务进度。')}
async function read(){await perform(()=>readGenerationReservation(props.session),'已读取原固定计划，未发送准备或执行请求。')}
async function readExecution(){const session=props.session;await perform(async()=>{const receipt=await readGenerationExecution(session);if(session===props.session)emit('submitted',receipt)},'已读取原任务，未重新提交。')}
async function cancel(){await perform(()=>cancelGenerationReservation(props.session),'原固定计划已取消；不会重新使用其对象编号或预确认。')}
</script>
<template>
 <section>
  <a-alert v-if="error" type="error" :message="error" role="alert" />
  <a-alert v-if="notice" type="success" :message="notice" />
  <a-form layout="vertical">
   <a-form-item label="生成天数"><a-input-number v-model:value="session.input.days" aria-label="生成天数" :min="1" :max="366" :disabled="!editable" /></a-form-item>
   <a-form-item label="每天生成行数"><a-input-number v-model:value="session.input.rowsPerDay" aria-label="每天生成行数" :min="1" :max="2000" :disabled="!editable" /></a-form-item>
   <a-form-item label="起始日期"><input v-model="session.input.firstDate" aria-label="起始日期" type="date" :disabled="!editable" /></a-form-item>
   <a-form-item label="产品编码"><a-input v-model:value="session.input.productCode" aria-label="产品编码" :maxlength="64" :disabled="!editable" /></a-form-item>
   <a-form-item label="计划到期时间" :validate-status="expiryError?'error':undefined" :help="expiryError||undefined"><input :value="expiry" aria-label="计划到期时间" type="datetime-local" :disabled="!editable" @change="setExpiry(($event.target as HTMLInputElement).value)" /></a-form-item>
  </a-form>
  <a-descriptions v-if="session.reservation" bordered :column="1">
   <a-descriptions-item label="原命令">{{session.commandId}}</a-descriptions-item>
   <a-descriptions-item label="固定任务">{{session.reservation.plan.jobId}}</a-descriptions-item>
   <a-descriptions-item label="固定记录范围">{{session.reservation.plan.firstRowId}} – {{session.reservation.plan.lastRowId}}（{{session.reservation.plan.expectedRows}} 行）</a-descriptions-item>
   <a-descriptions-item label="计划状态">{{statusLabel}}</a-descriptions-item>
   <a-descriptions-item label="原计划到期时间">{{session.reservation.expiresAt}}</a-descriptions-item>
   <a-descriptions-item v-if="prepared" label="执行预确认到期时间">{{prepared.expiresAt}}</a-descriptions-item>
  </a-descriptions>
  <a-alert v-if="session.reservation&&!session.receipt" type="info" message="固定计划只保留对象与输入，不代表获得执行授权。完成所需治理后，仍须手动准备并确认生成。" />
  <a-alert v-if="session.phase.endsWith('unknown')" type="warning" message="原请求结果尚未确认，请只读查询原计划或任务；不会自动重发请求。" />
  <a-alert v-if="session.phase==='expired'" type="warning" message="原计划或执行预确认已到期，不会刷新期限或重新准备。" />
  <a-space class="actions">
   <a-button v-if="['draft','reserve-verification'].includes(session.phase)" type="primary" :loading="busy" @click="reserve">固定生成计划</a-button>
   <a-button v-if="!['draft','reserving'].includes(session.phase)" :disabled="busy" @click="read">读取原计划</a-button>
   <a-button v-if="['reserved','prepare-verification'].includes(session.phase)" type="primary" :loading="busy" @click="prepare">按当前授权准备执行</a-button>
   <a-button v-if="['prepared','commit-verification'].includes(session.phase)" type="primary" :loading="busy" @click="commit">确认生成</a-button>
   <a-button v-if="['commit-unknown','submitted'].includes(session.phase)" :disabled="busy" @click="readExecution">读取原任务结果</a-button>
   <a-button v-if="canCancel" danger :disabled="busy" @click="cancel">取消原计划</a-button>
   <a-button v-if="['cancelled','expired'].includes(session.phase)" :disabled="busy" @click="emit('newPlan')">新建另一份计划</a-button>
  </a-space>
 </section>
</template>
<style scoped>
.actions{margin-top:20px}input{padding:6px;border:1px solid #d9d9d9;border-radius:6px}:deep(.ant-alert){margin:12px 0}
</style>
