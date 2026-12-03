<template>
  <section class="chain-editor">
    <div class="floating-controls">
    <span v-if="statusHint" role="status" :title="statusHint.text" :aria-label="statusHint.text" :style="{color:statusHint.color,fontSize:'18px'}"><CheckCircleOutlined v-if="statusHint.kind==='success'" /><LockOutlined v-else-if="statusHint.kind==='locked'" /><ExclamationCircleOutlined v-else /></span>
    <div><a-space wrap>
      <a-select :value="version?.id" aria-label="编排版本" style="width:220px" @change="choose"><a-select-option v-for="v in versions" :key="v.id" :value="v.id">v{{v.versionNo}} · {{v.status}}</a-select-option></a-select>
      <a-button title="新建草稿（基于当前版本）" aria-label="新建草稿" :disabled="!canCreate || busy" @click="newDraft"><FileAddOutlined /></a-button>
      <a-button v-if="!mutable && canCreate && version" title="开启编辑（切换到草稿）" aria-label="编辑编排" :disabled="busy" type="primary" @click="editGraph"><EditOutlined /></a-button>
      <a-button title="保存草稿" aria-label="保存编排" :disabled="!mutable || busy" @click="save(false)"><SaveOutlined /></a-button>
      <a-popconfirm title="保存并发布此版本？发布后不可直接编辑。" :disabled="!mutable || !canPublish || busy" @confirm="save(true)"><a-button title="保存并发布" aria-label="保存并发布" type="primary" :disabled="!mutable || !canPublish || busy"><CloudUploadOutlined /></a-button></a-popconfirm>
      <a-button aria-label="归档版本" :disabled="busy || version?.status!=='ACTIVE' || !allowed('archive')" @click="retireVersion('archive')">归档版本</a-button>
      <a-button danger aria-label="删除草稿" :disabled="busy || version?.status!=='DRAFT' || !allowed('delete')" @click="retireVersion('delete')">删除草稿</a-button>
    </a-space></div>
    </div>
    <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom:12px" />
    <div v-if="version && graphReady" class="editor-grid" :class="{'inspector-closed':!selected}" :style="busy ? {pointerEvents:'none',opacity:0.6} : {}">
      <ChainDiagram :key="generation" ref="graph" :nodes="nodes" :edges="edges" :tasks="tasks" :boundaries="boundaryPositions" :control-flow="savedControlFlow" :viewport="savedViewport" :readonly="!mutable" @viewport="rememberViewport" @add="beginAdd" @change="graphChanged" @select="selectNode" @edit="editNode" @error="error=$event" />
      <aside v-show="selected" ref="inspector" aria-label="节点属性面板">
        <a-button size="small" style="float:right" @click="selected=undefined">收起</a-button>
        <template v-if="selected">
          <h4>节点配置</h4><p>节点编码：{{selected.nodeCode}}</p>
          <label>节点名称</label>
          <a-input :value="selected.name || ''" aria-label="节点名称" :disabled="!mutable" @update:value="updateName" />
          <label>节点类型</label>
          <a-select :value="selected.nodeType||'TASK'" aria-label="节点类型" style="width:100%" :disabled="!mutable" @change="updateKind">
            <a-select-option value="TASK">任务</a-select-option><a-select-option value="SUBCHAIN">子任务链</a-select-option>
            <a-select-option value="GATEWAY">排他网关</a-select-option><a-select-option value="JOIN">分支汇合</a-select-option>
          </a-select>
          <template v-if="!selected.nodeType||selected.nodeType==='TASK'"><label>绑定任务</label>
          <a-select :value="selected.taskId ?? undefined" aria-label="节点绑定任务" style="width:100%" show-search option-filter-prop="label" :disabled="!mutable" @change="updateTask">
            <a-select-option v-for="t in tasks" :key="t.id" :value="t.id" :label="t.name">{{t.name}} · {{t.id}}</a-select-option>
          </a-select>
          </template>
          <template v-if="selected.nodeType==='SUBCHAIN'">
            <label>任务链</label><a-select aria-label="子任务链" style="width:100%" :disabled="!mutable" @focus="loadChains" @change="loadChildVersions">
              <a-select-option v-for="chain in chains" :key="chain.id" :value="chain.id">{{chain.name}}</a-select-option>
            </a-select>
            <label>固定发布版本</label><a-select :value="selected.childVersionId ?? undefined" aria-label="子链发布版本" style="width:100%" :disabled="!mutable" @change="updateChildVersion">
              <a-select-option v-for="v in childVersions" :key="v.id" :value="v.id">v{{v.versionNo}} · {{v.id}}</a-select-option>
            </a-select>
            <p>已绑定版本：{{selected.childVersionId||'未选择'}}。等待子链完成后推进；输入使用节点参数，输出位于 nodes。</p>
          </template>
          <template v-if="selected.nodeType==='GATEWAY'">
            <label>分支规则（JSON）</label>
            <textarea :key="selected.nodeCode+'-gateway'" :value="selected.controlConfig||'{}'" rows="10" aria-label="网关分支规则" :disabled="!mutable" @input="updateControlConfig" />
            <p>一个上游；priority 小的优先。defaultTarget 和 branches[].target 必须对应全部后续连线。仅支持状态和结果字段比较，不执行脚本。</p>
          </template>
          <label>前置节点</label>
          <a-select :value="predecessors" mode="multiple" aria-label="前置节点" style="width:100%" :disabled="!mutable" @change="updatePredecessors">
            <a-select-option v-for="n in currentNodes.filter(n=>n.nodeCode!==selected?.nodeCode)" :key="n.nodeCode" :value="n.nodeCode">{{n.name || n.nodeCode}}</a-select-option>
          </a-select>
          <p>节点参数覆盖</p>
          <textarea :key="selected.nodeCode" :value="selected.overrideParams || '{}'" :disabled="!mutable" rows="8" aria-label="节点参数覆盖" @input="updateParams" />
          <p>仅覆盖当前节点，不修改任务默认参数。</p>
        </template>
        <p v-else>点击画布中的任务节点，编辑节点配置。</p>
      </aside>
    </div>
    <a-empty v-else-if="!busy" description="请先创建草稿版本" />
    <a-spin v-if="busy" />
  </section>
</template>
<script setup lang="ts">
import {ref,computed,onMounted,onBeforeUnmount,nextTick,watch} from 'vue'
import {FileAddOutlined,EditOutlined,SaveOutlined,CloudUploadOutlined,CheckCircleOutlined,LockOutlined,ExclamationCircleOutlined} from '@ant-design/icons-vue'
import {onBeforeRouteLeave,onBeforeRouteUpdate} from 'vue-router'
import ChainDiagram from './ChainDiagram.vue'
import {listChainVersions,getChainVersion,getChain,taskList,chainList,createChainVersion,updateChainVersion,publishChainVersion,buildChainGraphPayload,updateChainViewport,archiveChainVersion,deleteChainVersion} from '../api/scheduling'
import type {ChainVersionPayload,SchedulingChainViewportPayload} from '../api/scheduling'
import {useSchedulingHost} from '../host'
import type {ChainNode,ChainEdge} from './chainGraph'
import {initialControlFlow,validateControlFlow} from './chainFlow'
const props=defineProps<{chainId:string}>()
const host=useSchedulingHost()
const context=()=>JSON.stringify([props.chainId,host.getCurrentUser(),[...host.getAuthorities()].sort()])
const allowed=(verb:string)=>host.getAuthorities().includes(`${host.getCurrentUser()?.activeScopeType==='PLATFORM'?'platform:':''}scheduling:chain-version:${verb}`)
const canCreate=computed(()=>allowed('create'))
const canPublish=computed(()=>allowed('publish'))
const chainRevision=ref('')
let loadingGeneration=0
let writeIntent:{key:string;command:ChainVersionPayload}|null=null
const emit=defineEmits<{saved:[]}>()
const graph=ref<InstanceType<typeof ChainDiagram>>(),version=ref<any>(),versions=ref<any[]>([]),nodes=ref<ChainNode[]>([]),edges=ref<ChainEdge[]>([]),tasks=ref<any[]>([])
const selected=ref<ChainNode>(),busy=ref(false),dirty=ref(false),error=ref(''),generation=ref(0),invalidParams=ref(false)
const mutable=computed(()=>allowed('edit') && version.value?.status==='DRAFT')
const saveFeedback=ref<'success'|'failed'|''>('')
let feedbackTimer:ReturnType<typeof setTimeout>|undefined
const statusHint=computed(()=>saveFeedback.value==='failed'?{kind:'failed',color:'#cf1322',text:'保存失败，修改仍未保存'}:dirty.value?{kind:'dirty',color:'#d48806',text:'有未保存修改'}:saveFeedback.value==='success'?{kind:'success',color:'#389e0d',text:'保存成功'}:!allowed('edit')?{kind:'locked',color:'#8c8c8c',text:'当前账号没有编排配置权限'}:version.value && !mutable.value?{kind:'locked',color:'#8c8c8c',text:'已发布版本只读'}:undefined)
onBeforeUnmount(()=>clearTimeout(feedbackTimer))
const chains=ref<any[]>([]),childVersions=ref<any[]>([]),invalidControl=ref(false)
async function loadChains(){try{const r=await chainList({current:1,pageSize:200});chains.value=r.records.filter((c:any)=>String(c.id)!==String(props.chainId))}catch{error.value='读取任务链失败'}}
async function loadChildVersions(id:unknown){if(typeof id!=='string'&&typeof id!=='number')return;try{childVersions.value=(await listChainVersions(String(id))).filter((v:any)=>v.activatedAt)}catch{error.value='读取子链版本失败'}}
function updateChildVersion(id:unknown){if(mutable.value&&selected.value&&(typeof id==='string'||typeof id==='number'))graph.value?.updateNode(selected.value.nodeCode,{childVersionId:id})}
function updateKind(value:unknown){
  if(!mutable.value||!selected.value||!['TASK','SUBCHAIN','GATEWAY','JOIN'].includes(String(value)))return
  const nodeType=value as ChainNode['nodeType'];invalidControl.value=false
  graph.value?.updateNode(selected.value.nodeCode,{nodeType,taskId:nodeType==='TASK'?'':null,childVersionId:null,
    controlConfig:nodeType==='GATEWAY'?JSON.stringify({defaultTarget:'review',branches:[{target:'payment',priority:1,status:'SUCCESS',path:['approved'],operator:'EQ',value:true}]}):'{}'})
  if(nodeType==='SUBCHAIN')void loadChains()
}
function updateControlConfig(event:Event){try{const value=JSON.parse((event.target as HTMLTextAreaElement).value);if(!value||Array.isArray(value)||typeof value!=='object')throw Error();if(mutable.value&&selected.value)graph.value?.updateNode(selected.value.nodeCode,{controlConfig:JSON.stringify(value)});invalidControl.value=false}catch{invalidControl.value=true;error.value='网关规则必须是 JSON 对象'}}
const graphReady=ref(false)
let viewTimer:ReturnType<typeof setTimeout>|undefined
let lastViewport=''
let viewIntent:{key:string;command:SchedulingChainViewportPayload}|null=null
let viewSaving=false
let pendingView:{key:string;id:string;view:{x:number;y:number;scale:number}}|null=null
function rememberViewport(view:{x:number;y:number;scale:number}) {
  const canStore=host.getAuthorities().includes(`${host.getCurrentUser()?.activeScopeType==='PLATFORM'?'platform:':''}scheduling:chain-viewport:edit`)
  if(!canStore||busy.value||!graphReady.value||!version.value)return
  if(viewSaving){pendingView={key:context(),id:version.value.id,view:{...view}};return}
  const serialized=JSON.stringify(view);if(serialized===lastViewport)return;lastViewport=serialized;clearTimeout(viewTimer)
  const key=context(),id=version.value.id,expectedVersionRevision=version.value.revision,expectedViewportRevision=version.value.viewportRevision||'0'
  viewTimer=setTimeout(async()=>{
    if(key!==context()||version.value?.id!==id||version.value?.revision!==expectedVersionRevision)return
    const fingerprint=JSON.stringify([key,id,expectedVersionRevision,expectedViewportRevision,view]);if(viewIntent?.key!==fingerprint)viewIntent={key:fingerprint,command:{commandId:crypto.randomUUID(),expectedVersionRevision,expectedViewportRevision,viewport:view}}
    viewSaving=true
    try{const result=await updateChainViewport(props.chainId,id,viewIntent.command);if(key===context()&&version.value?.id===id&&version.value?.revision===expectedVersionRevision){version.value.viewportRevision=result.viewportRevision;viewIntent=null}}
    catch{if(key===context()){lastViewport='';error.value='个人视角保存失败；编排内容未受影响'}}finally{viewSaving=false;const pending=pendingView;pendingView=null;if(pending&&pending.key===context()&&version.value?.id===pending.id)rememberViewport(pending.view)}
  },600)
}
onBeforeUnmount(()=>clearTimeout(viewTimer))
const boundaryPositions=computed(()=>{try{return JSON.parse(version.value?.definition||'{}').boundaries}catch{return undefined}})
const savedControlFlow=computed(()=>{try{return JSON.parse(version.value?.definition||'{}').controlFlow}catch{return undefined}})
const savedViewport=computed(()=>{try{return version.value?.viewport?JSON.parse(version.value.viewport):undefined}catch{return undefined}})
function beginAdd(point?:{x:number;y:number},sourceId?:string,nodeType:ChainNode['nodeType']='TASK'){
  if(!mutable.value)return
  graph.value?.addNode({nodeCode:`node-${crypto.randomUUID()}`,nodeType,taskId:nodeType==='TASK'?'':null,name:nodeType==='SUBCHAIN'?'待配置子链':nodeType==='GATEWAY'?'排他网关':nodeType==='JOIN'?'分支汇合':'待配置任务',overrideParams:'{}',controlConfig:nodeType==='GATEWAY'?JSON.stringify({defaultTarget:'review',branches:[{target:'payment',priority:1,status:'SUCCESS',path:['approved'],operator:'EQ',value:true}]}):'{}'},point,sourceId)
}
const inspector=ref<HTMLElement>()
async function editNode(node:ChainNode){selectNode(node);await nextTick();inspector.value?.scrollIntoView({block:'nearest',behavior:'smooth'});inspector.value?.querySelector<HTMLInputElement>('input[aria-label="节点名称"]')?.focus()}
async function editGraph(){const draft=versions.value.find(v=>v.status==='DRAFT');if(draft)await choose(draft.id);else await newDraft()}
const currentNodes=ref<ChainNode[]>([]),predecessors=ref<string[]>([])
function selectNode(node:ChainNode|undefined){selected.value=node;const data=graph.value?.exportGraph()||{nodes:nodes.value,edges:edges.value};currentNodes.value=data.nodes;predecessors.value=data.edges.filter((e:ChainEdge)=>e.toNodeCode===node?.nodeCode).map((e:ChainEdge)=>e.fromNodeCode)}
function graphChanged(){dirty.value=true;selectNode(selected.value)}
function updatePredecessors(value:unknown){if(!mutable.value||!selected.value||!Array.isArray(value))return;graph.value?.updatePredecessors(selected.value.nodeCode,value.map(String));selectNode(selected.value)}
async function load(id?:string|number){
  const current=++loadingGeneration,key=context();busy.value=true;graphReady.value=false;error.value='';clearTimeout(viewTimer)
  try{
    const [list,root]=await Promise.all([listChainVersions(props.chainId),getChain(props.chainId)])
    if(current!==loadingGeneration||key!==context())return
    versions.value=list;chainRevision.value=root.revision
    const chosen=id==null?list.find(v=>v.status==='DRAFT')||list[0]:{id:String(id)}
    if(chosen){const detail=await getChainVersion(props.chainId,chosen.id);if(current!==loadingGeneration||key!==context())return;version.value=detail;nodes.value=detail.nodes;edges.value=detail.edges;chainRevision.value=detail.chainRevision
      const definition=JSON.parse(detail.definition);if(definition.editor!=='diagram-js'||!definition.controlFlow)throw Error('编排定义不符合当前完整图契约')
      validateControlFlow(detail.nodes,detail.edges,definition.controlFlow,false)
    }else{version.value=undefined;nodes.value=[];edges.value=[]}
    lastViewport=version.value?.viewport?JSON.stringify(JSON.parse(version.value.viewport)):'';
    selected.value=undefined;dirty.value=false;saveFeedback.value='';clearTimeout(feedbackTimer);invalidParams.value=false;invalidControl.value=false;generation.value++;graphReady.value=true
  }catch(e:any){if(current===loadingGeneration&&key===context())error.value=e.message||'编排加载失败'}finally{if(current===loadingGeneration)busy.value=false}
}
async function choose(id:unknown){if(typeof id!=='string')return;const key=context();if(dirty.value&&!window.confirm('放弃未保存的编排修改？'))return;if(key!==context())return;writeIntent=null;await load(id)}
function intent(verb:string,graphPayload:ReturnType<typeof buildChainGraphPayload>,existing:boolean):ChainVersionPayload {
  const payload={expectedChainRevision:chainRevision.value,...(existing?{expectedRevision:version.value.revision}:{}),graph:graphPayload};const key=JSON.stringify([context(),verb,version.value?.id,payload]);if(writeIntent?.key!==key)writeIntent={key,command:{commandId:crypto.randomUUID(),...payload}};return writeIntent.command
}
async function newDraft(){
  const key=context();if(!canCreate.value||(dirty.value&&!window.confirm('放弃未保存修改并基于当前版本新建草稿？'))||key!==context())return
  busy.value=true
  try{
    const flow=version.value?JSON.parse(version.value.definition).controlFlow:{version:1 as const,start:{x:0,y:0},end:null,edges:[]}
    const payload=buildChainGraphPayload(nodes.value,edges.value,flow),command=intent('create',payload,false)
    const result=await createChainVersion(props.chainId,command);if(key!==context())return;writeIntent=null;await load(result.id);if(key===context())emit('saved')
  }catch(e:any){if(key===context())error.value=e.message}finally{if(key===context())busy.value=false}
}
async function retireVersion(verb:'archive'|'delete'){
  const key=context(),current=version.value;if(!current||busy.value||!allowed(verb)||current.status!==(verb==='archive'?'ACTIVE':'DRAFT'))return
  if(!window.confirm(verb==='archive'?'归档当前发布版本？此操作停止将它作为当前发布版本。':'删除当前草稿及其编排内容？')||key!==context())return
  if(dirty.value&&!window.confirm('放弃未保存的编排修改？')||key!==context())return
  const payload={expectedChainRevision:chainRevision.value,expectedRevision:current.revision};const fingerprint=JSON.stringify([key,verb,current.id,payload]);if(writeIntent?.key!==fingerprint)writeIntent={key:fingerprint,command:{commandId:crypto.randomUUID(),...payload}}
  busy.value=true;error.value=''
  try{await (verb==='archive'?archiveChainVersion:deleteChainVersion)(props.chainId,current.id,writeIntent.command);if(key!==context())return;writeIntent=null;await load(verb==='archive'?current.id:undefined);if(key===context())emit('saved')}
  catch(e:any){if(key===context())error.value=e.message||'版本操作失败'}finally{if(key===context())busy.value=false}
}
function updateName(name:string){if(mutable.value&&selected.value)graph.value?.updateNode(selected.value.nodeCode,{name})}
function updateTask(id:unknown){const task=tasks.value.find(t=>String(t.id)===String(id));if(mutable.value&&selected.value&&task)graph.value?.updateNode(selected.value.nodeCode,{taskId:task.id,...(!selected.value.taskId&&selected.value.name==='待配置任务'?{name:task.name}:{})})}
function updateParams(event:Event){
  if(!mutable.value||!selected.value)return
  const value=(event.target as HTMLTextAreaElement).value
  try{const parsed=JSON.parse(value);if(!parsed||Array.isArray(parsed)||typeof parsed!=='object')throw Error();graph.value?.updateNodeParams(selected.value.nodeCode,JSON.stringify(parsed));invalidParams.value=false;error.value=''}catch{invalidParams.value=true;error.value='节点参数必须是 JSON 对象'}
}
async function save(publish:boolean){
  if(!mutable.value||!graph.value||publish&&!canPublish.value)return
  if(invalidParams.value||invalidControl.value){error.value='请先修正节点参数和网关 JSON';saveFeedback.value='failed';dirty.value=true;return}
  const data=graph.value.exportGraph(),key=context();busy.value=true;error.value=''
  try{
    if(data.nodes.some((node:ChainNode)=>(!node.nodeType||node.nodeType==='TASK')&&!node.taskId))throw Error('请先为所有任务节点绑定任务')
    if(data.nodes.some((node:ChainNode)=>node.nodeType==='SUBCHAIN'&&!node.childVersionId))throw Error('请先选择固定发布子链版本')
    validateControlFlow(data.nodes,data.edges,data.controlFlow,publish)
    const command=intent(publish?'publish':'update',buildChainGraphPayload(data.nodes,data.edges,data.controlFlow),true)
    const result=await (publish?publishChainVersion:updateChainVersion)(props.chainId,version.value.id,command)
    if(key!==context())return;writeIntent=null;await load(result.id);if(key!==context())return;emit('saved')
    if(!error.value){saveFeedback.value='success';feedbackTimer=setTimeout(()=>{saveFeedback.value=''},3000)}
  }catch(e:any){if(key===context()){error.value=e.message||'保存失败，未提交修改';saveFeedback.value='failed';dirty.value=true}}finally{if(key===context())busy.value=false}
}
watch(context,()=>{++loadingGeneration;version.value=undefined;versions.value=[];nodes.value=[];edges.value=[];tasks.value=[];chains.value=[];childVersions.value=[];selected.value=undefined;graphReady.value=false;dirty.value=false;writeIntent=null;viewIntent=null;pendingView=null;lastViewport='';clearTimeout(viewTimer);clearTimeout(feedbackTimer);void refresh()})
async function refresh(){await load();const key=context();try{const result=await taskList({current:1,pageSize:200});if(key===context())tasks.value=result.records}catch(e:any){if(key===context())error.value=e.message}}
onMounted(refresh)
onBeforeRouteLeave(()=>!dirty.value||window.confirm('编排尚未保存，确认离开？'))
onBeforeRouteUpdate(()=>!dirty.value||window.confirm('编排尚未保存，确认离开？'))
</script>
<style scoped>
.chain-editor{position:relative}
.chain-editor .floating-controls{position:absolute;bottom:12px;left:12px;right:64px;z-index:12;display:flex;align-items:center;gap:10px;flex-wrap:wrap;width:fit-content;max-width:calc(100% - 76px);max-height:35%;overflow:auto;box-sizing:border-box;padding:8px;background:transparent;border:0;border-radius:0;box-shadow:none}
.chain-editor .editor-grid{position:absolute!important;inset:0;}
.chain-editor > :deep(.ant-alert){position:absolute;left:76px;right:40px;top:70px;z-index:15}
.chain-editor{display:flex;flex-direction:column;height:calc(100dvh - 240px);min-height:0}
.chain-editor .editor-grid{flex:1;min-height:0;position:relative;display:block;border:1px solid #e8e8e8;border-radius:8px;overflow:hidden}
.chain-editor .editor-grid > aside{position:absolute;right:12px;top:44px;bottom:76px;width:300px;max-width:calc(100% - 88px);min-height:0;overflow-y:auto;overflow-x:hidden;overscroll-behavior:contain;scrollbar-gutter:stable;z-index:10;background:#fff;padding:16px 16px 24px;border:1px solid #e8e8e8;border-radius:8px;box-shadow:0 4px 20px #00000012;box-sizing:border-box;overflow-wrap:anywhere}
.editor-grid.inspector-closed{grid-template-columns:minmax(0,1fr)}
.editor-grid > aside label{display:block;margin:12px 0 6px}
.editor-grid > aside textarea{display:block;width:100%;max-width:100%;box-sizing:border-box;resize:vertical;border:1px solid #d9d9d9;border-radius:6px;padding:8px;line-height:1.5}
</style>
