<template>
  <div class="content-container execution-log-page">
    <div class="content-card">
      <a-form layout="inline" class="log-filters" @submit.prevent="search">
        <a-form-item label="任务 ID"><a-input v-model:value="filters.taskId" aria-label="任务 ID" allow-clear /></a-form-item>
        <a-form-item label="任务链 ID"><a-input v-model:value="filters.chainId" aria-label="任务链 ID" allow-clear /></a-form-item>
        <a-form-item label="运行模式"><a-select v-model:value="filters.mode" aria-label="日志运行模式" allow-clear style="width:120px"><a-select-option v-for="mode in ['BEAN','SHELL','HTTP','GRPC']" :key="mode" :value="mode">{{ mode }}</a-select-option></a-select></a-form-item>
        <a-form-item label="业务状态"><a-select v-model:value="filters.status" aria-label="日志业务状态" allow-clear style="width:130px"><a-select-option v-for="s in ['PENDING','RESERVED','RUNNING','SUCCESS','FAILED','CANCELLED','PAUSED']" :key="s" :value="s">{{ s }}</a-select-option></a-select></a-form-item>
        <a-form-item label="Worker"><a-input v-model:value="filters.worker" aria-label="日志 Worker" allow-clear /></a-form-item>
        <a-form-item label="触发来源"><a-select v-model:value="filters.source" aria-label="触发来源" allow-clear style="width:130px"><a-select-option value="MANUAL">手动</a-select-option><a-select-option value="SCHEDULED">定时</a-select-option><a-select-option value="CHAIN">任务链</a-select-option></a-select></a-form-item>
        <a-form-item label="入队时间"><a-range-picker v-model:value="range" show-time value-format="YYYY-MM-DDTHH:mm:ss" /></a-form-item>
        <a-form-item><a-button type="primary" @click="search">查询</a-button><a-button @click="reset">重置</a-button><a-button @click="load">刷新</a-button></a-form-item>
      </a-form>
      <a-alert v-if="error" :message="error" type="error" show-icon />
      <a-table :columns="columns" :data-source="rows" :loading="loading" row-key="id" :scroll="{x:1600}" :pagination="{current:page+1,pageSize:20,total}" @change="changePage">
        <template #bodyCell="{column,record}">
          <template v-if="column.key==='detail'"><a-button type="link" @click="open(record as ExecutionLogRow)">日志详情</a-button></template>
          <template v-else-if="column.key==='executor'">{{ executorDisplay((record as ExecutionLogRow).executor) }}</template>
          <template v-else-if="column.key==='dispatchState'">{{ dispatchStateLabel((record as ExecutionLogRow).dispatchState) }}</template>
        </template>
      </a-table>
    </div>
    <a-drawer v-model:open="visible" title="任务日志详情" :width="860" @close="stop">
      <a-alert v-if="detailError" :message="detailError" type="error" />
      <template v-if="detail">
        <a-alert v-if="detail.diagnostic" :message="detail.diagnostic" type="warning" show-icon />
        <a-alert v-if="detail.instance.dispatchState==='BLOCKED'" type="warning" show-icon message="已停止自动派发"
          :description="detail.instance.nodeType && detail.instance.nodeType !== 'TASK' ? '此控制节点保留原业务状态和原执行身份。控制节点不能单独重新触发；需要通过现有正式命令处理当前运行，或发起新的任务链运行。' : detail.instance.chainId ? '此节点保留原业务状态。可通过“触发节点”重验原授权；原授权已失效时，需要发起新的任务链运行。' : '此实例保留原业务状态。确认当前任务和授权后，可通过任务的“执行”创建新实例；原阻断记录保留。'" />
        <a-alert v-else-if="detail.instance.dispatchState==='RETRY'" type="info" :message="`派发暂态故障，等待重试：${detail.instance.dispatchNextAt || '待安排'}`" />
        <a-alert v-if="detail.instance.controlCleanup?.state==='BLOCKED'" type="warning" show-icon message="子链清理已阻断"
          description="本次清理停止自动重试，原推进诊断仍保留。请按现有正式流程处理；此状态不表示子执行或物理占用已释放。" />
        <a-alert v-else-if="detail.instance.controlCleanup?.state==='RETRY'" type="info"
          :message="`子链清理暂态故障，等待重试：${detail.instance.controlCleanup.nextAt || '待安排'}`" />
        <a-descriptions :column="2" bordered>
          <a-descriptions-item label="实例">{{ detail.instance.id }}</a-descriptions-item><a-descriptions-item label="任务">{{ detail.instance.name }}</a-descriptions-item>
          <a-descriptions-item label="派发状态">{{ detail.instance.dispatchStatus }}</a-descriptions-item><a-descriptions-item label="业务状态">{{ detail.instance.status }}</a-descriptions-item>
          <a-descriptions-item label="派发协调">{{ dispatchStateLabel(detail.instance.dispatchState) }}</a-descriptions-item>
          <a-descriptions-item v-if="detail.instance.dispatchReason" label="派发诊断原因">{{ detail.instance.dispatchReason }}</a-descriptions-item>
          <template v-if="detail.instance.controlCleanup">
            <a-descriptions-item label="子链清理协调">{{ detail.instance.controlCleanup.state === 'DONE' ? '本次协调已完成' : dispatchStateLabel(detail.instance.controlCleanup.state) }}</a-descriptions-item>
            <a-descriptions-item label="父运行状态修订">{{ detail.instance.controlCleanup.parentStateRevision }}</a-descriptions-item>
            <a-descriptions-item label="子运行">{{ detail.instance.controlCleanup.childRunId }}</a-descriptions-item>
            <a-descriptions-item v-if="detail.instance.controlCleanup.reason" label="清理诊断原因">{{ detail.instance.controlCleanup.reason }}</a-descriptions-item>
          </template>
          <a-descriptions-item label="执行方式／目标">{{ executorDisplay(detail.instance.executor) }}</a-descriptions-item>
          <a-descriptions-item label="Worker">{{ detail.instance.worker || '-' }}</a-descriptions-item><a-descriptions-item label="入队时间">{{ detail.instance.createdAt }}</a-descriptions-item>
        </a-descriptions>
        <ExecutionControlPanel :key="detail.instance.id" :instance-id="detail.instance.id" :attempt="selected" @changed="refreshDetail(false)" />
        <a-space class="log-actions">
          <a-select :value="selected" aria-label="执行尝试" style="width:190px" @change="selectAttempt">
            <a-select-option v-for="n in detail.instance.attempt" :key="n" :value="n">第 {{ n }} 次尝试</a-select-option>
          </a-select>
          <a-button @click="refreshDetail(false)">刷新日志</a-button>
          <a-switch v-model:checked="follow" aria-label="自动刷新日志" @change="schedule" />自动刷新
          <a-button @click="download">下载已加载日志</a-button>
        </a-space>
        <a-descriptions v-if="attemptRecord" :column="2">
          <a-descriptions-item label="本次状态">{{ attemptRecord.status }}</a-descriptions-item><a-descriptions-item label="耗时">{{ attemptRecord.durationMs ?? '-' }} ms</a-descriptions-item>
          <a-descriptions-item label="开始">{{ attemptRecord.startTime || '-' }}</a-descriptions-item><a-descriptions-item label="结束">{{ attemptRecord.endTime || '-' }}</a-descriptions-item>
          <a-descriptions-item v-if="detail.handler?.phase" label="执行器阶段">{{ detail.handler.phase }}</a-descriptions-item>
          <a-descriptions-item v-if="detail.handler?.errorCode" label="诊断原因码">{{ detail.handler.errorCode }}</a-descriptions-item>
        </a-descriptions>
        <h4>本次业务结果</h4><pre data-testid="attempt-result">{{ attemptRecord?.error || attemptRecord?.result || '尚无最终结果' }}</pre>
        <h4>执行时间线与业务输出</h4>
        <a-empty v-if="!events.length" description="暂无过程事件；历史执行可能仅有结果摘要" />
        <a-timeline v-else>
          <a-timeline-item v-for="event in events" :key="event.id">
            <strong>{{ eventTitle(event.event) }}</strong> · {{ event.time }}<small v-if="event.traceId"> · traceId: {{ event.traceId }}</small>
            <pre>{{ eventMessage(event) }}</pre>
          </a-timeline-item>
        </a-timeline>
        <a-button v-if="detail.hasMore" @click="refreshDetail(false)">加载更多</a-button>
      </template>
    </a-drawer>
  </div>
</template>
<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import ExecutionControlPanel from '../components/ExecutionControlPanel.vue'
import { listExecutionLogs, getExecutionLog, type ExecutionLogRow, type ExecutionLogDetail, type ExecutionLogEvent } from '../api/scheduling'
const route=useRoute()
const filters=reactive<Record<string,string|undefined>>({taskId:String(route.query.taskId || ''),chainId:String(route.query.chainId || '')})
const range=ref<[string,string]>(), page=ref(0), total=ref(0), rows=ref<ExecutionLogRow[]>([]), loading=ref(false), error=ref('')
const visible=ref(false), detail=ref<ExecutionLogDetail>(), events=ref<ExecutionLogEvent[]>([]), selected=ref(1), follow=ref(false), detailError=ref('')
let timer:ReturnType<typeof setTimeout>|undefined, request=0, detailRequest=0
const columns=[{title:'实例 ID',dataIndex:'id'},{title:'任务',dataIndex:'name'},{title:'任务 ID',dataIndex:'taskId'},{title:'任务链',dataIndex:'chainId'},
  {title:'执行方式／目标',dataIndex:'executor',key:'executor'},{title:'派发状态',dataIndex:'dispatchStatus'},{title:'派发协调',dataIndex:'dispatchState',key:'dispatchState'},{title:'业务状态',dataIndex:'status'},{title:'尝试次数',dataIndex:'attempt'},
  {title:'Worker',dataIndex:'worker'},{title:'来源',dataIndex:'source'},{title:'入队时间',dataIndex:'createdAt'},{title:'等待／失败原因',dataIndex:'message'},{title:'操作',key:'detail',fixed:'right' as const}]
const attemptRecord=computed(()=>detail.value?.attempts.find(a=>a.attempt===selected.value))
function executorDisplay(id:string){return id?.startsWith('shell:') ? `SHELL（SSH 远端） · ${id.slice('shell:'.length)}` : id || '-'}
function dispatchStateLabel(state?:string){return state==='BLOCKED'?'已阻断':state==='RETRY'?'等待重试':state==='READY'?'未阻断':'-'}
const eventTitles:Record<string,string>={
  DISPATCHED:'Worker 已接单',EXECUTION_STARTED:'Worker 开始处理',SUBMITTING:'提交执行请求',
  ACCEPTED:'远端已接受',RUNNING:'远端运行中',SUCCESS:'业务成功回执',FAILED:'业务失败回执',
  UNKNOWN:'提交或结果未确认',COMPLETED:'平台完成确认',CALLBACK:'异步回调',POLL_RESULT:'远端状态查询',
}
function eventTitle(code:string){return eventTitles[code] ? `${eventTitles[code]}（${code}）` : code}
function eventMessage(event:ExecutionLogEvent){
  // 历史事件原文保留在数据库；仅补充语义，避免把 local 配置 ID 误解为 macOS 进程内执行。
  const id=event.message.startsWith('Handler: ') ? event.message.slice('Handler: '.length) : event.message
  if ((event.event==='EXECUTION_STARTED'||event.event==='SUBMITTING') && id.startsWith('shell:')) {
    return `运行模式：SHELL；传输：SSH 远端介质；目标配置 ID：${id.slice('shell:'.length)}${event.event==='SUBMITTING' ? '；准备提交，尚不能判定远端已接受或业务成功' : ''}`
  }
  return event.message
}
async function load(){const version=++request;loading.value=true;error.value='';try{const result=await listExecutionLogs({...filters,from:range.value?.[0],to:range.value?.[1],page:page.value,size:20});if(version===request){rows.value=result.content;total.value=Number(result.totalElements)}}catch{if(version===request)error.value='读取任务日志失败'}finally{if(version===request)loading.value=false}}
function search(){page.value=0;void load()}
function reset(){Object.keys(filters).forEach(key=>delete filters[key]);range.value=undefined;search()}
function changePage(p:{current?:number}){page.value=(p.current||1)-1;void load()}
async function open(row:ExecutionLogRow){stop();detail.value=undefined;events.value=[];selected.value=row.attempt;visible.value=true;detailError.value='';const version=++detailRequest;try{const result=await getExecutionLog(row.id,row.attempt);if(version===detailRequest){detail.value=result;events.value=result.events}}catch{detailError.value='读取执行详情失败'}}
function selectAttempt(value:unknown){selected.value=Number(value);void refreshDetail(true)}
async function refreshDetail(reset:boolean){if(!detail.value)return;clearTimeout(timer);const id=detail.value.instance.id,version=++detailRequest;detailError.value='';try{const result=await getExecutionLog(id,selected.value,reset?'0':detail.value.nextCursor);if(version!==detailRequest)return;detail.value=result;events.value=reset?result.events:[...events.value,...result.events];}catch{if(version===detailRequest){detailError.value='日志刷新失败';follow.value=false}}finally{if(version===detailRequest)schedule()}}
function schedule(){clearTimeout(timer);if(follow.value&&visible.value)timer=setTimeout(()=>void refreshDetail(false),2000)}
function stop(){clearTimeout(timer);follow.value=false;++detailRequest}
function download(){const content=events.value.map(e=>`${e.time} ${e.event} ${e.message}`).join('\n');const url=URL.createObjectURL(new Blob([content],{type:'text/plain;charset=utf-8'}));const a=document.createElement('a');a.href=url;a.download=`execution-${detail.value?.instance.id}-attempt-${selected.value}.log`;a.click();URL.revokeObjectURL(url)}
onMounted(async () => {
  void load()
  const id = String(route.query.instanceId || '')
  if (!/^\d+$/.test(id)) return
  const attempt = Number(route.query.attempt)
  const version = ++detailRequest
  visible.value = true
  try {
    const result = await getExecutionLog(id, Number.isInteger(attempt) && attempt > 0 ? attempt : undefined)
    if (version !== detailRequest) return
    detail.value = result
    selected.value = result.selectedAttempt
    events.value = result.events
  } catch {
    if (version === detailRequest) detailError.value = '读取执行详情失败'
  }
});onBeforeUnmount(()=>{stop();++request})
</script>
<style scoped>
.execution-log-page{height:100%;overflow:auto}.log-filters{padding:20px;gap:10px}.log-actions{margin:18px 0}pre{white-space:pre-wrap;overflow-wrap:anywhere;background:#fafafa;padding:10px}small{color:#777}
</style>
